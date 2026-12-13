package com.nametagedit.plugin.packets;

import com.nametagedit.plugin.NametagHandler;
import com.nametagedit.plugin.api.data.FakeTeam;
import io.papermc.paper.adventure.PaperAdventure;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.Team;
import org.bukkit.Bukkit;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.craftbukkit.scoreboard.CraftScoreboard;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * Sends client-side ("fake") scoreboard teams using Paper's server internals.
 *
 * The teams only exist on players' clients. Nothing is added to the server's
 * scoreboard, so NametagEdit does not clash with sidebar or scoreboard plugins
 * and nothing is saved into the world data.
 *
 * To build a packet, a team is created on a private scratch scoreboard that no
 * player is viewing (so the server sends nothing for it), turned into a packet,
 * and removed again straight away.
 *
 * This uses Minecraft's own classes, so each NametagEdit build targets one
 * Minecraft version. {@link #init()} checks at startup that everything this class
 * uses exists on the running server.
 */
public final class TeamPackets {

    // Prefixes and suffixes arrive already coloured with section signs (§),
    // including hex colours in the §x§R§R§G§G§B§B form produced by Utils.color().
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.builder()
            .character(LegacyComponentSerializer.SECTION_CHAR)
            .hexColors()
            .useUnusualXRepeatedCharacterHexFormat()
            .build();

    private static final Object LOCK = new Object();
    private static Scoreboard scratch;

    private TeamPackets() {
    }

    /**
     * Sets up the scratch scoreboard and builds one of each packet as a self-test.
     * Must be called on the main thread when the plugin enables.
     *
     * @throws LinkageError if the server's internals don't match this build
     *                      (a different Minecraft version)
     */
    public static void init() {
        scratch = ((CraftScoreboard) Bukkit.getScoreboardManager().getNewScoreboard()).getHandle();

        // Build (but don't send) one of each packet, so a mismatch shows up now
        // instead of the first time a player joins.
        FakeTeam test = new FakeTeam("§c[Test] ", "§7!", 0, false);
        try {
            test.addMember("NametagEditTest");
            createPacket(test);
            membersPacket(test.getName(), test.getMembers(), ClientboundSetPlayerTeamPacket.Action.ADD);
            membersPacket(test.getName(), test.getMembers(), ClientboundSetPlayerTeamPacket.Action.REMOVE);
            removePacket(test.getName());
        } finally {
            FakeTeam.getCreatedTeamsNames().remove(test.getName());
        }
    }

    /** Creates the team, with its current members, for every online player. */
    public static void create(FakeTeam team) {
        sendToAll(createPacket(team));
    }

    /** Creates the team, with its current members, for one player (used when a player joins). */
    public static void create(FakeTeam team, Player viewer) {
        send(viewer, createPacket(team));
    }

    /** Removes the team for every online player. */
    public static void remove(String teamName) {
        sendToAll(removePacket(teamName));
    }

    /** Adds players to an existing team for every online player. */
    public static void addMembers(String teamName, Collection<String> players) {
        sendToAll(membersPacket(teamName, players, ClientboundSetPlayerTeamPacket.Action.ADD));
    }

    /** Removes players from an existing team for every online player. */
    public static void removeMembers(String teamName, Collection<String> players) {
        sendToAll(membersPacket(teamName, players, ClientboundSetPlayerTeamPacket.Action.REMOVE));
    }

    private static ClientboundSetPlayerTeamPacket createPacket(FakeTeam fakeTeam) {
        String prefix = fakeTeam.getPrefix() == null ? "" : fakeTeam.getPrefix();
        String suffix = fakeTeam.getSuffix() == null ? "" : fakeTeam.getSuffix();

        // The team colour sets the colour of the player's name. It uses the last
        // standard colour in the prefix, as before. Hex colours can't be team colours.
        LastColor last = lastColor(prefix);
        if (last.code != 0) {
            // Start the suffix in the same colour, matching the previous behaviour.
            suffix = LegacyComponentSerializer.SECTION_CHAR + String.valueOf(last.code) + suffix;
        }
        String finalSuffix = suffix;
        NamedTextColor color = last.color != null ? last.color : NamedTextColor.WHITE;
        List<String> members = new ArrayList<>(fakeTeam.getMembers());

        return withTeam(fakeTeam.getName(), team -> {
            team.setPlayerPrefix(PaperAdventure.asVanilla(LEGACY.deserialize(prefix)));
            team.setPlayerSuffix(PaperAdventure.asVanilla(LEGACY.deserialize(finalSuffix)));
            team.setColor(Optional.ofNullable(PaperAdventure.asVanilla(color)));
            team.setNameTagVisibility(fakeTeam.isVisible() ? Team.Visibility.ALWAYS : Team.Visibility.NEVER);
            team.setCollisionRule(NametagHandler.DISABLE_PUSH_ALL_TAGS ? Team.CollisionRule.NEVER : Team.CollisionRule.ALWAYS);
            // Same options as before: friendly fire on, invisible teammates stay invisible.
            team.setAllowFriendlyFire(true);
            team.setSeeFriendlyInvisibles(false);
            for (String member : members) {
                scratch.addPlayerToTeam(member, team);
            }
            return ClientboundSetPlayerTeamPacket.createAddOrModifyPacket(team, true);
        });
    }

    private static ClientboundSetPlayerTeamPacket removePacket(String teamName) {
        return withTeam(teamName, ClientboundSetPlayerTeamPacket::createRemovePacket);
    }

    private static ClientboundSetPlayerTeamPacket membersPacket(String teamName, Collection<String> players,
                                                                ClientboundSetPlayerTeamPacket.Action action) {
        List<String> copy = new ArrayList<>(players);
        return withTeam(teamName, team -> ClientboundSetPlayerTeamPacket.createMultiplePlayerPacket(team, copy, action));
    }

    /** Creates a team on the scratch scoreboard, builds a packet from it, then removes the team. */
    private static ClientboundSetPlayerTeamPacket withTeam(String name, Function<PlayerTeam, ClientboundSetPlayerTeamPacket> build) {
        synchronized (LOCK) {
            if (scratch == null) {
                throw new IllegalStateException("TeamPackets.init() has not been called");
            }
            PlayerTeam team = scratch.addPlayerTeam(name);
            try {
                return build.apply(team);
            } finally {
                scratch.removePlayerTeam(team);
            }
        }
    }

    private static void sendToAll(ClientboundSetPlayerTeamPacket packet) {
        for (Player player : Bukkit.getOnlinePlayers()) {
            send(player, packet);
        }
    }

    private static void send(Player player, ClientboundSetPlayerTeamPacket packet) {
        ServerPlayer handle = ((CraftPlayer) player).getHandle();
        if (handle.connection != null) {
            handle.connection.send(packet);
        }
    }

    /** The last standard (0-9, a-f) colour code in a §-formatted string, if any. */
    private static LastColor lastColor(String text) {
        char code = 0;
        NamedTextColor color = null;
        for (int i = 0; i < text.length() - 1; i++) {
            if (text.charAt(i) != LegacyComponentSerializer.SECTION_CHAR) continue;
            char c = Character.toLowerCase(text.charAt(i + 1));
            if (c == 'x') {
                // §x§R§R§G§G§B§B hex colour: skip it; it replaces any earlier standard colour
                code = 0;
                color = null;
                i += 13;
            } else if (c == 'r') {
                code = 0;
                color = null;
                i++;
            } else {
                NamedTextColor named = namedColor(c);
                if (named != null) {
                    code = c;
                    color = named;
                }
                i++;
            }
        }
        return new LastColor(code, color);
    }

    private static NamedTextColor namedColor(char code) {
        switch (code) {
            case '0': return NamedTextColor.BLACK;
            case '1': return NamedTextColor.DARK_BLUE;
            case '2': return NamedTextColor.DARK_GREEN;
            case '3': return NamedTextColor.DARK_AQUA;
            case '4': return NamedTextColor.DARK_RED;
            case '5': return NamedTextColor.DARK_PURPLE;
            case '6': return NamedTextColor.GOLD;
            case '7': return NamedTextColor.GRAY;
            case '8': return NamedTextColor.DARK_GRAY;
            case '9': return NamedTextColor.BLUE;
            case 'a': return NamedTextColor.GREEN;
            case 'b': return NamedTextColor.AQUA;
            case 'c': return NamedTextColor.RED;
            case 'd': return NamedTextColor.LIGHT_PURPLE;
            case 'e': return NamedTextColor.YELLOW;
            case 'f': return NamedTextColor.WHITE;
            default: return null;
        }
    }

    private static final class LastColor {
        private final char code;
        private final NamedTextColor color;

        private LastColor(char code, NamedTextColor color) {
            this.code = code;
            this.color = color;
        }
    }

}
