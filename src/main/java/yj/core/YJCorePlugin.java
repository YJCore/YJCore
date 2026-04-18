package yj.core;

import org.bukkit.command.CommandExecutor;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import yj.achievements.AchievementsModule;
import yj.bank.BankModule;
import yj.clan.ClanModule;
import yj.core.command.BasicCommand;
import yj.core.command.CoreCommand;
import yj.core.compat.RuntimeSupport;
import yj.core.lang.LangService;
import yj.core.module.ModuleRegistry;
import yj.core.readiness.ReadinessReport;
import yj.core.readiness.ReadinessService;
import yj.core.storage.StorageService;
import yj.core.util.Msg;
import yj.death.DeathModule;
import yj.enderchest.EnderChestModule;
import yj.home.HomeModule;
import yj.portal.PortalModule;
import yj.rank.RankModule;
import yj.scoreboard.ScoreboardModule;
import yj.shop.ShopModule;
import yj.tpa.TpaModule;

public final class YJCorePlugin extends JavaPlugin {
    private static YJCorePlugin instance;
    private LangService langService;
    private ModuleRegistry registry;
    private ReadinessService readinessService;
    private ReadinessReport lastReadinessReport;
    private StorageService storageService;

    public static YJCorePlugin get() {
        return instance;
    }

    @Override
    public void onEnable() {
        instance = this;
        saveDefaultConfig();
        this.storageService = new StorageService(this);
        this.storageService.enable();
        this.storageService.relocateLegacyDirectories();
        this.langService = new LangService(this, getConfig().getString("language.default", "en"));
        this.langService.enable();
        this.registry = new ModuleRegistry();
        this.registry.setLogger(getLogger());
        this.readinessService = new ReadinessService(this);
        RuntimeSupport.logStartup(this);

        registry.register(new RankModule(this));
        registry.register(new AchievementsModule(this));
        registry.register(new EnderChestModule(this));
        registry.register(new TpaModule(this));
        registry.register(new DeathModule(this));
        registry.register(new HomeModule(this));
        registry.register(new PortalModule(this));
        registry.register(new ScoreboardModule(this));
        registry.register(new ClanModule(this));
        registry.register(new BankModule(this));
        registry.register(new ShopModule(this));
        registry.enableAll();
        refreshReadinessReport();

        registerCommand("yjcore", new CoreCommand(this));
        registerCommand("ar", new BasicCommand((sender, args) -> {
            if (sender instanceof Player) {
                Player p = (Player) sender;
                langService.setLanguage(p.getUniqueId(), "ar");
                sender.sendMessage(Msg.color(langService.tr(p, "general.language-set-ar")));
            } else {
                Msg.send(sender, "general.players-only");
            }
        }));
        registerCommand("en", new BasicCommand((sender, args) -> {
            if (sender instanceof Player) {
                Player p = (Player) sender;
                langService.setLanguage(p.getUniqueId(), "en");
                sender.sendMessage(Msg.color(langService.tr(p, "general.language-set-en")));
            } else {
                Msg.send(sender, "general.players-only");
            }
        }));
    }

    @Override
    public void onDisable() {
        if (registry != null) registry.disableAll();
        if (storageService != null) storageService.disable();
    }

    private void registerCommand(String name, CommandExecutor executor) {
        PluginCommand cmd = getCommand(name);
        if (cmd != null) {
            cmd.setExecutor(executor);
            if (executor instanceof TabCompleter) {
                cmd.setTabCompleter((TabCompleter) executor);
            }
        }
    }

    public LangService lang() {
        return langService;
    }

    public ModuleRegistry modules() {
        return registry;
    }

    public ReadinessService readiness() {
        return readinessService;
    }

    public ReadinessReport refreshReadinessReport() {
        this.lastReadinessReport = readinessService.buildReport();
        readinessService.writeReport(lastReadinessReport);
        getLogger().info("Runtime readiness summary: " + readinessService.summary(lastReadinessReport));
        return lastReadinessReport;
    }

    public ReadinessReport lastReadinessReport() {
        return lastReadinessReport;
    }

    public StorageService storage() {
        return storageService;
    }
}
