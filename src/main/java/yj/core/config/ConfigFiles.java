package yj.core.config;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.Map;

public final class ConfigFiles {
    private ConfigFiles() {}

    public static YamlConfiguration ensureYaml(File file) {
        try {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            if (!file.exists()) {
                file.createNewFile();
            }
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        return YamlConfiguration.loadConfiguration(file);
    }

    public static YamlConfiguration ensureDefaults(File file, Map<String, Object> defaults) {
        YamlConfiguration cfg = ensureYaml(file);
        boolean changed = mergeMissingDefaults(cfg, defaults);
        if (changed) {
            save(cfg, file);
        }
        return cfg;
    }

    public static boolean mergeMissingDefaults(YamlConfiguration cfg, Map<String, Object> defaults) {
        boolean changed = false;
        for (Map.Entry<String, Object> entry : defaults.entrySet()) {
            if (!cfg.contains(entry.getKey())) {
                cfg.set(entry.getKey(), entry.getValue());
                changed = true;
            }
        }
        return changed;
    }

    public static boolean mergeMissingSection(ConfigurationSection target, ConfigurationSection defaults) {
        boolean changed = false;
        for (String key : defaults.getKeys(true)) {
            if (!target.contains(key)) {
                target.set(key, defaults.get(key));
                changed = true;
            }
        }
        return changed;
    }

    public static void save(YamlConfiguration cfg, File file) {
        try {
            cfg.save(file);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    public static void saveResourceIfMissing(JavaPlugin plugin, String resourcePath) {
        File target = new File(plugin.getDataFolder(), resourcePath);
        if (target.exists()) {
            return;
        }
        File parent = target.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        plugin.saveResource(resourcePath, false);
    }
}
