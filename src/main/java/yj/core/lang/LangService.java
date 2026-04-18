package yj.core.lang;

import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import yj.core.config.ConfigFiles;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class LangService {
    private final JavaPlugin plugin;
    private final Map<String, YamlConfiguration> bundles = new HashMap<String, YamlConfiguration>();
    private final File playerLangFile;
    private YamlConfiguration playerLangs;
    private final String defaultLang;

    public LangService(JavaPlugin plugin, String defaultLang) {
        this.plugin = plugin;
        this.defaultLang = defaultLang;
        this.playerLangFile = new File(plugin.getDataFolder(), "player-languages.yml");
    }

    public void enable() {
        File langDir = new File(plugin.getDataFolder(), "Lang");
        if (!langDir.exists()) langDir.mkdirs();
        bundles.put("ar", loadBundle(langDir, "ar"));
        bundles.put("en", loadBundle(langDir, "en"));
        playerLangs = ConfigFiles.ensureYaml(playerLangFile);
    }

    public void setLanguage(UUID uuid, String lang) {
        playerLangs.set(uuid.toString(), lang);
        ConfigFiles.save(playerLangs, playerLangFile);
    }

    public String getLanguage(UUID uuid) {
        String lang = playerLangs.getString(uuid.toString(), defaultLang);
        return bundles.containsKey(lang) ? lang : defaultLang;
    }

    public void reload() {
        File langDir = new File(plugin.getDataFolder(), "Lang");
        bundles.clear();
        bundles.put("ar", loadBundle(langDir, "ar"));
        bundles.put("en", loadBundle(langDir, "en"));
        playerLangs = ConfigFiles.ensureYaml(playerLangFile);
    }

    public String tr(CommandSender sender, String key) {
        if (sender instanceof Player) {
            return tr((Player) sender, key);
        }
        YamlConfiguration cfg = bundles.get(defaultLang);
        if (cfg == null && !bundles.isEmpty()) {
            cfg = bundles.values().iterator().next();
        }
        if (cfg == null) {
            cfg = new YamlConfiguration();
        }
        return cfg.getString(key, key);
    }

    public String tr(CommandSender sender, String key, Map<String, String> placeholders) {
        String message = tr(sender, key);
        for (Map.Entry<String, String> e : placeholders.entrySet()) {
            message = message.replace("{" + e.getKey() + "}", e.getValue());
        }
        return message;
    }

    public String tr(Player player, String key) {
        return tr(player.getUniqueId(), key);
    }

    public String tr(UUID uuid, String key) {
        String lang = getLanguage(uuid);
        YamlConfiguration cfg = bundles.get(lang);
        if (cfg == null) cfg = bundles.get(defaultLang);
        if (cfg == null) return key;
        return cfg.getString(key, key);
    }

    public String tr(UUID uuid, String key, Map<String, String> placeholders) {
        String message = tr(uuid, key);
        for (Map.Entry<String, String> e : placeholders.entrySet()) {
            message = message.replace("{" + e.getKey() + "}", e.getValue());
        }
        return message;
    }

    private YamlConfiguration loadBundle(File langDir, String lang) {
        String resourcePath = "Lang/" + lang + ".yml";
        File target = new File(langDir, lang + ".yml");
        ConfigFiles.saveResourceIfMissing(plugin, resourcePath);

        YamlConfiguration cfg = ConfigFiles.ensureYaml(target);
        boolean changed = false;
        InputStream stream = plugin.getResource(resourcePath);
        if (stream != null) {
            try (InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                YamlConfiguration defaults = YamlConfiguration.loadConfiguration(reader);
                changed = ConfigFiles.mergeMissingSection(cfg, defaults);
            } catch (IOException e) {
                throw new RuntimeException("Failed to load language bundle " + resourcePath, e);
            }
        }
        if (changed) {
            ConfigFiles.save(cfg, target);
        }
        return cfg;
    }
}
