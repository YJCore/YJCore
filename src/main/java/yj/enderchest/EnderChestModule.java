package yj.enderchest;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import yj.core.YJCorePlugin;
import yj.core.config.ConfigFiles;
import yj.core.compat.GuiCompat;
import yj.core.compat.MaterialCompat;
import yj.core.compat.TextCompat;
import yj.core.module.AbstractModule;
import yj.core.security.Admins;
import yj.core.storage.SqliteYamlDocument;
import yj.core.util.ActionMessages;
import yj.core.util.Msg;
import yj.core.util.RankProfiles;
import yj.rank.RankModule;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.stream.Collectors;

public final class EnderChestModule extends AbstractModule implements Listener {
    private static final int STORAGE_SIZE = 27;
    private static final int INVENTORY_SIZE = 36;
    private static final String GUI_LEVELS = "§8EC Levels";
    private static final String GUI_LEVEL_PREFIX = "§8EC Level: ";
    private static final int SLOT_PAGE_1 = 27;
    private static final int SLOT_PAGE_2 = 28;
    private static final int SLOT_PAGE_3 = 29;
    private static final int SLOT_SORT = 35;

    private File levelsFile;
    private YamlConfiguration levelsCfg;
    private File pagesFile;
    private YamlConfiguration pagesCfg;
    private SqliteYamlDocument pagesStore;
    private int defaultUnassignedLevel = 1;

    public EnderChestModule(JavaPlugin plugin) {
        super(plugin, "EnderChest");
    }

    @Override
    public String id() {
        return "enderchest";
    }

    @Override
    protected void onEnable(File folder) {
        File configFile = new File(folder, "config.yml");
        this.levelsFile = new File(folder, "levels.yml");
        this.pagesFile = new File(folder, "pages-data.yml");

        createDefaultsIfMissing(configFile, levelsFile);
        reloadFiles(configFile);
        this.pagesStore = new SqliteYamlDocument(plugin, YJCorePlugin.get().storage(), "enderchest", "pages", 60L);
        this.pagesCfg = pagesStore.load(pagesFile);
        ensureAssignedRankDefaults();

        bindCommand("ec", new EcCommand());
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    @Override
    protected void onDisable() {
        if (pagesStore != null && pagesCfg != null) {
            pagesStore.flushNow(pagesCfg);
        }
    }

    private void createDefaultsIfMissing(File configFile, File levelsFile) {
        if (!configFile.exists()) {
            Map<String, Object> defaults = new LinkedHashMap<String, Object>();
            defaults.put("defaults.unassigned-rank-level", 1);
            defaults.put("pages.total-pages", 3);
            defaults.put("pages.storage-slots-per-page", 27);
            defaults.put("controls.page-1-slot", SLOT_PAGE_1);
            defaults.put("controls.page-2-slot", SLOT_PAGE_2);
            defaults.put("controls.page-3-slot", SLOT_PAGE_3);
            defaults.put("controls.sort-slot", SLOT_SORT);
            ConfigFiles.ensureDefaults(configFile, defaults);
        }
        if (!levelsFile.exists()) {
            YamlConfiguration cfg = YamlConfiguration.loadConfiguration(levelsFile);
            cfg.set("levels.1.pages", yj.core.compat.Legacy.list(1));
            cfg.set("levels.1.assigned-ranks", yj.core.compat.Legacy.list("Copper", "Iron"));
            cfg.set("levels.2.pages", yj.core.compat.Legacy.list(1, 2));
            cfg.set("levels.2.assigned-ranks", yj.core.compat.Legacy.list("Gold", "Diamond"));
            cfg.set("levels.3.pages", yj.core.compat.Legacy.list(1, 2, 3));
            cfg.set("levels.3.assigned-ranks", yj.core.compat.Legacy.list("Emerald", "Netherite"));
            saveYaml(cfg, levelsFile);
        }
    }

    private void resetLevelAssignments(int level) {
        levelsCfg.set("levels." + level + ".assigned-ranks", new ArrayList<String>());
        saveYaml(levelsCfg, levelsFile);
    }

    private void ensureAssignedRankDefaults() {
        boolean changed = false;
        for (int level = 1; level <= 3; level++) {
            String path = "levels." + level + ".assigned-ranks";
            List<String> assigned = new ArrayList<String>(levelsCfg.getStringList(path));
            for (String rankId : RankProfiles.ordered()) {
                int wanted = RankProfiles.enderChestLevel(rankId);
                boolean contains = assigned.stream().anyMatch(existing -> existing.equalsIgnoreCase(rankId));
                if (wanted == level && !contains) {
                    assigned.add(rankId);
                    changed = true;
                }
            }
            if (changed) {
                levelsCfg.set(path, assigned);
            }
        }
        if (changed) {
            saveYaml(levelsCfg, levelsFile);
        }
    }

    private void reloadFiles(File configFile) {
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(configFile);
        this.defaultUnassignedLevel = cfg.getInt("defaults.unassigned-rank-level", 1);
        this.levelsCfg = ensureYaml(levelsFile);
    }

    private void saveYaml(YamlConfiguration cfg, File file) {
        try {
            cfg.save(file);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private RankModule rankModule() {
        return (RankModule) YJCorePlugin.get().modules().get("rank");
    }

    private int getAssignedLevelForRank(String rankId) {
        if (yj.core.compat.Legacy.isBlank(rankId)) return defaultUnassignedLevel;
        for (int level = 1; level <= 3; level++) {
            List<String> assigned = levelsCfg.getStringList("levels." + level + ".assigned-ranks");
            for (String s : assigned) {
                if (s.equalsIgnoreCase(rankId)) return level;
            }
        }
        return defaultUnassignedLevel;
    }

    private int getPlayerLevel(Player player) {
        RankModule rank = rankModule();
        if (rank == null) return defaultUnassignedLevel;
        String rankId = rank.getPlayerRankId(player.getUniqueId());
        return getAssignedLevelForRank(rankId);
    }

    private List<String> requiredRankNamesForPage(int page) {
        RankModule rank = rankModule();
        if (rank == null) return yj.core.compat.Legacy.list();
        List<String> out = new ArrayList<String>();
        for (RankModule.RankDef def : rank.getRanks()) {
            int level = getAssignedLevelForRank(def.id());
            if ((page == 2 && level >= 2) || (page == 3 && level >= 3)) {
                out.add(def.id());
            }
        }
        return out;
    }

    private int maxPageForLevel(int level) {
        switch (level) {
            case 1:
                return 1;
            case 2:
                return 2;
            default:
                return 3;
        }
    }

    private boolean canOpenPage(Player player, int page) {
        return page >= 1 && page <= maxPageForLevel(getPlayerLevel(player));
    }

    private ItemStack createControl(Material material, String name, boolean glow, List<String> lore) {
        return GuiCompat.item(material, name, glow, lore);
    }

    private ItemStack createGlass() {
        return createControl(MaterialCompat.blackPane(), "&8", false, yj.core.compat.Legacy.list());
    }

    private ItemStack pageButton(int page, boolean current, boolean allowed) {
        Material mat;
        switch (page) {
            case 1:
                mat = MaterialCompat.paper();
                break;
            case 2:
                mat = MaterialCompat.map();
                break;
            default:
                mat = MaterialCompat.book();
                break;
        }
        List<String> lore = new ArrayList<>();
        lore.add("&7Page: &f" + page);
        lore.add(allowed ? "&aAvailable" : "&cLocked");
        if (current) lore.add("&eCurrent page");
        return createControl(mat, "&dPage " + page, current, lore);
    }

    private ItemStack sortButton() {
        return createControl(MaterialCompat.hopper(), "&6Sort", false, yj.core.compat.Legacy.list("&7Sort current page only"));
    }

    private String pagePath(UUID uuid, int page) {
        return "players." + uuid + ".pages." + page;
    }

    private ItemStack[] loadPageItems(UUID uuid, int page) {
        ItemStack[] items = new ItemStack[STORAGE_SIZE];
        List<?> raw = pagesCfg.getList(pagePath(uuid, page), new ArrayList<>());
        for (int i = 0; i < Math.min(STORAGE_SIZE, raw.size()); i++) {
            Object obj = raw.get(i);
            if (obj instanceof ItemStack) {
                ItemStack stack = (ItemStack) obj;
                items[i] = stack;
            }
        }
        return items;
    }

    private void savePageItems(UUID uuid, int page, Inventory inventory) {
        List<ItemStack> stored = new ArrayList<>(STORAGE_SIZE);
        for (int i = 0; i < STORAGE_SIZE; i++) {
            stored.add(inventory.getItem(i));
        }
        pagesCfg.set(pagePath(uuid, page), stored);
        pagesStore.queueSave(pagesCfg);
    }

    private void openPlayerPage(Player player, int page) {
        Inventory inv = TextCompat.createInventory(new PlayerPageHolder(player.getUniqueId(), page), INVENTORY_SIZE,
                Msg.legacyToSection("&5EnderChest &8| &fPage " + page));
        ItemStack[] stored = loadPageItems(player.getUniqueId(), page);
        for (int i = 0; i < STORAGE_SIZE; i++) {
            inv.setItem(i, stored[i]);
        }
        for (int i = STORAGE_SIZE; i < INVENTORY_SIZE; i++) inv.setItem(i, createGlass());
        inv.setItem(SLOT_PAGE_1, pageButton(1, page == 1, canOpenPage(player, 1)));
        inv.setItem(SLOT_PAGE_2, pageButton(2, page == 2, canOpenPage(player, 2)));
        inv.setItem(SLOT_PAGE_3, pageButton(3, page == 3, canOpenPage(player, 3)));
        inv.setItem(SLOT_SORT, sortButton());
        player.openInventory(inv);
        Msg.send(player, "enderchest.page-opened", yj.core.compat.Legacy.map("page", String.valueOf(page)));
    }

    private void openLevelsGui(Player player) {
        Inventory inv = TextCompat.createInventory(new LevelsHolder(), 9, GUI_LEVELS);
        inv.setItem(2, createControl(MaterialCompat.enderChest(), "&dLevel 1", false, yj.core.compat.Legacy.list("&7Pages: &f1", "&7Assigned ranks: &f" + levelsCfg.getStringList("levels.1.assigned-ranks").size(), "&aRight click: manage ranks", "&cLeft click: reset ranks")));
        inv.setItem(4, createControl(MaterialCompat.enderChest(), "&dLevel 2", false, yj.core.compat.Legacy.list("&7Pages: &f1, 2", "&7Assigned ranks: &f" + levelsCfg.getStringList("levels.2.assigned-ranks").size(), "&aRight click: manage ranks", "&cLeft click: reset ranks")));
        inv.setItem(6, createControl(MaterialCompat.enderChest(), "&dLevel 3", false, yj.core.compat.Legacy.list("&7Pages: &f1, 2, 3", "&7Assigned ranks: &f" + levelsCfg.getStringList("levels.3.assigned-ranks").size(), "&aRight click: manage ranks", "&cLeft click: reset ranks")));
        inv.setItem(8, GuiCompat.backItem("&7Close this menu"));
        player.openInventory(inv);
    }

    private void openLevelRankGui(Player player, int level) {
        RankModule rank = rankModule();
        if (rank == null) {
            Msg.send(player, "general.rank-module-not-ready");
            return;
        }
        List<RankModule.RankDef> defs = new ArrayList<>(rank.getRanks());
        int size = Math.max(18, ((defs.size() + 8) / 9) * 9 + 9);
        Inventory inv = TextCompat.createInventory(new LevelRanksHolder(level), size, GUI_LEVEL_PREFIX + level);
        int slot = 0;
        for (RankModule.RankDef def : defs) {
            boolean selected = getAssignedLevelForRank(def.id()) == level;
            List<String> lore = new ArrayList<String>();
            lore.add("&7Rank: &f" + def.id());
            lore.add(selected ? "&aSelected for this level" : "&7Not assigned to this level");
            lore.add("&aRight click: assign to this level");
            lore.add("&cLeft click: remove from this level");
            inv.setItem(slot++, createControl(MaterialCompat.paper(), def.displayName(), selected, lore));
        }
        inv.setItem(size - 5, GuiCompat.backItem("&7Return to levels"));
        player.openInventory(inv);
    }

    private void assignRankToLevel(String rankId, int level) {
        for (int i = 1; i <= 3; i++) {
            List<String> assigned = new ArrayList<>(levelsCfg.getStringList("levels." + i + ".assigned-ranks"));
            assigned.removeIf(s -> s.equalsIgnoreCase(rankId));
            levelsCfg.set("levels." + i + ".assigned-ranks", assigned);
        }
        List<String> target = new ArrayList<>(levelsCfg.getStringList("levels." + level + ".assigned-ranks"));
        if (target.stream().noneMatch(s -> s.equalsIgnoreCase(rankId))) {
            target.add(rankId);
        }
        levelsCfg.set("levels." + level + ".assigned-ranks", target);
        saveYaml(levelsCfg, levelsFile);
    }

    private boolean removeRankFromLevel(String rankId, int level) {
        List<String> assigned = new ArrayList<String>(levelsCfg.getStringList("levels." + level + ".assigned-ranks"));
        boolean removed = false;
        Iterator<String> it = assigned.iterator();
        while (it.hasNext()) {
            if (it.next().equalsIgnoreCase(rankId)) {
                it.remove();
                removed = true;
            }
        }
        if (removed) {
            levelsCfg.set("levels." + level + ".assigned-ranks", assigned);
            saveYaml(levelsCfg, levelsFile);
        }
        return removed;
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Block block = event.getClickedBlock();
        if (block == null || block.getType() != MaterialCompat.enderChest()) return;
        Player player = event.getPlayer();
        event.setCancelled(true);
        openPlayerPage(player, 1);
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (top == null) return;
        InventoryHolder holder = top.getHolder();
        if (holder instanceof PlayerPageHolder) {
            PlayerPageHolder pageHolder = (PlayerPageHolder) holder;
            handlePlayerPageClick(event, pageHolder);
            return;
        }
        if (holder instanceof LevelsHolder) {
            event.setCancelled(true);
            if (!(event.getWhoClicked() instanceof Player)) return;
            Player player = (Player) event.getWhoClicked();
            int rawSlot = event.getRawSlot();
            if (rawSlot == 2) {
                if (GuiCompat.isEnable(event.getClick())) openLevelRankGui(player, 1);
                else if (GuiCompat.isDisable(event.getClick())) {
                    resetLevelAssignments(1);
                    ActionMessages.reset(player, "level 1 ranks");
                    openLevelsGui(player);
                }
            } else if (rawSlot == 4) {
                if (GuiCompat.isEnable(event.getClick())) openLevelRankGui(player, 2);
                else if (GuiCompat.isDisable(event.getClick())) {
                    resetLevelAssignments(2);
                    ActionMessages.reset(player, "level 2 ranks");
                    openLevelsGui(player);
                }
            } else if (rawSlot == 6) {
                if (GuiCompat.isEnable(event.getClick())) openLevelRankGui(player, 3);
                else if (GuiCompat.isDisable(event.getClick())) {
                    resetLevelAssignments(3);
                    ActionMessages.reset(player, "level 3 ranks");
                    openLevelsGui(player);
                }
            } else if (rawSlot == 8) {
                player.closeInventory();
            }
            return;
        }
        if (holder instanceof LevelRanksHolder) {
            LevelRanksHolder levelHolder = (LevelRanksHolder) holder;
            event.setCancelled(true);
            if (!(event.getWhoClicked() instanceof Player)) return;
            Player player = (Player) event.getWhoClicked();
            int rawSlot = event.getRawSlot();
            if (rawSlot == top.getSize() - 5) {
                openLevelsGui(player);
                return;
            }
            ItemStack current = event.getCurrentItem();
            if (MaterialCompat.isAirLikeItem(current)) return;
            if (!GuiCompat.isEnable(event.getClick()) && !GuiCompat.isDisable(event.getClick())) return;
            ItemMeta meta = current.getItemMeta();
            if (meta == null) return;
            String display = TextCompat.getDisplayName(meta);
            RankModule rank = rankModule();
            if (rank == null) return;
            for (RankModule.RankDef def : rank.getRanks()) {
                if (display.equals(Msg.legacyToSection(def.displayName()))) {
                    if (GuiCompat.isEnable(event.getClick())) {
                        assignRankToLevel(def.id(), levelHolder.getLevel());
                        ActionMessages.selected(player, "rank " + def.id() + " for level " + levelHolder.getLevel());
                    } else {
                        removeRankFromLevel(def.id(), levelHolder.getLevel());
                        ActionMessages.deselected(player, "rank " + def.id() + " from level " + levelHolder.getLevel());
                    }
                    openLevelRankGui(player, levelHolder.getLevel());
                    return;
                }
            }
        }
    }

    private void handlePlayerPageClick(InventoryClickEvent event, PlayerPageHolder holder) {
        if (!(event.getWhoClicked() instanceof Player)) return;
        Player player = (Player) event.getWhoClicked();
        if (event.isShiftClick()) {
            event.setCancelled(true);
            return;
        }
        int raw = event.getRawSlot();
        if (raw >= STORAGE_SIZE && raw < INVENTORY_SIZE) {
            event.setCancelled(true);
            if (raw == SLOT_PAGE_1) {
                switchPage(player, holder.getPage(), 1, event.getView().getTopInventory());
            } else if (raw == SLOT_PAGE_2) {
                switchPage(player, holder.getPage(), 2, event.getView().getTopInventory());
            } else if (raw == SLOT_PAGE_3) {
                switchPage(player, holder.getPage(), 3, event.getView().getTopInventory());
            } else if (raw == SLOT_SORT) {
                sortCurrentPage(event.getView().getTopInventory());
                Msg.send(player, "enderchest.sort-current-page");
            }
            return;
        }
        if (raw >= INVENTORY_SIZE) {
            // player inventory click; allow normal behavior
            return;
        }
    }

    private void switchPage(Player player, int currentPage, int targetPage, Inventory currentInventory) {
        if (currentPage == targetPage) return;
        if (!canOpenPage(player, targetPage)) {
            List<String> requiredRanks = requiredRankNamesForPage(targetPage);
            if (targetPage == 2 || targetPage == 3) {
                Msg.sendRaw(player, "&cYou need one of these ranks to open page " + targetPage + ": &f" + (requiredRanks.isEmpty() ? "none configured" : String.join(", ", requiredRanks)));
            }
            else Msg.send(player, "enderchest.page-locked");
            return;
        }
        savePageItems(player.getUniqueId(), currentPage, currentInventory);
        openPlayerPage(player, targetPage);
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof PlayerPageHolder)) return;
        for (int slot : event.getRawSlots()) {
            if (slot >= STORAGE_SIZE && slot < INVENTORY_SIZE) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof PlayerPageHolder)) return;
        PlayerPageHolder holder = (PlayerPageHolder) top.getHolder();
        savePageItems(holder.getOwner(), holder.getPage(), top);
    }

    private void sortCurrentPage(Inventory inventory) {
        List<ItemStack> input = new ArrayList<>();
        for (int i = 0; i < STORAGE_SIZE; i++) {
            ItemStack item = inventory.getItem(i);
            if (!MaterialCompat.isAirLikeItem(item)) {
                input.add(item.clone());
            }
        }

        List<ItemStack> merged = new ArrayList<>();
        for (ItemStack stack : input) {
            int remaining = stack.getAmount();
            for (ItemStack existing : merged) {
                if (existing.isSimilar(stack) && existing.getAmount() < existing.getMaxStackSize()) {
                    int space = existing.getMaxStackSize() - existing.getAmount();
                    int move = Math.min(space, remaining);
                    existing.setAmount(existing.getAmount() + move);
                    remaining -= move;
                    if (remaining <= 0) break;
                }
            }
            while (remaining > 0) {
                ItemStack clone = stack.clone();
                int amount = Math.min(clone.getMaxStackSize(), remaining);
                clone.setAmount(amount);
                merged.add(clone);
                remaining -= amount;
            }
        }

        merged.sort(Comparator.comparing(a -> a.getType().name()));
        for (int i = 0; i < STORAGE_SIZE; i++) inventory.setItem(i, null);
        for (int i = 0; i < Math.min(STORAGE_SIZE, merged.size()); i++) {
            inventory.setItem(i, merged.get(i));
        }
    }

    private static final class PlayerPageHolder implements InventoryHolder {
        private final UUID owner;
        private final int page;
        private PlayerPageHolder(UUID owner, int page) { this.owner = owner; this.page = page; }
        public UUID getOwner() { return owner; }
        public int getPage() { return page; }
        @Override public Inventory getInventory() { return null; }
    }

    private static final class LevelsHolder implements InventoryHolder {
        @Override public Inventory getInventory() { return null; }
    }

    private static final class LevelRanksHolder implements InventoryHolder {
        private final int level;
        private LevelRanksHolder(int level) { this.level = level; }
        public int getLevel() { return level; }
        @Override public Inventory getInventory() { return null; }
    }

    private final class EcCommand implements CommandExecutor {
        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!(sender instanceof Player)) {
                Msg.send(sender, "general.players-only");
                return true;
            }
            Player player = (Player) sender;
            if (!Admins.hasAdmin(sender)) {
                Msg.send(sender, "general.no-permission");
                return true;
            }
            openLevelsGui(player);
            return true;
        }
    }
}
