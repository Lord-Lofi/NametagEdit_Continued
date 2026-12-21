plugins {
    `java-library`
    // Gives access to Paper's server internals (NMS) at compile time.
    // https://docs.papermc.io/paper/dev/userdev
    id("io.papermc.paperweight.userdev") version "2.0.0-beta.24"
    // Bundles HikariCP into the plugin jar and relocates it.
    id("com.gradleup.shadow") version "9.6.1"
}

val minecraftVersion = providers.gradleProperty("minecraftVersion").get()

java {
    toolchain.languageVersion = JavaLanguageVersion.of(25)
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    // PlaceholderAPI. Only asked for me.clip artifacts, so an outage there
    // can't break resolving anything else (such as Paper's dev bundle, whose
    // "+" version makes Gradle list versions in every repository it may use).
    exclusiveContent {
        forRepository {
            maven("https://repo.extendedclip.com/content/repositories/placeholderapi/")
        }
        filter {
            includeGroup("me.clip")
        }
    }
}

dependencies {
    // Paper API + server internals for this Minecraft version (includes the Paper API).
    paperweight.paperDevBundle("$minecraftVersion.build.+")

    compileOnly("net.luckperms:api:5.5")
    compileOnly("me.clip:placeholderapi:2.11.6")

    // MySQL connection pool, bundled and relocated. It logs through SLF4J,
    // which Paper provides, so SLF4J is not bundled.
    implementation("com.zaxxer:HikariCP:7.0.2") {
        exclude(group = "org.slf4j")
    }

    compileOnly("org.projectlombok:lombok:1.18.42")
    annotationProcessor("org.projectlombok:lombok:1.18.42")
}

tasks {
    compileJava {
        options.release = 25
        options.encoding = Charsets.UTF_8.name()
        options.compilerArgs.add("-parameters")
    }

    processResources {
        val props = mapOf("version" to project.version.toString(), "minecraftVersion" to minecraftVersion)
        inputs.properties(props)
        filteringCharset = Charsets.UTF_8.name()
        filesMatching("plugin.yml") {
            expand(props)
        }
    }

    // The plain jar has no HikariCP inside, so keep it out of the way.
    jar {
        archiveClassifier = "plain"
    }

    shadowJar {
        archiveFileName = "NametagEdit.jar"
        // Move HikariCP into NametagEdit's own package so it can't clash with
        // another plugin's copy of HikariCP.
        relocate("com.zaxxer.hikari", "com.nametagedit.libs.hikari")
        minimize()
    }

    assemble {
        dependsOn(shadowJar)
    }
}
