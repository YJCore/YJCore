package yj.portal;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import yj.core.YJCorePlugin;
import yj.core.config.ConfigFiles;
import yj.core.compat.GuiCompat;
import yj.core.compat.HeadCompat;
import yj.core.compat.MaterialCompat;
import yj.core.compat.PlayerCompat;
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
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class PortalModule extends AbstractModule implements Listener {
    private static final String GUI_MAIN = "§8Portal Access";
    private static final String GUI_RANKS = "§8Portal Ranks";
    private static final String GUI_PLAYERS_PREFIX = "§8Portal Players ";
    private static final String GUI_ACCESS_RANK_PREFIX = "§8Portal Rank: ";
    private static final String GUI_ACCESS_PLAYER_PREFIX = "§8Portal Player: ";

    private File rankAccessFile;
    private YamlConfiguration rankAccessCfg;
    private File playerAccessFile;
    private YamlConfiguration playerAccessCfg;
    private SqliteYamlDocument playerAccessStore;
    private File knownPlayersFile;
    private YamlConfiguration knownPlayersCfg;
    private SqliteYamlDocument knownPlayersStore;
    private File configFile;
    private YamlConfiguration configCfg;

    public PortalModule(JavaPlugin plugin) {
        super(plugin, "Portal");
    }

    @Override
    public String id() {
        return "portal";
    }

    @Override
    protected void onEnable(File folder) {
        this.configFile = new File(folder, "config.yml");
        this.rankAccessFile = new File(folder, "rank-access.yml");
        this.playerAccessFile = new File(folder, "player-access.yml");
        this.knownPlayersFile = new File(folder, "known-players.yml");
        this.configCfg = ConfigFiles.ensureDefaults(this.configFile, defaultConfigValues());
        this.rankAccessCfg = ensureYaml(rankAccessFile);
        this.playerAccessStore = new SqliteYamlDocument(plugin, YJCorePlugin.get().storage(), "portal", "player-access", 60L);
        this.knownPlayersStore = new SqliteYamlDocument(plugin, YJCorePlugin.get().storage(), "portal", "known-players", 60L);
        this.playerAccessCfg = playerAccessStore.load(playerAccessFile);
        this.knownPlayersCfg = knownPlayersStore.load(knownPlayersFile);
        ensureRankAccessDefaults();

        bindCommand("portal", new PortalCommand());
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    @Override
    protected void onDisable() {
        if (playerAccessStore != null && playerAccessCfg != null) {
            playerAccessStore.flushNow(playerAccessCfg);
        }
        if (knownPlayersStore != null && knownPlayersCfg != null) {
            knownPlayersStore.flushNow(knownPlayersCfg);
        }
    }

    private Map<String, Object> defaultConfigValues() {
        Map<String, Object> defaults = new HashMap<String, Object>();
        defaults.put("enabled", true);
        defaults.put("unlock.nether", false);
        defaults.put("unlock.end", false);
        return defaults;
    }

    private boolean isNetherUnlocked() {
        if (configCfg == null) return hasGeneratedWorld("NETHER");
        if (configCfg.getBoolean("unlock.nether", false)) return true;
        return hasGeneratedWorld("NETHER");
    }

    private boolean isEndUnlocked() {
        if (configCfg == null) return hasGeneratedWorld("THE_END");
        if (configCfg.getBoolean("unlock.end", false)) return true;
        return hasGeneratedWorld("THE_END");
    }

    private boolean hasGeneratedWorld(String envName) {
        try {
            java.util.List<org.bukkit.World> worlds = org.bukkit.Bukkit.getWorlds();
            for (org.bukkit.World world : worlds) {
                if (world == null) continue;
                org.bukkit.World.Environment env = world.getEnvironment();
                if (env != null && env.name().equalsIgnoreCase(envName)) {
                    return true;
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private void markUnlocked(String key) {
        if (configCfg == null || configFile == null) return;
        if (!configCfg.getBoolean("unlock." + key, false)) {
            configCfg.set("unlock." + key, true);
            saveYaml(configCfg, configFile);
        }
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

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        rememberKnownPlayer(event.getPlayer().getUniqueId(), event.getPlayer().getName());
    }

    private void rememberKnownPlayer(UUID uuid, String name) {
        if (name == null || name.trim().isEmpty()) return;
        knownPlayersCfg.set("players." + uuid + ".name", name);
        knownPlayersStore.queueSave(knownPlayersCfg);
        playerAccessCfg.set("players." + uuid + ".name", name);
        playerAccessStore.queueSave(playerAccessCfg);
    }

    private boolean canOpenNether(Player player) {
        return getPlayerAccess(player.getUniqueId(), "nether") || getRankAccess(player, "nether");
    }

    private boolean canOpenEnd(Player player) {
        return getPlayerAccess(player.getUniqueId(), "end") || getRankAccess(player, "end");
    }

    private boolean getRankAccess(Player player, String worldKey) {
        RankModule rank = rankModule();
        if (rank == null) return false;
        String rankId = rank.getPlayerRankId(player.getUniqueId());
        return rankAccessCfg.getBoolean("ranks." + rankId + "." + worldKey, false);
    }

    private boolean getPlayerAccess(UUID uuid, String worldKey) {
        return playerAccessCfg.getBoolean("players." + uuid + "." + worldKey, false);
    }

    private void ensureRankAccessDefaults() {
        boolean changed = false;
        for (String rankId : RankProfiles.ordered()) {
            String base = "ranks." + rankId + ".";
            if (!rankAccessCfg.contains(base + "nether")) {
                rankAccessCfg.set(base + "nether", RankProfiles.portalNether(rankId));
                changed = true;
            }
            if (!rankAccessCfg.contains(base + "end")) {
                rankAccessCfg.set(base + "end", RankProfiles.portalEnd(rankId));
                changed = true;
            }
        }
        if (changed) {
            saveYaml(rankAccessCfg, rankAccessFile);
        }
    }

    private void setRankAccess(String rankId, String worldKey, boolean value) {
        rankAccessCfg.set("ranks." + rankId + "." + worldKey, value);
        saveYaml(rankAccessCfg, rankAccessFile);
    }

    private void setPlayerAccess(UUID uuid, String playerName, String worldKey, boolean value) {
        playerAccessCfg.set("players." + uuid + ".name", playerName);
        playerAccessCfg.set("players." + uuid + "." + worldKey, value);
        playerAccessStore.queueSave(playerAccessCfg);
    }

    @EventHandler
    public void onNetherIgniteAttempt(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player player = event.getPlayer();
        ItemStack item = event.getItem();
        if (item == null) return;
        Material type = item.getType();
        if (type != MaterialCompat.flintAndSteel() && type != MaterialCompat.fireCharge()) return;
        if (event.getClickedBlock() == null || event.getBlockFace() == null) return;

        Block target = event.getClickedBlock().getRelative(event.getBlockFace());
        if (!isAirLike(target.getType())) return;
        if (!isNearObsidian(target)) return;
        if (isNetherUnlocked() || canOpenNether(player)) return;

        event.setCancelled(true);
        Msg.send(player, "portal.no-nether-open");
    }

    @EventHandler
    public void onEndFinalEye(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (event.getClickedBlock() == null) return;
        if (event.getItem() == null || event.getItem().getType() != MaterialCompat.enderEye()) return;
        if (event.getClickedBlock().getType() != MaterialCompat.endPortalFrame()) return;
        if (!wouldCompleteEndPortal(event.getClickedBlock())) return;
        if (isEndUnlocked() || canOpenEnd(event.getPlayer())) return;

        event.setCancelled(true);
        consumeOneEye(event.getPlayer(), event);
        Msg.send(event.getPlayer(), "portal.no-end-open");
    }

    @EventHandler
    public void onPortalCreate(org.bukkit.event.world.PortalCreateEvent event) {
        try {
            if (!isNetherUnlocked()) {
                markUnlocked("nether");
            }
        } catch (Throwable ignored) {}
    }

    @EventHandler
    public void onPlayerPortal(org.bukkit.event.player.PlayerPortalEvent event) {
        try {
            if (event.getTo() != null && event.getTo().getWorld() != null) {
                org.bukkit.World.Environment env = event.getTo().getWorld().getEnvironment();
                if (env == org.bukkit.World.Environment.NETHER) markUnlocked("nether");
                if (env == org.bukkit.World.Environment.THE_END) markUnlocked("end");
            }
        } catch (Throwable ignored) {}
    }

    private void consumeOneEye(Player player, PlayerInteractEvent event) {
        ItemStack current = event.getItem();
        if (current == null) return;
        ItemStack updated = current.clone();
        if (updated.getAmount() <= 1) {
            updated = null;
        } else {
            updated.setAmount(updated.getAmount() - 1);
        }
        try {
            Object hand = event.getClass().getMethod("getHand").invoke(event);
            if (hand != null && "OFF_HAND".equals(String.valueOf(hand))) {
                Method offHand = player.getInventory().getClass().getMethod("setItemInOffHand", ItemStack.class);
                offHand.invoke(player.getInventory(), updated);
            } else {
                PlayerCompat.setMainHand(player, updated);
            }
        } catch (Throwable ignored) {
            if (updated == null) current.setAmount(0);
            else current.setAmount(updated.getAmount());
        }
        player.updateInventory();
    }

    private boolean wouldCompleteEndPortal(Block clickedFrame) {
        try {
            if (!frameHasNoEye(clickedFrame)) return false;
            int eyed = 0;
            int empty = 0;
            int y = clickedFrame.getY();
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    Block b = clickedFrame.getWorld().getBlockAt(clickedFrame.getX() + dx, y, clickedFrame.getZ() + dz);
                    if (b.getType() == MaterialCompat.endPortalFrame()) {
                        if (frameHasEye(b)) eyed++;
                        else empty++;
                    }
                }
            }
            return eyed >= 11 && empty >= 1;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean frameHasNoEye(Block block) {
        return block.getType() == MaterialCompat.endPortalFrame() && !frameHasEye(block);
    }

    private boolean frameHasEye(Block block) {
        try {
            Method getBlockData = block.getClass().getMethod("getBlockData");
            Object data = getBlockData.invoke(block);
            if (data != null && data.getClass().getName().endsWith("EndPortalFrame")) {
                Method hasEye = data.getClass().getMethod("hasEye");
                Object val = hasEye.invoke(data);
                return Boolean.TRUE.equals(val);
            }
        } catch (Throwable ignored) {
        }
        try {
            Method getData = block.getClass().getMethod("getData");
            Object raw = getData.invoke(block);
            if (raw instanceof Number) {
                return ((((Number) raw).intValue()) & 0x4) != 0;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private boolean isNearObsidian(Block target) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) != 1) continue;
                    Block relative = target.getRelative(dx, dy, dz);
                    if (relative.getType() == MaterialCompat.obsidian()) return true;
                }
            }
        }
        return false;
    }

    private boolean isAirLike(Material material) {
        if (material == null) return false;
        String name = material.name();
        return MaterialCompat.isAirLike(material) || MaterialCompat.is(material, "FIRE");
    }

    private ItemStack createItem(Material material, String name, boolean glow, List<String> lore) {
        return GuiCompat.item(material, name, glow, lore);
    }

    private Inventory filler(Inventory inv) {
        ItemStack fill = createItem(MaterialCompat.blackPane(), "&8", false, Collections.<String>emptyList());
        for (int i = 0; i < inv.getSize(); i++) if (inv.getItem(i) == null) inv.setItem(i, fill);
        return inv;
    }

    private void openMain(Player player) {
        Inventory inv = TextCompat.createInventory(new MainHolder(), 9, GUI_MAIN);
        inv.setItem(3, createItem(MaterialCompat.paper(), "&eRank", false, Arrays.asList("&7Manage rank portal opening access", "&aRight/Left: open ranks")));
        inv.setItem(5, createItem(HeadCompat.playerHeadMaterial(), "&bPlayer", false, Arrays.asList("&7Manage player portal opening access", "&aRight/Left: open players")));
        inv.setItem(8, GuiCompat.backItem("&7Close this menu"));
        filler(inv);
        player.openInventory(inv);
    }

    private void openRanks(Player player) {
        RankModule rank = rankModule();
        if (rank == null) {
            Msg.send(player, "general.rank-module-not-ready");
            return;
        }
        List<RankModule.RankDef> defs = new ArrayList<RankModule.RankDef>(rank.getRanks());
        int size = Math.max(18, ((defs.size() + 8) / 9) * 9 + 9);
        Inventory inv = TextCompat.createInventory(new RanksHolder(), size, GUI_RANKS);
        int slot = 0;
        for (RankModule.RankDef def : defs) {
            boolean nether = rankAccessCfg.getBoolean("ranks." + def.id() + ".nether", false);
            boolean end = rankAccessCfg.getBoolean("ranks." + def.id() + ".end", false);
            inv.setItem(slot++, createItem(MaterialCompat.nameTag(), def.displayName(), nether || end,
                    Arrays.asList(
                            "&7ID: &f" + def.id(),
                            nether ? "&aNether: ON" : "&cNether: OFF",
                            end ? "&aEnd: ON" : "&cEnd: OFF",
                            "&aRight click: manage access",
                            "&cLeft click: clear all access"
                    )));
        }
        inv.setItem(size - 5, GuiCompat.backItem("&7Return to main menu"));
        filler(inv);
        player.openInventory(inv);
    }

    private List<KnownPlayer> getKnownPlayers() {
        Set<KnownPlayer> set = new LinkedHashSet<KnownPlayer>();
        if (knownPlayersCfg.isConfigurationSection("players")) {
            for (String key : knownPlayersCfg.getConfigurationSection("players").getKeys(false)) {
                try {
                    UUID uuid = UUID.fromString(key);
                    String name = knownPlayersCfg.getString("players." + key + ".name", key);
                    set.add(new KnownPlayer(uuid, name));
                } catch (IllegalArgumentException ignored) {}
            }
        }
        for (OfflinePlayer offline : Bukkit.getOfflinePlayers()) {
            if (offline.getName() != null && !offline.getName().trim().isEmpty()) {
                set.add(new KnownPlayer(offline.getUniqueId(), offline.getName()));
            }
        }
        List<KnownPlayer> list = new ArrayList<KnownPlayer>(set);
        Collections.sort(list, new Comparator<KnownPlayer>() {
            @Override
            public int compare(KnownPlayer o1, KnownPlayer o2) {
                return o1.name.compareToIgnoreCase(o2.name);
            }
        });
        return list;
    }

    private void openPlayers(Player player, int page) {
        List<KnownPlayer> players = getKnownPlayers();
        int perPage = 45;
        int totalPages = Math.max(1, (players.size() + perPage - 1) / perPage);
        int safePage = Math.max(1, Math.min(page, totalPages));
        Inventory inv = TextCompat.createInventory(new PlayersHolder(safePage), 54, GUI_PLAYERS_PREFIX + safePage + "/" + totalPages);

        int start = (safePage - 1) * perPage;
        int end = Math.min(players.size(), start + perPage);
        int slot = 0;
        for (int i = start; i < end; i++) {
            KnownPlayer kp = players.get(i);
            boolean nether = playerAccessCfg.getBoolean("players." + kp.uuid + ".nether", false);
            boolean endAccess = playerAccessCfg.getBoolean("players." + kp.uuid + ".end", false);
            inv.setItem(slot++, createPlayerItem(kp.name, kp.uuid, nether, endAccess));
        }
        if (safePage > 1) inv.setItem(45, createItem(MaterialCompat.arrow(), "&ePrevious", false, Collections.singletonList("&7Go to previous page")));
        if (safePage < totalPages) inv.setItem(53, createItem(MaterialCompat.arrow(), "&eNext", false, Collections.singletonList("&7Go to next page")));
        inv.setItem(49, GuiCompat.backItem("&7Return to main menu"));
        filler(inv);
        player.openInventory(inv);
    }

    private ItemStack createPlayerItem(String name, UUID uuid, boolean nether, boolean endAccess) {
        ItemStack item = HeadCompat.createPlayerHeadItem(name, uuid);
        ItemMeta meta = item.getItemMeta();
        TextCompat.setDisplayName(meta, "&b" + name);
        TextCompat.setLore(meta, Arrays.asList(
                nether ? "&aNether: ON" : "&cNether: OFF",
                endAccess ? "&aEnd: ON" : "&cEnd: OFF",
                "&aRight/Left: open access menu"
        ));
        GuiCompat.applyGlow(meta, nether || endAccess);
        item.setItemMeta(meta);
        return item;
    }

    private void openRankAccess(Player player, String rankId) {
        boolean nether = rankAccessCfg.getBoolean("ranks." + rankId + ".nether", false);
        boolean end = rankAccessCfg.getBoolean("ranks." + rankId + ".end", false);
        Inventory inv = TextCompat.createInventory(new RankAccessHolder(rankId), 9, GUI_ACCESS_RANK_PREFIX + rankId);
        inv.setItem(3, createItem(MaterialCompat.netherrack(), "&cNether", nether, Arrays.asList(nether ? "&aON" : "&cOFF", "&aRight click: ON", "&cLeft click: OFF")));
        inv.setItem(5, createItem(MaterialCompat.enderEye(), "&5End", end, Arrays.asList(end ? "&aON" : "&cOFF", "&aRight click: ON", "&cLeft click: OFF")));
        inv.setItem(8, GuiCompat.backItem("&7Return to ranks list"));
        filler(inv);
        player.openInventory(inv);
    }

    private void openPlayerAccess(Player player, UUID targetUuid, String targetName, int page) {
        boolean nether = playerAccessCfg.getBoolean("players." + targetUuid + ".nether", false);
        boolean end = playerAccessCfg.getBoolean("players." + targetUuid + ".end", false);
        Inventory inv = TextCompat.createInventory(new PlayerAccessHolder(targetUuid, targetName, page), 9, GUI_ACCESS_PLAYER_PREFIX + targetName);
        inv.setItem(3, createItem(MaterialCompat.netherrack(), "&cNether", nether, Arrays.asList(nether ? "&aON" : "&cOFF", "&aRight click: ON", "&cLeft click: OFF")));
        inv.setItem(5, createItem(MaterialCompat.enderEye(), "&5End", end, Arrays.asList(end ? "&aON" : "&cOFF", "&aRight click: ON", "&cLeft click: OFF")));
        inv.setItem(8, GuiCompat.backItem("&7Return to players list"));
        filler(inv);
        player.openInventory(inv);
    }

    @EventHandler
    public void onGuiClick(InventoryClickEvent event) {
        String title = TextCompat.inventoryTitle(event);
        if (!(event.getWhoClicked() instanceof Player)) return;
        Player player = (Player) event.getWhoClicked();
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof InventoryHolder)) return;
        InventoryHolder holder = top.getHolder();
        if (!(holder instanceof MainHolder || holder instanceof RanksHolder || holder instanceof PlayersHolder || holder instanceof RankAccessHolder || holder instanceof PlayerAccessHolder)) {
            return;
        }
        event.setCancelled(true);
        ItemStack clicked = event.getCurrentItem();
        if (clicked == null || MaterialCompat.isAirLike(clicked.getType())) return;

        if (holder instanceof MainHolder) {
            if (event.getSlot() == 3) openRanks(player);
            else if (event.getSlot() == 5) openPlayers(player, 1);
            else if (event.getSlot() == 8) player.closeInventory();
            return;
        }

        if (holder instanceof RanksHolder) {
            if (event.getSlot() == top.getSize() - 5) {
                openMain(player);
                return;
            }
            String rankId = stripColor(TextCompat.getDisplayName(clicked.getItemMeta()));
            RankModule rank = rankModule();
            if (rank != null) {
                for (RankModule.RankDef def : rank.getRanks()) {
                    if (stripColor(def.displayName()).equalsIgnoreCase(rankId) || def.id().equalsIgnoreCase(rankId)) {
                        if (GuiCompat.isEnable(event.getClick())) {
                            openRankAccess(player, def.id());
                        } else if (GuiCompat.isDisable(event.getClick())) {
                            setRankAccess(def.id(), "nether", false);
                            setRankAccess(def.id(), "end", false);
                            openRanks(player);
                        }
                        return;
                    }
                }
            }
            return;
        }

        if (holder instanceof PlayersHolder) {
            PlayersHolder ph = (PlayersHolder) holder;
            if (event.getSlot() == 45 && ph.page > 1) {
                openPlayers(player, ph.page - 1);
                return;
            }
            if (event.getSlot() == 53) {
                openPlayers(player, ph.page + 1);
                return;
            }
            if (event.getSlot() == 49) {
                openMain(player);
                return;
            }
            String name = stripColor(TextCompat.getDisplayName(clicked.getItemMeta()));
            KnownPlayer kp = findKnownPlayerByName(name);
            if (kp != null) openPlayerAccess(player, kp.uuid, kp.name, ph.page);
            return;
        }

        if (holder instanceof RankAccessHolder) {
            RankAccessHolder rah = (RankAccessHolder) holder;
            if (event.getSlot() == 3) {
                if (GuiCompat.isEnable(event.getClick())) {
                    setRankAccess(rah.rankId, "nether", true);
                    ActionMessages.enabled(player, "Nether opening for rank " + rah.rankId);
                } else if (GuiCompat.isDisable(event.getClick())) {
                    setRankAccess(rah.rankId, "nether", false);
                    ActionMessages.disabled(player, "Nether opening for rank " + rah.rankId);
                } else {
                    return;
                }
                openRankAccess(player, rah.rankId);
            } else if (event.getSlot() == 5) {
                if (GuiCompat.isEnable(event.getClick())) {
                    setRankAccess(rah.rankId, "end", true);
                    ActionMessages.enabled(player, "End opening for rank " + rah.rankId);
                } else if (GuiCompat.isDisable(event.getClick())) {
                    setRankAccess(rah.rankId, "end", false);
                    ActionMessages.disabled(player, "End opening for rank " + rah.rankId);
                } else {
                    return;
                }
                openRankAccess(player, rah.rankId);
            } else if (event.getSlot() == 8) {
                openRanks(player);
            }
            return;
        }

        if (holder instanceof PlayerAccessHolder) {
            PlayerAccessHolder pah = (PlayerAccessHolder) holder;
            if (event.getSlot() == 3) {
                if (GuiCompat.isEnable(event.getClick())) {
                    setPlayerAccess(pah.uuid, pah.name, "nether", true);
                    ActionMessages.enabled(player, "Nether opening for player " + pah.name);
                } else if (GuiCompat.isDisable(event.getClick())) {
                    setPlayerAccess(pah.uuid, pah.name, "nether", false);
                    ActionMessages.disabled(player, "Nether opening for player " + pah.name);
                } else {
                    return;
                }
                openPlayerAccess(player, pah.uuid, pah.name, pah.page);
            } else if (event.getSlot() == 5) {
                if (GuiCompat.isEnable(event.getClick())) {
                    setPlayerAccess(pah.uuid, pah.name, "end", true);
                    ActionMessages.enabled(player, "End opening for player " + pah.name);
                } else if (GuiCompat.isDisable(event.getClick())) {
                    setPlayerAccess(pah.uuid, pah.name, "end", false);
                    ActionMessages.disabled(player, "End opening for player " + pah.name);
                } else {
                    return;
                }
                openPlayerAccess(player, pah.uuid, pah.name, pah.page);
            } else if (event.getSlot() == 8) {
                openPlayers(player, pah.page);
            }
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        InventoryHolder holder = event.getView().getTopInventory().getHolder();
        if (holder instanceof MainHolder || holder instanceof RanksHolder || holder instanceof PlayersHolder || holder instanceof RankAccessHolder || holder instanceof PlayerAccessHolder) {
            event.setCancelled(true);
        }
    }

    private KnownPlayer findKnownPlayerByName(String name) {
        for (KnownPlayer kp : getKnownPlayers()) {
            if (kp.name.equalsIgnoreCase(name)) return kp;
        }
        return null;
    }

    private String stripColor(String input) {
        return input == null ? "" : org.bukkit.ChatColor.stripColor(input);
    }

    private Map<String, String> mapOf(String key, String value) {
        Map<String, String> map = new HashMap<String, String>();
        map.put(key, value);
        return map;
    }

    private final class PortalCommand implements CommandExecutor {
        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!(sender instanceof Player)) {
                Msg.send(sender, "general.players-only");
                return true;
            }
            Player player = (Player) sender;
            if (!Admins.hasAdmin(player)) {
                Msg.send(player, "general.no-permission");
                return true;
            }
            openMain(player);
            return true;
        }
    }

    private static final class MainHolder implements InventoryHolder {
        @Override public Inventory getInventory() { return null; }
    }
    private static final class RanksHolder implements InventoryHolder {
        @Override public Inventory getInventory() { return null; }
    }
    private static final class PlayersHolder implements InventoryHolder {
        private final int page;
        private PlayersHolder(int page) { this.page = page; }
        @Override public Inventory getInventory() { return null; }
    }
    private static final class RankAccessHolder implements InventoryHolder {
        private final String rankId;
        private RankAccessHolder(String rankId) { this.rankId = rankId; }
        @Override public Inventory getInventory() { return null; }
    }
    private static final class PlayerAccessHolder implements InventoryHolder {
        private final UUID uuid;
        private final String name;
        private final int page;
        private PlayerAccessHolder(UUID uuid, String name, int page) { this.uuid = uuid; this.name = name; this.page = page; }
        @Override public Inventory getInventory() { return null; }
    }

    private static final class KnownPlayer {
        private final UUID uuid;
        private final String name;

        private KnownPlayer(UUID uuid, String name) {
            this.uuid = uuid;
            this.name = name;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof KnownPlayer)) return false;
            KnownPlayer that = (KnownPlayer) o;
            return uuid.equals(that.uuid);
        }

        @Override
        public int hashCode() {
            return uuid.hashCode();
        }
    }
}
