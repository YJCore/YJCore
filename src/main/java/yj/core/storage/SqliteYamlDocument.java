package yj.core.storage;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.StringReader;

public final class SqliteYamlDocument {
    private final JavaPlugin plugin;
    private final StorageService storage;
    private final String module;
    private final String key;
    private final long debounceTicks;
    private BukkitTask scheduledFlush;
    private String pendingContent;

    public SqliteYamlDocument(JavaPlugin plugin, StorageService storage, String module, String key, long debounceTicks) {
        this.plugin = plugin;
        this.storage = storage;
        this.module = module;
        this.key = key;
        this.debounceTicks = debounceTicks;
    }

    public YamlConfiguration load(File legacyFile) {
        String content = storage.readDocument(module, key);
        if (content != null) {
            if (legacyFile != null && legacyFile.exists()) {
                storage.archiveLegacyFile(module, key, legacyFile, content);
            }
            return YamlConfiguration.loadConfiguration(new StringReader(content));
        }

        YamlConfiguration cfg = legacyFile != null && legacyFile.exists()
                ? YamlConfiguration.loadConfiguration(legacyFile)
                : new YamlConfiguration();
        String snapshot = cfg.saveToString();
        storage.writeDocumentNow(module, key, snapshot);
        String persisted = storage.readDocument(module, key);
        if (snapshot.equals(persisted) && legacyFile != null && legacyFile.exists()) {
            storage.archiveLegacyFile(module, key, legacyFile, snapshot);
        } else if (legacyFile != null && legacyFile.exists()) {
            throw new IllegalStateException("Legacy migration validation failed for " + legacyFile.getAbsolutePath());
        }
        return cfg;
    }

    public void queueSave(YamlConfiguration cfg) {
        if (!Bukkit.isPrimaryThread()) {
            Bukkit.getScheduler().runTask(plugin, new Runnable() {
                @Override
                public void run() {
                    queueSave(cfg);
                }
            });
            return;
        }

        synchronized (this) {
            pendingContent = cfg.saveToString();
            if (scheduledFlush != null) {
                return;
            }
            scheduledFlush = Bukkit.getScheduler().runTaskLater(plugin, new Runnable() {
                @Override
                public void run() {
                    flushQueued();
                }
            }, debounceTicks);
        }
    }

    public void flushNow(YamlConfiguration cfg) {
        if (scheduledFlush != null) {
            scheduledFlush.cancel();
            scheduledFlush = null;
        }
        writeNow(cfg);
    }

    private void flushQueued() {
        final String content;
        synchronized (this) {
            scheduledFlush = null;
            content = pendingContent;
            pendingContent = null;
        }
        if (content == null) {
            return;
        }
        storage.writeDocumentAsync(module, key, content);
    }

    private void writeNow(YamlConfiguration cfg) {
        storage.writeDocumentNow(module, key, cfg.saveToString());
    }
}
