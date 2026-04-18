package yj.core.storage;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

public final class StorageService {
    public interface SqlWork<T> {
        T run(Connection connection) throws Exception;
    }

    public interface SqlTask {
        void run(Connection connection) throws Exception;
    }

    private final JavaPlugin plugin;
    private final File databaseFile;
    private final File legacyBackupRoot;
    private final ExecutorService executor;
    private Connection connection;

    public StorageService(JavaPlugin plugin) {
        this.plugin = plugin;
        this.databaseFile = new File(plugin.getDataFolder(), "storage.sqlite");
        File pluginsDir = plugin.getDataFolder().getParentFile();
        this.legacyBackupRoot = new File(new File(pluginsDir, "YJCore-backups"), "sqlite-legacy");
        this.executor = Executors.newSingleThreadExecutor(new ThreadFactory() {
            @Override
            public Thread newThread(Runnable runnable) {
                Thread thread = new Thread(runnable, "YJCore-SQLite");
                thread.setDaemon(true);
                return thread;
            }
        });
    }

    public void enable() {
        synchronized (this) {
            try {
                if (!databaseFile.getParentFile().exists()) {
                    databaseFile.getParentFile().mkdirs();
                }
                Class.forName("org.sqlite.JDBC");
                connection = DriverManager.getConnection("jdbc:sqlite:" + databaseFile.getAbsolutePath());
                bootstrap(connection);
            } catch (Exception e) {
                throw new RuntimeException("Failed to initialize SQLite storage", e);
            }
        }
    }

    public void disable() {
        executor.shutdown();
        try {
            executor.awaitTermination(10L, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        synchronized (this) {
            if (connection != null) {
                try {
                    connection.close();
                } catch (SQLException e) {
                    plugin.getLogger().log(Level.WARNING, "Failed to close SQLite connection", e);
                }
                connection = null;
            }
        }
    }

    public File databaseFile() {
        return databaseFile;
    }

    public File legacyBackupRoot() {
        return legacyBackupRoot;
    }

    public <T> T sync(String reason, SqlWork<T> work) {
        synchronized (this) {
            try {
                ensureConnection();
                return work.run(connection);
            } catch (Exception e) {
                throw new RuntimeException("SQLite sync task failed: " + reason, e);
            }
        }
    }

    public void sync(String reason, SqlTask task) {
        sync(reason, new SqlWork<Void>() {
            @Override
            public Void run(Connection connection) throws Exception {
                task.run(connection);
                return null;
            }
        });
    }

    public void async(final String reason, final SqlTask task) {
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    sync(reason, task);
                } catch (RuntimeException e) {
                    plugin.getLogger().log(Level.SEVERE, "SQLite async task failed: " + reason, e);
                }
            }
        });
    }

    public String readDocument(final String module, final String key) {
        return sync("read document " + module + "/" + key, new SqlWork<String>() {
            @Override
            public String run(Connection connection) throws Exception {
                return readDocument(connection, module, key);
            }
        });
    }

    public void writeDocumentNow(final String module, final String key, final String content) {
        sync("write document " + module + "/" + key, new SqlTask() {
            @Override
            public void run(Connection connection) throws Exception {
                writeDocument(connection, module, key, content);
            }
        });
    }

    public void writeDocumentAsync(final String module, final String key, final String content) {
        async("write document " + module + "/" + key, new SqlTask() {
            @Override
            public void run(Connection connection) throws Exception {
                writeDocument(connection, module, key, content);
            }
        });
    }

    public void archiveLegacyFile(String module, String key, File sourceFile, String expectedContent) {
        if (sourceFile == null || !sourceFile.exists()) {
            return;
        }
        String normalizedModule = normalizeSegment(module);
        String normalizedKey = normalizeSegment(key);
        File targetDir = new File(new File(legacyBackupRoot, normalizedModule), normalizedKey);
        if (!targetDir.exists()) {
            targetDir.mkdirs();
        }
        validateLegacyAgainstExpected(sourceFile, expectedContent, normalizedModule, normalizedKey);
        moveToBackup(sourceFile, new File(targetDir, sourceFile.getName()));
    }

    public void relocateLegacyDirectories() {
        File pluginData = plugin.getDataFolder();
        if (pluginData == null || !pluginData.exists()) {
            return;
        }
        relocateLegacyDirectories(pluginData);
    }

    private void ensureConnection() throws SQLException {
        if (connection == null || connection.isClosed()) {
            connection = DriverManager.getConnection("jdbc:sqlite:" + databaseFile.getAbsolutePath());
            bootstrap(connection);
        }
    }

    private void bootstrap(Connection connection) throws SQLException {
        Statement statement = connection.createStatement();
        try {
            statement.execute("PRAGMA journal_mode=WAL");
            statement.execute("PRAGMA synchronous=NORMAL");
            statement.execute("PRAGMA temp_store=MEMORY");
            statement.execute("PRAGMA foreign_keys=ON");
            statement.execute("PRAGMA busy_timeout=5000");
            statement.execute("CREATE TABLE IF NOT EXISTS yj_yaml_documents (" +
                    "module TEXT NOT NULL," +
                    "doc_key TEXT NOT NULL," +
                    "content TEXT NOT NULL," +
                    "updated_at INTEGER NOT NULL," +
                    "PRIMARY KEY(module, doc_key))");
            statement.execute("CREATE INDEX IF NOT EXISTS idx_yj_yaml_documents_updated_at ON yj_yaml_documents(updated_at)");
        } finally {
            statement.close();
        }
    }

    private String readDocument(Connection connection, String module, String key) throws SQLException {
        PreparedStatement statement = connection.prepareStatement(
                "SELECT content FROM yj_yaml_documents WHERE module = ? AND doc_key = ?"
        );
        try {
            statement.setString(1, module);
            statement.setString(2, key);
            ResultSet resultSet = statement.executeQuery();
            try {
                return resultSet.next() ? resultSet.getString(1) : null;
            } finally {
                resultSet.close();
            }
        } finally {
            statement.close();
        }
    }

    private void writeDocument(Connection connection, String module, String key, String content) throws SQLException {
        PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO yj_yaml_documents(module, doc_key, content, updated_at) VALUES(?, ?, ?, ?) " +
                        "ON CONFLICT(module, doc_key) DO UPDATE SET content = excluded.content, updated_at = excluded.updated_at"
        );
        try {
            statement.setString(1, module);
            statement.setString(2, key);
            statement.setString(3, content);
            statement.setLong(4, System.currentTimeMillis());
            statement.executeUpdate();
        } finally {
            statement.close();
        }
    }

    private void relocateLegacyDirectories(File folder) {
        File[] children = folder.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            if (child.isDirectory()) {
                if ("legacy-storage".equalsIgnoreCase(child.getName())) {
                    relocateLegacyDirectory(child);
                } else {
                    relocateLegacyDirectories(child);
                }
            }
        }
    }

    private void relocateLegacyDirectory(File legacyDir) {
        File moduleDir = legacyDir.getParentFile();
        String module = moduleDir == null ? "unknown" : moduleDir.getName();
        File[] files = legacyDir.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            if (!file.isFile()) {
                continue;
            }
            String key = legacyDocKey(module, file.getName());
            String expected = isArchivedLegacyFile(file.getName()) || key == null
                    ? null
                    : readDocument(module.toLowerCase(Locale.ROOT), key);
            archiveLegacyFile(module, key == null ? stripLegacySuffix(file.getName()) : key, file, expected);
        }
        File[] leftovers = legacyDir.listFiles();
        if (leftovers == null || leftovers.length == 0) {
            legacyDir.delete();
        }
    }

    private void validateLegacyAgainstExpected(File file, String expectedContent, String module, String key) {
        if (expectedContent == null) {
            return;
        }
        String legacyContent = YamlConfiguration.loadConfiguration(file).saveToString();
        if (!legacyContent.equals(expectedContent)) {
            plugin.getLogger().warning("Legacy backup content differs from SQLite for " + module + "/" + key + ": " + file.getAbsolutePath());
        }
    }

    private void moveToBackup(File source, File preferredTarget) {
        File target = uniqueTarget(preferredTarget);
        try {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException moveError) {
            try {
                Files.copy(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
                if (!source.delete()) {
                    plugin.getLogger().warning("Copied legacy file but could not delete original: " + source.getAbsolutePath());
                }
            } catch (IOException copyError) {
                plugin.getLogger().log(Level.SEVERE, "Failed to move legacy file to backup root: " + source.getAbsolutePath(), copyError);
            }
        }
    }

    private File uniqueTarget(File preferredTarget) {
        if (!preferredTarget.exists()) {
            return preferredTarget;
        }
        String name = preferredTarget.getName();
        String base = name;
        String ext = "";
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            base = name.substring(0, dot);
            ext = name.substring(dot);
        }
        int index = 2;
        File parent = preferredTarget.getParentFile();
        File candidate = preferredTarget;
        while (candidate.exists()) {
            candidate = new File(parent, base + "-" + index + ext);
            index++;
        }
        return candidate;
    }

    private String legacyDocKey(String moduleName, String fileName) {
        String module = normalizeSegment(moduleName);
        String baseName = stripLegacySuffix(fileName);
        if ("achievements".equals(module) && "player-progress".equals(baseName)) return "progress";
        if ("bank".equals(module) && "bank-data".equals(baseName)) return "balances";
        if ("bank".equals(module) && "daily-data".equals(baseName)) return "daily";
        if ("clan".equals(module) && ("clans".equals(baseName) || "pending".equals(baseName) || "chat-mode".equals(baseName) || "hazards".equals(baseName))) return baseName;
        if ("death".equals(module) && "corpses-data".equals(baseName)) return "corpses";
        if ("enderchest".equals(module) && "pages-data".equals(baseName)) return "pages";
        if ("home".equals(module) && "homes-data".equals(baseName)) return "homes";
        if ("portal".equals(module) && ("known-players".equals(baseName) || "player-access".equals(baseName))) return baseName;
        if ("rank".equals(module) && "player-ranks".equals(baseName)) return "players";
        if ("rank".equals(module) && "player-permissions".equals(baseName)) return "player-permissions";
        if ("scoreboard".equals(module) && "scoreboard.db".equals(baseName)) return "stats";
        if ("shop".equals(module) && ("offers".equals(baseName) || "reclaims".equals(baseName))) return baseName;
        return null;
    }

    private String stripLegacySuffix(String fileName) {
        String name = fileName;
        if (name.toLowerCase(Locale.ROOT).endsWith(".legacy.yml")) {
            return name.substring(0, name.length() - ".legacy.yml".length());
        }
        if (name.toLowerCase(Locale.ROOT).endsWith(".yml")) {
            return name.substring(0, name.length() - 4);
        }
        if (name.toLowerCase(Locale.ROOT).endsWith(".legacy")) {
            return name.substring(0, name.length() - ".legacy".length());
        }
        return name;
    }

    private boolean isArchivedLegacyFile(String fileName) {
        String name = fileName.toLowerCase(Locale.ROOT);
        return name.endsWith(".legacy.yml") || name.endsWith(".legacy");
    }

    private String normalizeSegment(String value) {
        return value == null ? "unknown" : value.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]+", "-");
    }
}
