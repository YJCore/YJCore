package yj.core.module;

import org.bukkit.command.CommandExecutor;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;
import yj.core.config.ConfigFiles;

import java.io.File;

public abstract class AbstractModule implements Module {
    protected final JavaPlugin plugin;
    protected final String folderName;

    protected AbstractModule(JavaPlugin plugin, String folderName) {
        this.plugin = plugin;
        this.folderName = folderName;
    }

    @Override
    public void enable() {
        File folder = new File(plugin.getDataFolder(), folderName);
        if (!folder.exists()) folder.mkdirs();
        onEnable(folder);
    }

    @Override
    public void disable() {
        if (this instanceof Listener) {
            HandlerList.unregisterAll((Listener) this);
        }
        onDisable();
    }

    protected void bindCommand(String name, CommandExecutor executor) {
        PluginCommand cmd = plugin.getCommand(name);
        if (cmd == null) {
            plugin.getLogger().warning("Missing command registration in plugin.yml: " + name);
            return;
        }
        cmd.setExecutor(executor);
        if (executor instanceof TabCompleter) {
            cmd.setTabCompleter((TabCompleter) executor);
        }
    }

    protected abstract void onEnable(File folder);
    protected void onDisable() {}

    protected YamlConfiguration ensureYaml(File file) {
        return ConfigFiles.ensureYaml(file);
    }
}
