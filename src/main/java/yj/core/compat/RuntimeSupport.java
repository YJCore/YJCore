package yj.core.compat;

import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Locale;
import java.util.logging.Logger;

public final class RuntimeSupport {
    private RuntimeSupport() {}

    public static void logStartup(JavaPlugin plugin) {
        Logger log = plugin.getLogger();
        String name = Bukkit.getName();
        String version = Bukkit.getVersion();
        String bukkitVersion = Bukkit.getBukkitVersion();
        int javaVersion = detectJavaMajor();
        int mcMinor = detectMinecraftMinor(bukkitVersion);

        log.info("Runtime: " + name + " | " + version);
        log.info("Bukkit version: " + bukkitVersion + " | Java: " + javaVersion);

        String lower = (name + " " + version).toLowerCase(Locale.ROOT);
        if (!(lower.contains("paper") || lower.contains("spigot") || lower.contains("purpur") || lower.contains("pufferfish"))) {
            log.warning("YJCore is primarily tested against Paper/Spigot-style servers. Unexpected runtime implementations may require extra compatibility work.");
        }

        if (mcMinor > 0 && mcMinor < 13) {
            log.warning("Legacy MC version detected (pre-1.13). Compatibility mode is still in progress and some modules may need extra adapters.");
        } else if (mcMinor == -1) {
            log.warning("Could not confidently parse the Minecraft/Bukkit version. Compatibility guarantees are limited until runtime verification.");
        }

        if (javaVersion < 8) {
            log.warning("Java 8+ is required for YJCore.");
        }
    }

    static int detectJavaMajor() {
        String spec = System.getProperty("java.specification.version", "8");
        try {
            if (spec.startsWith("1.")) {
                return Integer.parseInt(spec.substring(2));
            }
            return Integer.parseInt(spec);
        } catch (Exception ignored) {
            String full = System.getProperty("java.version", "8");
            try {
                if (full.startsWith("1.")) {
                    return Integer.parseInt(full.substring(2, 3));
                }
                int dot = full.indexOf('.');
                String head = dot > 0 ? full.substring(0, dot) : full;
                int dash = head.indexOf('-');
                if (dash > 0) head = head.substring(0, dash);
                return Integer.parseInt(head);
            } catch (Exception ignoredAgain) {
                return 8;
            }
        }
    }

    static int detectMinecraftMinor(String bukkitVersion) {
        if (bukkitVersion == null) return -1;
        try {
            String core = bukkitVersion;
            int dash = core.indexOf('-');
            if (dash > 0) core = core.substring(0, dash);
            String[] parts = core.split("\\.");
            if (parts.length == 0) return -1;
            int major = Integer.parseInt(parts[0]);
            if (major == 1) {
                if (parts.length < 2) return -1;
                return Integer.parseInt(parts[1]);
            }
            // New Minecraft versioning like 26.1.x should never be treated as pre-1.13.
            return 1000 + major;
        } catch (Exception ignored) {
            return -1;
        }
    }
}
