package yj.death;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;
import org.bukkit.scheduler.BukkitTask;
import yj.core.YJCorePlugin;
import yj.core.config.ConfigFiles;
import yj.core.compat.TextCompat;
import yj.core.compat.GuiCompat;
import yj.core.compat.HeadCompat;
import yj.core.compat.PlayerCompat;
import yj.core.compat.EntityCompat;
import yj.core.compat.MaterialCompat;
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

public final class DeathModule extends AbstractModule implements Listener {
    private static final String GUI_RANKS = "§8Death Ranks";
    private static final String GUI_RANK_PREFIX = "§8Death Settings: ";
    private final Random random = new Random();

    private File configFile;
    private YamlConfiguration config;
    private File corpsesFile;
    private YamlConfiguration corpsesCfg;
    private SqliteYamlDocument corpsesStore;

    private final Map<UUID, PendingInput> pendingInputs = new HashMap<>();
    private final Set<UUID> dismissedBackPrompt = new HashSet<UUID>();
    private final Map<String, CorpseRecord> corpsesById = new HashMap<>();
    private final Map<String, String> corpseIdByLocation = new HashMap<>();
    private final Map<UUID, String> pendingCompass = new HashMap<UUID, String>();
    private final Map<UUID, String> latestCorpseIdByOwner = new HashMap<UUID, String>();

    private BukkitTask compassTask;
    private BukkitTask integrityTask;

    public DeathModule(JavaPlugin plugin) {
        super(plugin, "Death");
    }

    @Override public String id() { return "death"; }

    @Override
    protected void onEnable(File folder) {
        this.configFile = new File(folder, "config.yml");
        Map<String, Object> defaults = new LinkedHashMap<String, Object>();
        defaults.put("defaults.unassigned-chance", 45);
        defaults.put("defaults.unassigned-max", 1);
        defaults.put("settings.Copper.chance", RankProfiles.deathChance("Copper"));
        defaults.put("settings.Copper.max", RankProfiles.deathMax("Copper"));
        defaults.put("settings.Iron.chance", RankProfiles.deathChance("Iron"));
        defaults.put("settings.Iron.max", RankProfiles.deathMax("Iron"));
        defaults.put("settings.Gold.chance", RankProfiles.deathChance("Gold"));
        defaults.put("settings.Gold.max", RankProfiles.deathMax("Gold"));
        defaults.put("settings.Diamond.chance", RankProfiles.deathChance("Diamond"));
        defaults.put("settings.Diamond.max", RankProfiles.deathMax("Diamond"));
        defaults.put("settings.Emerald.chance", RankProfiles.deathChance("Emerald"));
        defaults.put("settings.Emerald.max", RankProfiles.deathMax("Emerald"));
        defaults.put("settings.Netherite.chance", RankProfiles.deathChance("Netherite"));
        defaults.put("settings.Netherite.max", RankProfiles.deathMax("Netherite"));
        defaults.put("settings.NetheritePink.chance", RankProfiles.deathChance("NetheritePink"));
        defaults.put("settings.NetheritePink.max", RankProfiles.deathMax("NetheritePink"));
        defaults.put("protection.safe-search-radius", 6);
        defaults.put("protection.safe-search-depth", 4);
        defaults.put("protection.safe-search-height", 4);
        defaults.put("protection.support-material", MaterialCompat.obsidian().name());
        this.config = ConfigFiles.ensureDefaults(configFile, defaults);
        this.corpsesFile = new File(folder, "corpses-data.yml");
        this.corpsesStore = new SqliteYamlDocument(plugin, YJCorePlugin.get().storage(), "death", "corpses", 40L);
        this.corpsesCfg = corpsesStore.load(corpsesFile);
        loadCorpses();

        bindCommand("death", new DeathCommand());
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        compassTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickCompassActionbars, 20L, 20L);
        integrityTask = Bukkit.getScheduler().runTaskTimer(plugin, this::ensureCorpseIntegrity, 40L, 40L);
    }

    @Override
    protected void onDisable() {
        if (compassTask != null) {
            compassTask.cancel();
            compassTask = null;
        }
        if (integrityTask != null) {
            integrityTask.cancel();
            integrityTask = null;
        }
        if (corpsesStore != null && corpsesCfg != null) {
            corpsesStore.flushNow(corpsesCfg);
        }
    }

    private void saveYaml(YamlConfiguration cfg, File file) {
        try {
            cfg.save(file);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private void loadCorpses() {
        corpsesById.clear();
        corpseIdByLocation.clear();
        latestCorpseIdByOwner.clear();
        if (!corpsesCfg.isConfigurationSection("corpses")) return;
        for (String id : corpsesCfg.getConfigurationSection("corpses").getKeys(false)) {
            String base = "corpses." + id + ".";
            UUID owner = UUID.fromString(Objects.requireNonNull(corpsesCfg.getString(base + "owner")));
            String world = corpsesCfg.getString(base + "world");
            int x = corpsesCfg.getInt(base + "x");
            int y = corpsesCfg.getInt(base + "y");
            int z = corpsesCfg.getInt(base + "z");
            int totalExp = corpsesCfg.getInt(base + "total-exp");
            List<ItemStack> items = new ArrayList<>();
            List<?> raw = corpsesCfg.getList(base + "items", yj.core.compat.Legacy.list());
            for (Object o : raw) {
                if (o instanceof ItemStack) {
                    ItemStack item = (ItemStack) o;
                    items.add(item);
                }
            }
            String hologram = corpsesCfg.getString(base + "hologram-uuid");
            long createdAt = corpsesCfg.getLong(base + "created-at", System.currentTimeMillis());
            CorpseRecord record = new CorpseRecord(id, owner, world, x, y, z, items, totalExp,
                    hologram == null || yj.core.compat.Legacy.isBlank(hologram) ? null : UUID.fromString(hologram), createdAt);
            corpsesById.put(id, record);
            corpseIdByLocation.put(locationKey(world, x, y, z), id);
        }
        rebuildLatestCorpseIndex();
        Bukkit.getScheduler().runTask(plugin, this::ensureCorpseIntegrity);
    }

    private void rebuildLatestCorpseIndex() {
        latestCorpseIdByOwner.clear();
        for (CorpseRecord record : corpsesById.values()) {
            String existingId = latestCorpseIdByOwner.get(record.owner());
            if (existingId == null) {
                latestCorpseIdByOwner.put(record.owner(), record.id());
                continue;
            }
            CorpseRecord existing = corpsesById.get(existingId);
            if (existing == null || record.createdAt() > existing.createdAt()) {
                latestCorpseIdByOwner.put(record.owner(), record.id());
            }
        }
    }

    private RankModule rankModule() {
        return (RankModule) YJCorePlugin.get().modules().get("rank");
    }

    private int getChanceForRank(String rankId) {
        return config.getInt("settings." + rankId + ".chance", config.getInt("defaults.unassigned-chance", 100));
    }

    private int getMaxForRank(String rankId) {
        return config.getInt("settings." + rankId + ".max", config.getInt("defaults.unassigned-max", 1));
    }

    private int activeCorpseCount(UUID owner) {
        int count = 0;
        for (CorpseRecord record : corpsesById.values()) {
            if (record.owner().equals(owner)) count++;
        }
        return count;
    }

    @EventHandler
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player player = event.getPlayer();
        RankModule rank = rankModule();
        String rankId = rank == null ? "Default" : rank.getPlayerRankId(player.getUniqueId());
        int max = getMaxForRank(rankId);
        if (activeCorpseCount(player.getUniqueId()) >= max) {
            Msg.send(player, "death.corpse-max-reached");
            return; // normal death
        }
        int chance = Math.max(0, Math.min(100, getChanceForRank(rankId)));
        boolean success = chance >= 100 || random.nextInt(100) < chance;
        if (!success) {
            Msg.send(player, "death.corpse-failed");
            return; // normal death
        }

        List<ItemStack> storedItems = new ArrayList<>();
        for (ItemStack drop : event.getDrops()) {
            if (!MaterialCompat.isAirLikeItem(drop)) storedItems.add(drop.clone());
        }
        int totalExp = player.getTotalExperience();
        event.getDrops().clear();
        event.setDroppedExp(0);

        Location place = findCorpseLocation(player.getLocation());
        if (place == null) {
            Msg.send(player, "death.corpse-failed");
            return;
        }
        CorpseRecord record = createCorpse(player, place, storedItems, totalExp);
        pendingCompass.put(player.getUniqueId(), record.id());
        sendDeathHud(player, true);
        dismissedBackPrompt.remove(player.getUniqueId());
        sendBackPrompt(player);
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        String corpseId = pendingCompass.remove(event.getPlayer().getUniqueId());
        if (corpseId == null) return;
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!event.getPlayer().isOnline()) return;
            if (!corpsesById.containsKey(corpseId)) return;
            giveCompass(event.getPlayer(), corpseId);
            sendDeathHud(event.getPlayer(), true);
            sendBackPrompt(event.getPlayer());
        });
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        CorpseRecord record = latestCorpseFor(player.getUniqueId());
        if (record == null || dismissedBackPrompt.contains(player.getUniqueId())) {
            return;
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline()) return;
            CorpseRecord current = latestCorpseFor(player.getUniqueId());
            if (current == null || dismissedBackPrompt.contains(player.getUniqueId())) return;
            sendBackPrompt(player);
        }, 40L);
    }

    private void sendDeathHud(Player player, boolean includeBackHint) {
        if (player == null) return;
        String message = YJCorePlugin.get().lang().tr(player.getUniqueId(), "death.corpse-created")
                + " &8| &e"
                + YJCorePlugin.get().lang().tr(player.getUniqueId(), "death.compass-given");
        if (includeBackHint) {
            message += " &8| &6/death back";
        }
        final String hudMessage = message;
        TextCompat.sendActionBar(player, hudMessage);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline()) TextCompat.sendActionBar(player, hudMessage);
        }, 20L);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline()) TextCompat.sendActionBar(player, hudMessage);
        }, 40L);
    }

    private void sendBackPrompt(Player player) {
        if (player == null || !player.isOnline()) return;
        Msg.send(player, "death.back-prompt");
        TextCompat.sendClickablePair(
                player,
                null,
                YJCorePlugin.get().lang().tr(player.getUniqueId(), "death.buttons.accept"),
                "/death back",
                YJCorePlugin.get().lang().tr(player.getUniqueId(), "death.buttons.deny"),
                "/death deny"
        );
    }

    private Location findCorpseLocation(Location deathLoc) {
        if (deathLoc == null || deathLoc.getWorld() == null) return null;
        World world = deathLoc.getWorld();
        int radius = Math.max(1, config.getInt("protection.safe-search-radius", 6));
        int depth = Math.max(1, config.getInt("protection.safe-search-depth", 4));
        int height = Math.max(1, config.getInt("protection.safe-search-height", 4));
        Block origin = deathLoc.getBlock();

        Location exact = safePlacement(origin);
        if (exact != null) return exact;

        for (int yOff = 0; yOff <= height; yOff++) {
            for (int xOff = -radius; xOff <= radius; xOff++) {
                for (int zOff = -radius; zOff <= radius; zOff++) {
                    Location found = safePlacement(origin.getRelative(xOff, yOff, zOff));
                    if (found != null) return found;
                }
            }
        }
        for (int yOff = 1; yOff <= depth; yOff++) {
            for (int xOff = -radius; xOff <= radius; xOff++) {
                for (int zOff = -radius; zOff <= radius; zOff++) {
                    Location found = safePlacement(origin.getRelative(xOff, -yOff, zOff));
                    if (found != null) return found;
                }
            }
        }

        int highestY = world.getHighestBlockYAt(origin.getX(), origin.getZ());
        if (highestY >= world.getMinHeight()) {
            return safePlacement(world.getBlockAt(origin.getX(), highestY + 1, origin.getZ()));
        }
        return null;
    }

    private Location safePlacement(Block block) {
        if (block == null) return null;
        Block target = block;
        Block above = target.getRelative(BlockFace.UP);
        if (!canOccupy(target) || !canOccupy(above)) {
            return null;
        }
        Block below = target.getRelative(BlockFace.DOWN);
        if (isDangerous(below.getType()) || MaterialCompat.isAirLike(below.getType())) {
            below.setType(supportMaterial(), false);
        }
        clearDanger(target);
        clearDanger(above);
        return target.getLocation();
    }

    private Material supportMaterial() {
        return MaterialCompat.first(config.getString("protection.support-material", MaterialCompat.obsidian().name()), MaterialCompat.obsidian().name());
    }

    private boolean canOccupy(Block block) {
        if (block == null) return false;
        Material type = block.getType();
        if (MaterialCompat.isAirLike(type)) return true;
        return isDangerous(type);
    }

    private void clearDanger(Block block) {
        if (block == null) return;
        Material type = block.getType();
        if (MaterialCompat.isAirLike(type)) return;
        if (isDangerous(type)) {
            block.setType(MaterialCompat.first("AIR"), false);
        }
    }

    private boolean isDangerous(Material material) {
        if (material == null) return false;
        String name = material.name();
        return name.contains("LAVA")
                || name.contains("WATER")
                || name.equals("FIRE")
                || name.equals("SOUL_FIRE")
                || name.contains("CAMPFIRE")
                || name.equals("MAGMA_BLOCK")
                || name.equals("CACTUS")
                || name.equals("POWDER_SNOW")
                || name.equals("SWEET_BERRY_BUSH");
    }

    private CorpseRecord createCorpse(Player owner, Location blockLoc, List<ItemStack> items, int totalExp) {
        String id = UUID.randomUUID().toString();
        CorpseRecord record = createCorpseRecord(id, owner.getUniqueId(), owner.getName(), blockLoc, items, totalExp, System.currentTimeMillis());
        corpsesById.put(id, record);
        corpseIdByLocation.put(locationKey(record.world(), record.x(), record.y(), record.z()), id);
        latestCorpseIdByOwner.put(owner.getUniqueId(), id);
        persistCorpse(record);
        return record;
    }

    private CorpseRecord createCorpseRecord(String id, UUID ownerId, String ownerName, Location blockLoc, List<ItemStack> items, int totalExp, long createdAt) {
        Block block = blockLoc.getBlock();
        prepareCorpseBlock(block);
        HeadCompat.placePlayerHead(block, ownerName, ownerId);

        ArmorStand stand = spawnCorpseHologram(blockLoc, ownerName);
        return new CorpseRecord(id, ownerId, blockLoc.getWorld().getName(), blockLoc.getBlockX(), blockLoc.getBlockY(), blockLoc.getBlockZ(), items, totalExp, stand == null ? null : stand.getUniqueId(), createdAt);
    }

    private void prepareCorpseBlock(Block block) {
        if (block == null) return;
        clearDanger(block);
        clearDanger(block.getRelative(BlockFace.UP));
        Block below = block.getRelative(BlockFace.DOWN);
        if (MaterialCompat.isAirLike(below.getType()) || isDangerous(below.getType())) {
            below.setType(supportMaterial(), false);
        }
    }

    private ArmorStand spawnCorpseHologram(Location blockLoc, String ownerName) {
        if (blockLoc == null || blockLoc.getWorld() == null) return null;
        ArmorStand stand = (ArmorStand) blockLoc.getWorld().spawnEntity(blockLoc.clone().add(0.5, 1.4, 0.5), EntityType.ARMOR_STAND);
        stand.setInvisible(true);
        stand.setGravity(false);
        stand.setCustomNameVisible(true);
        stand.setCustomName(Msg.color("&f" + ownerName + " &8| &eClick to recover"));
        try { stand.getClass().getMethod("setMarker", boolean.class).invoke(stand, true); } catch (Throwable ignored) {}
        try { stand.getClass().getMethod("setInvulnerable", boolean.class).invoke(stand, true); } catch (Throwable ignored) {}
        try { stand.getClass().getMethod("setCollidable", boolean.class).invoke(stand, false); } catch (Throwable ignored) {}
        try { stand.getClass().getMethod("setCanPickupItems", boolean.class).invoke(stand, false); } catch (Throwable ignored) {}
        return stand;
    }

    private void persistCorpse(CorpseRecord record) {
        String base = "corpses." + record.id() + ".";
        corpsesCfg.set(base + "owner", record.owner().toString());
        corpsesCfg.set(base + "world", record.world());
        corpsesCfg.set(base + "x", record.x());
        corpsesCfg.set(base + "y", record.y());
        corpsesCfg.set(base + "z", record.z());
        corpsesCfg.set(base + "total-exp", record.totalExp());
        corpsesCfg.set(base + "hologram-uuid", record.hologramUuid() == null ? null : record.hologramUuid().toString());
        corpsesCfg.set(base + "created-at", record.createdAt());
        corpsesCfg.set(base + "items", record.items());
        corpsesStore.queueSave(corpsesCfg);
    }

    private void replaceCorpse(CorpseRecord oldRecord, CorpseRecord newRecord) {
        if (!locationKey(oldRecord.world(), oldRecord.x(), oldRecord.y(), oldRecord.z()).equals(locationKey(newRecord.world(), newRecord.x(), newRecord.y(), newRecord.z()))) {
            World oldWorld = Bukkit.getWorld(oldRecord.world());
            if (oldWorld != null) {
                Block oldBlock = oldWorld.getBlockAt(oldRecord.x(), oldRecord.y(), oldRecord.z());
                if (isCorpseMaterial(oldBlock.getType())) {
                    oldBlock.setType(MaterialCompat.first("AIR"), false);
                }
            }
        }
        corpsesById.remove(oldRecord.id());
        corpseIdByLocation.remove(locationKey(oldRecord.world(), oldRecord.x(), oldRecord.y(), oldRecord.z()));
        corpsesById.put(newRecord.id(), newRecord);
        corpseIdByLocation.put(locationKey(newRecord.world(), newRecord.x(), newRecord.y(), newRecord.z()), newRecord.id());
        latestCorpseIdByOwner.put(newRecord.owner(), newRecord.id());
        persistCorpse(newRecord);
    }

    private void giveCompass(Player player, String corpseId) {
        if (player == null) return;
        removeCompass(player, corpseId);
        ItemStack compass = new ItemStack(MaterialCompat.compass());
        ItemMeta meta = compass.getItemMeta();
        if (meta == null) return;
        TextCompat.setDisplayName(meta, "&6Corpse Compass");
        TextCompat.setLore(meta, Arrays.asList("&7Tracks your corpse location"));
        java.util.List<String> lore = meta.hasLore() && meta.getLore() != null ? meta.getLore() : new java.util.ArrayList<String>();
        lore.add(org.bukkit.ChatColor.BLACK + "YJCORE_CORPSE:" + corpseId);
        meta.setLore(lore);
        compass.setItemMeta(meta);
        player.getInventory().addItem(compass);
    }

    private boolean isAirLike(Material material) {
        if (material == null) return false;
        String name = material.name();
        return MaterialCompat.isAirLike(material);
    }

    private String locationKey(String world, int x, int y, int z) {
        return world + ":" + x + ":" + y + ":" + z;
    }

    private CorpseRecord getCorpseByBlock(Block block) {
        if (block == null) return null;
        String id = corpseIdByLocation.get(locationKey(block.getWorld().getName(), block.getX(), block.getY(), block.getZ()));
        return id == null ? null : corpsesById.get(id);
    }

    private void tryAutoRecover(Player player) {
        if (player == null) return;
        CorpseRecord record = latestCorpseFor(player.getUniqueId());
        if (record == null) return;
        World world = Bukkit.getWorld(record.world());
        if (world == null || !world.equals(player.getWorld())) return;
        Location target = new Location(world, record.x() + 0.5, record.y() + 0.5, record.z() + 0.5);
        if (player.getLocation().distanceSquared(target) <= 100.0D) {
            restoreCorpse(player, record);
        }
    }

    private boolean isCorpseBlock(Block block) {
        return getCorpseByBlock(block) != null;
    }

    @EventHandler(ignoreCancelled = true)
    public void onCorpseInteract(PlayerInteractEvent event) {
        if (event.getClickedBlock() == null) return;
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK && event.getAction() != Action.LEFT_CLICK_BLOCK) return;
        CorpseRecord record = getCorpseByBlock(event.getClickedBlock());
        if (record == null) return;
        event.setCancelled(true);
        Player player = event.getPlayer();
        if (!record.owner().equals(player.getUniqueId())) {
            Msg.send(player, "death.corpse-not-owner");
            return;
        }
        restoreCorpse(player, record);
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (event.getTo() == null || event.getFrom().getWorld() != event.getTo().getWorld()) return;
        if (latestCorpseFor(event.getPlayer().getUniqueId()) == null) return;
        if (event.getFrom().getBlockX() == event.getTo().getBlockX()
                && event.getFrom().getBlockY() == event.getTo().getBlockY()
                && event.getFrom().getBlockZ() == event.getTo().getBlockZ()) return;
        tryAutoRecover(event.getPlayer());
    }

    private void restoreCorpse(Player player, CorpseRecord record) {
        Map<Integer, ItemStack> overflow = player.getInventory().addItem(record.items().toArray(new ItemStack[0]));
        for (ItemStack item : overflow.values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), item);
        }
        player.setTotalExperience(0);
        player.setLevel(0);
        player.setExp(0f);
        player.giveExp(record.totalExp());
        removeCompass(player, record.id());
        dismissedBackPrompt.remove(player.getUniqueId());
        deleteCorpse(record);
        TextCompat.sendActionBar(player, YJCorePlugin.get().lang().tr(player.getUniqueId(), "death.corpse-recovered"));
    }

    private void removeCompass(Player player, String corpseId) {
        ItemStack[] contents = player.getInventory().getContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack item = contents[i];
            if (item == null || item.getType() != MaterialCompat.compass() || !item.hasItemMeta()) continue;
            ItemMeta meta = item.getItemMeta();
            String id = readCorpseId(meta);
            if (corpseId.equals(id)) {
                player.getInventory().setItem(i, null);
            }
        }
    }

    private void deleteCorpse(CorpseRecord record) {
        World world = Bukkit.getWorld(record.world());
        if (world != null) {
            Block block = world.getBlockAt(record.x(), record.y(), record.z());
            if (block.getType() == HeadCompat.playerHeadMaterial() || block.getType() == HeadCompat.playerWallHeadMaterial()) {
                block.setType(MaterialCompat.first("AIR"));
            }
            if (record.hologramUuid() != null) {
                Entity entity = EntityCompat.getEntity(record.hologramUuid());
                if (entity != null) entity.remove();
            }
        }
        corpsesById.remove(record.id());
        corpseIdByLocation.remove(locationKey(record.world(), record.x(), record.y(), record.z()));
        rebuildLatestCorpseIndex();
        corpsesCfg.set("corpses." + record.id(), null);
        corpsesStore.queueSave(corpsesCfg);
    }

    @EventHandler(ignoreCancelled = true) public void onBreak(BlockBreakEvent event) {
        if (isCorpseBlock(event.getBlock())) event.setCancelled(true);
    }
    @EventHandler(ignoreCancelled = true) public void onPhysics(BlockPhysicsEvent event) {
        if (isCorpseBlock(event.getBlock())) event.setCancelled(true);
    }
    @EventHandler(ignoreCancelled = true) public void onFade(BlockFadeEvent event) {
        if (isCorpseBlock(event.getBlock())) event.setCancelled(true);
    }
    @EventHandler(ignoreCancelled = true) public void onForm(BlockFormEvent event) {
        if (isCorpseBlock(event.getBlock())) event.setCancelled(true);
    }
    @EventHandler(ignoreCancelled = true) public void onSpread(BlockSpreadEvent event) {
        if (isCorpseBlock(event.getBlock()) || isCorpseBlock(event.getSource())) event.setCancelled(true);
    }
    @EventHandler(ignoreCancelled = true) public void onIgnite(BlockIgniteEvent event) {
        if (isCorpseBlock(event.getBlock())) event.setCancelled(true);
    }
    @EventHandler(ignoreCancelled = true) public void onBurn(BlockBurnEvent event) {
        if (isCorpseBlock(event.getBlock())) event.setCancelled(true);
    }
    @EventHandler(ignoreCancelled = true) public void onFluid(BlockFromToEvent event) {
        if (isCorpseBlock(event.getToBlock()) || isCorpseBlock(event.getBlock())) event.setCancelled(true);
    }
    @EventHandler(ignoreCancelled = true) public void onPistonExtend(BlockPistonExtendEvent event) {
        if (event.getBlocks().stream().anyMatch(this::isCorpseBlock)) event.setCancelled(true);
    }
    @EventHandler(ignoreCancelled = true) public void onPistonRetract(BlockPistonRetractEvent event) {
        if (event.getBlocks().stream().anyMatch(this::isCorpseBlock)) event.setCancelled(true);
    }
    @EventHandler(ignoreCancelled = true) public void onEntityChangeBlock(EntityChangeBlockEvent event) {
        if (isCorpseBlock(event.getBlock())) event.setCancelled(true);
    }
    @EventHandler(ignoreCancelled = true) public void onHologramDamage(EntityDamageEvent event) {
        if (event.getEntity() == null) return;
        for (CorpseRecord record : corpsesById.values()) {
            if (record.hologramUuid() != null && record.hologramUuid().equals(event.getEntity().getUniqueId())) {
                event.setCancelled(true);
                return;
            }
        }
    }
    @EventHandler(ignoreCancelled = true) public void onExplode(EntityExplodeEvent event) {
        event.blockList().removeIf(this::isCorpseBlock);
    }
    @EventHandler(ignoreCancelled = true) public void onBlockExplode(BlockExplodeEvent event) {
        event.blockList().removeIf(this::isCorpseBlock);
    }

    private void tickCompassActionbars() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            ItemStack held = PlayerCompat.getMainHand(player);
            if (held == null || held.getType() != MaterialCompat.compass() || !held.hasItemMeta()) continue;
            String corpseId = readCorpseId(held.getItemMeta());
            if (corpseId == null) continue;
            CorpseRecord record = corpsesById.get(corpseId);
            if (record == null) continue;
            World world = Bukkit.getWorld(record.world());
            if (world == null || !world.equals(player.getWorld())) continue;
            Location target = new Location(world, record.x() + 0.5, record.y() + 0.5, record.z() + 0.5);
            player.setCompassTarget(target);
            String direction = resolveDirection(player, player.getLocation(), target);
            int distance = (int) Math.round(player.getLocation().distance(target));
            TextCompat.sendActionBar(player, YJCorePlugin.get().lang().tr(player.getUniqueId(), "death.corpse-direction",
                    yj.core.compat.Legacy.map("direction", direction, "distance", String.valueOf(distance))));
        }
    }

    private void ensureCorpseIntegrity() {
        if (corpsesById.isEmpty()) return;
        List<CorpseRecord> snapshot = new ArrayList<CorpseRecord>(corpsesById.values());
        for (CorpseRecord record : snapshot) {
            World world = Bukkit.getWorld(record.world());
            if (world == null) continue;
            Block block = world.getBlockAt(record.x(), record.y(), record.z());
            boolean blockBroken = !isCorpseMaterial(block.getType());
            boolean hologramMissing = record.hologramUuid() == null || EntityCompat.getEntity(record.hologramUuid()) == null;
            if (!blockBroken) {
                prepareCorpseBlock(block);
            }
            if (!blockBroken && !hologramMissing) {
                continue;
            }

            OfflinePlayer owner = Bukkit.getOfflinePlayer(record.owner());
            String ownerName = owner != null && owner.getName() != null ? owner.getName() : "Player";
            Location safe = findCorpseLocation(new Location(world, record.x(), record.y(), record.z()));
            if (safe == null) {
                safe = block.getLocation();
            }
            if (record.hologramUuid() != null) {
                Entity existing = EntityCompat.getEntity(record.hologramUuid());
                if (existing != null) existing.remove();
            }

            CorpseRecord rebuilt = createCorpseRecord(record.id(), record.owner(), ownerName, safe, record.items(), record.totalExp(), record.createdAt());
            replaceCorpse(record, rebuilt);
        }
    }

    private boolean isCorpseMaterial(Material material) {
        return material == HeadCompat.playerHeadMaterial() || material == HeadCompat.playerWallHeadMaterial();
    }

    private String readCorpseId(ItemMeta meta) {
        if (meta == null || !meta.hasLore() || meta.getLore() == null) return null;
        for (String line : meta.getLore()) {
            String stripped = org.bukkit.ChatColor.stripColor(line);
            if (stripped != null && stripped.startsWith("YJCORE_CORPSE:")) {
                return stripped.substring("YJCORE_CORPSE:".length());
            }
        }
        return null;
    }

    private String resolveDirection(Player player, Location from, Location to) {
        Vector facing = from.getDirection().setY(0);
        if (facing.lengthSquared() < 0.0001) facing = new Vector(0, 0, 1);
        facing.normalize();
        Vector toTarget = to.toVector().subtract(from.toVector()).setY(0);
        String horizontal;
        if (toTarget.lengthSquared() < 0.0001) {
            horizontal = tr(player, "death.direction.here");
        } else {
            toTarget.normalize();
            double dot = facing.dot(toTarget);
            double crossY = facing.getCrossProduct(toTarget).getY();
            if (dot > 0.7) horizontal = tr(player, "death.direction.front");
            else if (dot < -0.7) horizontal = tr(player, "death.direction.back");
            else horizontal = crossY > 0 ? tr(player, "death.direction.left") : tr(player, "death.direction.right");
        }
        double dy = to.getY() - from.getY();
        if (dy > 2) return horizontal + "/" + tr(player, "death.direction.up");
        if (dy < -2) return horizontal + "/" + tr(player, "death.direction.down");
        return horizontal;
    }

    private CorpseRecord latestCorpseFor(UUID owner) {
        String corpseId = latestCorpseIdByOwner.get(owner);
        if (corpseId != null) {
            CorpseRecord direct = corpsesById.get(corpseId);
            if (direct != null) {
                return direct;
            }
        }
        rebuildLatestCorpseIndex();
        corpseId = latestCorpseIdByOwner.get(owner);
        return corpseId == null ? null : corpsesById.get(corpseId);
    }

    private boolean teleportToCorpse(Player player, CorpseRecord record) {
        if (record == null) return false;
        World world = Bukkit.getWorld(record.world());
        if (world == null) return false;
        Location target = new Location(world, record.x() + 0.5, record.y() + 1.0, record.z() + 0.5);
        return player.teleport(target);
    }

    private String tr(Player player, String key) {
        return YJCorePlugin.get().lang().tr(player.getUniqueId(), key);
    }

    private boolean hasChanceOverride(String rankId) {
        return config.contains("settings." + rankId + ".chance");
    }

    private boolean hasMaxOverride(String rankId) {
        return config.contains("settings." + rankId + ".max");
    }

    private void clearChanceOverride(String rankId) {
        config.set("settings." + rankId + ".chance", null);
        saveYaml(config, configFile);
    }

    private void clearMaxOverride(String rankId) {
        config.set("settings." + rankId + ".max", null);
        saveYaml(config, configFile);
    }

    private void clearRankOverrides(String rankId) {
        config.set("settings." + rankId, null);
        saveYaml(config, configFile);
    }

    private void openRanksGui(Player player) {
        RankModule rank = rankModule();
        if (rank == null) {
            Msg.send(player, "general.rank-module-not-ready");
            return;
        }
        List<RankModule.RankDef> defs = new ArrayList<RankModule.RankDef>(rank.getRanks());
        int size = Math.max(18, ((defs.size() + 8) / 9) * 9 + 9);
        Inventory inv = TextCompat.createInventory(new RankListHolder(), size, GUI_RANKS);
        int slot = 0;
        for (RankModule.RankDef def : defs) {
            boolean override = hasChanceOverride(def.id()) || hasMaxOverride(def.id());
            ItemStack item = HeadCompat.createPlayerHeadItem(def.id(), null);
            ItemMeta meta = item.getItemMeta();
            TextCompat.setDisplayName(meta, def.displayName());
            TextCompat.setLore(meta, Arrays.asList(
                    "&7Rank: &f" + def.id(),
                    "&7Chance: &a" + getChanceForRank(def.id()),
                    "&7Max Corpses: &e" + getMaxForRank(def.id()),
                    override ? "&aCustom corpse settings are active" : "&7Using default corpse settings",
                    "&aRight click: edit settings",
                    "&cLeft click: remove custom settings"
            ));
            GuiCompat.applyGlow(meta, override);
            item.setItemMeta(meta);
            inv.setItem(slot++, item);
        }
        inv.setItem(size - 5, GuiCompat.backItem("&7Close this menu"));
        player.openInventory(inv);
    }

    private void openRankSettingsGui(Player player, String rankId) {
        boolean chanceOverride = hasChanceOverride(rankId);
        boolean maxOverride = hasMaxOverride(rankId);
        Inventory inv = TextCompat.createInventory(new RankSettingsHolder(rankId), 9, GUI_RANK_PREFIX + rankId);
        inv.setItem(3, GuiCompat.item(MaterialCompat.emerald(), "&aChance", chanceOverride, Arrays.asList(
                "&7Rank: &f" + rankId,
                "&7Current: &a" + getChanceForRank(rankId),
                chanceOverride ? "&aCustom chance is enabled" : "&7Using default chance",
                "&aRight click: enter chance",
                "&cLeft click: remove custom chance"
        )));
        inv.setItem(5, GuiCompat.item(MaterialCompat.chest(), "&6Max Corpses", maxOverride, Arrays.asList(
                "&7Rank: &f" + rankId,
                "&7Current: &e" + getMaxForRank(rankId),
                maxOverride ? "&aCustom max corpses is enabled" : "&7Using default max corpses",
                "&aRight click: enter max corpses",
                "&cLeft click: remove custom max corpses"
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
            if (MaterialCompat.isAirLikeItem(current)) return;
            ItemMeta meta = current.getItemMeta();
            if (meta == null) return;
            String display = TextCompat.getDisplayName(meta);
            RankModule rank = rankModule();
            if (rank == null) return;
            for (RankModule.RankDef def : rank.getRanks()) {
                if (display.equals(Msg.legacyToSection(def.displayName()))) {
                    if (GuiCompat.isEnable(event.getClick())) {
                        openRankSettingsGui(player, def.id());
                    } else if (GuiCompat.isDisable(event.getClick())) {
                        clearRankOverrides(def.id());
                        ActionMessages.reset(player, "death settings for rank " + def.id());
                        openRanksGui(player);
                    }
                    return;
                }
            }
        }
        if (holder instanceof RankSettingsHolder) {
            event.setCancelled(true);
            String rankId = ((RankSettingsHolder) holder).rankId;
            if (event.getSlot() == 8) {
                openRanksGui(player);
                return;
            }
            if (event.getSlot() == 3) {
                if (GuiCompat.isEnable(event.getClick())) {
                    pendingInputs.put(player.getUniqueId(), new PendingInput(rankId, InputType.CHANCE));
                    player.closeInventory();
                    Msg.send(player, "death.admin.chance-input");
                } else if (GuiCompat.isDisable(event.getClick())) {
                    clearChanceOverride(rankId);
                    ActionMessages.removed(player, "corpse chance override for rank " + rankId);
                    openRankSettingsGui(player, rankId);
                }
            } else if (event.getSlot() == 5) {
                if (GuiCompat.isEnable(event.getClick())) {
                    pendingInputs.put(player.getUniqueId(), new PendingInput(rankId, InputType.MAX));
                    player.closeInventory();
                    Msg.send(player, "death.admin.max-input");
                } else if (GuiCompat.isDisable(event.getClick())) {
                    clearMaxOverride(rankId);
                    ActionMessages.removed(player, "max corpses override for rank " + rankId);
                    openRankSettingsGui(player, rankId);
                }
            }
        }
    }

    @EventHandler
    public void onChatInput(AsyncPlayerChatEvent event) {
        PendingInput pending = pendingInputs.get(event.getPlayer().getUniqueId());
        if (pending == null) return;
        event.setCancelled(true);
        String msg = event.getMessage().trim();
        if (msg.equalsIgnoreCase("cancel")) {
            pendingInputs.remove(event.getPlayer().getUniqueId());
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
        pendingInputs.remove(event.getPlayer().getUniqueId());
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (pending.type() == InputType.CHANCE) {
                config.set("settings." + pending.rankId() + ".chance", Math.max(0, Math.min(100, value)));
            } else {
                config.set("settings." + pending.rankId() + ".max", Math.max(0, value));
            }
            saveYaml(config, configFile);
            ActionMessages.saved(event.getPlayer(), "death settings for rank " + pending.rankId());
            openRankSettingsGui(event.getPlayer(), pending.rankId());
        });
    }

    private enum InputType { CHANCE, MAX }
    private static final class PendingInput {
        private final String rankId;
        private final InputType type;
        private PendingInput(String rankId, InputType type) { this.rankId = rankId; this.type = type; }
        public String rankId() { return rankId; }
        public InputType type() { return type; }
    }
    private static final class CorpseRecord {
        private final String id;
        private final UUID owner;
        private final String world;
        private final int x;
        private final int y;
        private final int z;
        private final List<ItemStack> items;
        private final int totalExp;
        private final UUID hologramUuid;
        private final long createdAt;
        private CorpseRecord(String id, UUID owner, String world, int x, int y, int z, List<ItemStack> items, int totalExp, UUID hologramUuid, long createdAt) {
            this.id = id; this.owner = owner; this.world = world; this.x = x; this.y = y; this.z = z; this.items = items; this.totalExp = totalExp; this.hologramUuid = hologramUuid; this.createdAt = createdAt;
        }
        public String id() { return id; }
        public UUID owner() { return owner; }
        public String world() { return world; }
        public int x() { return x; }
        public int y() { return y; }
        public int z() { return z; }
        public List<ItemStack> items() { return items; }
        public int totalExp() { return totalExp; }
        public UUID hologramUuid() { return hologramUuid; }
        public long createdAt() { return createdAt; }
    }

    private static final class RankListHolder implements InventoryHolder {
        public Inventory getInventory() { return null; }
    }

    private static final class RankSettingsHolder implements InventoryHolder {
        private final String rankId;
        private RankSettingsHolder(String rankId) { this.rankId = rankId; }
        public Inventory getInventory() { return null; }
    }

    private final class DeathCommand implements CommandExecutor {
        @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!(sender instanceof Player)) {
                Msg.send(sender, "general.players-only");
                return true;
            }
            Player player = (Player) sender;

            if (args.length > 0) {
                String sub = args[0].toLowerCase();
                if ("back".equals(sub)) {
                    CorpseRecord record = latestCorpseFor(player.getUniqueId());
                    if (record == null) {
                        Msg.send(player, "death.no-active-corpse");
                        return true;
                    }
                    if (teleportToCorpse(player, record)) {
                        giveCompass(player, record.id());
                        dismissedBackPrompt.remove(player.getUniqueId());
                        TextCompat.sendActionBar(player, YJCorePlugin.get().lang().tr(player.getUniqueId(), "death.back-teleported"));
                        Bukkit.getScheduler().runTask(plugin, () -> tryAutoRecover(player));
                    } else {
                        Msg.send(player, "death.corpse-not-found-world");
                    }
                    return true;
                }
                if ("ignore".equals(sub) || "deny".equals(sub)) {
                    dismissedBackPrompt.add(player.getUniqueId());
                    TextCompat.sendActionBar(player, YJCorePlugin.get().lang().tr(player.getUniqueId(), "death.back-declined"));
                    return true;
                }
            }

            if (!Admins.hasAdmin(sender)) {
                Msg.send(sender, "general.no-permission");
                return true;
            }
            openRanksGui(player);
            return true;
        }
    }
}
