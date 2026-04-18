package yj.bank;


import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import yj.core.YJCorePlugin;
import yj.core.config.ConfigFiles;
import yj.core.compat.GuiCompat;
import yj.core.compat.TextCompat;
import yj.core.compat.MaterialCompat;
import yj.core.module.AbstractModule;
import yj.core.security.Admins;
import yj.core.storage.SqliteYamlDocument;
import yj.core.util.ActionMessages;
import yj.core.util.Msg;
import yj.core.util.NumberFormats;
import yj.core.util.RankProfiles;
import yj.rank.RankModule;

import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

public final class BankModule extends AbstractModule implements Listener {
    private File balancesFile;
    private YamlConfiguration balances;
    private SqliteYamlDocument balancesStore;
    private File dailyFile;
    private YamlConfiguration daily;
    private SqliteYamlDocument dailyStore;
    private File rankDailyFile;
    private YamlConfiguration rankDaily;
    private ZoneId zoneId = ZoneId.of("Asia/Riyadh");
    private boolean dailyEnabled;
    private boolean checkDailyOnLogin;
    private boolean checkDailyWhileOnline;
    private long defaultDailyAmount;
    private long transferFee;
    private BukkitTask dailyTask;
    private final Map<UUID, String> pendingDailyInput = new HashMap<>();
    private String lastDailySweepDate = "";

    private static final String GUI_RANKS = "§8Bank Daily Ranks";
    private static final String GUI_RANK_PREFIX = "§8Daily: ";

    public BankModule(JavaPlugin plugin) {
        super(plugin, "Bank");
    }

    @Override
    public String id() {
        return "bank";
    }

    @Override
    protected void onEnable(File folder) {
        File cfgFile = new File(folder, "config.yml");
        ConfigFiles.ensureDefaults(cfgFile, defaultConfigValues());
        reloadConfig(folder);

        this.balancesFile = new File(folder, "bank-data.yml");
        this.dailyFile = new File(folder, "daily-data.yml");
        this.rankDailyFile = new File(folder, "rank-daily.yml");
        this.balancesStore = new SqliteYamlDocument(plugin, YJCorePlugin.get().storage(), "bank", "balances", 60L);
        this.dailyStore = new SqliteYamlDocument(plugin, YJCorePlugin.get().storage(), "bank", "daily", 60L);
        this.balances = balancesStore.load(balancesFile);
        this.daily = dailyStore.load(dailyFile);
        this.rankDaily = ensureYaml(rankDailyFile);
        ensureRankDailyDefaults();

        BankCommand exec = new BankCommand();
        bindCommand("bank", exec);
        bindCommand("bal", exec);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);

        lastDailySweepDate = currentDate();
        dailyTask = Bukkit.getScheduler().runTaskTimer(plugin, this::runDailyForOnlinePlayers, 20L * 60L, 20L * 60L);
    }

    private Map<String, Object> defaultConfigValues() {
        Map<String, Object> defaults = new LinkedHashMap<String, Object>();
        defaults.put("defaults.starting-balance", 0);
        defaults.put("limits.max-balance", -1);
        defaults.put("limits.allow-negative-balances", false);
        defaults.put("transfer.enabled", true);
        defaults.put("transfer.minimum-amount", 1);
        defaults.put("transfer.fee-fixed", 1);
        defaults.put("transfer.allow-self-transfer", false);
        defaults.put("daily-reward.enabled", true);
        defaults.put("daily-reward.timezone", "Asia/Riyadh");
        defaults.put("daily-reward.reset-at-midnight", true);
        defaults.put("daily-reward.check-on-login", true);
        defaults.put("daily-reward.check-while-online-at-new-day", true);
        defaults.put("daily-reward.default-unassigned-rank-amount", 150);
        return defaults;
    }

    private void ensureRankDailyDefaults() {
        RankModule rank = (RankModule) YJCorePlugin.get().modules().get("rank");
        if (rank == null) {
            return;
        }
        boolean changed = false;
        for (RankModule.RankDef def : rank.getRanks()) {
            if (rankDaily.contains(def.id())) {
                continue;
            }
            rankDaily.set(def.id(), RankProfiles.dailyReward(def.id()));
            changed = true;
        }
        if (changed) {
            saveYaml(rankDaily, rankDailyFile);
        }
    }

    private long defaultDailyForRank(String rankId) {
        if (rankId == null) {
            return defaultDailyAmount;
        }
        String id = rankId.toLowerCase(Locale.ROOT);
        if ("copper".equals(id)) return 250L;
        if ("iron".equals(id)) return 500L;
        if ("gold".equals(id)) return 1200L;
        if ("diamond".equals(id)) return 3000L;
        if ("emerald".equals(id)) return 7000L;
        if ("netherite".equals(id) || "netheritepink".equals(id)) return 15000L;
        return Math.max(RankProfiles.dailyReward(rankId), defaultDailyAmount);
    }

    @Override
    protected void onDisable() {
        if (dailyTask != null) {
            dailyTask.cancel();
            dailyTask = null;
        }
        if (balancesStore != null && balances != null) {
            balancesStore.flushNow(balances);
        }
        if (dailyStore != null && daily != null) {
            dailyStore.flushNow(daily);
        }
    }

    private void saveYaml(YamlConfiguration cfg, File file) {
        try {
            cfg.save(file);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private void reloadConfig(File folder) {
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(new File(folder, "config.yml"));
        this.dailyEnabled = cfg.getBoolean("daily-reward.enabled", false);
        this.checkDailyOnLogin = cfg.getBoolean("daily-reward.check-on-login", true);
        this.checkDailyWhileOnline = cfg.getBoolean("daily-reward.check-while-online-at-new-day", true);
        this.defaultDailyAmount = cfg.getLong("daily-reward.default-unassigned-rank-amount", 0);
        this.zoneId = ZoneId.of(cfg.getString("daily-reward.timezone", "Asia/Riyadh"));
        this.transferFee = cfg.getLong("transfer.fee-fixed", 1);
        this.lastDailySweepDate = currentDate();
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        if (dailyEnabled && checkDailyOnLogin) claimDailyIfNeeded(event.getPlayer(), currentDate());
    }

    private void runDailyForOnlinePlayers() {
        if (!dailyEnabled || !checkDailyWhileOnline) return;
        String today = currentDate();
        if (today.equals(lastDailySweepDate)) return;
        lastDailySweepDate = today;
        for (Player player : Bukkit.getOnlinePlayers()) {
            claimDailyIfNeeded(player, today);
        }
    }

    private String currentDate() {
        return LocalDate.now(zoneId).toString();
    }

    private long getDailyAmountFor(Player player) {
        RankModule rank = (RankModule) YJCorePlugin.get().modules().get("rank");
        if (rank == null) return defaultDailyAmount;
        String rankId = rank.getPlayerRankId(player.getUniqueId());
        return rankDaily.getLong(rankId, defaultDailyAmount);
    }

    private void claimDailyIfNeeded(Player player, String today) {
        String key = player.getUniqueId().toString();
        String claimed = daily.getString(key);
        if (today.equals(claimed)) return;
        long amount = getDailyAmountFor(player);
        if (amount <= 0) {
            daily.set(key, today);
            dailyStore.queueSave(daily);
            return;
        }
        addBalance(player.getUniqueId(), amount);
        daily.set(key, today);
        dailyStore.queueSave(daily);
        Msg.send(player, "bank.daily-claimed", yj.core.compat.Legacy.map("amount", NumberFormats.compact(amount)));
    }

    public long getBalance(UUID uuid) {
        return balances.getLong(uuid.toString(), 0L);
    }

    public void setBalance(UUID uuid, long amount) {
        balances.set(uuid.toString(), amount);
        balancesStore.queueSave(balances);
    }

    public void addBalance(UUID uuid, long amount) {
        setBalance(uuid, getBalance(uuid) + amount);
    }

    public boolean removeBalance(UUID uuid, long amount) {
        long current = getBalance(uuid);
        if (current < amount) return false;
        setBalance(uuid, current - amount);
        return true;
    }

    private boolean hasRankDailyOverride(String rankId) {
        return rankDaily.contains(rankId);
    }

    private void clearRankDailyOverride(String rankId) {
        rankDaily.set(rankId, null);
        saveYaml(rankDaily, rankDailyFile);
    }

    private void openRanksGui(Player player) {
        RankModule rank = (RankModule) YJCorePlugin.get().modules().get("rank");
        if (rank == null) {
            Msg.send(player, "general.rank-module-not-ready");
            return;
        }
        List<RankModule.RankDef> defs = new ArrayList<RankModule.RankDef>(rank.getRanks());
        int size = Math.max(18, ((defs.size() + 8) / 9) * 9 + 9);
        Inventory inv = TextCompat.createInventory(new RankListHolder(), size, GUI_RANKS);
        int slot = 0;
        for (RankModule.RankDef def : defs) {
            boolean override = hasRankDailyOverride(def.id());
            inv.setItem(slot++, GuiCompat.item(MaterialCompat.paper(), def.displayName(), override, Arrays.asList(
                    "&7Rank: &f" + def.id(),
                    "&7Daily: &a" + rankDaily.getLong(def.id(), defaultDailyAmount),
                    override ? "&aCustom rank daily is active" : "&7Using default daily amount",
                    "&aRight click: edit daily reward",
                    "&cLeft click: remove custom reward"
            )));
        }
        inv.setItem(size - 5, GuiCompat.backItem("&7Close this menu"));
        player.openInventory(inv);
    }

    private void openRankDailyGui(Player player, String rankId) {
        boolean override = hasRankDailyOverride(rankId);
        Inventory inv = TextCompat.createInventory(new RankDailyHolder(rankId), 9, GUI_RANK_PREFIX + rankId);
        inv.setItem(4, GuiCompat.item(MaterialCompat.goldIngot(), "&6Daily Reward", override, Arrays.asList(
                "&7Rank: &f" + rankId,
                "&7Current: &a" + rankDaily.getLong(rankId, defaultDailyAmount),
                override ? "&aCustom value is enabled" : "&7Using default value",
                "&aRight click: enter a new amount",
                "&cLeft click: remove custom amount"
        )));
        inv.setItem(8, GuiCompat.backItem("&7Return to ranks"));
        player.openInventory(inv);
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player)) return;
        Player player = (Player) event.getWhoClicked();
        Inventory top = event.getView().getTopInventory();
        InventoryHolder holder = top == null ? null : top.getHolder();
        if (holder instanceof RankListHolder) {
            event.setCancelled(true);
            if (event.getSlot() == top.getSize() - 5) {
                player.closeInventory();
                return;
            }
            ItemStack current = event.getCurrentItem();
            if (yj.core.compat.MaterialCompat.isAirLikeItem(current)) return;
            ItemMeta meta = current.getItemMeta();
            if (meta == null) return;
            String display = TextCompat.getDisplayName(meta);
            RankModule rank = (RankModule) YJCorePlugin.get().modules().get("rank");
            if (rank == null) return;
            for (RankModule.RankDef def : rank.getRanks()) {
                if (display.equals(Msg.legacyToSection(def.displayName()))) {
                    if (GuiCompat.isEnable(event.getClick())) {
                        openRankDailyGui(player, def.id());
                    } else if (GuiCompat.isDisable(event.getClick())) {
                        clearRankDailyOverride(def.id());
                        ActionMessages.removed(player, "daily reward for rank " + def.id());
                        openRanksGui(player);
                    }
                    return;
                }
            }
        }
        if (holder instanceof RankDailyHolder) {
            event.setCancelled(true);
            String rankId = ((RankDailyHolder) holder).rankId;
            if (event.getSlot() == 8) {
                openRanksGui(player);
                return;
            }
            if (event.getSlot() != 4) return;
            if (GuiCompat.isEnable(event.getClick())) {
                pendingDailyInput.put(player.getUniqueId(), rankId);
                player.closeInventory();
                Msg.send(player, "bank.admin.input-daily");
            } else if (GuiCompat.isDisable(event.getClick())) {
                clearRankDailyOverride(rankId);
                ActionMessages.removed(player, "daily reward for rank " + rankId);
                openRankDailyGui(player, rankId);
            }
        }
    }

    @EventHandler
    public void onChatInput(AsyncPlayerChatEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        String rankId = pendingDailyInput.get(uuid);
        if (rankId == null) return;
        event.setCancelled(true);
        String msg = event.getMessage().trim();
        if (msg.equalsIgnoreCase("cancel")) {
            pendingDailyInput.remove(uuid);
            Msg.send(event.getPlayer(), "general.command-cancelled");
            return;
        }
        long amount;
        try {
            amount = Long.parseLong(msg);
        } catch (Exception ex) {
            Msg.send(event.getPlayer(), "general.invalid-number");
            return;
        }
        pendingDailyInput.remove(uuid);
        Bukkit.getScheduler().runTask(plugin, () -> {
            rankDaily.set(rankId, amount);
            saveYaml(rankDaily, rankDailyFile);
            ActionMessages.saved(event.getPlayer(), "daily reward for rank " + rankId);
            openRankDailyGui(event.getPlayer(), rankId);
        });
    }

    private static final class RankListHolder implements InventoryHolder {
        public Inventory getInventory() { return null; }
    }

    private static final class RankDailyHolder implements InventoryHolder {
        private final String rankId;
        private RankDailyHolder(String rankId) { this.rankId = rankId; }
        public Inventory getInventory() { return null; }
    }

    private final class BankCommand implements TabExecutor {
        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (label.equalsIgnoreCase("bal") || label.equalsIgnoreCase("balance") || label.equalsIgnoreCase("money")) {
                if (sender instanceof Player) {
                    Player player = (Player) sender;
                    Msg.send(player, "bank.balance", yj.core.compat.Legacy.map("balance", NumberFormats.compact(getBalance(player.getUniqueId()))));
                } else {
                    Msg.send(sender, "general.players-only");
                }
                return true;
            }

            if (args.length == 0) {
                if (sender instanceof Player) {
                    Player player = (Player) sender;
                    if (Admins.hasAdmin(player)) {
                        openRanksGui(player);
                    } else {
                        Msg.send(player, "bank.balance", yj.core.compat.Legacy.map("balance", NumberFormats.compact(getBalance(player.getUniqueId()))));
                    }
                } else {
                    Msg.send(sender, "bank.admin.usage");
                }
                return true;
            }

            if ("balance".equalsIgnoreCase(args[0])) {
                if (sender instanceof Player) {
                    Player player = (Player) sender;
                    Msg.send(player, "bank.balance", yj.core.compat.Legacy.map("balance", NumberFormats.compact(getBalance(player.getUniqueId()))));
                } else {
                    Msg.send(sender, "general.players-only");
                }
                return true;
            }

            String sub = args[0].toLowerCase(Locale.ROOT);
            if ("send".equals(sub)) {
                if (!(sender instanceof Player)) {
                    Msg.send(sender, "general.players-only");
                    return true;
                }
                if (args.length < 3) {
                    Msg.send(sender, "bank.admin.usage");
                    return true;
                }
                Player player = (Player) sender;
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    Msg.send(player, "general.player-not-found");
                    return true;
                }
                if (target.getUniqueId().equals(player.getUniqueId())) {
                    Msg.send(player, "bank.self-transfer");
                    return true;
                }
                long amount;
                try {
                    amount = Long.parseLong(args[2]);
                } catch (Exception ex) {
                    Msg.send(player, "bank.invalid-amount");
                    return true;
                }
                if (amount <= 0) {
                    Msg.send(player, "bank.invalid-amount");
                    return true;
                }
                long total = amount + transferFee;
                if (!removeBalance(player.getUniqueId(), total)) {
                    Msg.send(player, "bank.not-enough-money");
                    return true;
                }
                addBalance(target.getUniqueId(), amount);
                Msg.send(player, "bank.transfer-success", yj.core.compat.Legacy.map("amount", NumberFormats.compact(amount), "player", target.getName()));
                Msg.send(target, "bank.transfer-received", yj.core.compat.Legacy.map("amount", NumberFormats.compact(amount), "player", player.getName()));
                return true;
            }

            if ("give".equals(sub) || "set".equals(sub) || "remove".equals(sub) || "reset".equals(sub)) {
                if (!Admins.hasAdmin(sender)) {
                    Msg.send(sender, "general.no-permission");
                    return true;
                }
                if (args.length < 2) {
                    Msg.send(sender, "bank.admin.usage");
                    return true;
                }
                OfflinePlayer target = Bukkit.getOfflinePlayer(args[1]);
                if ("reset".equals(sub)) {
                    setBalance(target.getUniqueId(), 0L);
                    Msg.send(sender, "bank.admin.reset-success", yj.core.compat.Legacy.map("player", (target.getName() == null ? args[1] : target.getName())));
                    return true;
                }
                if (args.length < 3) {
                    Msg.send(sender, "bank.admin.usage");
                    return true;
                }
                long amount;
                try {
                    amount = Long.parseLong(args[2]);
                } catch (Exception ex) {
                    Msg.send(sender, "general.invalid-number");
                    return true;
                }
                if (amount < 0L) {
                    Msg.send(sender, "general.invalid-number");
                    return true;
                }
                if ("give".equals(sub)) {
                    addBalance(target.getUniqueId(), amount);
                    Msg.send(sender, "bank.admin.give-success", yj.core.compat.Legacy.map("amount", NumberFormats.compact(amount), "player", (target.getName() == null ? args[1] : target.getName())));
                    return true;
                }
                if ("set".equals(sub)) {
                    setBalance(target.getUniqueId(), amount);
                    Msg.send(sender, "bank.admin.set-success", yj.core.compat.Legacy.map("amount", NumberFormats.compact(amount), "player", (target.getName() == null ? args[1] : target.getName())));
                    return true;
                }
                removeBalance(target.getUniqueId(), amount);
                Msg.send(sender, "bank.admin.remove-success", yj.core.compat.Legacy.map("amount", NumberFormats.compact(amount), "player", (target.getName() == null ? args[1] : target.getName())));
                return true;
            }

            if (sender instanceof Player) {
                Player player = (Player) sender;
                Msg.send(player, "bank.balance", yj.core.compat.Legacy.map("balance", NumberFormats.compact(getBalance(player.getUniqueId()))));
            } else {
                Msg.send(sender, "bank.admin.usage");
            }
            return true;
        }

        @Override
        public java.util.List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
            java.util.List<String> players = org.bukkit.Bukkit.getOnlinePlayers().stream().map(org.bukkit.entity.Player::getName).sorted().collect(java.util.stream.Collectors.toList());
            if (alias.equalsIgnoreCase("bal") || alias.equalsIgnoreCase("balance") || alias.equalsIgnoreCase("money")) return yj.core.compat.Legacy.list();
            if (args.length == 1) {
                java.util.List<String> options = new java.util.ArrayList<>(yj.core.compat.Legacy.list("balance", "send"));
                if (Admins.hasAdmin(sender)) options.addAll(yj.core.compat.Legacy.list("give","set","remove","reset"));
                return options.stream().filter(s -> s.startsWith(args[0].toLowerCase(java.util.Locale.ROOT))).sorted().collect(java.util.stream.Collectors.toList());
            }
            if (args.length == 2 && yj.core.compat.Legacy.list("send","give","set","remove","reset").contains(args[0].toLowerCase(java.util.Locale.ROOT))) {
                return players.stream().filter(s -> s.toLowerCase(java.util.Locale.ROOT).startsWith(args[1].toLowerCase(java.util.Locale.ROOT))).collect(java.util.stream.Collectors.toList());
            }
            return yj.core.compat.Legacy.list();
        }
    }
}
