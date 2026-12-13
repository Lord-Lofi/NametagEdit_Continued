package com.nametagedit.plugin;

import com.nametagedit.plugin.api.INametagApi;
import com.nametagedit.plugin.api.NametagAPI;
import com.nametagedit.plugin.hooks.*;
import com.nametagedit.plugin.packets.TeamPackets;
import lombok.Getter;
import org.bukkit.Bukkit;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.logging.Level;

/**
 * TODO:
 * - Better uniform message format + more messages
 * - Code cleanup
 * - Add language support
 */
@Getter
public class NametagEdit extends JavaPlugin {

    private static NametagEdit instance;

    private static INametagApi api;

    private NametagHandler handler;
    private NametagManager manager;

    public static INametagApi getApi() {
        return api;
    }

    @Override
    public void onEnable() {
        instance = this;

        if (!checkServerVersion()) {
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }

        manager = new NametagManager(this);
        handler = new NametagHandler(this, manager);

        PluginManager pluginManager = Bukkit.getPluginManager();

        if (checkShouldRegister("LuckPerms")) {
            pluginManager.registerEvents(new HookLuckPerms(handler), this);
        }

        if (checkShouldRegister("PlaceholderAPI")) {
            new NametagExpansion(this).register();
        }

        getCommand("ne").setExecutor(new NametagCommand(handler));

        if (api == null) {
            api = new NametagAPI(handler, manager);
        }
    }

    public static NametagEdit getInstance(){
        return instance;
    }

    @Override
    public void onDisable() {
        if (manager != null) manager.reset();
        if (handler != null && handler.getAbstractConfig() != null) handler.getAbstractConfig().shutdown();
    }

    void debug(String message) {
        if (handler != null && handler.debug()) {
            getLogger().info("[DEBUG] " + message);
        }
    }

    /**
     * NametagEdit sends its nametag packets through Minecraft's own classes, so each
     * build targets one Minecraft version. This builds one of each packet to make sure
     * they work on the running server.
     *
     * @return false if they don't, in which case NametagEdit should not run
     */
    private boolean checkServerVersion() {
        String builtFor = getPluginMeta().getAPIVersion();
        String running = Bukkit.getMinecraftVersion();
        try {
            TeamPackets.init();
        } catch (LinkageError | RuntimeException e) {
            getLogger().log(Level.SEVERE, "This NametagEdit build is for Minecraft " + builtFor
                    + ", but this server runs Minecraft " + running + " and NametagEdit's nametag code"
                    + " does not work on it. Download the NametagEdit release for Minecraft " + running
                    + ". Disabling NametagEdit.", e);
            return false;
        }
        if (builtFor != null && !running.equals(builtFor) && !running.startsWith(builtFor + ".")) {
            getLogger().warning("This NametagEdit build is for Minecraft " + builtFor + ", but this server runs Minecraft "
                    + running + ". It passed its startup check, but if nametags look wrong, use the NametagEdit release for "
                    + running + ".");
        }
        return true;
    }

    private boolean checkShouldRegister(String plugin) {
        if (Bukkit.getPluginManager().getPlugin(plugin) == null) return false;
        getLogger().info("Found " + plugin + "! Hooking in.");
        return true;
    }

}