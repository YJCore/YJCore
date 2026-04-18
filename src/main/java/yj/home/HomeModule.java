package yj.home;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import yj.core.YJCorePlugin;
import yj.core.config.ConfigFiles;
import yj.core.compat.GuiCompat;
import yj.core.compat.TextCompat;
import yj.core.compat.MaterialCompat;
import yj.core.module.AbstractModule;
import yj.core.security.Admins;
import yj.core.storage.SqliteYamlDocument;
import yj.core.util.Msg;
import yj.core.util.RankProfiles;
import yj.rank.RankModule;

import java.io.File;
import java.io.IOException;
import java.util.*;

public final class HomeModule extends AbstractModule implements Listener {
    private File homesFile;
    private YamlConfiguration homes;
    private SqliteYamlDocument homesStore;
    private File limitsFile;
    private YamlConfiguration limits;
    private File configFile;
    private YamlConfiguration config;
    private int defaultLimit;
    private int minNameLength;
    private int maxNameLength;
    private boolean allowSpacesInNames;
    private boolean allowEditWhenOverLimit;
    private final Map<UUID, String> pendingLimitInput = new HashMap<>();
    private static final String GUI_RANKS = "§8Home Rank Limits";
    private static final String GUI_RANK_PREFIX = "§8Home Limit: ";

    public HomeModule(JavaPlugin plugin) {
        super(plugin, "Home");
    }

    @Override
    public String id() {
        return "home";
    }

    @Override
    protected void onEnable(File folder) {
        this.homesFile = new File(folder, "homes-data.yml");
        this.limitsFile = new File(folder, "rank-limits.yml");
        this.homesStore = new SqliteYamlDocument(plugin, YJCorePlugin.get().storage(), "home", "homes", 60L);
        this.homes = homesStore.load(homesFile);
        this.limits = ensureYaml(limitsFile);

        this.configFile = new File(folder, "config.yml");
        Map<String, Object> defaults = new LinkedHashMap<String, Object>();
        defaults.put("defaults.unassigned-rank-home-limit", 1);
        defaults.put("names.min-length", 1);
        defaults.put("names.max-length", 16);
        defaults.put("names.allow-spaces", false);
        defaults.put("limits.allow-edit-when-over-rank-limit", false);
        this.config = ConfigFiles.ensureDefaults(configFile, defaults);
        reloadConfig();
        ensureRankLimitDefaults();
        HomeCommand exec = new HomeCommand();
        bindCommand("home", exec);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    @Override
    protected void onDisable() {
        if (homesStore != null && homes != null) {
            homesStore.flushNow(homes);
        }
    }

    private void reloadConfig() {
        defaultLimit = config.getInt("defaults.unassigned-rank-home-limit", 1);
        minNameLength = config.getInt("names.min-length", 1);
        maxNameLength = config.getInt("names.max-length", 16);
        allowSpacesInNames = config.getBoolean("names.allow-spaces", false);
        allowEditWhenOverLimit = config.getBoolean("limits.allow-edit-when-over-rank-limit", false);
    }

    private void saveYaml(YamlConfiguration cfg, File file) {
        try {
            cfg.save(file);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private int getDefaultLimit() {
        return defaultLimit;
    }

    private boolean allowEditOverLimit() {
        return allowEditWhenOverLimit;
    }

    private void ensureRankLimitDefaults() {
        boolean changed = false;
        for (String rankId : RankProfiles.ordered()) {
            if (!limits.contains(rankId)) {
                limits.set(rankId, RankProfiles.homeLimit(rankId));
                changed = true;
            }
        }
        if (changed) {
            saveYaml(limits, limitsFile);
        }
    }

    private int getLimit(Player player) {
        RankModule rank = (RankModule) YJCorePlugin.get().modules().get("rank");
        if (rank == null) return getDefaultLimit();
        String rankId = rank.getPlayerRankId(player.getUniqueId());
        return limits.getInt(rankId, getDefaultLimit());
    }

    private String path(UUID uuid, String name) {
        return uuid + "." + name.toLowerCase(Locale.ROOT);
    }

    private int countHomes(UUID uuid) {
        org.bukkit.configuration.ConfigurationSection section = homes.getConfigurationSection(uuid.toString());
        return section == null ? 0 : section.getKeys(false).size();
    }

    private java.util.List<String> homeNames(UUID uuid) {
        org.bukkit.configuration.ConfigurationSection sec = homes.getConfigurationSection(uuid.toString());
        if (sec == null) return yj.core.compat.Legacy.list();
        return sec.getKeys(false).stream().sorted().collect(java.util.stream.Collectors.toList());
    }

    private boolean overLimit(Player player) {
        return countHomes(player.getUniqueId()) > getLimit(player);
    }

    private void saveHomes() {
        homesStore.queueSave(homes);
    }

    private boolean validName(String name) {
        if (name.length() < minNameLength || name.length() > maxNameLength) return false;
        return allowSpacesInNames || !name.contains(" ");
    }

    private boolean hasRankLimitOverride(String rankId) {
        return limits.contains(rankId);
    }

    private void clearRankLimitOverride(String rankId) {
        limits.set(rankId, null);
        saveYaml(limits, limitsFile);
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
            boolean override = hasRankLimitOverride(def.id());
            inv.setItem(slot++, GuiCompat.item(yj.core.compat.MaterialCompat.sign(), def.displayName(), override, Arrays.asList(
                    "&7Rank: &f" + def.id(),
                    "&7Home Limit: &a" + limits.getInt(def.id(), getDefaultLimit()),
                    override ? "&aCustom limit is active" : "&7Using default home limit",
                    "&aRight click: edit limit",
                    "&cLeft click: remove custom limit"
            )));
        }
        inv.setItem(size - 5, GuiCompat.backItem("&7Close this menu"));
        player.openInventory(inv);
    }

    private void openLimitGui(Player player, String rankId) {
        boolean override = hasRankLimitOverride(rankId);
        Inventory inv = TextCompat.createInventory(new RankLimitHolder(rankId), 9, GUI_RANK_PREFIX + rankId);
        inv.setItem(4, GuiCompat.item(MaterialCompat.compass(), "&6Home Limit", override, Arrays.asList(
                "&7Rank: &f" + rankId,
                "&7Current: &a" + limits.getInt(rankId, getDefaultLimit()),
                override ? "&aCustom limit is enabled" : "&7Using default limit",
                "&aRight click: enter a new limit",
                "&cLeft click: remove custom limit"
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
                        openLimitGui(player, def.id());
                    } else if (GuiCompat.isDisable(event.getClick())) {
                        clearRankLimitOverride(def.id());
                        Msg.send(player, "home.admin.rank-saved", yj.core.compat.Legacy.map("rank", def.id()));
                        openRanksGui(player);
                    }
                    return;
                }
            }
        }
        if (holder instanceof RankLimitHolder) {
            event.setCancelled(true);
            String rankId = ((RankLimitHolder) holder).rankId;
            if (event.getSlot() == 8) {
                openRanksGui(player);
                return;
            }
            if (event.getSlot() != 4) return;
            if (GuiCompat.isEnable(event.getClick())) {
                pendingLimitInput.put(player.getUniqueId(), rankId);
                player.closeInventory();
                Msg.send(player, "home.admin.input-limit");
            } else if (GuiCompat.isDisable(event.getClick())) {
                clearRankLimitOverride(rankId);
                Msg.send(player, "home.admin.rank-saved", yj.core.compat.Legacy.map("rank", rankId));
                openLimitGui(player, rankId);
            }
        }
    }

    @EventHandler
    public void onChatInput(AsyncPlayerChatEvent event) {
        String rankId = pendingLimitInput.get(event.getPlayer().getUniqueId());
        if (rankId == null) return;
        event.setCancelled(true);
        String msg = event.getMessage().trim();
        if (msg.equalsIgnoreCase("cancel")) {
            pendingLimitInput.remove(event.getPlayer().getUniqueId());
            Msg.send(event.getPlayer(), "general.command-cancelled");
            return;
        }
        int value;
        try {
            value = Integer.parseInt(msg);
        } catch (Exception ex) {
            Msg.send(event.getPlayer(), "general.invalid-number");
            return;
        }
        pendingLimitInput.remove(event.getPlayer().getUniqueId());
        Bukkit.getScheduler().runTask(plugin, () -> {
            limits.set(rankId, value);
            saveYaml(limits, limitsFile);
            Msg.send(event.getPlayer(), "home.admin.rank-saved", yj.core.compat.Legacy.map("rank", rankId));
            openLimitGui(event.getPlayer(), rankId);
        });
    }

    private static final class RankListHolder implements InventoryHolder {
        public Inventory getInventory() { return null; }
    }

    private static final class RankLimitHolder implements InventoryHolder {
        private final String rankId;
        private RankLimitHolder(String rankId) { this.rankId = rankId; }
        public Inventory getInventory() { return null; }
    }

    private final class HomeCommand implements TabExecutor {
        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!(sender instanceof Player)) {
                Msg.send(sender, "general.players-only");
                return true;
            }
            Player player = (Player) sender;
            if (args.length == 0) {
                if (Admins.hasAdmin(player)) {
                    openRanksGui(player);
                } else {
                    Msg.send(player, "home.usage");
                }
                return true;
            }

            String sub = args[0].toLowerCase(Locale.ROOT);
            if ("set".equals(sub)) {
                if (args.length < 2) {
                    Msg.send(player, "home.usage");
                    return true;
                }
                String name = args[1];
                if (!validName(name)) {
                    Msg.send(player, "home.invalid-name");
                    return true;
                }
                if (homes.contains(path(player.getUniqueId(), name))) {
                    Msg.send(player, "home.home-name-exists");
                    return true;
                }
                if (overLimit(player)) {
                    Msg.send(player, "home.cannot-create-while-over-limit");
                    return true;
                }
                if (countHomes(player.getUniqueId()) >= getLimit(player)) {
                    Msg.send(player, "home.home-limit-reached");
                    return true;
                }
                Location loc = player.getLocation();
                String base = path(player.getUniqueId(), name);
                homes.set(base + ".world", loc.getWorld().getName());
                homes.set(base + ".x", loc.getX());
                homes.set(base + ".y", loc.getY());
                homes.set(base + ".z", loc.getZ());
                homes.set(base + ".yaw", loc.getYaw());
                homes.set(base + ".pitch", loc.getPitch());
                saveHomes();
                Msg.send(player, "home.home-set", yj.core.compat.Legacy.map("name", name));
                return true;
            }

            if ("del".equals(sub)) {
                if (args.length < 2) {
                    Msg.send(player, "home.usage");
                    return true;
                }
                String base = path(player.getUniqueId(), args[1]);
                if (!homes.contains(base)) {
                    Msg.send(player, "home.home-not-found", yj.core.compat.Legacy.map("name", args[1]));
                    return true;
                }
                homes.set(base, null);
                saveHomes();
                Msg.send(player, "home.home-deleted", yj.core.compat.Legacy.map("name", args[1]));
                return true;
            }

            if ("edit".equals(sub)) {
                if (args.length < 2) {
                    Msg.send(player, "home.usage");
                    return true;
                }
                if (overLimit(player) && !allowEditOverLimit()) {
                    Msg.send(player, "home.cannot-edit-while-over-limit");
                    return true;
                }
                String name = args[1];
                String base = path(player.getUniqueId(), name);
                if (!homes.contains(base)) {
                    Msg.send(player, "home.home-not-found", yj.core.compat.Legacy.map("name", name));
                    return true;
                }
                Location loc = player.getLocation();
                homes.set(base + ".world", loc.getWorld().getName());
                homes.set(base + ".x", loc.getX());
                homes.set(base + ".y", loc.getY());
                homes.set(base + ".z", loc.getZ());
                homes.set(base + ".yaw", loc.getYaw());
                homes.set(base + ".pitch", loc.getPitch());
                saveHomes();
                Msg.send(player, "home.home-edited", yj.core.compat.Legacy.map("name", name));
                return true;
            }

            String name = args[0];
            String base = path(player.getUniqueId(), name);
            if (!homes.contains(base)) {
                Msg.send(player, "home.home-not-found", yj.core.compat.Legacy.map("name", name));
                return true;
            }
            World world = Bukkit.getWorld(homes.getString(base + ".world"));
            if (world == null) {
                Msg.send(player, "home.home-not-found", yj.core.compat.Legacy.map("name", name));
                return true;
            }
            Location loc = new Location(
                    world,
                    homes.getDouble(base + ".x"),
                    homes.getDouble(base + ".y"),
                    homes.getDouble(base + ".z"),
                    (float) homes.getDouble(base + ".yaw"),
                    (float) homes.getDouble(base + ".pitch")
            );
            player.teleport(loc);
            Msg.send(player, "home.home-teleported", yj.core.compat.Legacy.map("name", name));
            return true;
        }

        @Override
        public java.util.List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
            if (!(sender instanceof Player)) return yj.core.compat.Legacy.list();
            Player player = (Player) sender;
            if (args.length == 1) {
                java.util.List<String> base = new java.util.ArrayList<>(yj.core.compat.Legacy.list("set","del","edit"));
                base.addAll(homeNames(player.getUniqueId()));
                return base.stream().filter(s -> s.toLowerCase(java.util.Locale.ROOT).startsWith(args[0].toLowerCase(java.util.Locale.ROOT))).distinct().sorted().collect(java.util.stream.Collectors.toList());
            }
            if (args.length == 2 && yj.core.compat.Legacy.list("del","edit").contains(args[0].toLowerCase(java.util.Locale.ROOT))) {
                return homeNames(player.getUniqueId()).stream().filter(s -> s.toLowerCase(java.util.Locale.ROOT).startsWith(args[1].toLowerCase(java.util.Locale.ROOT))).collect(java.util.stream.Collectors.toList());
            }
            return yj.core.compat.Legacy.list();
        }
    }
}
