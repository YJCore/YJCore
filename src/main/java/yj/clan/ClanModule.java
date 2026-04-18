package yj.clan;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityCombustByBlockEvent;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.PotionSplashEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import yj.bank.BankModule;
import yj.core.YJCorePlugin;
import yj.core.config.ConfigFiles;
import yj.core.module.AbstractModule;
import yj.core.compat.MaterialCompat;
import yj.core.compat.TextCompat;
import yj.core.storage.SqliteYamlDocument;
import yj.core.util.Msg;
import yj.rank.RankModule;

import java.io.File;
import java.io.IOException;
import java.util.*;

@SuppressWarnings("deprecation")
public final class ClanModule extends AbstractModule implements Listener {
    private File dataFile;
    private YamlConfiguration data;
    private SqliteYamlDocument dataStore;
    private File pendingFile;
    private YamlConfiguration pending;
    private SqliteYamlDocument pendingStore;
    private File chatFile;
    private YamlConfiguration chatCfg;
    private SqliteYamlDocument chatStore;
    private File hazardsFile;
    private YamlConfiguration hazards;
    private SqliteYamlDocument hazardsStore;
    private int maxMembers;
    private long creationCost;
    private boolean protectFriendlyFire;
    private boolean protectTnt;
    private boolean protectFire;
    private boolean protectArrows;
    private boolean protectPoison;
    private boolean protectSplash;
    private final Set<String> temporarilyClearedCobwebs = new HashSet<>();
    private final Map<UUID, String> memberClanCache = new HashMap<UUID, String>();
    private boolean hazardsDirty;
    private BukkitTask truceCleanupTask;
    private BukkitTask hazardsFlushTask;

    public ClanModule(JavaPlugin plugin) {
        super(plugin, "Clan");
    }

    @Override public String id() { return "clan"; }

    @Override protected void onEnable(File folder) {
        File cfg = new File(folder, "config.yml");
        Map<String, Object> defaults = new LinkedHashMap<String, Object>();
        defaults.put("creation-cost", 50000);
        defaults.put("max-members-per-clan", 2);
        defaults.put("protections.friendly-fire", true);
        defaults.put("protections.protect-from-tnt", true);
        defaults.put("protections.protect-from-fire", true);
        defaults.put("protections.protect-from-arrows", true);
        defaults.put("protections.protect-from-poison", true);
        defaults.put("protections.protect-from-splash", true);
        ConfigFiles.ensureDefaults(cfg, defaults);
        YamlConfiguration cfgY = YamlConfiguration.loadConfiguration(cfg);
        maxMembers = cfgY.getInt("max-members-per-clan", 2);
        creationCost = cfgY.getLong("creation-cost", 50000);
        protectFriendlyFire = cfgY.getBoolean("protections.friendly-fire", true);
        protectTnt = cfgY.getBoolean("protections.protect-from-tnt", true);
        protectFire = cfgY.getBoolean("protections.protect-from-fire", true);
        protectArrows = cfgY.getBoolean("protections.protect-from-arrows", true);
        protectPoison = cfgY.getBoolean("protections.protect-from-poison", true);
        protectSplash = cfgY.getBoolean("protections.protect-from-splash", true);

        dataFile = new File(folder, "clans.yml");
        dataStore = new SqliteYamlDocument(plugin, YJCorePlugin.get().storage(), "clan", "clans", 60L);
        data = dataStore.load(dataFile);
        pendingFile = new File(folder, "pending.yml");
        pendingStore = new SqliteYamlDocument(plugin, YJCorePlugin.get().storage(), "clan", "pending", 60L);
        pending = pendingStore.load(pendingFile);
        chatFile = new File(folder, "chat-mode.yml");
        chatStore = new SqliteYamlDocument(plugin, YJCorePlugin.get().storage(), "clan", "chat-mode", 60L);
        chatCfg = chatStore.load(chatFile);
        hazardsFile = new File(folder, "hazards.yml");
        hazardsStore = new SqliteYamlDocument(plugin, YJCorePlugin.get().storage(), "clan", "hazards", 40L);
        hazards = hazardsStore.load(hazardsFile);

        ClanCommand exec = new ClanCommand();
        bindCommand("clan", exec);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        registerAreaEffectCloudCompatListener();
        truceCleanupTask = Bukkit.getScheduler().runTaskTimer(plugin, this::cleanupExpiredTruces, 20L, 20L * 30L);
        hazardsFlushTask = Bukkit.getScheduler().runTaskTimer(plugin, this::flushHazardsIfDirty, 40L, 40L);
        rebuildMemberClanCache();
    }

    @Override
    protected void onDisable() {
        if (truceCleanupTask != null) {
            truceCleanupTask.cancel();
            truceCleanupTask = null;
        }
        if (hazardsFlushTask != null) {
            hazardsFlushTask.cancel();
            hazardsFlushTask = null;
        }
        flushHazardsIfDirty();
        if (dataStore != null && data != null) {
            dataStore.flushNow(data);
        }
        if (pendingStore != null && pending != null) {
            pendingStore.flushNow(pending);
        }
        if (chatStore != null && chatCfg != null) {
            chatStore.flushNow(chatCfg);
        }
        if (hazardsStore != null && hazards != null) {
            hazardsStore.flushNow(hazards);
        }
    }

    private void saveYaml(YamlConfiguration cfg, File file) {
        try {
            cfg.save(file);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private void saveData() {
        dataStore.queueSave(data);
        rebuildMemberClanCache();
    }
    private void savePending() { pendingStore.queueSave(pending); }
    private void saveChatModes() { chatStore.queueSave(chatCfg); }
    private void saveHazards() {
        hazardsDirty = true;
    }

    private void flushHazardsIfDirty() {
        if (!hazardsDirty) {
            return;
        }
        hazardsDirty = false;
        hazardsStore.queueSave(hazards);
    }

    private boolean isProtectedRelation(String sourceClan, String targetClan) {
        return sourceClan != null && targetClan != null && (sourceClan.equalsIgnoreCase(targetClan) || areTruced(sourceClan, targetClan));
    }

    private String locKey(Location location) {
        return location.getWorld().getName() + ":" + location.getBlockX() + ":" + location.getBlockY() + ":" + location.getBlockZ();
    }

    private void setHazard(Block block, String clanId) {
        if (clanId == null || block == null || block.getWorld() == null) return;
        String key = locKey(block.getLocation());
        hazards.set("hazards." + key + ".clan", clanId);
        hazards.set("hazards." + key + ".material", block.getType().name());
        saveHazards();
    }

    private void clearHazard(Block block) {
        if (block == null || block.getWorld() == null) return;
        hazards.set("hazards." + locKey(block.getLocation()), null);
        saveHazards();
    }

    private void rebuildMemberClanCache() {
        memberClanCache.clear();
        ConfigurationSection clans = data.getConfigurationSection("clans");
        if (clans == null) {
            return;
        }
        for (String clanId : clans.getKeys(false)) {
            String leader = data.getString("clans." + clanId + ".leader");
            if (leader != null) {
                try {
                    memberClanCache.put(UUID.fromString(leader), clanId);
                } catch (Exception ignored) {
                }
            }
            for (String raw : data.getStringList("clans." + clanId + ".members")) {
                try {
                    memberClanCache.put(UUID.fromString(raw), clanId);
                } catch (Exception ignored) {
                }
            }
        }
    }

    private String getHazardClan(Block block) {
        if (block == null || block.getWorld() == null) return null;
        return hazards.getString("hazards." + locKey(block.getLocation()) + ".clan");
    }

    private String getHazardMaterial(Block block) {
        if (block == null || block.getWorld() == null) return null;
        return hazards.getString("hazards." + locKey(block.getLocation()) + ".material");
    }

    private boolean isTrackedCobweb(Block block) {
        return "COBWEB".equalsIgnoreCase(getHazardMaterial(block));
    }

    private boolean isTrackedFire(Block block) {
        String material = getHazardMaterial(block);
        return "FIRE".equalsIgnoreCase(material) || "SOUL_FIRE".equalsIgnoreCase(material);
    }

    private boolean isFireMaterial(Material material) {
        return material == Material.FIRE || "SOUL_FIRE".equals(material.name());
    }

    private void temporarilyClearCobweb(Block block) {
        if (block == null || block.getType() != MaterialCompat.cobweb()) return;
        String key = locKey(block.getLocation());
        if (temporarilyClearedCobwebs.contains(key)) return;
        temporarilyClearedCobwebs.add(key);
        safeSetType(block, Material.AIR);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            try {
                if ("COBWEB".equalsIgnoreCase(hazards.getString("hazards." + key + ".material")) && block.getType() == Material.AIR) {
                    safeSetType(block, MaterialCompat.cobweb());
                }
            } finally {
                temporarilyClearedCobwebs.remove(key);
            }
        }, 10L);
    }

    private String nearbyTrackedFireClan(Player player) {
        Location base = player.getLocation();
        Block[] blocks = new Block[] {
                base.getBlock(),
                base.clone().add(0, 1, 0).getBlock(),
                base.clone().add(0, -1, 0).getBlock(),
                base.clone().add(1, 0, 0).getBlock(),
                base.clone().add(-1, 0, 0).getBlock(),
                base.clone().add(0, 0, 1).getBlock(),
                base.clone().add(0, 0, -1).getBlock()
        };
        for (Block block : blocks) {
            if (isTrackedFire(block)) return getHazardClan(block);
        }
        return null;
    }

    public String getClanByMember(UUID uuid) {
        return memberClanCache.get(uuid);
    }

    public String getClanNameOrNa(UUID uuid) {
        String id = getClanByMember(uuid);
        return id == null ? "N/A" : data.getString("clans." + id + ".name", "N/A");
    }

    public String getClanTagOrEmpty(UUID uuid) {
        String id = getClanByMember(uuid);
        return id == null ? "" : data.getString("clans." + id + ".tag", "");
    }

    private boolean isLeader(UUID uuid, String clanId) {
        return uuid.toString().equals(data.getString("clans." + clanId + ".leader"));
    }

    private int memberCount(String clanId) {
        return data.getStringList("clans." + clanId + ".members").size() + 1;
    }

    private String findClanIdByNameOrTag(String input) {
        ConfigurationSection clans = data.getConfigurationSection("clans");
        if (clans == null) return null;
        for (String clanId : clans.getKeys(false)) {
            String name = data.getString("clans." + clanId + ".name", clanId);
            String tag = data.getString("clans." + clanId + ".tag", "");
            if (clanId.equalsIgnoreCase(input) || name.equalsIgnoreCase(input) || tag.equalsIgnoreCase(input)) return clanId;
        }
        return null;
    }

    private java.util.List<String> clanAliases() {
        ConfigurationSection clans = data.getConfigurationSection("clans");
        if (clans == null) return yj.core.compat.Legacy.list();
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        for (String clanId : clans.getKeys(false)) {
            out.add(clanId);
            out.add(data.getString("clans." + clanId + ".name", clanId));
            String tag = data.getString("clans." + clanId + ".tag", "");
            if (!yj.core.compat.Legacy.isBlank(tag)) out.add(tag);
        }
        return out.stream().sorted().collect(java.util.stream.Collectors.toList());
    }

    private List<UUID> getAllMembers(String clanId) {
        List<UUID> out = new ArrayList<>();
        String leader = data.getString("clans." + clanId + ".leader");
        if (leader != null) out.add(UUID.fromString(leader));
        for (String raw : data.getStringList("clans." + clanId + ".members")) {
            try { out.add(UUID.fromString(raw)); } catch (Exception ignored) {}
        }
        return out;
    }

    private Set<UUID> getJoinRequests(String clanId) {
        LinkedHashSet<UUID> out = new LinkedHashSet<>();
        for (String raw : pending.getStringList("join." + clanId)) {
            try { out.add(UUID.fromString(raw)); } catch (Exception ignored) {}
        }
        return out;
    }

    private void setJoinRequests(String clanId, Collection<UUID> requests) {
        List<String> raw = requests.stream().map(UUID::toString).collect(java.util.stream.Collectors.toList());
        if (raw.isEmpty()) pending.set("join." + clanId, null); else pending.set("join." + clanId, raw);
        savePending();
    }

    private String getInviteClan(UUID player) {
        return pending.getString("invites." + player);
    }

    private void setInviteClan(UUID player, String clanId) {
        pending.set("invites." + player, clanId);
        savePending();
    }

    private void clearInvite(UUID player) {
        pending.set("invites." + player, null);
        savePending();
    }

    private String truceKey(String clanA, String clanB) {
        List<String> ids = new ArrayList<>(yj.core.compat.Legacy.list(clanA.toLowerCase(Locale.ROOT), clanB.toLowerCase(Locale.ROOT)));
        Collections.sort(ids);
        return ids.get(0) + "__" + ids.get(1);
    }

    private boolean areTruced(String clanA, String clanB) {
        if (clanA == null || clanB == null || clanA.equalsIgnoreCase(clanB)) return false;
        String key = truceKey(clanA, clanB);
        long expiresAt = data.getLong("truces." + key + ".expires-at", 0L);
        if (expiresAt <= 0L) return false;
        if (System.currentTimeMillis() > expiresAt) {
            endTruceNormally(key);
            return false;
        }
        return true;
    }

    private void endTruceNormally(String key) {
        if (!data.contains("truces." + key)) return;
        BankModule bank = (BankModule) YJCorePlugin.get().modules().get("bank");
        if (bank != null) {
            String leaderA = data.getString("truces." + key + ".leader-a");
            String leaderB = data.getString("truces." + key + ".leader-b");
            long pledge = data.getLong("truces." + key + ".pledge", 0L);
            if (leaderA != null) bank.addBalance(UUID.fromString(leaderA), pledge);
            if (leaderB != null) bank.addBalance(UUID.fromString(leaderB), pledge);
        }
        data.set("truces." + key, null);
        saveData();
    }

    private void cleanupExpiredTruces() {
        ConfigurationSection section = data.getConfigurationSection("truces");
        if (section == null) return;
        for (String key : new ArrayList<>(section.getKeys(false))) {
            long expiresAt = data.getLong("truces." + key + ".expires-at", 0L);
            if (expiresAt > 0L && System.currentTimeMillis() > expiresAt) endTruceNormally(key);
        }
    }

    private long parseDurationMillis(String raw) {
        if (raw == null || raw.length() < 2) return -1L;
        char unit = raw.charAt(raw.length() - 1);
        long value;
        try { value = Long.parseLong(raw.substring(0, raw.length() - 1)); } catch (Exception e) { return -1L; }
        switch (unit) {
            case 's':
            case 'S': return value * 1000L;
            case 'm': return value * 60_000L;
            case 'd':
            case 'D': return value * 86_400_000L;
            case 'w':
            case 'W': return value * 7L * 86_400_000L;
            case 'M': return value * 30L * 86_400_000L;
            default: return -1L;
        }
    }

    private Player resolvePlayerDamager(Entity entity) {
        if (entity instanceof Player) return (Player) entity;
        if (entity instanceof Projectile) {
            Projectile projectile = (Projectile) entity;
            if (projectile.getShooter() instanceof Player) return (Player) projectile.getShooter();
        }
        if (entity instanceof TNTPrimed) {
            TNTPrimed primed = (TNTPrimed) entity;
            if (primed.getSource() instanceof Player) return (Player) primed.getSource();
        }
        return null;
    }

    @EventHandler(ignoreCancelled = true)
    public void onFriendlyFire(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player)) return;
        Player victim = (Player) event.getEntity();
        Player attacker = resolvePlayerDamager(event.getDamager());
        if (attacker == null) return;
        String victimClan = getClanByMember(victim.getUniqueId());
        String attackerClan = getClanByMember(attacker.getUniqueId());
        if (!isProtectedRelation(attackerClan, victimClan)) return;

        if (event.getDamager() instanceof TNTPrimed) {
            if (protectTnt) event.setCancelled(true);
            return;
        }
        if (event.getDamager() instanceof Projectile) {
            if (protectArrows || protectFriendlyFire) event.setCancelled(true);
            return;
        }
        if (protectFriendlyFire) event.setCancelled(true);
    }

    private void registerAreaEffectCloudCompatListener() {
        try {
            final Class<?> eventClass = Class.forName("org.bukkit.event.entity.AreaEffectCloudApplyEvent");
            org.bukkit.plugin.EventExecutor executor = new org.bukkit.plugin.EventExecutor() {
                public void execute(org.bukkit.event.Listener listener, org.bukkit.event.Event event) {
                    if (eventClass.isInstance(event)) {
                        handleAreaEffectCloudCompat(event);
                    }
                }
            };
            plugin.getServer().getPluginManager().registerEvent((Class<? extends org.bukkit.event.Event>) eventClass, this,
                    org.bukkit.event.EventPriority.NORMAL, executor, plugin, true);
        } catch (Throwable ignored) {
        }
    }

    private void handleAreaEffectCloudCompat(org.bukkit.event.Event genericEvent) {
        if (!protectPoison && !protectSplash) return;
        try {
            Object cloud = genericEvent.getClass().getMethod("getEntity").invoke(genericEvent);
            if (cloud == null) return;
            Object source = cloud.getClass().getMethod("getSource").invoke(cloud);
            if (!(source instanceof Player)) return;
            Player thrower = (Player) source;
            String throwerClan = getClanByMember(thrower.getUniqueId());
            if (throwerClan == null) return;
            java.util.List affected = (java.util.List) genericEvent.getClass().getMethod("getAffectedEntities").invoke(genericEvent);
            java.util.Iterator it = affected.iterator();
            while (it.hasNext()) {
                Object entity = it.next();
                if (entity instanceof Player) {
                    Player player = (Player) entity;
                    if (isProtectedRelation(throwerClan, getClanByMember(player.getUniqueId()))) {
                        it.remove();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPotionSplash(PotionSplashEvent event) {
        if (!(event.getEntity().getShooter() instanceof Player)) return;
        Player thrower = (Player) event.getEntity().getShooter();
        if (!protectPoison && !protectSplash) return;
        String throwerClan = getClanByMember(thrower.getUniqueId());
        if (throwerClan == null) return;
        boolean harmful = false;
        for (org.bukkit.potion.PotionEffect effect : event.getPotion().getEffects()) {
            String name = effect.getType().getName();
            if ("HARM".equals(name) || "POISON".equals(name) || "WITHER".equals(name) || "SLOW".equals(name)
                    || "SLOW_DIGGING".equals(name) || "WEAKNESS".equals(name) || "BLINDNESS".equals(name)
                    || "CONFUSION".equals(name) || "HUNGER".equals(name)) {
                harmful = true;
                break;
            }
        }
        if (!harmful) return;
        for (org.bukkit.entity.LivingEntity hit : event.getAffectedEntities()) {
            if (!(hit instanceof Player)) continue;
            Player player = (Player) hit;
            String targetClan = getClanByMember(player.getUniqueId());
            if (isProtectedRelation(throwerClan, targetClan)) {
                event.setIntensity(player, 0.0D);
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onCombustByBlock(EntityCombustByBlockEvent event) {
        if (!(event.getEntity() instanceof Player) || !protectFire) return;
        Player player = (Player) event.getEntity();
        String playerClan = getClanByMember(player.getUniqueId());
        if (playerClan == null) return;
        String ownerClan = getHazardClan(event.getCombuster());
        if (isProtectedRelation(ownerClan, playerClan)) {
            player.setFireTicks(0);
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onCombust(EntityCombustEvent event) {
        if (!(event.getEntity() instanceof Player) || !protectFire) return;
        Player player = (Player) event.getEntity();
        String playerClan = getClanByMember(player.getUniqueId());
        if (playerClan == null) return;
        String ownerClan = nearbyTrackedFireClan(player);
        if (isProtectedRelation(ownerClan, playerClan)) {
            player.setFireTicks(0);
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onFireDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player) || !protectFire) return;
        Player player = (Player) event.getEntity();
        if (event.getCause() != EntityDamageEvent.DamageCause.FIRE
                && event.getCause() != EntityDamageEvent.DamageCause.FIRE_TICK
                && event.getCause() != EntityDamageEvent.DamageCause.LAVA) return;
        String playerClan = getClanByMember(player.getUniqueId());
        if (playerClan == null) return;
        String ownerClan = nearbyTrackedFireClan(player);
        if (isProtectedRelation(ownerClan, playerClan)) {
            player.setFireTicks(0);
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onHazardPlace(BlockPlaceEvent event) {
        String clan = getClanByMember(event.getPlayer().getUniqueId());
        if (clan == null) return;
        Material type = event.getBlockPlaced().getType();
        if (type == MaterialCompat.cobweb() || type == Material.TNT) {
            setHazard(event.getBlockPlaced(), clan);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onHazardIgnite(BlockIgniteEvent event) {
        if (!(event.getPlayer() instanceof Player)) return;
        Player player = event.getPlayer();
        String clan = getClanByMember(player.getUniqueId());
        if (clan == null) return;
        if (event.getCause() == BlockIgniteEvent.IgniteCause.FLINT_AND_STEEL || event.getCause() == BlockIgniteEvent.IgniteCause.FIREBALL) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                Material type = event.getBlock().getType();
                if (isFireMaterial(type)) setHazard(event.getBlock(), clan);
            });
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onHazardBreak(BlockBreakEvent event) {
        clearHazard(event.getBlock());
    }

    @EventHandler(ignoreCancelled = true)
    public void onHazardBurn(BlockBurnEvent event) {
        clearHazard(event.getBlock());
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        for (Block block : event.blockList()) clearHazard(block);
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        for (Block block : event.blockList()) clearHazard(block);
    }

    @EventHandler(ignoreCancelled = true)
    public void onCobwebMove(PlayerMoveEvent event) {
        if (event.getTo() == null) return;
        if (event.getFrom().getBlockX() == event.getTo().getBlockX()
                && event.getFrom().getBlockY() == event.getTo().getBlockY()
                && event.getFrom().getBlockZ() == event.getTo().getBlockZ()) {
            return;
        }
        Player player = event.getPlayer();
        String playerClan = getClanByMember(player.getUniqueId());
        if (playerClan == null) return;
        String fireOwnerClan = nearbyTrackedFireClan(player);
        if (isProtectedRelation(fireOwnerClan, playerClan) && player.getFireTicks() > 0) {
            player.setFireTicks(0);
        }
        Block feet = player.getLocation().getBlock();
        Block head = player.getLocation().add(0, 1, 0).getBlock();
        for (Block block : new Block[] { feet, head }) {
            if (block.getType() == MaterialCompat.cobweb() && isTrackedCobweb(block)) {
                String ownerClan = getHazardClan(block);
                if (isProtectedRelation(ownerClan, playerClan)) {
                    temporarilyClearCobweb(block);
                }
            }
        }
    }


    private void safeSetType(Block block, Material material) {
        try {
            block.getClass().getMethod("setType", Material.class, boolean.class).invoke(block, material, Boolean.FALSE);
        } catch (Throwable ignored) {
            block.setType(material);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onClanChat(AsyncPlayerChatEvent event) {
        Player player = event.getPlayer();
        if (!chatCfg.getBoolean(player.getUniqueId().toString(), false)) return;
        String clanId = getClanByMember(player.getUniqueId());
        if (clanId == null) {
            chatCfg.set(player.getUniqueId().toString(), false);
            saveChatModes();
            return;
        }
        event.setCancelled(true);
        String format = YJCorePlugin.get().lang().tr(player.getUniqueId(), "clan.chat-format", yj.core.compat.Legacy.map("player", coloredClanChatName(player), "message", event.getMessage()));
        String message = Msg.color(format);
        for (UUID memberId : getAllMembers(clanId)) {
            Player member = Bukkit.getPlayer(memberId);
            if (member != null) member.sendMessage(message);
        }
    }

    private String coloredClanChatName(Player player) {
        RankModule rank = (RankModule) YJCorePlugin.get().modules().get("rank");
        return rank == null ? player.getName() : rank.getColoredPlayerName(player);
    }

    private static final class PendingTruce {
        private final String sourceClan;
        private final String targetClan;
        private final UUID sourceLeader;
        private final long durationMs;
        private final long pledge;
        private PendingTruce(String sourceClan, String targetClan, UUID sourceLeader, long durationMs, long pledge) {
            this.sourceClan = sourceClan; this.targetClan = targetClan; this.sourceLeader = sourceLeader; this.durationMs = durationMs; this.pledge = pledge;
        }
        public String sourceClan() { return sourceClan; }
        public String targetClan() { return targetClan; }
        public UUID sourceLeader() { return sourceLeader; }
        public long durationMs() { return durationMs; }
        public long pledge() { return pledge; }
    }

    private PendingTruce getPendingTruceForTarget(String targetClan) {
        String path = "pending-truces." + targetClan.toLowerCase(Locale.ROOT);
        if (!pending.contains(path)) return null;
        String sourceClan = pending.getString(path + ".source-clan");
        String target = pending.getString(path + ".target-clan");
        String leader = pending.getString(path + ".source-leader");
        long durationMs = pending.getLong(path + ".duration-ms", -1L);
        long pledge = pending.getLong(path + ".pledge", 0L);
        if (sourceClan == null || target == null || leader == null || durationMs <= 0L) return null;
        return new PendingTruce(sourceClan, target, UUID.fromString(leader), durationMs, pledge);
    }

    private void setPendingTruce(PendingTruce truce) {
        String path = "pending-truces." + truce.targetClan().toLowerCase(Locale.ROOT);
        pending.set(path + ".source-clan", truce.sourceClan());
        pending.set(path + ".target-clan", truce.targetClan());
        pending.set(path + ".source-leader", truce.sourceLeader().toString());
        pending.set(path + ".duration-ms", truce.durationMs());
        pending.set(path + ".pledge", truce.pledge());
        savePending();
    }

    private void clearPendingTruce(String targetClan) {
        pending.set("pending-truces." + targetClan.toLowerCase(Locale.ROOT), null);
        savePending();
    }

    private void sendLeaderJoinRequestButtons(Player leader, String requesterName) {
        TextCompat.sendClickablePair(leader, null,
                YJCorePlugin.get().lang().tr(leader.getUniqueId(), "clan.requests.accept-button"),
                "/clan accept " + requesterName,
                YJCorePlugin.get().lang().tr(leader.getUniqueId(), "clan.requests.deny-button"),
                "/clan deny " + requesterName);
    }

    private void notifyAllPendingFull(String clanId) {
        Set<UUID> requests = getJoinRequests(clanId);
        for (UUID uuid : requests) {
            Player req = Bukkit.getPlayer(uuid);
            if (req != null) Msg.send(req, "clan.clan-full");
        }
        setJoinRequests(clanId, yj.core.compat.Legacy.list());
    }

    private String offlineName(UUID uuid) {
        OfflinePlayer op = Bukkit.getOfflinePlayer(uuid);
        return op.getName() == null ? uuid.toString() : op.getName();
    }

    private UUID resolveRequestedPlayer(String clanId, String inputName) {
        for (UUID uuid : getJoinRequests(clanId)) {
            if (offlineName(uuid).equalsIgnoreCase(inputName)) return uuid;
        }
        return null;
    }

    private UUID resolveClanMember(String clanId, String inputName) {
        for (UUID uuid : getAllMembers(clanId)) {
            if (offlineName(uuid).equalsIgnoreCase(inputName)) return uuid;
        }
        return null;
    }

    private final class ClanCommand implements TabExecutor {
        @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!(sender instanceof Player)) { Msg.send(sender, "general.players-only"); return true; }
            Player player = (Player) sender;
            if (args.length == 0) {
                Msg.send(player, "clan.usage");
                return true;
            }
            String sub = args[0].toLowerCase(Locale.ROOT);
            if ("create".equals(sub)) {

                    if (args.length < 3) return true;
                    if (getClanByMember(player.getUniqueId()) != null) { Msg.send(player, "clan.already-in-clan"); return true; }
                    String clanId = args[1].toLowerCase(Locale.ROOT);
                    if (data.contains("clans." + clanId)) { Msg.send(player, "clan.clan-exists"); return true; }
                    BankModule bank = (BankModule) YJCorePlugin.get().modules().get("bank");
                    if (bank != null && !bank.removeBalance(player.getUniqueId(), creationCost)) { Msg.send(player, "clan.create-no-money"); return true; }
                    data.set("clans." + clanId + ".name", args[1]);
                    data.set("clans." + clanId + ".tag", args[2]);
                    data.set("clans." + clanId + ".leader", player.getUniqueId().toString());
                    data.set("clans." + clanId + ".members", new ArrayList<String>());
                    saveData();
                    Msg.send(player, "clan.created", yj.core.compat.Legacy.map("clan", args[1]));
                    return true;
            }
            else if ("invite".equals(sub)) {

                    if (args.length < 2) return true;
                    String clan = getClanByMember(player.getUniqueId());
                    if (clan == null || !isLeader(player.getUniqueId(), clan)) { Msg.send(player, "general.no-permission"); return true; }
                    if (memberCount(clan) >= maxMembers) { Msg.send(player, "clan.clan-full"); return true; }
                    Player target = Bukkit.getPlayerExact(args[1]);
                    if (target == null) { Msg.send(player, "general.player-not-found"); return true; }
                    if (getClanByMember(target.getUniqueId()) != null) { Msg.send(player, "clan.already-has-clan"); return true; }
                    setInviteClan(target.getUniqueId(), clan);
                    Msg.send(player, "clan.invite-sent", yj.core.compat.Legacy.map("player", target.getName()));
                    Msg.send(target, "clan.invite-received", yj.core.compat.Legacy.map("clan", data.getString("clans." + clan + ".name", clan)));
                    TextCompat.sendClickablePair(target, null,
                            YJCorePlugin.get().lang().tr(target.getUniqueId(), "clan.requests.accept-button"),
                            "/clan join " + clan,
                            YJCorePlugin.get().lang().tr(target.getUniqueId(), "clan.requests.deny-button"),
                            "/clan invitedeny");
                    return true;
            }
            else if ("invitedeny".equals(sub)) {

                    if (getInviteClan(player.getUniqueId()) != null) {
                        clearInvite(player.getUniqueId());
                        Msg.send(player, "clan.request-denied");
                    }
                    return true;
            }
            else if ("join".equals(sub)) {

                    if (args.length < 2) return true;
                    if (getClanByMember(player.getUniqueId()) != null) { Msg.send(player, "clan.already-in-clan"); return true; }
                    String targetClan = findClanIdByNameOrTag(args[1]);
                    if (targetClan == null || !data.contains("clans." + targetClan)) { Msg.send(player, "clan.clan-not-found"); return true; }
                    String inviteClan = getInviteClan(player.getUniqueId());
                    if (inviteClan != null && inviteClan.equalsIgnoreCase(targetClan)) {
                        if (memberCount(targetClan) >= maxMembers) { clearInvite(player.getUniqueId()); Msg.send(player, "clan.clan-full"); return true; }
                        List<String> members = new ArrayList<>(data.getStringList("clans." + targetClan + ".members"));
                        if (!members.contains(player.getUniqueId().toString())) members.add(player.getUniqueId().toString());
                        data.set("clans." + targetClan + ".members", members);
                        saveData();
                        clearInvite(player.getUniqueId());
                        Msg.send(player, "clan.request-accepted");
                        if (memberCount(targetClan) >= maxMembers) notifyAllPendingFull(targetClan);
                        return true;
                    }
                    Set<UUID> requests = getJoinRequests(targetClan);
                    requests.add(player.getUniqueId());
                    setJoinRequests(targetClan, requests);
                    Msg.send(player, "clan.join-request-sent", yj.core.compat.Legacy.map("clan", data.getString("clans." + targetClan + ".name", args[1])));
                    String leaderId = data.getString("clans." + targetClan + ".leader");
                    Player leader = leaderId == null ? null : Bukkit.getPlayer(UUID.fromString(leaderId));
                    if (leader != null) {
                        leader.sendMessage(Msg.color(YJCorePlugin.get().lang().tr(leader.getUniqueId(), "clan.requests.received", yj.core.compat.Legacy.map("player", player.getName()))));
                        sendLeaderJoinRequestButtons(leader, player.getName());
                    }
                    return true;
            }
            else if ("requests".equals(sub)) {

                    String clan = getClanByMember(player.getUniqueId());
                    if (clan == null || !isLeader(player.getUniqueId(), clan)) { Msg.send(player, "general.no-permission"); return true; }
                    Set<UUID> requests = getJoinRequests(clan);
                    Msg.send(player, "clan.requests.list-header");
                    if (requests.isEmpty()) {
                        Msg.send(player, "clan.requests.none");
                        return true;
                    }
                    for (UUID uuid : requests) {
                        String name = offlineName(uuid);
                        TextCompat.sendClickablePair(player, "&e" + name + " &7-",
                                YJCorePlugin.get().lang().tr(player.getUniqueId(), "clan.requests.accept-button"),
                                "/clan accept " + name,
                                YJCorePlugin.get().lang().tr(player.getUniqueId(), "clan.requests.deny-button"),
                                "/clan deny " + name);
                    }
                    return true;
            }
            else if ("accept".equals(sub)) {

                    if (args.length < 2) return true;
                    String clan = getClanByMember(player.getUniqueId());
                    if (clan == null || !isLeader(player.getUniqueId(), clan)) { Msg.send(player, "general.no-permission"); return true; }
                    UUID targetId = resolveRequestedPlayer(clan, args[1]);
                    if (targetId == null) { Msg.send(player, "general.player-not-found"); return true; }
                    Set<UUID> requests = getJoinRequests(clan);
                    if (!requests.contains(targetId)) return true;
                    if (memberCount(clan) >= maxMembers) {
                        notifyAllPendingFull(clan);
                        return true;
                    }
                    List<String> members = new ArrayList<>(data.getStringList("clans." + clan + ".members"));
                    if (!members.contains(targetId.toString())) members.add(targetId.toString());
                    data.set("clans." + clan + ".members", members);
                    saveData();
                    requests.remove(targetId);
                    setJoinRequests(clan, requests);
                    clearInvite(targetId);
                    Player target = Bukkit.getPlayer(targetId);
                    if (target != null) Msg.send(target, "clan.request-accepted");
                    if (memberCount(clan) >= maxMembers) notifyAllPendingFull(clan);
                    return true;
            }
            else if ("deny".equals(sub)) {

                    if (args.length < 2) return true;
                    String clan = getClanByMember(player.getUniqueId());
                    if (clan == null || !isLeader(player.getUniqueId(), clan)) { Msg.send(player, "general.no-permission"); return true; }
                    UUID targetId = resolveRequestedPlayer(clan, args[1]);
                    if (targetId == null) { Msg.send(player, "general.player-not-found"); return true; }
                    Player target = Bukkit.getPlayer(targetId);
                    if (target != null) Msg.send(target, "clan.request-denied");
                    Set<UUID> requests = getJoinRequests(clan);
                    requests.remove(targetId);
                    setJoinRequests(clan, requests);
                    clearInvite(targetId);
                    return true;
            }
            else if ("leave".equals(sub)) {

                    String clan = getClanByMember(player.getUniqueId());
                    if (clan == null) { Msg.send(player, "clan.no-clan"); return true; }
                    if (isLeader(player.getUniqueId(), clan)) { Msg.send(player, "clan.use-disband-as-leader"); return true; }
                    List<String> members = new ArrayList<>(data.getStringList("clans." + clan + ".members"));
                    members.remove(player.getUniqueId().toString());
                    data.set("clans." + clan + ".members", members);
                    saveData();
                    Msg.send(player, "clan.left");
                    return true;
            }
            else if ("kick".equals(sub)) {

                    if (args.length < 2) return true;
                    String clan = getClanByMember(player.getUniqueId());
                    if (clan == null || !isLeader(player.getUniqueId(), clan)) { Msg.send(player, "general.no-permission"); return true; }
                    UUID targetId = resolveClanMember(clan, args[1]);
                    if (targetId == null || targetId.equals(player.getUniqueId())) { Msg.send(player, "general.player-not-found"); return true; }
                    List<String> members = new ArrayList<>(data.getStringList("clans." + clan + ".members"));
                    if (members.remove(targetId.toString())) {
                        data.set("clans." + clan + ".members", members);
                        saveData();
                        Player target = Bukkit.getPlayer(targetId);
                        if (target != null) Msg.send(target, "clan.kicked");
                    }
                    return true;
            }
            else if ("disband".equals(sub)) {

                    String clan = getClanByMember(player.getUniqueId());
                    if (clan == null || !isLeader(player.getUniqueId(), clan)) { Msg.send(player, "general.no-permission"); return true; }
                    data.set("clans." + clan, null);
                    saveData();
                    pending.set("join." + clan, null);
                    clearPendingTruce(clan);
                    savePending();
                    Msg.send(player, "clan.disbanded");
                    return true;
            }
            else if ("chat".equals(sub)) {

                    String clan = getClanByMember(player.getUniqueId());
                    if (clan == null) { Msg.send(player, "clan.no-clan"); return true; }
                    if (args.length >= 2 && args[1].equalsIgnoreCase("on")) {
                        chatCfg.set(player.getUniqueId().toString(), true);
                        saveChatModes();
                        Msg.send(player, "clan.chat-enabled");
                        return true;
                    }
                    if (args.length >= 2 && args[1].equalsIgnoreCase("off")) {
                        chatCfg.set(player.getUniqueId().toString(), false);
                        saveChatModes();
                        Msg.send(player, "clan.chat-disabled");
                        return true;
                    }
                    if (args.length >= 2) {
                        String messageText = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
                        String format = YJCorePlugin.get().lang().tr(player.getUniqueId(), "clan.chat-format", yj.core.compat.Legacy.map("player", coloredClanChatName(player), "message", messageText));
                        String message = Msg.color(format);
                        for (UUID memberId : getAllMembers(clan)) {
                            Player member = Bukkit.getPlayer(memberId);
                            if (member != null) member.sendMessage(message);
                        }
                    }
                    return true;
            }
            else if ("truce".equals(sub)) {

                    String sourceClan = getClanByMember(player.getUniqueId());
                    if (sourceClan == null || !isLeader(player.getUniqueId(), sourceClan)) { Msg.send(player, "general.no-permission"); return true; }
                    if (args.length >= 2 && args[1].equalsIgnoreCase("accept")) {
                        PendingTruce pendingTruce = getPendingTruceForTarget(sourceClan);
                        if (pendingTruce == null) return true;
                        BankModule bank = (BankModule) YJCorePlugin.get().modules().get("bank");
                        String targetLeaderRaw = data.getString("clans." + sourceClan + ".leader");
                        if (bank == null || targetLeaderRaw == null) return true;
                        UUID targetLeader = UUID.fromString(targetLeaderRaw);
                        if (!bank.removeBalance(pendingTruce.sourceLeader(), pendingTruce.pledge()) || !bank.removeBalance(targetLeader, pendingTruce.pledge())) {
                            Player sourceLeader = Bukkit.getPlayer(pendingTruce.sourceLeader());
                            if (sourceLeader != null) Msg.send(sourceLeader, "clan.truce.not-enough-money");
                            Msg.send(player, "clan.truce.not-enough-money");
                            return true;
                        }
                        String key = truceKey(pendingTruce.sourceClan(), pendingTruce.targetClan());
                        data.set("truces." + key + ".clan-a", pendingTruce.sourceClan());
                        data.set("truces." + key + ".clan-b", pendingTruce.targetClan());
                        data.set("truces." + key + ".leader-a", pendingTruce.sourceLeader().toString());
                        data.set("truces." + key + ".leader-b", targetLeader.toString());
                        data.set("truces." + key + ".pledge", pendingTruce.pledge());
                        data.set("truces." + key + ".expires-at", System.currentTimeMillis() + pendingTruce.durationMs());
                        saveData();
                        clearPendingTruce(sourceClan);
                        Msg.send(player, "clan.truce.accepted");
                        Player sourceLeader = Bukkit.getPlayer(pendingTruce.sourceLeader());
                        if (sourceLeader != null) Msg.send(sourceLeader, "clan.truce.accepted");
                        return true;
                    }
                    if (args.length >= 2 && args[1].equalsIgnoreCase("deny")) {
                        PendingTruce pendingTruce = getPendingTruceForTarget(sourceClan);
                        if (pendingTruce == null) return true;
                        clearPendingTruce(sourceClan);
                        Msg.send(player, "clan.truce.denied");
                        Player sourceLeader = Bukkit.getPlayer(pendingTruce.sourceLeader());
                        if (sourceLeader != null) Msg.send(sourceLeader, "clan.truce.denied");
                        return true;
                    }
                    if (args.length >= 2 && args[1].equalsIgnoreCase("cancel")) {
                        ConfigurationSection truces = data.getConfigurationSection("truces");
                        if (truces == null) return true;
                        for (String key : truces.getKeys(false)) {
                            String clanA = data.getString("truces." + key + ".clan-a");
                            String clanB = data.getString("truces." + key + ".clan-b");
                            if (!sourceClan.equals(clanA) && !sourceClan.equals(clanB)) continue;
                            UUID leaderA = UUID.fromString(Objects.requireNonNull(data.getString("truces." + key + ".leader-a")));
                            UUID leaderB = UUID.fromString(Objects.requireNonNull(data.getString("truces." + key + ".leader-b")));
                            long pledge = data.getLong("truces." + key + ".pledge", 0L);
                            BankModule bank = (BankModule) YJCorePlugin.get().modules().get("bank");
                            if (bank != null) {
                                UUID winner = player.getUniqueId().equals(leaderA) ? leaderB : leaderA;
                                bank.addBalance(winner, pledge * 2L);
                            }
                            data.set("truces." + key, null);
                            saveData();
                            Msg.send(player, "clan.truce.cancelled");
                            return true;
                        }
                        return true;
                    }
                    if (args.length < 4) return true;
                    String targetClan = findClanIdByNameOrTag(args[1]);
                    if (targetClan == null || targetClan.equalsIgnoreCase(sourceClan)) return true;
                    long durationMs = parseDurationMillis(args[2]);
                    if (durationMs <= 0L) return true;
                    long amount;
                    try { amount = Long.parseLong(args[3]); } catch (Exception e) { return true; }
                    setPendingTruce(new PendingTruce(sourceClan, targetClan, player.getUniqueId(), durationMs, amount));
                    Msg.send(player, "clan.truce.request-sent", yj.core.compat.Legacy.map("clan", data.getString("clans." + targetClan + ".name", targetClan)));
                    String targetLeaderRaw = data.getString("clans." + targetClan + ".leader");
                    Player targetLeader = targetLeaderRaw == null ? null : Bukkit.getPlayer(UUID.fromString(targetLeaderRaw));
                    if (targetLeader != null) {
                        Msg.send(targetLeader, "clan.truce.request-received", yj.core.compat.Legacy.map("clan", data.getString("clans." + sourceClan + ".name", sourceClan), "duration", args[2], "amount", String.valueOf(amount)));
                        TextCompat.sendClickablePair(targetLeader, null,
                                YJCorePlugin.get().lang().tr(targetLeader.getUniqueId(), "clan.requests.accept-button"),
                                "/clan truce accept",
                                YJCorePlugin.get().lang().tr(targetLeader.getUniqueId(), "clan.requests.deny-button"),
                                "/clan truce deny");
                    }
                    return true;
            }
            else if ("info".equals(sub)) {

                    String clan = getClanByMember(player.getUniqueId());
                    if (clan == null) { Msg.send(player, "clan.no-clan"); return true; }
                    Msg.send(player, "clan.info.name", yj.core.compat.Legacy.map("name", data.getString("clans." + clan + ".name"), "tag", data.getString("clans." + clan + ".tag")));
                    Msg.send(player, "clan.info.members", yj.core.compat.Legacy.map("members", String.valueOf(memberCount(clan)), "max", String.valueOf(maxMembers)));
                    return true;
            }
            else {

                    return true;
            }
        }

        @Override
        public java.util.List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
            if (!(sender instanceof Player)) return yj.core.compat.Legacy.list();
            Player player = (Player) sender;
            java.util.List<String> players = org.bukkit.Bukkit.getOnlinePlayers().stream().map(Player::getName).sorted().collect(java.util.stream.Collectors.toList());
            if (args.length == 1) {
                return yj.core.compat.Legacy.list("create","invite","join","accept","deny","requests","leave","kick","disband","info","chat","truce")
                        .stream().filter(s -> s.startsWith(args[0].toLowerCase(java.util.Locale.ROOT))).collect(java.util.stream.Collectors.toList());
            }
            if (args.length == 2) {
                String sub = args[0].toLowerCase(java.util.Locale.ROOT);
                if (yj.core.compat.Legacy.list("invite","accept","deny","kick").contains(sub)) {
                    return players.stream().filter(s -> s.toLowerCase(java.util.Locale.ROOT).startsWith(args[1].toLowerCase(java.util.Locale.ROOT))).collect(java.util.stream.Collectors.toList());
                }
                if (sub.equals("join") || (sub.equals("truce"))) {
                    return clanAliases().stream().filter(s -> s.toLowerCase(java.util.Locale.ROOT).startsWith(args[1].toLowerCase(java.util.Locale.ROOT))).collect(java.util.stream.Collectors.toList());
                }
                if (sub.equals("chat")) {
                    return yj.core.compat.Legacy.list("on","off").stream().filter(s -> s.startsWith(args[1].toLowerCase(java.util.Locale.ROOT))).collect(java.util.stream.Collectors.toList());
                }
            }
            if (args.length == 3 && args[0].equalsIgnoreCase("truce")) {
                return yj.core.compat.Legacy.list("30s","15m","1d","1w","1M").stream().filter(s -> s.toLowerCase(java.util.Locale.ROOT).startsWith(args[2].toLowerCase(java.util.Locale.ROOT))).collect(java.util.stream.Collectors.toList());
            }
            return yj.core.compat.Legacy.list();
        }
    }
}
