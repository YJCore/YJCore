package yj.core.readiness;

import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.YamlConfiguration;
import yj.achievements.AchievementsModule;
import yj.core.YJCorePlugin;
import yj.core.module.ModuleRegistry;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.util.Map;

public final class ReadinessService {
    private final YJCorePlugin plugin;

    public ReadinessService(YJCorePlugin plugin) {
        this.plugin = plugin;
    }

    public ReadinessReport buildReport() {
        ReadinessReport report = new ReadinessReport();
        File dataFolder = plugin.getDataFolder();
        report.add("data-folder", dataFolder.exists() ? ReadinessReport.Status.OK : ReadinessReport.Status.WARN,
                dataFolder.exists() ? "data folder ready" : "data folder missing before startup copy");
        report.add("config", plugin.getConfig() != null ? ReadinessReport.Status.OK : ReadinessReport.Status.FAIL,
                plugin.getConfig() != null ? "main config loaded" : "main config missing");
        report.add("lang-service", plugin.lang() != null ? ReadinessReport.Status.OK : ReadinessReport.Status.FAIL,
                plugin.lang() != null ? "language service ready" : "language service missing");
        File storage = new File(plugin.getDataFolder(), "storage.sqlite");
        report.add("storage-sqlite", storage.exists() ? ReadinessReport.Status.OK : ReadinessReport.Status.WARN,
                storage.exists() ? "storage.sqlite ready" : "storage.sqlite not created yet");

        File ar = new File(plugin.getDataFolder(), "Lang/ar.yml");
        File en = new File(plugin.getDataFolder(), "Lang/en.yml");
        report.add("lang-ar", ar.exists() ? ReadinessReport.Status.OK : ReadinessReport.Status.WARN,
                ar.exists() ? "Lang/ar.yml found" : "Lang/ar.yml not copied yet");
        report.add("lang-en", en.exists() ? ReadinessReport.Status.OK : ReadinessReport.Status.WARN,
                en.exists() ? "Lang/en.yml found" : "Lang/en.yml not copied yet");

        checkEssentialsRespawn(report);

        String[] commands = new String[] {"yjcore", "ar", "en", "rank", "ach", "ec", "tpa", "death", "home", "sb", "clan", "bank", "portal", "bal", "shop", "sell"};
        for (int i = 0; i < commands.length; i++) {
            String command = commands[i];
            PluginCommand pluginCommand = plugin.getCommand(command);
            report.add("command-" + command, pluginCommand != null ? ReadinessReport.Status.OK : ReadinessReport.Status.FAIL,
                    pluginCommand != null ? "command registered" : "missing command registration");
        }

        checkModuleFolder(report, "Rank");
        checkModuleFolder(report, "Achievements");
        checkModuleFolder(report, "EnderChest");
        checkModuleFolder(report, "TPA");
        checkModuleFolder(report, "Death");
        checkModuleFolder(report, "Home");
        checkModuleFolder(report, "Scoreboard");
        checkModuleFolder(report, "Clan");
        checkModuleFolder(report, "Bank");
        checkModuleFolder(report, "Portal");
        checkModuleFolder(report, "Shop");
        checkAchievementTaskDuplicates(report);

        ModuleRegistry registry = plugin.modules();
        if (registry != null) {
            for (Map.Entry<String, ModuleRegistry.ModuleState> entry : registry.states().entrySet()) {
                String id = entry.getKey();
                ModuleRegistry.ModuleState state = entry.getValue();
                if (state == ModuleRegistry.ModuleState.ENABLED) {
                    report.add("module-" + id, ReadinessReport.Status.OK, "module enabled");
                } else if (state == ModuleRegistry.ModuleState.FAILED) {
                    String failure = registry.failures().containsKey(id) ? registry.failures().get(id) : "unknown failure";
                    report.add("module-" + id, ReadinessReport.Status.FAIL, failure);
                } else {
                    report.add("module-" + id, ReadinessReport.Status.WARN, "module state=" + state.name().toLowerCase());
                }
            }
        }
        return report;
    }

    public void writeReport(ReadinessReport report) {
        File out = new File(plugin.getDataFolder(), "runtime-readiness.txt");
        FileWriter writer = null;
        try {
            File parent = out.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            writer = new FileWriter(out, false);
            writer.write("YJCore Runtime Readiness Report\n");
            writer.write("================================\n");
            writer.write("ok=" + report.count(ReadinessReport.Status.OK) + "\n");
            writer.write("warn=" + report.count(ReadinessReport.Status.WARN) + "\n");
            writer.write("fail=" + report.count(ReadinessReport.Status.FAIL) + "\n\n");
            for (ReadinessReport.Item item : report.getItems()) {
                writer.write(item.getStatus().name() + " | " + item.getId() + " | " + item.getMessage() + "\n");
            }
        } catch (IOException ignored) {
        } finally {
            if (writer != null) {
                try { writer.close(); } catch (IOException ignored) {}
            }
        }
    }

    private void checkModuleFolder(ReadinessReport report, String name) {
        File folder = new File(plugin.getDataFolder(), name);
        report.add("folder-" + name.toLowerCase(), folder.exists() ? ReadinessReport.Status.OK : ReadinessReport.Status.WARN,
                folder.exists() ? (name + " folder ready") : (name + " folder not created yet"));
    }

    private void checkEssentialsRespawn(ReadinessReport report) {
        File pluginsRoot = plugin.getDataFolder().getParentFile();
        if (pluginsRoot == null) return;
        File essentialsConfig = new File(new File(pluginsRoot, "Essentials"), "config.yml");
        if (!essentialsConfig.exists()) {
            report.add("essentials-respawn", ReadinessReport.Status.OK, "Essentials config not present");
            return;
        }
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(essentialsConfig);
        String priority = String.valueOf(cfg.getString("respawn-listener-priority", "none")).toLowerCase();
        boolean respawnAtHome = cfg.getBoolean("respawn-at-home", false);
        boolean respawnAtAnchor = cfg.getBoolean("respawn-at-anchor", false);
        if (!"none".equals(priority) && (!respawnAtHome || !respawnAtAnchor)) {
            report.add("essentials-respawn", ReadinessReport.Status.WARN,
                    "Essentials respawn override may ignore bed/anchor spawn (priority=" + priority
                            + ", respawn-at-home=" + respawnAtHome
                            + ", respawn-at-anchor=" + respawnAtAnchor + ")");
            return;
        }
        report.add("essentials-respawn", ReadinessReport.Status.OK,
                "Essentials respawn settings respect personal spawn points");
    }

    private void checkAchievementTaskDuplicates(ReadinessReport report) {
        ModuleRegistry registry = plugin.modules();
        if (registry == null) {
            report.add("achievements-task-duplicates", ReadinessReport.Status.WARN, "module registry unavailable");
            return;
        }
        Object module = registry.get("achievements");
        if (!(module instanceof AchievementsModule)) {
            report.add("achievements-task-duplicates", ReadinessReport.Status.WARN, "achievements module not available");
            return;
        }
        AchievementsModule achievements = (AchievementsModule) module;
        int duplicates = achievements.duplicateTaskFingerprintCount();
        if (duplicates > 0) {
            report.add("achievements-task-duplicates", ReadinessReport.Status.FAIL,
                    "duplicate task fingerprints=" + duplicates + " sample="
                            + String.join(" | ", achievements.duplicateTaskConflictSamples(3)));
            return;
        }
        report.add("achievements-task-duplicates", ReadinessReport.Status.OK,
                "no duplicate achievement task fingerprints detected");
    }

    public String summary(ReadinessReport report) {
        return "ok=" + report.count(ReadinessReport.Status.OK) + ", warn=" + report.count(ReadinessReport.Status.WARN) + ", fail=" + report.count(ReadinessReport.Status.FAIL);
    }
}
