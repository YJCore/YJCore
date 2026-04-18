package yj.achievements;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.block.data.Ageable;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityBreedEvent;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import yj.bank.BankModule;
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
import yj.core.util.NumberFormats;
import yj.rank.RankModule;

import java.io.File;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Consumer;

public final class AchievementsModule extends AbstractModule implements Listener {
    private static final List<String> DEFAULT_SUPPORTED_FAMILIES = Arrays.asList("combat", "block", "collection", "damage", "movement", "survival", "farming", "craftingandusage");
    private static final Set<String> LEGACY_STARTER_TYPE_IDS = new LinkedHashSet<String>(Arrays.asList("combat", "block", "collection", "damage", "movement"));
    private static final int GENERATED_ACHIEVEMENT_VERSION = 6;
    private static final int COMPLETION_HISTORY_BACKFILL_VERSION = 1;
    private static final String[] DIFFICULTY_IDS = {"easy", "medium", "hard", "hell"};
    private static final String[] DIFFICULTY_NAMES = {"&aEasy", "&6Medium", "&cHard", "&5Hell"};
    private static final String[] DIFFICULTY_LORES = {
            "&7Starter path with clear goals.",
            "&7Balanced challenge with layered tasks.",
            "&7Demanding chain with tighter margins.",
            "&7Endgame pressure with repeatable prestige."
    };
    private static final String[] DIFFICULTY_ICONS = {"LIME_CANDLE", "GOLDEN_HELMET", "NETHER_BRICK", "CRYING_OBSIDIAN"};
    private static final DateTimeFormatter COMPLETION_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());
    private File typesDir;
    private File achievementsDir;
    private File progressFile;
    private YamlConfiguration progress;
    private SqliteYamlDocument progressStore;
    private File configFile;
    private YamlConfiguration config;
    private BukkitTask progressFlushTask;
    private boolean progressDirty;
    private boolean definitionCacheDirty = true;
    private List<TypeDef> cachedTypes = Collections.emptyList();
    private Map<String, List<AchievementDef>> cachedAchievements = Collections.emptyMap();
    private Map<String, TypeDef> cachedTypeById = Collections.emptyMap();
    private Map<String, AchievementDef> cachedAchievementById = Collections.emptyMap();
    private List<TaskBinding> combatMobKillBindings = Collections.emptyList();
    private List<TaskBinding> combatPlayerKillBindings = Collections.emptyList();
    private List<TaskBinding> blockBreakBindings = Collections.emptyList();
    private List<TaskBinding> pickupBindings = Collections.emptyList();
    private List<TaskBinding> dealDamageBindings = Collections.emptyList();
    private List<TaskBinding> takeDamageBindings = Collections.emptyList();
    private List<TaskBinding> walkDistanceBindings = Collections.emptyList();
    private List<TaskBinding> jumpCountBindings = Collections.emptyList();
    private List<TaskBinding> harvestCropBindings = Collections.emptyList();
    private List<TaskBinding> breedAnimalBindings = Collections.emptyList();
    private List<TaskBinding> craftItemBindings = Collections.emptyList();
    private List<TaskBinding> useItemBindings = Collections.emptyList();
    private List<TaskBinding> playTimeBindings = Collections.emptyList();
    private Map<String, List<TaskBinding>> bindingsByLane = Collections.emptyMap();
    private Map<String, TaskBinding> bindingByRef = Collections.emptyMap();
    private Map<String, List<String>> duplicateTaskConflicts = Collections.emptyMap();
    private Set<String> generationTaskFingerprints = Collections.emptySet();
    private final Map<UUID, Map<String, String>> activeLaneHeadCache = new HashMap<UUID, Map<String, String>>();
    private final Map<UUID, PendingInput> pendingInput = new HashMap<>();
    private final List<Listener> compatListeners = new ArrayList<Listener>();
    private BukkitTask passiveProgressTask;

    public AchievementsModule(JavaPlugin plugin) {
        super(plugin, "Achievements");
    }

    @Override public String id() { return "achievements"; }

    @Override protected void onEnable(File folder) {
        this.configFile = new File(folder, "config.yml");
        this.config = ConfigFiles.ensureDefaults(configFile, defaultConfigValues());
        normalizeStateVisualConfig();
        this.typesDir = new File(folder, "Types");
        this.achievementsDir = new File(folder, "Achievements");
        this.progressFile = new File(folder, "player-progress.yml");
        typesDir.mkdirs(); achievementsDir.mkdirs();
        progressStore = new SqliteYamlDocument(plugin, YJCorePlugin.get().storage(), "achievements", "progress", 40L);
        progress = progressStore.load(progressFile);
        ensureDefaults();
        refreshDefinitionCache(true);
        scheduleProgressFlush();
        schedulePassiveProgress();

        bindCommand("ach", (sender, command, label, args) -> {
            if (!(sender instanceof Player)) {
                Msg.send(sender, "general.players-only");
                return true;
            }
            Player player = (Player) sender;
            if (args.length > 0 && args[0].equalsIgnoreCase("type")) {
                if (!Admins.hasAdmin(player)) {
                    Msg.send(player, "general.no-permission");
                    return true;
                }
                openAdminTypes(player);
                return true;
            }
            openPlayerMain(player);
            return true;
        });

        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        registerPickupCompatListener();
    }

    private Map<String, Object> defaultConfigValues() {
        Map<String, Object> defaults = new LinkedHashMap<String, Object>();
        defaults.put("states.available.material", "THEMATIC");
        defaults.put("states.completed.material", "RED_STAINED_GLASS");
        defaults.put("states.claimable.material", "YELLOW_STAINED_GLASS");
        defaults.put("states.locked.material", "BLACK_STAINED_GLASS");
        return defaults;
    }

    private void normalizeStateVisualConfig() {
        boolean changed = false;
        changed |= normalizeStateMaterial("states.available.material", "LIME_WOOL", "THEMATIC");
        changed |= normalizeStateMaterial("states.completed.material", "RED_WOOL", "RED_STAINED_GLASS");
        changed |= normalizeStateMaterial("states.claimable.material", "EMERALD", "YELLOW_STAINED_GLASS");
        changed |= normalizeStateMaterial("states.locked.material", "BLACK_WOOL", "BLACK_STAINED_GLASS");
        if (changed) {
            saveYaml(config, configFile);
        }
    }

    private boolean normalizeStateMaterial(String path, String legacyValue, String replacement) {
        String current = config.getString(path, replacement);
        if (current == null) {
            config.set(path, replacement);
            return true;
        }
        if (current.equalsIgnoreCase(legacyValue)) {
            config.set(path, replacement);
            return true;
        }
        return false;
    }

    private void ensureDefaults() {
        if (!shouldGenerateStarterPack()) {
            return;
        }
        generateStarterPack();
    }

    private boolean shouldGenerateStarterPack() {
        List<File> typeFiles = yamlFiles(typesDir);
        List<File> achievementFiles = allAchievementFiles();
        if (typeFiles.isEmpty() && achievementFiles.isEmpty()) {
            return true;
        }
        if (typeFiles.isEmpty() || achievementFiles.isEmpty()) {
            return false;
        }
        boolean staleGenerated = false;
        for (File file : typeFiles) {
            YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
            if (!isManagedStarterTypeFile(file, cfg)) {
                return false;
            }
            if (cfg.getInt("generator-version", 0) != GENERATED_ACHIEVEMENT_VERSION) {
                staleGenerated = true;
            }
        }
        for (File file : achievementFiles) {
            YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
            if (!isManagedGeneratedFile(file.getName(), cfg)) {
                return false;
            }
            if (cfg.getInt("generator-version", 0) != GENERATED_ACHIEVEMENT_VERSION) {
                staleGenerated = true;
            }
        }
        return staleGenerated;
    }

    private void generateStarterPack() {
        clearStarterPack();
        for (StarterTypeSpec type : starterTypes()) {
            ensureTypeFile(type);
        }
        for (StarterAchievementSpec achievement : starterAchievements()) {
            createGeneratedAchievement(achievement);
        }
    }

    private void clearStarterPack() {
        for (File file : yamlFiles(typesDir)) {
            YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
            if (isManagedStarterTypeFile(file, cfg)) {
                file.delete();
            }
        }
        File[] folders = achievementsDir.listFiles(File::isDirectory);
        if (folders == null) {
            return;
        }
        for (File folder : folders) {
            for (File file : yamlFiles(folder)) {
                YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
                if (isManagedGeneratedFile(file.getName(), cfg)) {
                    file.delete();
                }
            }
            File[] left = folder.listFiles();
            if (left == null || left.length == 0) {
                folder.delete();
            }
        }
    }

    private void ensureTypeFile(StarterTypeSpec type) {
        File file = new File(typesDir, type.id + ".yml");
        if (file.exists()) {
            return;
        }
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        cfg.set("id", type.id);
        cfg.set("display-name", type.displayName);
        cfg.set("icon", type.icon);
        cfg.set("lore", type.lore);
        cfg.set("sort-weight", type.sortWeight);
        cfg.set("generated-default", true);
        cfg.set("generator-version", GENERATED_ACHIEVEMENT_VERSION);
        cfg.set("access.mode", "all");
        cfg.set("access.values", yj.core.compat.Legacy.list());
        saveYaml(cfg, file);
    }

    private boolean isManagedStarterTypeFile(File file, YamlConfiguration cfg) {
        if (cfg.getBoolean("generated-default", false)) {
            return true;
        }
        String id = cfg.getString("id", file.getName().replace(".yml", ""));
        return LEGACY_STARTER_TYPE_IDS.contains(normalizeId(id));
    }

    private List<File> yamlFiles(File folder) {
        File[] files = folder.listFiles((dir, name) -> name.toLowerCase(Locale.ROOT).endsWith(".yml"));
        if (files == null) {
            return Collections.emptyList();
        }
        return new ArrayList<File>(Arrays.asList(files));
    }

    private List<File> allAchievementFiles() {
        List<File> files = new ArrayList<File>();
        File[] folders = achievementsDir.listFiles(File::isDirectory);
        if (folders == null) {
            return files;
        }
        for (File folder : folders) {
            files.addAll(yamlFiles(folder));
        }
        return files;
    }

    private boolean isManagedGeneratedFile(String fileName, YamlConfiguration cfg) {
        if (cfg.getBoolean("generated-default", false)) {
            return true;
        }
        String name = fileName.toLowerCase(Locale.ROOT);
        return name.startsWith("combat_mob_")
                || name.startsWith("combat_pvp_")
                || name.startsWith("block_break_")
                || name.startsWith("collection_pickup_")
                || name.startsWith("damage_deal_")
                || name.startsWith("damage_take_")
                || name.startsWith("movement_walk_")
                || name.startsWith("movement_jump_")
                || name.startsWith("generated_");
    }

    private void createGeneratedAchievement(StarterAchievementSpec spec) {
        File folder = new File(achievementsDir, spec.typeId);
        folder.mkdirs();
        File file = new File(folder, spec.id + ".yml");
        if (file.exists()) {
            return;
        }
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        cfg.set("id", spec.id);
        cfg.set("display-name", spec.displayName);
        cfg.set("icon", spec.icon);
        cfg.set("lore", spec.lore);
        cfg.set("difficulty", spec.difficultyId);
        cfg.set("difficulty-display", spec.difficultyDisplay);
        cfg.set("sort-weight", spec.sortWeight);
        cfg.set("generated-default", true);
        cfg.set("generator-version", GENERATED_ACHIEVEMENT_VERSION);
        cfg.set("reward-money", spec.achievementMoney);
        cfg.set("rewards", moneyReward(spec.achievementMoney));
        cfg.set("repeat-mode", spec.repeatMode);
        cfg.set("repeat-limit", spec.repeatLimit);
        cfg.set("access.mode", "all");
        cfg.set("access.values", yj.core.compat.Legacy.list());
        int index = 1;
        for (GeneratedTaskSpec task : spec.tasks) {
            String taskId = "task_" + index++;
            cfg.set("tasks." + taskId + ".display-name", task.displayName);
            cfg.set("tasks." + taskId + ".icon", task.icon);
            cfg.set("tasks." + taskId + ".family", task.family);
            cfg.set("tasks." + taskId + ".subtype", task.subtype);
            cfg.set("tasks." + taskId + ".target", task.target);
            cfg.set("tasks." + taskId + ".required", task.required);
            cfg.set("tasks." + taskId + ".reward-money", task.rewardMoney);
            cfg.set("tasks." + taskId + ".rewards", moneyReward(task.rewardMoney));
            cfg.set("tasks." + taskId + ".access.mode", "all");
            cfg.set("tasks." + taskId + ".access.values", yj.core.compat.Legacy.list());
        }
        saveYaml(cfg, file);
    }

    private List<StarterTypeSpec> starterTypes() {
        List<StarterTypeSpec> specs = new ArrayList<StarterTypeSpec>();
        specs.add(new StarterTypeSpec("mining", "&6Mining", "IRON_PICKAXE", 10, yj.core.compat.Legacy.list("&7Stone, ore and deep resource progression.", "&7Built to feel rewarding from the first cave.")));
        specs.add(new StarterTypeSpec("deep_mining", "&8Deep Mining", "DEEPSLATE_DIAMOND_ORE", 12, yj.core.compat.Legacy.list("&7Dark cave loops, deepslate ore and lower-depth pressure.", "&7Designed to feel deeper and harsher than regular mining.")));
        specs.add(new StarterTypeSpec("combat", "&cCombat", "IRON_SWORD", 20, yj.core.compat.Legacy.list("&7Monster slaying routes and pressure checks.", "&7Escalates from patrol fights to war paths.")));
        specs.add(new StarterTypeSpec("monster_hunter", "&4Monster Hunter", "CROSSBOW", 22, yj.core.compat.Legacy.list("&7Specific hostile contracts and themed hunts.", "&7Less generic than the base combat route.")));
        specs.add(new StarterTypeSpec("animal_hunter", "&eAnimal Hunter", "COOKED_BEEF", 24, yj.core.compat.Legacy.list("&7Passive-world tracking, hunting and food routes.", "&7A wilderness hunting themed category.")));
        specs.add(new StarterTypeSpec("farming", "&aFarming", "WHEAT", 30, yj.core.compat.Legacy.list("&7Crop, ranch and supply-line progression.", "&7Harvest, breed and craft your way forward.")));
        specs.add(new StarterTypeSpec("breeding", "&dBreeding", "LEAD", 32, yj.core.compat.Legacy.list("&7Animal growth loops, ranch work and breeding mastery.", "&7Focused more narrowly than the general farming track.")));
        specs.add(new StarterTypeSpec("survival", "&eSurvival", "TOTEM_OF_UNDYING", 40, yj.core.compat.Legacy.list("&7Time, endurance and long-session goals.", "&7Made for players who stay alive and active.")));
        specs.add(new StarterTypeSpec("adventure", "&bAdventure", "COMPASS", 50, yj.core.compat.Legacy.list("&7Travel, discovery and wilderness milestones.", "&7Rewards movement-heavy exploration.")));
        specs.add(new StarterTypeSpec("exploration", "&3Exploration", "SPYGLASS", 52, yj.core.compat.Legacy.list("&7Scouting routes, distant travel and map-style discovery.", "&7Built around roaming and seeing more of the world.")));
        specs.add(new StarterTypeSpec("pvp", "&dPvP", "DIAMOND_SWORD", 60, yj.core.compat.Legacy.list("&7Direct player combat progression.", "&7Damage, eliminations and survival under pressure.")));
        specs.add(new StarterTypeSpec("nether", "&4Nether", "BLAZE_ROD", 70, yj.core.compat.Legacy.list("&7A harsh route themed around fire and danger.", "&7Designed around Nether resources and mobs.")));
        specs.add(new StarterTypeSpec("end", "&5End", "ENDER_EYE", 80, yj.core.compat.Legacy.list("&7Void-themed progression and End pressure.", "&7Endermen, pearls and late-game mobility.")));
        specs.add(new StarterTypeSpec("ocean", "&9Ocean", "HEART_OF_THE_SEA", 82, yj.core.compat.Legacy.list("&7Water hunts, sea loot and aquatic progression.", "&7A different rhythm from cave and land gameplay.")));
        specs.add(new StarterTypeSpec("movement", "&bMovement", "FEATHER", 90, yj.core.compat.Legacy.list("&7Distance, jumps, rhythm and repositioning mastery.", "&7Pure movement without fluff.")));
        specs.add(new StarterTypeSpec("builder", "&6Builder", "BRICKS", 100, yj.core.compat.Legacy.list("&7Construction materials, site work and structure flow.", "&7For players who build as much as they gather.")));
        specs.add(new StarterTypeSpec("collector", "&eCollector", "CHEST", 110, yj.core.compat.Legacy.list("&7Stockpiles, loot variety and long item routes.", "&7Item diversity made into real progression.")));
        specs.add(new StarterTypeSpec("crafter", "&dCrafter", "CRAFTING_TABLE", 120, yj.core.compat.Legacy.list("&7Recipes, crafted gear and item-usage progression.", "&7Built around turning materials into finished tools.")));
        specs.add(new StarterTypeSpec("smelter", "&6Smelter", "FURNACE", 130, yj.core.compat.Legacy.list("&7Ores, fuel, furnaces and refined material routes.", "&7A processing-focused category with heavier throughput.")));
        specs.add(new StarterTypeSpec("utility", "&eUtility", "BUCKET", 140, yj.core.compat.Legacy.list("&7Buckets, boats, torches, maps and practical tools.", "&7A support-flavored progression path.")));
        specs.add(new StarterTypeSpec("bosses", "&5Bosses", "NETHER_STAR", 150, yj.core.compat.Legacy.list("&7Elite mobs, major threats and prestige hunts.", "&7The highest-pressure combat themes live here.")));
        return specs;
    }
    private List<StarterAchievementSpec> starterAchievements() {
        List<StarterAchievementSpec> specs = new ArrayList<StarterAchievementSpec>();
        generationTaskFingerprints = new LinkedHashSet<String>();
        try {
            populateExpandedStarterAchievements(specs);
        } finally {
            generationTaskFingerprints = Collections.emptySet();
        }
        return specs;
    }

    private void addMiningAchievements(List<StarterAchievementSpec> specs) {
        int[][] stone = {{96, 24, 48, 12, 800}, {256, 64, 96, 24, 1800}, {640, 140, 180, 48, 4200}, {1400, 280, 320, 96, 9000}};
        int[][] iron = {{32, 18, 36, 8, 500}, {72, 42, 84, 18, 1200}, {150, 90, 160, 36, 2600}, {280, 170, 260, 72, 5200}};
        int[][] diamond = {{6, 8, 18, 4, 500}, {14, 18, 32, 8, 1400}, {28, 36, 60, 16, 3200}, {48, 64, 110, 32, 6200}};
        int[][] netherite = {{12, 16, 12, 4, 1200}, {28, 30, 26, 8, 2800}, {56, 54, 48, 16, 5600}, {96, 96, 84, 32, 11000}};
        addTieredAchievement(specs, "mining", 10, "quarry", "Quarry Route", "IRON_PICKAXE", "&6Stone, coal and torch economy in one chain.",
                stone, tasks(
                        task("&7Break Stone", "STONE", "block", "block_break", "STONE", 0, 90),
                        task("&8Mine Coal Ore", "COAL_ORE", "block", "block_break", "COAL_ORE", 1, 110),
                        task("&8Collect Coal", "COAL", "collection", "pickup_item", "COAL", 2, 90),
                        task("&eCraft Torches", "TORCH", "craftingandusage", "craft_item", "TORCH", 3, 120),
                        task("&bWalk The Shaft", "LEATHER_BOOTS", "movement", "walk_distance", "ANY", 4, 65)
                ));
        addTieredAchievement(specs, "mining", 20, "iron", "Iron Depths", "IRON_ORE", "&fOre routing with iron pressure and long cave uptime.",
                iron, tasks(
                        task("&fBreak Iron Ore", "IRON_ORE", "block", "block_break", "IRON_ORE", 0, 120),
                        task("&fCollect Raw Iron", "RAW_IRON", "collection", "pickup_item", "RAW_IRON", 1, 110),
                        task("&fCollect Iron Ingots", "IRON_INGOT", "collection", "pickup_item", "IRON_INGOT", 2, 130),
                        task("&eCraft Iron Pickaxes", "IRON_PICKAXE", "craftingandusage", "craft_item", "IRON_PICKAXE", 3, 150),
                        task("&bTravel Between Veins", "COMPASS", "movement", "walk_distance", "ANY", 4, 70)
                ));
        addTieredAchievement(specs, "mining", 30, "diamond", "Diamond Protocol", "DIAMOND_PICKAXE", "&bRare ore chase with heavier commitment and traversal.",
                diamond, tasks(
                        task("&bBreak Diamond Ore", "DIAMOND_ORE", "block", "block_break", "DIAMOND_ORE", 0, 180),
                        task("&bCollect Diamonds", "DIAMOND", "collection", "pickup_item", "DIAMOND", 1, 165),
                        task("&7Mine Deepslate", "DEEPSLATE", "block", "block_break", "DEEPSLATE", 2, 80),
                        task("&eCraft Diamond Gear", "DIAMOND_PICKAXE", "craftingandusage", "craft_item", "DIAMOND_PICKAXE", 3, 210),
                        task("&bSurvey The Mines", "SPYGLASS", "movement", "walk_distance", "ANY", 4, 85)
                ));
        addTieredAchievement(specs, "mining", 40, "ancient", "Ancient Pressure", "ANCIENT_DEBRIS", "&5Late-game mining tuned for long, difficult sessions.",
                netherite, tasks(
                        task("&6Break Ancient Debris", "ANCIENT_DEBRIS", "block", "block_break", "ANCIENT_DEBRIS", 0, 240),
                        task("&5Collect Ancient Debris", "ANCIENT_DEBRIS", "collection", "pickup_item", "ANCIENT_DEBRIS", 1, 240),
                        task("&6Collect Gold Ingots", "GOLD_INGOT", "collection", "pickup_item", "GOLD_INGOT", 2, 120),
                        task("&eCraft Beds", "RED_BED", "craftingandusage", "craft_item", "RED_BED", 3, 180),
                        task("&cSurvive Heat Pressure", "MAGMA_CREAM", "damage", "take_damage", "MONSTER", 4, 110)
                ));
    }

    private void addCombatAchievements(List<StarterAchievementSpec> specs) {
        int[][] patrol = {{15, 10, 180, 400, 12}, {35, 22, 420, 900, 30}, {70, 44, 900, 1800, 60}, {130, 80, 1800, 3400, 100}};
        int[][] bow = {{12, 8, 160, 300, 8}, {28, 18, 360, 700, 20}, {56, 36, 760, 1400, 42}, {100, 64, 1400, 2600, 76}};
        int[][] creeper = {{8, 12, 120, 240, 6}, {18, 24, 280, 520, 15}, {34, 40, 580, 980, 28}, {60, 72, 1100, 1800, 52}};
        int[][] ender = {{6, 6, 120, 220, 6}, {14, 14, 260, 480, 14}, {26, 28, 520, 920, 28}, {46, 48, 980, 1700, 48}};
        addTieredAchievement(specs, "combat", 10, "patrol", "Patrol Breaker", "IRON_SWORD", "&cBaseline hostile combat with mixed pressure checks.",
                patrol, tasks(
                        task("&2Kill Zombies", "ZOMBIE_HEAD", "combat", "mob_kill", "ZOMBIE", 0, 120),
                        task("&7Kill Skeletons", "BONE", "combat", "mob_kill", "SKELETON", 1, 120),
                        task("&6Deal Monster Damage", "BLAZE_POWDER", "damage", "deal_damage", "MONSTER", 2, 95),
                        task("&4Take Monster Damage", "SHIELD", "damage", "take_damage", "MONSTER", 3, 80),
                        task("&bWalk The Hunt", "LEATHER_BOOTS", "movement", "walk_distance", "ANY", 4, 60)
                ));
        addTieredAchievement(specs, "combat", 20, "marksman", "Marksman's Trial", "BOW", "&6Ranged combat pacing with skeleton pressure and movement.",
                bow, tasks(
                        task("&7Kill Skeletons", "SKELETON_SKULL", "combat", "mob_kill", "SKELETON", 0, 130),
                        task("&4Kill Spiders", "STRING", "combat", "mob_kill", "SPIDER", 1, 120),
                        task("&6Deal Monster Damage", "ARROW", "damage", "deal_damage", "MONSTER", 2, 100),
                        task("&eUse Bows", "BOW", "craftingandusage", "use_item", "BOW", 3, 90),
                        task("&bReposition Fast", "FEATHER", "movement", "jump_count", "ANY", 4, 65)
                ));
        addTieredAchievement(specs, "combat", 30, "detonator", "Detonator Protocol", "GUNPOWDER", "&cCreeper and damage-heavy combat tuned for risk.",
                creeper, tasks(
                        task("&aKill Creepers", "CREEPER_HEAD", "combat", "mob_kill", "CREEPER", 0, 145),
                        task("&4Take Monster Damage", "TNT", "damage", "take_damage", "MONSTER", 1, 100),
                        task("&6Deal Monster Damage", "FLINT_AND_STEEL", "damage", "deal_damage", "MONSTER", 2, 105),
                        task("&8Collect Gunpowder", "GUNPOWDER", "collection", "pickup_item", "GUNPOWDER", 3, 120),
                        task("&bClear Distance", "SUGAR", "movement", "walk_distance", "ANY", 4, 70)
                ));
        addTieredAchievement(specs, "combat", 40, "voidhunter", "Voidhunter", "ENDER_EYE", "&5Late hostile route with Endermen and travel pressure.",
                ender, tasks(
                        task("&5Kill Endermen", "ENDER_PEARL", "combat", "mob_kill", "ENDERMAN", 0, 170),
                        task("&6Deal Monster Damage", "NETHER_STAR", "damage", "deal_damage", "MONSTER", 1, 115),
                        task("&5Collect Ender Pearls", "ENDER_PEARL", "collection", "pickup_item", "ENDER_PEARL", 2, 130),
                        task("&eUse Ender Pearls", "ENDER_PEARL", "craftingandusage", "use_item", "ENDER_PEARL", 3, 135),
                        task("&bKeep Moving", "CHORUS_FRUIT", "movement", "walk_distance", "ANY", 4, 75)
                ));
    }

    private void addFarmingAchievements(List<StarterAchievementSpec> specs) {
        int[][] harvest = {{48, 48, 16, 4, 300}, {128, 120, 40, 10, 900}, {280, 260, 90, 20, 2200}, {520, 460, 160, 36, 4400}};
        int[][] ranch = {{8, 16, 8, 4, 250}, {20, 40, 20, 8, 700}, {45, 90, 44, 16, 1700}, {80, 160, 80, 28, 3200}};
        int[][] kitchen = {{32, 12, 16, 4, 240}, {80, 24, 40, 10, 700}, {180, 48, 84, 20, 1700}, {340, 84, 150, 36, 3200}};
        int[][] inferno = {{96, 12, 32, 8, 600}, {240, 26, 72, 18, 1400}, {520, 52, 150, 36, 3200}, {980, 96, 280, 64, 6200}};
        addTieredAchievement(specs, "farming", 10, "greenhands", "Green Hands", "WHEAT", "&aCrop-focused opening route with real harvest flow.",
                harvest, tasks(
                        task("&eHarvest Wheat", "WHEAT", "farming", "harvest_crop", "WHEAT", 0, 95),
                        task("&6Collect Wheat", "HAY_BLOCK", "collection", "pickup_item", "WHEAT", 1, 95),
                        task("&aHarvest Potatoes", "POTATO", "farming", "harvest_crop", "POTATO", 2, 105),
                        task("&eCraft Bread", "BREAD", "craftingandusage", "craft_item", "BREAD", 3, 120),
                        task("&bWalk The Fields", "IRON_HOE", "movement", "walk_distance", "ANY", 4, 55)
                ));
        addTieredAchievement(specs, "farming", 20, "ranch", "Ranch Keeper", "LEAD", "&6Farming mixed with breeding and food production.",
                ranch, tasks(
                        task("&fBreed Cows", "WHEAT", "farming", "breed_animal", "COW", 0, 120),
                        task("&fBreed Sheep", "WHITE_WOOL", "farming", "breed_animal", "SHEEP", 1, 120),
                        task("&6Collect Beef", "COOKED_BEEF", "collection", "pickup_item", "BEEF", 2, 115),
                        task("&eCraft Leads", "LEAD", "craftingandusage", "craft_item", "LEAD", 3, 130),
                        task("&bUse Wheat", "WHEAT", "craftingandusage", "use_item", "WHEAT", 4, 90)
                ));
        addTieredAchievement(specs, "farming", 30, "kitchen", "Kitchen Supply", "PUMPKIN_PIE", "&6Production-line farming with harvest and crafting variety.",
                kitchen, tasks(
                        task("&6Harvest Carrots", "CARROT", "farming", "harvest_crop", "CARROT", 0, 105),
                        task("&eHarvest Pumpkins", "PUMPKIN", "farming", "harvest_crop", "PUMPKIN", 1, 110),
                        task("&6Collect Eggs", "EGG", "collection", "pickup_item", "EGG", 2, 120),
                        task("&eCraft Pumpkin Pie", "PUMPKIN_PIE", "craftingandusage", "craft_item", "PUMPKIN_PIE", 3, 150),
                        task("&bRun The Barn", "RABBIT_FOOT", "movement", "walk_distance", "ANY", 4, 65)
                ));
        addTieredAchievement(specs, "farming", 40, "granary", "Endless Granary", "GOLDEN_CARROT", "&5High-volume farm loop with breeding and premium food.",
                inferno, tasks(
                        task("&eHarvest Golden Carrot Crops", "CARROT", "farming", "harvest_crop", "CARROT", 0, 125),
                        task("&fBreed Animals", "SADDLE", "farming", "breed_animal", "ANIMAL", 1, 130),
                        task("&6Collect Hay", "HAY_BLOCK", "collection", "pickup_item", "WHEAT", 2, 130),
                        task("&eCraft Golden Carrots", "GOLDEN_CARROT", "craftingandusage", "craft_item", "GOLDEN_CARROT", 3, 190),
                        task("&bKeep Supply Moving", "CHEST_MINECART", "movement", "walk_distance", "ANY", 4, 75)
                ));
    }

    private void addSurvivalAchievements(List<StarterAchievementSpec> specs) {
        int[][] session = {{12, 120, 600, 12, 6}, {30, 260, 1400, 30, 14}, {60, 520, 2800, 60, 30}, {120, 960, 5200, 120, 52}};
        int[][] guard = {{10, 120, 220, 8, 4}, {24, 260, 520, 18, 10}, {48, 520, 1000, 36, 18}, {90, 920, 1800, 64, 32}};
        int[][] field = {{6, 64, 120, 4, 80}, {14, 140, 280, 8, 180}, {28, 280, 560, 16, 360}, {48, 520, 1000, 28, 640}};
        int[][] abyss = {{20, 260, 420, 18, 10}, {40, 520, 900, 36, 20}, {80, 980, 1800, 64, 36}, {150, 1800, 3400, 110, 64}};
        addTieredAchievement(specs, "survival", 10, "field", "Field Survivor", "SHIELD", "&eSession-based survival path with safe endurance steps.",
                session, tasks(
                        task("&ePlay Minutes", "CLOCK", "survival", "play_time", "ANY", 0, 80),
                        task("&4Take Damage", "SHIELD", "damage", "take_damage", "MONSTER", 1, 80),
                        task("&6Walk Out", "LEATHER_BOOTS", "movement", "walk_distance", "ANY", 2, 55),
                        task("&8Collect Coal", "COAL", "collection", "pickup_item", "COAL", 3, 95),
                        task("&eJump To Safety", "RABBIT_FOOT", "movement", "jump_count", "ANY", 4, 65)
                ));
        addTieredAchievement(specs, "survival", 20, "guard", "Weathered Soul", "IRON_CHESTPLATE", "&6Longer survival under pressure with gear milestones.",
                guard, tasks(
                        task("&ePlay Minutes", "CLOCK", "survival", "play_time", "ANY", 0, 85),
                        task("&4Take Damage", "IRON_CHESTPLATE", "damage", "take_damage", "MONSTER", 1, 90),
                        task("&6Deal Damage", "IRON_SWORD", "damage", "deal_damage", "MONSTER", 2, 90),
                        task("&eCraft Shields", "SHIELD", "craftingandusage", "craft_item", "SHIELD", 3, 120),
                        task("&bTravel The Night", "COMPASS", "movement", "walk_distance", "ANY", 4, 60)
                ));
        addTieredAchievement(specs, "survival", 30, "camp", "Iron Will", "TOTEM_OF_UNDYING", "&cTougher survival with travel, damage and camp economy.",
                field, tasks(
                        task("&ePlay Minutes", "CLOCK", "survival", "play_time", "ANY", 0, 95),
                        task("&4Take Monster Damage", "TOTEM_OF_UNDYING", "damage", "take_damage", "MONSTER", 1, 95),
                        task("&eCraft Campfires", "CAMPFIRE", "craftingandusage", "craft_item", "CAMPFIRE", 2, 130),
                        task("&7Break Logs", "IRON_AXE", "block", "block_break", "OAK_LOG", 3, 100),
                        task("&bMarch Longer", "MAP", "movement", "walk_distance", "ANY", 4, 70)
                ));
        addTieredAchievement(specs, "survival", 40, "abyss", "Hellbound Survival", "CRYING_OBSIDIAN", "&5Late survival route with punishing uptime and danger.",
                abyss, tasks(
                        task("&ePlay Minutes", "CLOCK", "survival", "play_time", "ANY", 0, 110),
                        task("&4Take Monster Damage", "NETHERITE_CHESTPLATE", "damage", "take_damage", "MONSTER", 1, 105),
                        task("&6Deal Damage", "NETHERITE_SWORD", "damage", "deal_damage", "MONSTER", 2, 100),
                        task("&eUse Totems", "TOTEM_OF_UNDYING", "craftingandusage", "use_item", "TOTEM_OF_UNDYING", 3, 180),
                        task("&bWalk Endless", "SOUL_TORCH", "movement", "walk_distance", "ANY", 4, 75)
                ));
    }

    private void addAdventureAchievements(List<StarterAchievementSpec> specs) {
        int[][] trail = {{1600, 120, 48, 80, 6}, {4200, 260, 120, 180, 14}, {9200, 520, 240, 360, 24}, {18000, 980, 460, 700, 40}};
        int[][] wild = {{2200, 90, 90, 6, 120}, {5400, 180, 180, 14, 260}, {11000, 360, 360, 28, 520}, {22000, 680, 680, 48, 980}};
        int[][] ruins = {{1800, 12, 8, 90, 140}, {4200, 28, 18, 180, 320}, {8800, 54, 36, 360, 620}, {17000, 96, 64, 720, 1200}};
        int[][] odyssey = {{2600, 160, 18, 120, 8}, {6200, 340, 36, 260, 18}, {12800, 680, 72, 520, 34}, {24000, 1200, 128, 980, 60}};
        addTieredAchievement(specs, "adventure", 10, "trail", "Trail Seeker", "COMPASS", "&bExploration-heavy route with travel and loot gathering.",
                trail, tasks(
                        task("&bWalk Distance", "COMPASS", "movement", "walk_distance", "ANY", 0, 80),
                        task("&fJump Gaps", "FEATHER", "movement", "jump_count", "ANY", 1, 70),
                        task("&6Collect Apples", "APPLE", "collection", "pickup_item", "APPLE", 2, 95),
                        task("&7Break Logs", "OAK_LOG", "block", "block_break", "OAK_LOG", 3, 85),
                        task("&eUse A Map", "MAP", "craftingandusage", "use_item", "MAP", 4, 120)
                ));
        addTieredAchievement(specs, "adventure", 20, "wilds", "Wilderness March", "SPYGLASS", "&6Exploration mixed with survival looting and movement.",
                wild, tasks(
                        task("&bWalk Farther", "SPYGLASS", "movement", "walk_distance", "ANY", 0, 85),
                        task("&6Collect Leather", "LEATHER", "collection", "pickup_item", "LEATHER", 1, 100),
                        task("&6Collect Feathers", "FEATHER", "collection", "pickup_item", "FEATHER", 2, 100),
                        task("&eCraft Boats", "OAK_BOAT", "craftingandusage", "craft_item", "OAK_BOAT", 3, 130),
                        task("&7Break Gravel", "GRAVEL", "block", "block_break", "GRAVEL", 4, 90)
                ));
        addTieredAchievement(specs, "adventure", 30, "ruins", "Explorer's Oath", "RECOVERY_COMPASS", "&cAdventure route with combat pressure and deeper travel.",
                ruins, tasks(
                        task("&bWalk Distance", "RECOVERY_COMPASS", "movement", "walk_distance", "ANY", 0, 90),
                        task("&2Kill Zombies", "ROTTEN_FLESH", "combat", "mob_kill", "ZOMBIE", 1, 120),
                        task("&5Use Ender Pearls", "ENDER_PEARL", "craftingandusage", "use_item", "ENDER_PEARL", 2, 140),
                        task("&6Collect Bones", "BONE", "collection", "pickup_item", "BONE", 3, 100),
                        task("&4Take Damage", "SHIELD", "damage", "take_damage", "MONSTER", 4, 90)
                ));
        addTieredAchievement(specs, "adventure", 40, "odyssey", "Untamed Odyssey", "ELYTRA", "&5Large-scale exploration with harder travel, loot and combat.",
                odyssey, tasks(
                        task("&bWalk Endless Distance", "ELYTRA", "movement", "walk_distance", "ANY", 0, 100),
                        task("&fJump Through Routes", "RABBIT_FOOT", "movement", "jump_count", "ANY", 1, 85),
                        task("&5Collect Ender Pearls", "ENDER_EYE", "collection", "pickup_item", "ENDER_PEARL", 2, 120),
                        task("&eCraft Fireworks", "FIREWORK_ROCKET", "craftingandusage", "craft_item", "FIREWORK_ROCKET", 3, 170),
                        task("&cDeal Damage", "DIAMOND_SWORD", "damage", "deal_damage", "MONSTER", 4, 105)
                ));
    }

    private void addPvpAchievements(List<StarterAchievementSpec> specs) {
        int[][] blood = {{1, 60, 40, 20, 220}, {2, 140, 90, 40, 520}, {4, 300, 180, 80, 1100}, {7, 600, 340, 160, 2000}};
        int[][] arena = {{2, 100, 80, 30, 320}, {4, 220, 150, 60, 720}, {7, 420, 280, 110, 1400}, {12, 780, 520, 220, 2600}};
        int[][] dominance = {{3, 140, 120, 40, 400}, {6, 300, 220, 80, 860}, {10, 560, 420, 160, 1650}, {16, 1100, 760, 320, 3200}};
        int[][] crimson = {{4, 180, 150, 60, 520}, {8, 380, 300, 120, 1100}, {14, 720, 560, 240, 2200}, {22, 1400, 980, 420, 4200}};
        addTieredAchievement(specs, "pvp", 10, "firstblood", "First Blood", "STONE_SWORD", "&dEntry PvP path with light duel pressure.",
                blood, tasks(
                        task("&cEliminate Players", "IRON_SWORD", "combat", "player_kill", "PLAYER", 0, 180),
                        task("&dDeal PvP Damage", "BLAZE_POWDER", "damage", "deal_damage", "PLAYER", 1, 150),
                        task("&4Take PvP Damage", "SHIELD", "damage", "take_damage", "PLAYER", 2, 110),
                        task("&eUse Golden Apples", "GOLDEN_APPLE", "craftingandusage", "use_item", "GOLDEN_APPLE", 3, 180),
                        task("&bReposition", "ENDER_PEARL", "movement", "jump_count", "ANY", 4, 100)
                ));
        addTieredAchievement(specs, "pvp", 20, "arena", "Arena Pressure", "DIAMOND_SWORD", "&6Duel pacing with stronger survival demands.",
                arena, tasks(
                        task("&cEliminate Players", "DIAMOND_SWORD", "combat", "player_kill", "PLAYER", 0, 190),
                        task("&dDeal PvP Damage", "NETHER_STAR", "damage", "deal_damage", "PLAYER", 1, 160),
                        task("&4Take PvP Damage", "DIAMOND_CHESTPLATE", "damage", "take_damage", "PLAYER", 2, 120),
                        task("&eUse Ender Pearls", "ENDER_PEARL", "craftingandusage", "use_item", "ENDER_PEARL", 3, 190),
                        task("&bWalk The Arena", "COMPASS", "movement", "walk_distance", "ANY", 4, 70)
                ));
        addTieredAchievement(specs, "pvp", 30, "dominance", "Duel Dominance", "NETHERITE_SWORD", "&cHard PvP route that rewards consistent fighting.",
                dominance, tasks(
                        task("&cEliminate Players", "PLAYER_HEAD", "combat", "player_kill", "PLAYER", 0, 210),
                        task("&dDeal PvP Damage", "REDSTONE", "damage", "deal_damage", "PLAYER", 1, 170),
                        task("&4Take PvP Damage", "TOTEM_OF_UNDYING", "damage", "take_damage", "PLAYER", 2, 130),
                        task("&eUse Golden Apples", "ENCHANTED_GOLDEN_APPLE", "craftingandusage", "use_item", "GOLDEN_APPLE", 3, 220),
                        task("&bJump In Combat", "SLIME_BALL", "movement", "jump_count", "ANY", 4, 80)
                ));
        addTieredAchievement(specs, "pvp", 40, "crimson", "Crimson Reign", "NETHERITE_AXE", "&5Late PvP route with very high pressure and repetition.",
                crimson, tasks(
                        task("&cEliminate Players", "NETHERITE_AXE", "combat", "player_kill", "PLAYER", 0, 240),
                        task("&dDeal PvP Damage", "RESPAWN_ANCHOR", "damage", "deal_damage", "PLAYER", 1, 180),
                        task("&4Take PvP Damage", "SHIELD", "damage", "take_damage", "PLAYER", 2, 140),
                        task("&eUse Totems", "TOTEM_OF_UNDYING", "craftingandusage", "use_item", "TOTEM_OF_UNDYING", 3, 240),
                        task("&bStay Mobile", "ENDER_PEARL", "movement", "walk_distance", "ANY", 4, 85)
                ));
    }

    private void addNetherAchievements(List<StarterAchievementSpec> specs) {
        int[][] ash = {{10, 60, 24, 12, 8}, {24, 130, 60, 28, 18}, {50, 260, 120, 54, 36}, {90, 520, 220, 100, 64}};
        int[][] blaze = {{8, 40, 16, 6, 160}, {18, 90, 36, 14, 360}, {36, 180, 72, 28, 720}, {64, 340, 120, 48, 1300}};
        int[][] tyrant = {{6, 30, 8, 8, 120}, {14, 70, 18, 18, 280}, {30, 140, 36, 36, 620}, {54, 260, 64, 64, 1200}};
        int[][] sovereign = {{10, 60, 10, 18, 180}, {22, 130, 22, 38, 420}, {44, 260, 42, 72, 860}, {80, 520, 76, 128, 1700}};
        addTieredAchievement(specs, "nether", 10, "ashwalker", "Ash Walker", "NETHERRACK", "&4Starter Nether route with travel, mobs and supplies.",
                ash, tasks(
                        task("&4Kill Piglins", "GOLD_NUGGET", "combat", "mob_kill", "PIGLIN", 0, 150),
                        task("&6Collect Quartz", "NETHER_QUARTZ_ORE", "collection", "pickup_item", "QUARTZ", 1, 120),
                        task("&4Break Netherrack", "NETHERRACK", "block", "block_break", "NETHERRACK", 2, 90),
                        task("&eUse Fire Resistance", "FIRE_CHARGE", "craftingandusage", "use_item", "FIRE_CHARGE", 3, 120),
                        task("&bWalk Through Fire", "SOUL_TORCH", "movement", "walk_distance", "ANY", 4, 70)
                ));
        addTieredAchievement(specs, "nether", 20, "blaze", "Blaze Hunter", "BLAZE_ROD", "&6Nether fortress style route with blaze pressure.",
                blaze, tasks(
                        task("&6Kill Blazes", "BLAZE_ROD", "combat", "mob_kill", "BLAZE", 0, 160),
                        task("&4Take Monster Damage", "MAGMA_CREAM", "damage", "take_damage", "MONSTER", 1, 100),
                        task("&6Collect Blaze Rods", "BLAZE_ROD", "collection", "pickup_item", "BLAZE_ROD", 2, 140),
                        task("&eCraft Fire Charges", "FIRE_CHARGE", "craftingandusage", "craft_item", "FIRE_CHARGE", 3, 150),
                        task("&7Break Nether Bricks", "NETHER_BRICKS", "block", "block_break", "NETHER_BRICKS", 4, 100)
                ));
        addTieredAchievement(specs, "nether", 30, "tyrant", "Nether Tyrant", "MAGMA_CREAM", "&cHard Nether route around magma and ghast pressure.",
                tyrant, tasks(
                        task("&4Kill Magma Cubes", "MAGMA_CREAM", "combat", "mob_kill", "MAGMA_CUBE", 0, 170),
                        task("&fKill Ghasts", "GHAST_TEAR", "combat", "mob_kill", "GHAST", 1, 180),
                        task("&6Collect Glowstone Dust", "GLOWSTONE_DUST", "collection", "pickup_item", "GLOWSTONE_DUST", 2, 140),
                        task("&eUse Fire Charges", "FIRE_CHARGE", "craftingandusage", "use_item", "FIRE_CHARGE", 3, 150),
                        task("&4Take Damage", "SHIELD", "damage", "take_damage", "MONSTER", 4, 110)
                ));
        addTieredAchievement(specs, "nether", 40, "sovereign", "Inferno Sovereign", "CRYING_OBSIDIAN", "&5Hell route tuned around debris, wither skeletons and fire.",
                sovereign, tasks(
                        task("&8Kill Wither Skeletons", "WITHER_SKELETON_SKULL", "combat", "mob_kill", "WITHER_SKELETON", 0, 210),
                        task("&6Collect Ancient Debris", "ANCIENT_DEBRIS", "collection", "pickup_item", "ANCIENT_DEBRIS", 1, 180),
                        task("&6Break Ancient Debris", "ANCIENT_DEBRIS", "block", "block_break", "ANCIENT_DEBRIS", 2, 180),
                        task("&eCraft Respawn Anchors", "RESPAWN_ANCHOR", "craftingandusage", "craft_item", "RESPAWN_ANCHOR", 3, 190),
                        task("&bMarch Through The Nether", "SOUL_LANTERN", "movement", "walk_distance", "ANY", 4, 90)
                ));
    }

    private void addEndAchievements(List<StarterAchievementSpec> specs) {
        int[][] pearl = {{10, 6, 120, 6, 600}, {24, 14, 260, 14, 1400}, {48, 28, 520, 28, 3000}, {90, 48, 980, 52, 6000}};
        int[][] voidhunter = {{12, 8, 120, 8, 800}, {26, 18, 260, 18, 1800}, {52, 36, 520, 36, 3800}, {96, 64, 980, 64, 7600}};
        int[][] breaker = {{20, 4, 8, 140, 8}, {42, 10, 18, 320, 18}, {84, 20, 36, 640, 34}, {160, 36, 64, 1200, 60}};
        int[][] beyond = {{28, 8, 18, 180, 12}, {60, 18, 36, 380, 24}, {120, 36, 72, 760, 44}, {220, 64, 128, 1500, 78}};
        addTieredAchievement(specs, "end", 10, "pearlrunner", "Pearl Runner", "ENDER_PEARL", "&5End-themed opener built around pearls and Endermen.",
                pearl, tasks(
                        task("&5Kill Endermen", "ENDER_PEARL", "combat", "mob_kill", "ENDERMAN", 0, 170),
                        task("&5Collect Ender Pearls", "ENDER_PEARL", "collection", "pickup_item", "ENDER_PEARL", 1, 145),
                        task("&6Deal Monster Damage", "ENDER_EYE", "damage", "deal_damage", "MONSTER", 2, 110),
                        task("&eUse Ender Pearls", "ENDER_PEARL", "craftingandusage", "use_item", "ENDER_PEARL", 3, 160),
                        task("&bWalk The Void Path", "END_STONE", "movement", "walk_distance", "ANY", 4, 80)
                ));
        addTieredAchievement(specs, "end", 20, "voidhunter", "Void Hunter", "PURPUR_BLOCK", "&6End route with movement, loot and ranged pressure.",
                voidhunter, tasks(
                        task("&5Kill Endermen", "ENDER_EYE", "combat", "mob_kill", "ENDERMAN", 0, 180),
                        task("&7Break End Stone", "END_STONE", "block", "block_break", "END_STONE", 1, 100),
                        task("&5Collect Chorus Fruit", "CHORUS_FRUIT", "collection", "pickup_item", "CHORUS_FRUIT", 2, 140),
                        task("&eCraft End Rods", "END_ROD", "craftingandusage", "craft_item", "END_ROD", 3, 160),
                        task("&bJump Across Gaps", "FEATHER", "movement", "jump_count", "ANY", 4, 85)
                ));
        addTieredAchievement(specs, "end", 30, "breaker", "Endbreaker", "END_CRYSTAL", "&cHard End route with crystal-era pressure and distance.",
                breaker, tasks(
                        task("&7Break End Stone", "END_STONE", "block", "block_break", "END_STONE", 0, 110),
                        task("&eCraft End Crystals", "END_CRYSTAL", "craftingandusage", "craft_item", "END_CRYSTAL", 1, 180),
                        task("&5Use Chorus Fruit", "CHORUS_FRUIT", "craftingandusage", "use_item", "CHORUS_FRUIT", 2, 150),
                        task("&6Deal Monster Damage", "BOW", "damage", "deal_damage", "MONSTER", 3, 120),
                        task("&bWalk Outer Islands", "ELYTRA", "movement", "walk_distance", "ANY", 4, 90)
                ));
        addTieredAchievement(specs, "end", 40, "beyond", "Beyond The Void", "DRAGON_HEAD", "&5Late End route with heavier distance and premium tasks.",
                beyond, tasks(
                        task("&5Kill Endermen", "DRAGON_HEAD", "combat", "mob_kill", "ENDERMAN", 0, 200),
                        task("&5Collect Ender Pearls", "ENDER_EYE", "collection", "pickup_item", "ENDER_PEARL", 1, 160),
                        task("&eUse Ender Pearls", "ENDER_PEARL", "craftingandusage", "use_item", "ENDER_PEARL", 2, 170),
                        task("&7Break Purpur", "PURPUR_BLOCK", "block", "block_break", "PURPUR_BLOCK", 3, 120),
                        task("&bWalk The Outer End", "ENDER_CHEST", "movement", "walk_distance", "ANY", 4, 95)
                ));
    }

    private void populateExpandedStarterAchievements(List<StarterAchievementSpec> specs) {
        addMiningAchievements(specs);
        addMiningExpansion(specs);
        addDeepMiningAchievements(specs);
        addCombatAchievements(specs);
        addCombatExpansion(specs);
        addMonsterHunterAchievements(specs);
        addAnimalHunterAchievements(specs);
        addFarmingAchievements(specs);
        addFarmingExpansion(specs);
        addBreedingAchievements(specs);
        addSurvivalAchievements(specs);
        addSurvivalExpansion(specs);
        addAdventureAchievements(specs);
        addAdventureExpansion(specs);
        addExplorationAchievements(specs);
        addPvpAchievements(specs);
        addPvpExpansion(specs);
        addNetherAchievements(specs);
        addNetherExpansion(specs);
        addEndAchievements(specs);
        addEndExpansion(specs);
        addOceanAchievements(specs);
        addMovementAchievements(specs);
        addBuilderAchievements(specs);
        addCollectorAchievements(specs);
        addCrafterAchievements(specs);
        addSmelterAchievements(specs);
        addUtilityAchievements(specs);
        addBossAchievements(specs);
    }

    private void addMiningExpansion(List<StarterAchievementSpec> specs) {
        addSeriesBundle(specs, "mining", 50,
                miningSeries("copperline", "Copper Line", "COPPER_ORE", "&6Balanced ore route around copper throughput.", "COPPER_ORE", "RAW_COPPER", "COPPER_INGOT", "COPPER_BLOCK", "STONE_PICKAXE", "TORCH", 64),
                miningSeries("goldrush", "Gold Rush", "GOLD_ORE", "&6Golden ore route tuned around furnace loops.", "GOLD_ORE", "RAW_GOLD", "GOLD_INGOT", "CLOCK", "IRON_PICKAXE", "FURNACE", 40),
                miningSeries("redsignal", "Red Signal", "REDSTONE_ORE", "&cMining line built around redstone and deeper runs.", "REDSTONE_ORE", "REDSTONE", "REDSTONE", "REPEATER", "IRON_PICKAXE", "REDSTONE_TORCH", 84),
                miningSeries("lapisroute", "Lapis Route", "LAPIS_ORE", "&9Rare cave route with lapis support crafting.", "LAPIS_ORE", "LAPIS_LAZULI", "LAPIS_LAZULI", "ENCHANTING_TABLE", "IRON_PICKAXE", "SPYGLASS", 52),
                miningSeries("emeraldvein", "Emerald Vein", "EMERALD_ORE", "&aSteep mountain extraction with rarer payout.", "EMERALD_ORE", "EMERALD", "EMERALD", "EMERALD_BLOCK", "DIAMOND_PICKAXE", "COMPASS", 18),
                miningSeries("obsidiancut", "Obsidian Cut", "OBSIDIAN", "&5Hazard mining with slower, tougher material.", "OBSIDIAN", "OBSIDIAN", "OBSIDIAN", "ENDER_CHEST", "DIAMOND_PICKAXE", "WATER_BUCKET", 56),
                miningSeries("railbed", "Railbed Works", "RAIL", "&7Logistics-flavored mine route with crafted rails.", "COBBLESTONE", "COAL", "IRON_INGOT", "RAIL", "IRON_PICKAXE", "MINECART", 120),
                miningSeries("quartzrelay", "Quartz Relay", "QUARTZ", "&fCross-dimension miner route with quartz support.", "NETHER_QUARTZ_ORE", "QUARTZ", "QUARTZ", "DAYLIGHT_DETECTOR", "IRON_PICKAXE", "COMPASS", 48),
                miningSeries("blackcore", "Black Core", "DEEPSLATE", "&8Deep stone pressure with deepslate grind.", "DEEPSLATE", "COBBLED_DEEPSLATE", "DEEPSLATE", "POLISHED_DEEPSLATE", "DIAMOND_PICKAXE", "SOUL_TORCH", 180)
        );
    }

    private void addDeepMiningAchievements(List<StarterAchievementSpec> specs) {
        addSeriesBundle(specs, "deep_mining", 10,
                miningSeries("deepslatefront", "Deepslate Front", "DEEPSLATE", "&8Lower-level route with heavier cave pressure.", "DEEPSLATE", "COBBLED_DEEPSLATE", "DEEPSLATE", "POLISHED_DEEPSLATE", "IRON_PICKAXE", "SOUL_TORCH", 180),
                miningSeries("slateiron", "Slate Iron", "DEEPSLATE_IRON_ORE", "&fIron extraction under deeper pressure.", "DEEPSLATE_IRON_ORE", "RAW_IRON", "IRON_INGOT", "IRON_BLOCK", "IRON_PICKAXE", "LANTERN", 70),
                miningSeries("slategold", "Slate Gold", "DEEPSLATE_GOLD_ORE", "&6Gold runs at dangerous depths.", "DEEPSLATE_GOLD_ORE", "RAW_GOLD", "GOLD_INGOT", "GOLD_BLOCK", "IRON_PICKAXE", "CLOCK", 58),
                miningSeries("slatered", "Slate Signal", "DEEPSLATE_REDSTONE_ORE", "&cTechnical mining chain for deep circuits.", "DEEPSLATE_REDSTONE_ORE", "REDSTONE", "REDSTONE", "COMPARATOR", "IRON_PICKAXE", "REDSTONE_TORCH", 92),
                miningSeries("slatelapis", "Slate Archive", "DEEPSLATE_LAPIS_ORE", "&9Deep lapis route tuned for rare finds.", "DEEPSLATE_LAPIS_ORE", "LAPIS_LAZULI", "LAPIS_LAZULI", "BOOK", "IRON_PICKAXE", "SPYGLASS", 56),
                miningSeries("slatediamond", "Slate Diamond", "DEEPSLATE_DIAMOND_ORE", "&bDiamond route with heavy lower-depth investment.", "DEEPSLATE_DIAMOND_ORE", "DIAMOND", "DIAMOND", "DIAMOND_BLOCK", "DIAMOND_PICKAXE", "WATER_BUCKET", 20),
                miningSeries("blackquartz", "Black Quartz", "NETHER_QUARTZ_ORE", "&7Rare route mixing Nether and deep mining pressure.", "NETHER_QUARTZ_ORE", "QUARTZ", "QUARTZ", "OBSERVER", "DIAMOND_PICKAXE", "RESPAWN_ANCHOR", 64),
                miningSeries("magmafault", "Magma Fault", "MAGMA_BLOCK", "&cHeat-heavy route with hazard survival.", "MAGMA_BLOCK", "MAGMA_CREAM", "OBSIDIAN", "FIRE_CHARGE", "DIAMOND_PICKAXE", "FIRE_CHARGE", 90),
                miningSeries("bedrockwill", "Bedrock Will", "CRYING_OBSIDIAN", "&5Brutal lower-depth marathon built for Hell runs.", "OBSIDIAN", "ANCIENT_DEBRIS", "NETHERITE_SCRAP", "CRYING_OBSIDIAN", "NETHERITE_PICKAXE", "RESPAWN_ANCHOR", 22),
                miningSeries("voidshaft", "Void Shaft", "SCULK", "&3Lower darkness route with rare deep materials.", "SCULK", "SCULK", "EXPERIENCE_BOTTLE", "SCULK_CATALYST", "DIAMOND_PICKAXE", "TORCH", 150),
                miningSeries("tuffline", "Tuff Line", "TUFF", "&8Long-form cave routing through mixed deep blocks.", "TUFF", "COBBLED_DEEPSLATE", "ANDESITE", "STONECUTTER", "IRON_PICKAXE", "LANTERN", 220),
                miningSeries("geodeshards", "Geode Shards", "AMETHYST_SHARD", "&dCrystal-focused route with cave range and crafting.", "AMETHYST_BLOCK", "AMETHYST_SHARD", "AMETHYST_SHARD", "SPYGLASS", "IRON_PICKAXE", "SPYGLASS", 18),
                miningSeries("ancientcore", "Ancient Core", "ANCIENT_DEBRIS", "&5Final deep-mining route tuned for brutal commitment.", "ANCIENT_DEBRIS", "ANCIENT_DEBRIS", "NETHERITE_SCRAP", "NETHERITE_INGOT", "NETHERITE_PICKAXE", "RESPAWN_ANCHOR", 14)
        );
    }

    private void addCombatExpansion(List<StarterAchievementSpec> specs) {
        addSeriesBundle(specs, "combat", 50,
                combatSeries("nightwatch", "Night Watch", "STONE_SWORD", "&cNight roaming route with basic mob control.", "ZOMBIE", "SPIDER", "ROTTEN_FLESH", "SHIELD", 18),
                combatSeries("graveyard", "Graveyard Sweep", "IRON_SWORD", "&7Skeleton-heavy ranged pressure route.", "SKELETON", "STRAY", "BONE", "BOW", 14),
                combatSeries("webbreaker", "Web Breaker", "COBWEB", "&7Spider pressure with movement recovery.", "SPIDER", "CAVE_SPIDER", "STRING", "SHEARS", 16),
                combatSeries("detonatorx", "Detonator X", "TNT", "&cCreeper chain built around explosive pressure.", "CREEPER", "CREEPER", "GUNPOWDER", "FLINT_AND_STEEL", 22),
                combatSeries("graveflame", "Grave Flame", "SOUL_TORCH", "&4Mixed mob route with soul-fire tone.", "ZOMBIE", "BLAZE", "BLAZE_POWDER", "SOUL_TORCH", 12),
                combatSeries("phantomhunt", "Phantom Hunt", "PHANTOM_MEMBRANE", "&bAir-pressure route with night survival.", "PHANTOM", "SKELETON", "PHANTOM_MEMBRANE", "BED", 8),
                combatSeries("swamproar", "Swamp Roar", "SLIME_BALL", "&aSlime and cave crawl route.", "SLIME", "SPIDER", "SLIME_BALL", "LEAD", 20),
                combatSeries("witchtrial", "Witch Trial", "BREWING_STAND", "&5Potion-era combat route with nasty pressure.", "WITCH", "PILLAGER", "REDSTONE", "MILK_BUCKET", 9),
                combatSeries("raiderline", "Raider Line", "CROSSBOW", "&6Late hostile route with raids and range.", "PILLAGER", "VINDICATOR", "EMERALD", "CROSSBOW", 10)
        );
    }

    private void addMonsterHunterAchievements(List<StarterAchievementSpec> specs) {
        addSeriesBundle(specs, "monster_hunter", 10,
                combatSeries("zombiecontract", "Zombie Contract", "ZOMBIE_HEAD", "&2Specific undead contract with cave pressure.", "ZOMBIE", "HUSK", "ROTTEN_FLESH", "IRON_SWORD", 28),
                combatSeries("bonecontract", "Bone Contract", "SKELETON_SKULL", "&fSkeletal hunter route with ranged pacing.", "SKELETON", "STRAY", "BONE", "BOW", 22),
                combatSeries("venomcontract", "Venom Contract", "FERMENTED_SPIDER_EYE", "&8Arachnid route with web pressure.", "SPIDER", "CAVE_SPIDER", "SPIDER_EYE", "SHEARS", 24),
                combatSeries("detonationcontract", "Detonation Contract", "GUNPOWDER", "&cCreeper-heavy bounty chain.", "CREEPER", "CREEPER", "GUNPOWDER", "FLINT_AND_STEEL", 24),
                combatSeries("spiritcontract", "Spirit Contract", "GHAST_TEAR", "&fAerial and ranged hunt route.", "GHAST", "PHANTOM", "GHAST_TEAR", "BOW", 8),
                combatSeries("flamecontract", "Flame Contract", "BLAZE_ROD", "&6Flame hunt with fortress pressure.", "BLAZE", "MAGMA_CUBE", "BLAZE_ROD", "FIRE_CHARGE", 12),
                combatSeries("shadowcontract", "Shadow Contract", "ENDER_PEARL", "&5Enderman route with pearl mobility.", "ENDERMAN", "ENDERMAN", "ENDER_PEARL", "ENDER_PEARL", 16),
                combatSeries("raidercontract", "Raider Contract", "OMINOUS_BOTTLE", "&6Outpost and raid hunter route.", "PILLAGER", "VINDICATOR", "EMERALD", "SHIELD", 12),
                combatSeries("ancientcontract", "Ancient Contract", "WITHER_SKELETON_SKULL", "&5Brutal late hostile contract for Hell progression.", "WITHER_SKELETON", "BLAZE", "BONE", "TOTEM_OF_UNDYING", 8),
                combatSeries("wardenmark", "Warden Mark", "SCULK_SHRIEKER", "&3High-risk darkness contract.", "WARDEN", "WARDEN", "SCULK", "WOOL", 1),
                combatSeries("guardianmark", "Guardian Mark", "PRISMARINE_SHARD", "&9Ocean monument hunt route.", "GUARDIAN", "ELDER_GUARDIAN", "PRISMARINE_SHARD", "TRIDENT", 8),
                combatSeries("beastcontract", "Beast Contract", "RAVAGER_SPAWN_EGG", "&4Heavy melee pressure against raid beasts.", "RAVAGER", "VINDICATOR", "SADDLE", "CROSSBOW", 4),
                combatSeries("infernalcontract", "Infernal Contract", "NETHER_STAR", "&5Endgame prestige route for relentless hunters.", "WITHER_SKELETON", "ENDERMAN", "NETHER_STAR", "TOTEM_OF_UNDYING", 14)
        );
    }

    private void addAnimalHunterAchievements(List<StarterAchievementSpec> specs) {
        addSeriesBundle(specs, "animal_hunter", 10,
                animalSeries("fieldmeat", "Field Meat", "COOKED_BEEF", "&ePassive hunting route for food pressure.", "COW", "PIG", "BEEF", "STONE_AXE", 18),
                animalSeries("fletchline", "Fletch Line", "FEATHER", "&fBird route focused on feathers and food.", "CHICKEN", "RABBIT", "FEATHER", "BOW", 22),
                animalSeries("wooltrail", "Wool Trail", "WHITE_WOOL", "&7Mixed sheep route with resource utility.", "SHEEP", "SHEEP", "WHITE_WOOL", "SHEARS", 28),
                animalSeries("hidepath", "Hide Path", "LEATHER", "&6Leather route with tougher farm pressure.", "COW", "HORSE", "LEATHER", "ITEM_FRAME", 16),
                animalSeries("porkmarch", "Pork March", "COOKED_PORKCHOP", "&cFood stockpile route for long sessions.", "PIG", "PIG", "PORKCHOP", "CAMPFIRE", 30),
                animalSeries("rabbitline", "Rabbit Line", "RABBIT_FOOT", "&eSmall-target route with jump-heavy pacing.", "RABBIT", "FOX", "RABBIT_HIDE", "RABBIT_STEW", 10),
                animalSeries("goatroute", "Goat Route", "GOAT_HORN", "&fMountain hunter route with mobility pressure.", "GOAT", "SHEEP", "MUTTON", "LEATHER_BOOTS", 12),
                animalSeries("cameltrail", "Camel Trail", "SADDLE", "&6Desert pack route with utility crafting.", "CAMEL", "HORSE", "LEATHER", "CHEST", 6),
                animalSeries("wildlarder", "Wild Larder", "BARREL", "&6Broader hunting route built around storage and supply.", "COW", "CHICKEN", "COOKED_BEEF", "BARREL", 26),
                animalSeries("packmaster", "Pack Master", "LEAD", "&eControl route that mixes hunting with utility tools.", "LLAMA", "WOLF", "LEATHER", "LEAD", 8),
                animalSeries("arcticlarder", "Arctic Larder", "COD", "&bCold-region food route with mixed drops.", "RABBIT", "FOX", "COD", "CAMPFIRE", 14),
                animalSeries("goldenpantry", "Golden Pantry", "GOLDEN_CARROT", "&6Premium food route with high-volume hunting.", "COW", "PIG", "COOKED_BEEF", "GOLDEN_CARROT", 34),
                animalSeries("hellfeast", "Hell Feast", "RABBIT_STEW", "&5Brutal ranchless supply route for dedicated hunters.", "RABBIT", "GOAT", "RABBIT_FOOT", "RABBIT_STEW", 18)
        );
    }

    private void addFarmingExpansion(List<StarterAchievementSpec> specs) {
        addSeriesBundle(specs, "farming", 50,
                farmingSeries("rootline", "Root Line", "CARROT", "&6Root crop route with carrots and potatoes.", "CARROT", "POTATO", "BAKED_POTATO", "GOLDEN_CARROT", 42),
                farmingSeries("beetworks", "Beet Works", "BEETROOT", "&cBeetroot route with color and throughput.", "BEETROOT", "BEETROOT", "BEETROOT_SOUP", "FLOWER_POT", 60),
                farmingSeries("melonmarch", "Melon March", "MELON", "&aHydrated crop route with melon pressure.", "MELON", "PUMPKIN", "MELON_SLICE", "GLISTERING_MELON_SLICE", 34),
                farmingSeries("wartkeeper", "Wart Keeper", "NETHER_WART", "&5Nether crop route folded into farm progression.", "NETHER_WART", "NETHER_WART", "WARPED_FUNGUS", "POTION", 28),
                farmingSeries("hivehand", "Hive Hand", "HONEYCOMB", "&6Farming-adjacent route with bee support.", "WHEAT", "CARROT", "HONEY_BOTTLE", "BEE_NEST", 58),
                farmingSeries("seedbank", "Seed Bank", "WHEAT_SEEDS", "&aVolume route for broad field upkeep.", "WHEAT", "BEETROOT", "BREAD", "CHEST", 88),
                farmingSeries("orchardrise", "Orchard Rise", "APPLE", "&eTree and crop mix for wider production.", "WHEAT", "POTATO", "APPLE", "COMPOSTER", 72),
                farmingSeries("harvestorder", "Harvest Order", "GOLDEN_HOE", "&6Structured farm route with longer rotation loops.", "WHEAT", "CARROT", "BREAD", "GOLDEN_HOE", 120),
                farmingSeries("sunfield", "Sun Field", "LANTERN", "&ePolished late farming route with heavy upkeep.", "POTATO", "MELON", "PUMPKIN_PIE", "LANTERN", 160)
        );
    }

    private void addBreedingAchievements(List<StarterAchievementSpec> specs) {
        addSeriesBundle(specs, "breeding", 10,
                breedingSeries("cowline", "Cow Line", "LEAD", "&fCow breeding route with food output.", "COW", "BEEF", "LEATHER", "WHEAT", 10),
                breedingSeries("sheepline", "Sheep Line", "WHITE_WOOL", "&7Sheep breeding route with wool utility.", "SHEEP", "WHITE_WOOL", "MUTTON", "WHEAT", 12),
                breedingSeries("pigline", "Pig Line", "CARROT_ON_A_STICK", "&dPig breeding route with carrot support.", "PIG", "PORKCHOP", "CARROT", "CARROT_ON_A_STICK", 14),
                breedingSeries("chickenline", "Chicken Line", "EGG", "&eChicken route with eggs and feathers.", "CHICKEN", "EGG", "FEATHER", "WHEAT_SEEDS", 18),
                breedingSeries("rabbitline", "Rabbit Line", "RABBIT_STEW", "&6Rabbit route with smaller fast-cycle breeding.", "RABBIT", "RABBIT_HIDE", "RABBIT_FOOT", "DANDELION", 8),
                breedingSeries("goatline", "Goat Line", "GOAT_HORN", "&fMountain breeding route with utility drops.", "GOAT", "MUTTON", "GOAT_HORN", "WHEAT", 6),
                breedingSeries("horseyard", "Horse Yard", "SADDLE", "&6Stable route with rarer breeding loops.", "HORSE", "LEATHER", "LEATHER", "GOLDEN_CARROT", 5),
                breedingSeries("camelyard", "Camel Yard", "CHEST", "&eDesert stable route with longer loops.", "CAMEL", "LEATHER", "LEATHER", "CACTUS", 4),
                breedingSeries("packyard", "Pack Yard", "LEAD", "&dMixed ranch route for sustained breeding volume.", "LLAMA", "LEATHER", "CARPET", "HAY_BLOCK", 5),
                breedingSeries("barnmaster", "Barn Master", "HAY_BLOCK", "&6Broad barn route tuned for high output.", "COW", "BEEF", "LEATHER", "HAY_BLOCK", 22),
                breedingSeries("fieldkin", "Field Kin", "WHEAT", "&aField breeding route that rewards upkeep.", "SHEEP", "MUTTON", "WHITE_WOOL", "WHEAT", 20),
                breedingSeries("floodherd", "Flood Herd", "WATER_BUCKET", "&bLarger herd route with infrastructure pressure.", "PIG", "PORKCHOP", "LEATHER", "WATER_BUCKET", 18),
                breedingSeries("hellstable", "Hell Stable", "ENCHANTED_GOLDEN_APPLE", "&5Brutal high-volume ranch route with premium supplies.", "HORSE", "LEATHER", "SADDLE", "GOLDEN_CARROT", 12)
        );
    }

    private void addSurvivalExpansion(List<StarterAchievementSpec> specs) {
        addSeriesBundle(specs, "survival", 50,
                survivalSeries("nightshift", "Night Shift", "CLOCK", "&7Night uptime route with endurance pressure.", "ANY", "BREAD", "SHIELD", 40),
                survivalSeries("dawnmarch", "Dawn March", "COMPASS", "&eLong-road survival route with broad output.", "NORMAL", "COOKED_BEEF", "CAMPFIRE", 60),
                survivalSeries("emberwatch", "Ember Watch", "FIRE_CHARGE", "&cDanger-heavy route leaning on combat survival.", "NETHER", "MAGMA_CREAM", "FIRE_CHARGE", 26),
                survivalSeries("voidwatch", "Void Watch", "ENDER_PEARL", "&5Late survival route with End pressure.", "THE_END", "CHORUS_FRUIT", "ENDER_PEARL", 18),
                survivalSeries("rationline", "Ration Line", "COOKED_BEEF", "&6Supply-oriented survival route for long sessions.", "ANY", "BREAD", "GOLDEN_CARROT", 52),
                survivalSeries("ironblood", "Iron Blood", "IRON_CHESTPLATE", "&fSurvival route focused on pressure tolerance.", "ANY", "IRON_INGOT", "IRON_SWORD", 74),
                survivalSeries("ashenwill", "Ashen Will", "SOUL_TORCH", "&8Mixed biome endurance route.", "ANY", "COAL", "SOUL_TORCH", 80),
                survivalSeries("stormproof", "Stormproof", "WATER_BUCKET", "&bRoute focused on harsh recovery and mobility.", "ANY", "COD", "WATER_BUCKET", 58),
                survivalSeries("lastember", "Last Ember", "TOTEM_OF_UNDYING", "&5Brutal uptime route for serious survivors.", "ANY", "TOTEM_OF_UNDYING", "TOTEM_OF_UNDYING", 24)
        );
    }

    private void addAdventureExpansion(List<StarterAchievementSpec> specs) {
        addSeriesBundle(specs, "adventure", 50,
                travelSeries("ridgewalk", "Ridge Walk", "COMPASS", "&bTrail route with long horizontal travel.", "ANY", "MAP", "COMPASS", 2600),
                travelSeries("skyline", "Skyline Route", "SPYGLASS", "&fViewpoint route with scouting tools.", "ANY", "SPYGLASS", "SPYGLASS", 3200),
                travelSeries("supplydash", "Supply Dash", "CHEST_MINECART", "&6Travel route with loot and transport support.", "ANY", "BREAD", "OAK_BOAT", 2800),
                travelSeries("wildcontract", "Wild Contract", "MAP", "&aExploration route with mixed natural gathering.", "ANY", "APPLE", "MAP", 3600),
                travelSeries("raideroad", "Raid Road", "CROSSBOW", "&cAdventure route through dangerous encounters.", "ANY", "ARROW", "CROSSBOW", 2200),
                travelSeries("frontierloop", "Frontier Loop", "LEATHER_BOOTS", "&6Pure travel loop with steady movement strain.", "ANY", "LEATHER", "LEATHER_BOOTS", 4400),
                travelSeries("atlaspath", "Atlas Path", "RECOVERY_COMPASS", "&eAdvanced explorer route with recovery gear.", "ANY", "PAPER", "RECOVERY_COMPASS", 5200),
                travelSeries("wandershard", "Wander Shard", "AMETHYST_SHARD", "&dExplorer route with rare detours.", "ANY", "AMETHYST_SHARD", "SPYGLASS", 6000),
                travelSeries("hellodyssey", "Hell Odyssey", "ELYTRA", "&5Brutal exploration chain built for serious roamers.", "ANY", "FIREWORK_ROCKET", "ELYTRA", 8000)
        );
    }

    private void addExplorationAchievements(List<StarterAchievementSpec> specs) {
        addSeriesBundle(specs, "exploration", 10,
                travelSeries("greenmap", "Green Map", "MAP", "&aStarter explorer route through the overworld.", "NORMAL", "PAPER", "MAP", 2400),
                travelSeries("shorechart", "Shore Chart", "SPYGLASS", "&bTravel route with coastal pacing.", "NORMAL", "COD", "OAK_BOAT", 2800),
                travelSeries("cliffsurvey", "Cliff Survey", "SPYGLASS", "&fHigh-ground scouting route with jump pressure.", "NORMAL", "SPYGLASS", "SPYGLASS", 3200),
                travelSeries("deeptrail", "Deep Trail", "LANTERN", "&8Cave exploration route with longer pathing.", "NORMAL", "TORCH", "LANTERN", 3600),
                travelSeries("embertrail", "Ember Trail", "FIRE_CHARGE", "&4Dimension hop route into fire-heavy zones.", "NETHER", "QUARTZ", "FIRE_CHARGE", 2200),
                travelSeries("voidtrail", "Void Trail", "ENDER_PEARL", "&5Void route with late-game movement.", "THE_END", "CHORUS_FRUIT", "ENDER_PEARL", 1800),
                travelSeries("faratlas", "Far Atlas", "RECOVERY_COMPASS", "&eLong-distance route tuned for serious walkers.", "ANY", "COMPASS", "RECOVERY_COMPASS", 4600),
                travelSeries("windpath", "Wind Path", "FEATHER", "&bFast-foot route with jump cadence.", "ANY", "FEATHER", "RABBIT_FOOT", 5200),
                travelSeries("startrail", "Star Trail", "AMETHYST_SHARD", "&dLate travel route with rare find support.", "ANY", "AMETHYST_SHARD", "MAP", 6200),
                travelSeries("blackatlas", "Black Atlas", "ELYTRA", "&5Brutal long-range route for elite explorers.", "ANY", "FIREWORK_ROCKET", "ELYTRA", 8800),
                travelSeries("glacierchart", "Glacier Chart", "PACKED_ICE", "&bCold travel route with terrain pressure.", "NORMAL", "COD", "LEATHER_BOOTS", 3400),
                travelSeries("dunepassage", "Dune Passage", "SANDSTONE", "&eDry-land trek route with resource strain.", "NORMAL", "CACTUS", "WATER_BUCKET", 3800),
                travelSeries("stormchart", "Storm Chart", "TRIDENT", "&9Harsh route for water and land transitions.", "ANY", "KELP", "OAK_BOAT", 5600)
        );
    }

    private void addPvpExpansion(List<StarterAchievementSpec> specs) {
        addSeriesBundle(specs, "pvp", 50,
                pvpSeries("duelcraft", "Duel Craft", "IRON_SWORD", "&dWeapon-and-heal duel route.", 3),
                pvpSeries("gladiator", "Gladiator Step", "DIAMOND_SWORD", "&6Arena route with tighter survival pressure.", 5),
                pvpSeries("pearldance", "Pearl Dance", "ENDER_PEARL", "&bMobility-heavy PvP route.", 7),
                pvpSeries("shieldbreak", "Shield Break", "SHIELD", "&cPressure route built around extended exchanges.", 9),
                pvpSeries("lowhp", "Last Heart", "TOTEM_OF_UNDYING", "&5Clutch-styled route with brutal recovery pacing.", 11),
                pvpSeries("rangepressure", "Range Pressure", "BOW", "&6Bow-focused PvP route.", 6),
                pvpSeries("axeorder", "Axe Order", "NETHERITE_AXE", "&4Heavy-hit route with sustained fights.", 8),
                pvpSeries("stormline", "Storm Line", "TRIDENT", "&9Specialized route for utility PvP.", 4),
                pvpSeries("bloodcrown", "Blood Crown", "NETHER_STAR", "&5Prestige PvP route for top-end pressure.", 13)
        );
    }

    private void addNetherExpansion(List<StarterAchievementSpec> specs) {
        addSeriesBundle(specs, "nether", 50,
                combatSeries("quartzmarch", "Quartz March", "QUARTZ", "&fTravel and loot route across the Nether.", "PIGLIN", "MAGMA_CUBE", "QUARTZ", "FIRE_CHARGE", 24),
                combatSeries("soulforge", "Soul Forge", "SOUL_TORCH", "&8Soul-sand route with fire control.", "WITHER_SKELETON", "BLAZE", "BONE", "SOUL_TORCH", 10),
                combatSeries("bastionline", "Bastion Line", "GILDED_BLACKSTONE", "&6High-pressure route themed around bastions.", "PIGLIN_BRUTE", "PIGLIN", "GOLD_NUGGET", "CROSSBOW", 6),
                miningSeries("blackstone", "Blackstone Route", "BLACKSTONE", "&8Nether construction route with dangerous mining.", "BLACKSTONE", "BLACKSTONE", "GOLD_INGOT", "POLISHED_BLACKSTONE_BRICKS", "IRON_PICKAXE", "FIRE_CHARGE", 120),
                combatSeries("ashfury", "Ash Fury", "MAGMA_BLOCK", "&cMagma-and-ghast late route.", "MAGMA_CUBE", "GHAST", "MAGMA_CREAM", "BOW", 12),
                combatSeries("infernalrelay", "Infernal Relay", "RESPAWN_ANCHOR", "&5Late Nether route with anchor logistics.", "WITHER_SKELETON", "PIGLIN_BRUTE", "GLOWSTONE_DUST", "RESPAWN_ANCHOR", 8),
                miningSeries("debrisrelay", "Debris Relay", "ANCIENT_DEBRIS", "&5Ancient debris processing route.", "ANCIENT_DEBRIS", "ANCIENT_DEBRIS", "NETHERITE_SCRAP", "NETHERITE_INGOT", "DIAMOND_PICKAXE", "RESPAWN_ANCHOR", 18),
                combatSeries("blazecrown", "Blaze Crown", "BLAZE_ROD", "&6Brutal blaze-fortress prestige route.", "BLAZE", "WITHER_SKELETON", "BLAZE_ROD", "FIRE_CHARGE", 18),
                combatSeries("hellcrown", "Hell Crown", "CRYING_OBSIDIAN", "&5Final Nether prestige route for elite Hell runs.", "WITHER_SKELETON", "BLAZE", "ANCIENT_DEBRIS", "TOTEM_OF_UNDYING", 16)
        );
    }

    private void addEndExpansion(List<StarterAchievementSpec> specs) {
        addSeriesBundle(specs, "end", 50,
                travelSeries("chorusline", "Chorus Line", "CHORUS_FRUIT", "&dOuter-End travel route with chorus loops.", "THE_END", "CHORUS_FRUIT", "CHORUS_FRUIT", 2400),
                combatSeries("pearlstorm", "Pearl Storm", "ENDER_PEARL", "&5Pearl-heavy End route under pressure.", "ENDERMAN", "ENDERMAN", "ENDER_PEARL", "ENDER_PEARL", 28),
                miningSeries("purpurroute", "Purpur Route", "PURPUR_BLOCK", "&7End-city material route with harsh travel.", "PURPUR_BLOCK", "CHORUS_FRUIT", "PURPUR_BLOCK", "END_ROD", "DIAMOND_PICKAXE", "ENDER_PEARL", 84),
                combatSeries("crystalwatch", "Crystal Watch", "END_CRYSTAL", "&cHigh-risk End chain with crystal support.", "ENDERMAN", "SHULKER", "CHORUS_FRUIT", "END_CRYSTAL", 14),
                combatSeries("shulkerline", "Shulker Line", "SHULKER_SHELL", "&5Late End route with city pressure.", "SHULKER", "ENDERMAN", "SHULKER_SHELL", "ENDER_CHEST", 10),
                travelSeries("outeratlas", "Outer Atlas", "ELYTRA", "&bDistance-heavy End exploration route.", "THE_END", "FIREWORK_ROCKET", "ELYTRA", 5200),
                combatSeries("voidcrown", "Void Crown", "DRAGON_HEAD", "&5Prestige End route with brutal grind and risk.", "SHULKER", "ENDERMAN", "DRAGON_BREATH", "TOTEM_OF_UNDYING", 20),
                travelSeries("midnightend", "Midnight End", "BLACK_STAINED_GLASS", "&8Brutal late-game End march.", "THE_END", "ENDER_PEARL", "RECOVERY_COMPASS", 7000),
                miningSeries("obsidiangate", "Obsidian Gate", "OBSIDIAN", "&5Defensive End route with hard material loops.", "OBSIDIAN", "OBSIDIAN", "ENDER_PEARL", "END_CRYSTAL", "DIAMOND_PICKAXE", "ENDER_PEARL", 56)
        );
    }

    private void addOceanAchievements(List<StarterAchievementSpec> specs) {
        addSeriesBundle(specs, "ocean", 10,
                travelSeries("shorebreak", "Shore Break", "OAK_BOAT", "&bStarter sea travel route.", "NORMAL", "COD", "OAK_BOAT", 1800),
                travelSeries("deepblue", "Deep Blue", "HEART_OF_THE_SEA", "&9Open water route with broad travel pressure.", "NORMAL", "KELP", "OAK_BOAT", 2600),
                combatSeries("guardianwake", "Guardian Wake", "PRISMARINE_SHARD", "&3Sea-combat route around guardians.", "GUARDIAN", "DROWNED", "PRISMARINE_SHARD", "TRIDENT", 16),
                combatSeries("drownedmarch", "Drowned March", "TRIDENT", "&9Sunken combat route with drowned pressure.", "DROWNED", "GUARDIAN", "TRIDENT", "TRIDENT", 14),
                animalSeries("fishingwake", "Fishing Wake", "COD", "&bFood route mixing fish and sea travel.", "SALMON", "COD", "COD", "FISHING_ROD", 28),
                travelSeries("reefline", "Reef Line", "TURTLE_SCUTE", "&aSea-route with utility and travel.", "NORMAL", "SEAGRASS", "WATER_BUCKET", 3000),
                combatSeries("monumentline", "Monument Line", "SEA_LANTERN", "&5Late ocean combat route with monument pressure.", "ELDER_GUARDIAN", "GUARDIAN", "PRISMARINE_CRYSTALS", "MILK_BUCKET", 6),
                travelSeries("stormtide", "Storm Tide", "CONDUIT", "&bLong ocean route for persistent voyagers.", "NORMAL", "KELP", "CONDUIT", 4200),
                combatSeries("abysscrown", "Abyss Crown", "CONDUIT", "&5Brutal sea prestige route.", "ELDER_GUARDIAN", "DROWNED", "NAUTILUS_SHELL", "CONDUIT", 10),
                travelSeries("currentatlas", "Current Atlas", "SPYGLASS", "&eWater-scout route with long patrol lines.", "NORMAL", "SPYGLASS", "SPYGLASS", 3600),
                animalSeries("turtleward", "Turtle Ward", "TURTLE_HELMET", "&aBeach survival and turtle route.", "TURTLE", "COD", "TURTLE_SCUTE", "TURTLE_HELMET", 8),
                combatSeries("frostwake", "Frost Wake", "BLUE_ICE", "&bCold-water route under mobility pressure.", "DROWNED", "GUARDIAN", "COD", "WATER_BUCKET", 18),
                travelSeries("blacktide", "Black Tide", "BLACK_STAINED_GLASS", "&5Brutal ocean marathon with elite pacing.", "NORMAL", "HEART_OF_THE_SEA", "CONDUIT", 6400)
        );
    }

    private void addMovementAchievements(List<StarterAchievementSpec> specs) {
        addSeriesBundle(specs, "movement", 10,
                travelSeries("stride", "Stride", "FEATHER", "&bIntro movement route.", "ANY", "RABBIT_FOOT", "LEATHER_BOOTS", 2600),
                travelSeries("springstep", "Spring Step", "RABBIT_FOOT", "&aJump rhythm route.", "ANY", "RABBIT_FOOT", "RABBIT_FOOT", 3200),
                travelSeries("traildash", "Trail Dash", "SUGAR", "&eDistance route with speed flavor.", "ANY", "SUGAR", "SUGAR", 4000),
                travelSeries("bootsline", "Boots Line", "LEATHER_BOOTS", "&6Travel route with gear flavor.", "ANY", "LEATHER", "LEATHER_BOOTS", 4600),
                travelSeries("clockline", "Clock Line", "CLOCK", "&eSession and movement blended route.", "ANY", "CLOCK", "CLOCK", 5200),
                travelSeries("compassline", "Compass Line", "COMPASS", "&bNavigation-heavy route.", "ANY", "COMPASS", "COMPASS", 6000),
                travelSeries("pearlhop", "Pearl Hop", "ENDER_PEARL", "&5Teleport-flavored movement route.", "ANY", "ENDER_PEARL", "ENDER_PEARL", 6800),
                travelSeries("windvault", "Wind Vault", "ELYTRA", "&7Advanced route with mobility commitment.", "ANY", "FIREWORK_ROCKET", "ELYTRA", 7600),
                travelSeries("hellrun", "Hell Run", "CRYING_OBSIDIAN", "&5Brutal movement route for relentless roamers.", "ANY", "SOUL_TORCH", "ENDER_PEARL", 9200),
                travelSeries("gapstorm", "Gap Storm", "SLIME_BALL", "&bJump-heavy route tuned for pace.", "ANY", "SLIME_BALL", "SLIME_BLOCK", 5200),
                travelSeries("atlasstep", "Atlas Step", "MAP", "&eExplorer-flavored distance route.", "ANY", "MAP", "MAP", 5800),
                travelSeries("safefall", "Safe Fall", "WATER_BUCKET", "&bRecovery flavored route with practical tools.", "ANY", "COD", "WATER_BUCKET", 4800),
                travelSeries("nightstride", "Night Stride", "SOUL_LANTERN", "&5Late route with session endurance and movement pressure.", "ANY", "SOUL_TORCH", "SOUL_LANTERN", 10400)
        );
    }

    private void addBuilderAchievements(List<StarterAchievementSpec> specs) {
        addSeriesBundle(specs, "builder", 10,
                builderSeries("stoneframe", "Stone Frame", "STONE_BRICKS", "&7Core builder route around stone framing.", "STONE", "STONE_BRICKS", "STONE_BRICKS", 120),
                builderSeries("woodframe", "Wood Frame", "OAK_PLANKS", "&6Wood route for early structures.", "OAK_LOG", "OAK_PLANKS", "CHEST", 96),
                builderSeries("brickrise", "Brick Rise", "BRICKS", "&cProcessed build route with heavier material pressure.", "CLAY", "BRICKS", "BRICKS", 84),
                builderSeries("glassline", "Glass Line", "GLASS", "&fRefined structure route with windows and smelting.", "SAND", "GLASS", "GLASS_PANE", 160),
                builderSeries("blackstonework", "Blackstone Work", "BLACKSTONE", "&8Nether build route with harsher supply chain.", "BLACKSTONE", "BLACKSTONE", "POLISHED_BLACKSTONE_BRICKS", 88),
                builderSeries("lanternhall", "Lantern Hall", "LANTERN", "&eDecor route focused on light and polish.", "IRON_INGOT", "TORCH", "LANTERN", 72),
                builderSeries("roofline", "Roof Line", "BRICK_SLAB", "&6Mixed structure route for finished roofs.", "BRICKS", "BRICK_SLAB", "BRICK_STAIRS", 110),
                builderSeries("graniteform", "Granite Form", "GRANITE", "&cStone-family route for varied builds.", "GRANITE", "POLISHED_GRANITE", "STONECUTTER", 140),
                builderSeries("hellcitadel", "Hell Citadel", "CRYING_OBSIDIAN", "&5Brutal builder route with high-volume materials.", "OBSIDIAN", "CRYING_OBSIDIAN", "RESPAWN_ANCHOR", 68),
                builderSeries("storagewing", "Storage Wing", "BARREL", "&6Utility-build route with practical structures.", "OAK_LOG", "BARREL", "CHEST", 100),
                builderSeries("quartzhall", "Quartz Hall", "QUARTZ_BLOCK", "&fPremium build route with rare polishing.", "QUARTZ", "QUARTZ_BLOCK", "QUARTZ_STAIRS", 64),
                builderSeries("deepslatekeep", "Deepslate Keep", "DEEPSLATE_BRICKS", "&8Deep architectural route with heavy stone demands.", "DEEPSLATE", "DEEPSLATE_BRICKS", "DEEPSLATE_TILES", 170),
                builderSeries("skyfort", "Sky Fort", "COPPER_BULB", "&5Prestige route for large-scale projects.", "COPPER_INGOT", "COPPER_BLOCK", "COPPER_BULB", 90)
        );
    }

    private void addCollectorAchievements(List<StarterAchievementSpec> specs) {
        addSeriesBundle(specs, "collector", 10,
                collectSeries("orestock", "Ore Stock", "CHEST", "&6Broad ore stockpiling route.", "IRON_INGOT", "GOLD_INGOT", "CHEST", 64),
                collectSeries("gemvault", "Gem Vault", "EMERALD", "&aRare-value route around gems and pearls.", "EMERALD", "DIAMOND", "ENDER_PEARL", 18),
                collectSeries("foodcache", "Food Cache", "BARREL", "&eFood reserve route.", "BREAD", "COOKED_BEEF", "BARREL", 84),
                collectSeries("mobdrops", "Mob Drops", "BONE", "&7Drop-collection route from hostile kills.", "BONE", "STRING", "GUNPOWDER", 96),
                collectSeries("fishercache", "Fisher Cache", "COD", "&bWater-sourced collection route.", "COD", "SALMON", "KELP", 92),
                collectSeries("ranchcache", "Ranch Cache", "LEATHER", "&6Animal-drop collection route.", "LEATHER", "WHITE_WOOL", "EGG", 74),
                collectSeries("nethercache", "Nether Cache", "BLAZE_ROD", "&4Nether material reserve route.", "BLAZE_ROD", "QUARTZ", "MAGMA_CREAM", 36),
                collectSeries("endcache", "End Cache", "CHORUS_FRUIT", "&5End reserve route with late-game items.", "CHORUS_FRUIT", "ENDER_PEARL", "SHULKER_SHELL", 20),
                collectSeries("toolstock", "Tool Stock", "ANVIL", "&7Practical stockpile route mixing utility items.", "TORCH", "IRON_INGOT", "WATER_BUCKET", 120),
                collectSeries("festivalstock", "Festival Stock", "FIREWORK_ROCKET", "&dFlashier collection route with crafted items.", "PAPER", "GUNPOWDER", "FIREWORK_ROCKET", 90),
                collectSeries("vaulted", "Vaulted", "ENDER_CHEST", "&5Higher-volume storage route.", "OBSIDIAN", "ENDER_PEARL", "ENDER_CHEST", 44),
                collectSeries("darksupply", "Dark Supply", "SCULK", "&8Late route around deep drops and rare finds.", "SCULK", "EXPERIENCE_BOTTLE", "SOUL_TORCH", 70),
                collectSeries("hellvault", "Hell Vault", "NETHER_STAR", "&5Brutal endgame stockpile route.", "ANCIENT_DEBRIS", "TOTEM_OF_UNDYING", "NETHER_STAR", 10)
        );
    }

    private void addCrafterAchievements(List<StarterAchievementSpec> specs) {
        addSeriesBundle(specs, "crafter", 10,
                craftSeries("toolbench", "Tool Bench", "CRAFTING_TABLE", "&6Starter crafting route around tools.", "STICK", "STONE_PICKAXE", "TORCH", "CRAFTING_TABLE", 30),
                craftSeries("forgekit", "Forge Kit", "IRON_PICKAXE", "&fIron crafting route with wider output.", "IRON_INGOT", "IRON_PICKAXE", "SHIELD", "ANVIL", 24),
                craftSeries("fieldkitchen", "Field Kitchen", "BREAD", "&eFood crafting route.", "WHEAT", "BREAD", "CAMPFIRE", "PUMPKIN_PIE", 44),
                craftSeries("redkit", "Red Kit", "REPEATER", "&cRedstone crafting route.", "REDSTONE", "REPEATER", "COMPARATOR", "OBSERVER", 36),
                craftSeries("sailkit", "Sail Kit", "OAK_BOAT", "&bTravel utility crafting route.", "OAK_PLANKS", "OAK_BOAT", "CHEST", "COMPASS", 34),
                craftSeries("warprep", "War Prep", "DIAMOND_SWORD", "&cCombat crafting route.", "DIAMOND", "DIAMOND_SWORD", "SHIELD", "BOW", 12),
                craftSeries("farmprep", "Farm Prep", "GOLDEN_HOE", "&aFarming prep route.", "WHEAT", "GOLDEN_HOE", "BREAD", "COMPOSTER", 38),
                craftSeries("quartzwork", "Quartz Work", "QUARTZ_BLOCK", "&fPolished decor crafting route.", "QUARTZ", "QUARTZ_BLOCK", "DAYLIGHT_DETECTOR", "QUARTZ_STAIRS", 18),
                craftSeries("deepcraft", "Deep Craft", "SPYGLASS", "&8Rare-material crafting route.", "AMETHYST_SHARD", "SPYGLASS", "LANTERN", "TINTED_GLASS", 20),
                craftSeries("anchorprep", "Anchor Prep", "RESPAWN_ANCHOR", "&5Late-game crafting route with harsh ingredients.", "GLOWSTONE_DUST", "RESPAWN_ANCHOR", "CRYING_OBSIDIAN", "END_CRYSTAL", 12),
                craftSeries("rocketlab", "Rocket Lab", "FIREWORK_ROCKET", "&dMobility crafting route.", "PAPER", "FIREWORK_ROCKET", "MAP", "COMPASS", 42),
                craftSeries("vaultcraft", "Vault Craft", "ENDER_CHEST", "&5Storage-heavy high-tier crafting route.", "OBSIDIAN", "ENDER_CHEST", "SHULKER_BOX", "ANVIL", 14),
                craftSeries("hellforge", "Hell Forge", "NETHERITE_INGOT", "&5Brutal prestige crafting route.", "NETHERITE_SCRAP", "NETHERITE_INGOT", "NETHERITE_SWORD", "NETHERITE_PICKAXE", 6)
        );
    }

    private void addSmelterAchievements(List<StarterAchievementSpec> specs) {
        addSeriesBundle(specs, "smelter", 10,
                smelterSeries("coalheat", "Coal Heat", "FURNACE", "&7Starter furnace throughput route.", "COAL", "RAW_IRON", "IRON_INGOT", "FURNACE", 42),
                smelterSeries("ironflow", "Iron Flow", "BLAST_FURNACE", "&fIron-focused furnace line.", "COAL", "RAW_IRON", "IRON_INGOT", "BLAST_FURNACE", 56),
                smelterSeries("goldflow", "Gold Flow", "GOLD_INGOT", "&6Gold smelting route.", "COAL", "RAW_GOLD", "GOLD_INGOT", "CLOCK", 40),
                smelterSeries("glassflow", "Glass Flow", "GLASS", "&fSand-to-glass processing line.", "COAL", "SAND", "GLASS", "GLASS_PANE", 70),
                smelterSeries("stoneflow", "Stone Flow", "SMOOTH_STONE", "&7Stone processing route.", "COAL", "COBBLESTONE", "STONE", "SMOOTH_STONE", 120),
                smelterSeries("brickflow", "Brick Flow", "BRICKS", "&cClay and brick smelting route.", "COAL", "CLAY_BALL", "BRICK", "BRICKS", 80),
                smelterSeries("copperflow", "Copper Flow", "COPPER_INGOT", "&6Copper processing route.", "COAL", "RAW_COPPER", "COPPER_INGOT", "COPPER_BLOCK", 68),
                smelterSeries("quartzfire", "Quartz Fire", "QUARTZ_BLOCK", "&fCross-dimension high-temperature route.", "BLAZE_ROD", "NETHER_QUARTZ_ORE", "QUARTZ", "QUARTZ_BLOCK", 30),
                smelterSeries("obsidianheat", "Obsidian Heat", "LAVA_BUCKET", "&cHazard-adjacent processing route.", "COAL", "OBSIDIAN", "STONE", "LAVA_BUCKET", 22),
                smelterSeries("blackforge", "Black Forge", "SMITHING_TABLE", "&8Processed late-game route with smithing support.", "COAL", "ANCIENT_DEBRIS", "NETHERITE_SCRAP", "SMITHING_TABLE", 10),
                smelterSeries("kilnmaster", "Kiln Master", "SMOKER", "&6Dedicated processing route for steady throughput.", "COAL", "RAW_IRON", "IRON_INGOT", "SMOKER", 90),
                smelterSeries("heatnetwork", "Heat Network", "HOPPER", "&7Industrial route with automation flavor.", "COAL", "RAW_GOLD", "GOLD_INGOT", "HOPPER", 84),
                smelterSeries("hellkiln", "Hell Kiln", "RESPAWN_ANCHOR", "&5Brutal endgame processing route.", "BLAZE_ROD", "ANCIENT_DEBRIS", "NETHERITE_SCRAP", "RESPAWN_ANCHOR", 12)
        );
    }

    private void addUtilityAchievements(List<StarterAchievementSpec> specs) {
        addSeriesBundle(specs, "utility", 10,
                utilitySeries("lightline", "Light Line", "TORCH", "&eTorch-and-light utility route.", "COAL", "TORCH", "TORCH", 80),
                utilitySeries("bucketline", "Bucket Line", "WATER_BUCKET", "&bBucket utility route.", "IRON_INGOT", "WATER_BUCKET", "WATER_BUCKET", 42),
                utilitySeries("mapline", "Map Line", "MAP", "&eNavigation utility route.", "PAPER", "MAP", "COMPASS", 28),
                utilitySeries("leadline", "Lead Line", "LEAD", "&6Animal control utility route.", "STRING", "LEAD", "WHEAT", 34),
                utilitySeries("boatline", "Boat Line", "OAK_BOAT", "&bTransport utility route.", "OAK_PLANKS", "OAK_BOAT", "OAK_CHEST_BOAT", 52),
                utilitySeries("shieldline", "Shield Line", "SHIELD", "&7Defensive utility route.", "IRON_INGOT", "SHIELD", "BREAD", 26),
                utilitySeries("fisherline", "Fisher Line", "FISHING_ROD", "&9Rod-and-food utility route.", "STRING", "FISHING_ROD", "COD", 44),
                utilitySeries("lanternline", "Lantern Line", "LANTERN", "&eRefined lighting route.", "TORCH", "LANTERN", "CHAIN", 56),
                utilitySeries("pearlkit", "Pearl Kit", "ENDER_PEARL", "&5Late utility route with mobility support.", "ENDER_PEARL", "ENDER_PEARL", "COMPASS", 18),
                utilitySeries("anchorline", "Anchor Line", "RESPAWN_ANCHOR", "&5Harsh-dimension utility route.", "GLOWSTONE_DUST", "RESPAWN_ANCHOR", "CRYING_OBSIDIAN", 10),
                utilitySeries("supplycrate", "Supply Crate", "BARREL", "&6Storage utility route.", "OAK_LOG", "BARREL", "CHEST", 72),
                utilitySeries("repairline", "Repair Line", "ANVIL", "&7Maintenance route with crafted utility.", "IRON_INGOT", "ANVIL", "ENCHANTED_BOOK", 12),
                utilitySeries("hellkit", "Hell Kit", "TOTEM_OF_UNDYING", "&5Prestige utility route for advanced survival support.", "TOTEM_OF_UNDYING", "TOTEM_OF_UNDYING", "ENDER_PEARL", 8)
        );
    }

    private void addBossAchievements(List<StarterAchievementSpec> specs) {
        addSeriesBundle(specs, "bosses", 10,
                bossSeries("wardenstep", "Warden Step", "SCULK_SHRIEKER", "&3High-risk deep threat route.", "WARDEN", "SCULK", "WOOL", 1),
                bossSeries("eldertrial", "Elder Trial", "PRISMARINE_CRYSTALS", "&9Monument pressure route.", "ELDER_GUARDIAN", "PRISMARINE_SHARD", "TRIDENT", 2),
                bossSeries("ravagertrial", "Ravager Trial", "SADDLE", "&4Raid beast route with brutal melee pressure.", "RAVAGER", "EMERALD", "CROSSBOW", 4),
                bossSeries("pigbrutestep", "Brute Step", "GILDED_BLACKSTONE", "&6Bastion brute route.", "PIGLIN_BRUTE", "GOLD_INGOT", "SHIELD", 6),
                bossSeries("witherbone", "Wither Bone", "WITHER_SKELETON_SKULL", "&8Wither-skeleton prestige route.", "WITHER_SKELETON", "BLAZE_ROD", "SOUL_TORCH", 18),
                bossSeries("voidlord", "Void Lord", "DRAGON_HEAD", "&5Late End pressure route.", "SHULKER", "ENDER_PEARL", "END_CRYSTAL", 12),
                bossSeries("blazecourt", "Blaze Court", "BLAZE_ROD", "&6Fortress elite route.", "BLAZE", "MAGMA_CREAM", "FIRE_CHARGE", 22),
                bossSeries("ghastveil", "Ghast Veil", "GHAST_TEAR", "&fAerial elite route with ranged pressure.", "GHAST", "QUARTZ", "BOW", 10),
                bossSeries("guardiancrown", "Guardian Crown", "SEA_LANTERN", "&3Sea elite route with water pressure.", "GUARDIAN", "PRISMARINE_SHARD", "CONDUIT", 24),
                bossSeries("phantomveil", "Phantom Veil", "PHANTOM_MEMBRANE", "&bNight-sky elite route.", "PHANTOM", "PHANTOM_MEMBRANE", "BOW", 12),
                bossSeries("darkcrown", "Dark Crown", "CRYING_OBSIDIAN", "&5Late prestige route mixing multiple elites.", "WITHER_SKELETON", "ANCIENT_DEBRIS", "TOTEM_OF_UNDYING", 28),
                bossSeries("infernalthrone", "Infernal Throne", "NETHER_STAR", "&5Brutal endgame boss route with prestige pacing.", "WITHER_SKELETON", "NETHER_STAR", "TOTEM_OF_UNDYING", 36),
                bossSeries("helledict", "Hell Edict", "DRAGON_BREATH", "&5Top-tier Hell route with layered elite goals.", "WARDEN", "DRAGON_BREATH", "NETHER_STAR", 8)
        );
    }

    private void addSeriesBundle(List<StarterAchievementSpec> specs, String typeId, int startOrder, SeriesSeed... seeds) {
        int order = startOrder;
        for (SeriesSeed seed : seeds) {
            addSeries(specs, typeId, order, seed);
            order += 10;
        }
    }

    private void addSeries(List<StarterAchievementSpec> specs, String typeId, int baseOrder, SeriesSeed seed) {
        for (int tier = 0; tier < DIFFICULTY_IDS.length; tier++) {
            List<GeneratedTaskSpec> tasks = new ArrayList<GeneratedTaskSpec>();
            int taskCount = Math.min(seed.tasks.size(), 5 + tier);
            for (int i = 0; i < taskCount; i++) {
                TaskSeed task = seed.tasks.get(i);
                int required = reserveGeneratedRequirement(task, rebalanceRequirement(task.required[tier], tier), tier);
                tasks.add(new GeneratedTaskSpec(
                        task.displayName + " &8(" + difficultyName(tier) + "&8)",
                        task.icon,
                        task.family,
                        task.subtype,
                        task.target,
                        required,
                        balancedTaskReward(task.rewardBase, tier, i)
                ));
            }
            specs.add(new StarterAchievementSpec(
                    typeId,
                    "generated_" + typeId + "_" + seed.id + "_" + difficultyId(tier),
                    seed.title + " " + difficultyName(tier),
                    seed.icon,
                    yj.core.compat.Legacy.list(
                            "&7Difficulty: " + difficultyName(tier),
                            difficultyLore(tier),
                            seed.lore,
                            tier == 3 ? "&5Brutal route built to demand long-term commitment." : "&7Every listed task must be cleared in this cycle."
                    ),
                    difficultyId(tier),
                    difficultyName(tier),
                    tier * 10000 + baseOrder,
                    balancedAchievementReward(260L + baseOrder * 7L, tier, seed.tasks.size()),
                    repeatModeForTier(tier),
                    repeatLimitForTier(tier),
                    tasks
            ));
        }
    }

    private SeriesSeed miningSeries(String id, String title, String icon, String lore, String blockTarget, String pickupTarget, String refinedTarget, String craftTarget, String toolTarget, String useTarget, int blockBase) {
        return series(id, title, icon, lore,
                seed("&7Break " + title, icon, "block", "block_break", blockTarget, profile(blockBase, 2.4, 5.4, 10.8), 140),
                seed("&fCollect " + pickupTarget, pickupTarget, "collection", "pickup_item", pickupTarget, profile(Math.max(8, blockBase / 3), 2.5, 5.3, 10.0), 130),
                seed("&6Collect " + refinedTarget, refinedTarget, "collection", "pickup_item", refinedTarget, profile(Math.max(6, blockBase / 4), 2.2, 4.8, 9.0), 145),
                seed("&eCraft " + craftTarget, craftTarget, "craftingandusage", "craft_item", craftTarget, profile(Math.max(4, blockBase / 16), 2.0, 4.5, 8.5), 175),
                seed("&bWalk Mining Routes", "COMPASS", "movement", "walk_distance", "ANY", profile(blockBase * 18, 2.0, 4.2, 8.0), 90),
                seed("&7Use " + useTarget, useTarget, "craftingandusage", "use_item", useTarget, profile(Math.max(3, blockBase / 24), 2.0, 4.2, 7.5), 165),
                seed("&eCraft " + toolTarget, toolTarget, "craftingandusage", "craft_item", toolTarget, profile(Math.max(2, blockBase / 32), 2.0, 4.0, 7.0), 170),
                seed("&cSurvive Cave Pressure", "SHIELD", "damage", "take_damage", "MONSTER", profile(Math.max(10, blockBase / 2), 2.0, 4.0, 7.2), 125)
        );
    }

    private SeriesSeed combatSeries(String id, String title, String icon, String lore, String primaryTarget, String secondaryTarget, String dropTarget, String useTarget, int killBase) {
        return series(id, title, icon, lore,
                seed("&cKill " + primaryTarget, icon, "combat", "mob_kill", primaryTarget, profile(killBase, 2.0, 4.0, 7.5), 170),
                seed("&4Kill " + secondaryTarget, secondaryTarget, "combat", "mob_kill", secondaryTarget, profile(Math.max(2, killBase / 2), 2.0, 4.0, 7.0), 165),
                seed("&6Deal Monster Damage", "IRON_SWORD", "damage", "deal_damage", "MONSTER", profile(killBase * 14, 2.1, 4.2, 8.0), 140),
                seed("&4Take Monster Damage", "SHIELD", "damage", "take_damage", "MONSTER", profile(killBase * 8, 2.0, 3.8, 7.2), 120),
                seed("&7Collect " + dropTarget, dropTarget, "collection", "pickup_item", dropTarget, profile(Math.max(6, killBase), 2.0, 4.0, 7.0), 135),
                seed("&eUse " + useTarget, useTarget, "craftingandusage", "use_item", useTarget, profile(Math.max(4, killBase / 3), 2.0, 3.8, 7.0), 155),
                seed("&bWalk Hunting Routes", "COMPASS", "movement", "walk_distance", "ANY", profile(killBase * 120, 2.0, 4.0, 7.0), 95),
                seed("&ePlay Through Hunts", "CLOCK", "survival", "play_time", "ANY", profile(Math.max(20, killBase * 2), 2.0, 4.0, 7.0), 110)
        );
    }

    private SeriesSeed animalSeries(String id, String title, String icon, String lore, String primaryTarget, String secondaryTarget, String dropTarget, String useTarget, int killBase) {
        return series(id, title, icon, lore,
                seed("&eHunt " + primaryTarget, icon, "combat", "animal_kill", primaryTarget, profile(killBase, 2.0, 4.0, 7.0), 145),
                seed("&6Hunt " + secondaryTarget, secondaryTarget, "combat", "animal_kill", secondaryTarget, profile(Math.max(3, killBase / 2), 2.0, 3.8, 6.8), 140),
                seed("&7Collect " + dropTarget, dropTarget, "collection", "pickup_item", dropTarget, profile(Math.max(8, killBase * 2), 2.1, 4.0, 7.0), 135),
                seed("&bWalk Hunting Routes", "LEATHER_BOOTS", "movement", "walk_distance", "ANY", profile(killBase * 130, 2.0, 4.0, 7.0), 85),
                seed("&eUse " + useTarget, useTarget, "craftingandusage", "use_item", useTarget, profile(Math.max(3, killBase / 3), 2.0, 3.6, 6.5), 150),
                seed("&ePlay The Route", "CLOCK", "survival", "play_time", "ANY", profile(Math.max(18, killBase * 2), 2.0, 4.0, 7.0), 95),
                seed("&6Collect Food Stock", "BARREL", "collection", "pickup_item", dropTarget, profile(Math.max(10, killBase * 2), 2.2, 4.4, 7.8), 140),
                seed("&bJump The Terrain", "RABBIT_FOOT", "movement", "jump_count", "ANY", profile(Math.max(14, killBase * 2), 2.0, 4.0, 7.0), 85)
        );
    }

    private SeriesSeed farmingSeries(String id, String title, String icon, String lore, String cropA, String cropB, String pickupTarget, String craftTarget, int harvestBase) {
        return series(id, title, icon, lore,
                seed("&aHarvest " + cropA, icon, "farming", "harvest_crop", cropA, profile(harvestBase, 2.2, 4.8, 9.0), 130),
                seed("&6Harvest " + cropB, cropB, "farming", "harvest_crop", cropB, profile(Math.max(16, harvestBase / 2), 2.1, 4.4, 8.6), 130),
                seed("&7Collect " + pickupTarget, pickupTarget, "collection", "pickup_item", pickupTarget, profile(Math.max(16, harvestBase / 2), 2.0, 4.2, 8.0), 120),
                seed("&eCraft " + craftTarget, craftTarget, "craftingandusage", "craft_item", craftTarget, profile(Math.max(4, harvestBase / 16), 2.0, 4.2, 8.0), 170),
                seed("&bWalk The Fields", "IRON_HOE", "movement", "walk_distance", "ANY", profile(harvestBase * 14, 2.0, 4.0, 7.0), 80),
                seed("&eUse The Harvest Tool", "IRON_HOE", "craftingandusage", "use_item", "IRON_HOE", profile(Math.max(6, harvestBase / 12), 2.0, 4.0, 7.0), 150),
                seed("&fBreed Animals", "WHEAT", "farming", "breed_animal", "ANIMAL", profile(Math.max(4, harvestBase / 18), 2.0, 4.0, 7.0), 150),
                seed("&eStay On The Farm", "CLOCK", "survival", "play_time", "ANY", profile(Math.max(20, harvestBase / 3), 2.0, 4.0, 7.0), 105)
        );
    }

    private SeriesSeed breedingSeries(String id, String title, String icon, String lore, String animalTarget, String pickupA, String pickupB, String useTarget, int breedBase) {
        return series(id, title, icon, lore,
                seed("&dBreed " + animalTarget, icon, "farming", "breed_animal", animalTarget, profile(breedBase, 2.0, 4.0, 7.5), 155),
                seed("&7Collect " + pickupA, pickupA, "collection", "pickup_item", pickupA, profile(Math.max(8, breedBase * 2), 2.0, 4.0, 7.0), 135),
                seed("&6Collect " + pickupB, pickupB, "collection", "pickup_item", pickupB, profile(Math.max(6, breedBase), 2.0, 4.0, 7.0), 130),
                seed("&eUse " + useTarget, useTarget, "craftingandusage", "use_item", useTarget, profile(Math.max(4, breedBase / 2), 2.0, 3.8, 6.8), 145),
                seed("&bWalk The Ranch", "LEAD", "movement", "walk_distance", "ANY", profile(breedBase * 160, 2.0, 4.0, 7.0), 80),
                seed("&ePlay The Barn Shift", "CLOCK", "survival", "play_time", "ANY", profile(Math.max(18, breedBase * 2), 2.0, 4.0, 7.0), 100),
                seed("&aHarvest Support Crops", "WHEAT", "farming", "harvest_crop", "WHEAT", profile(Math.max(10, breedBase * 3), 2.0, 4.0, 7.0), 120),
                seed("&eCraft Support Supplies", "CHEST", "craftingandusage", "craft_item", "CHEST", profile(Math.max(2, breedBase / 2), 2.0, 3.8, 6.8), 140)
        );
    }

    private SeriesSeed survivalSeries(String id, String title, String icon, String lore, String contextTarget, String pickupTarget, String useTarget, int playBase) {
        return series(id, title, icon, lore,
                seed("&eStay Active", "CLOCK", "survival", "play_time", contextTarget, profile(playBase, 2.0, 4.0, 7.0), 120),
                seed("&4Take Pressure", "SHIELD", "damage", "take_damage", "MONSTER", profile(Math.max(20, playBase / 2), 2.0, 4.0, 7.0), 130),
                seed("&6Deal Pressure", "IRON_SWORD", "damage", "deal_damage", "MONSTER", profile(Math.max(30, playBase), 2.0, 4.0, 7.5), 135),
                seed("&7Collect " + pickupTarget, pickupTarget, "collection", "pickup_item", pickupTarget, profile(Math.max(10, playBase / 3), 2.0, 4.0, 7.0), 125),
                seed("&bWalk On", "COMPASS", "movement", "walk_distance", "ANY", profile(playBase * 20, 2.0, 4.0, 7.0), 90),
                seed("&eUse " + useTarget, useTarget, "craftingandusage", "use_item", useTarget, profile(Math.max(2, playBase / 12), 2.0, 4.0, 7.0), 160),
                seed("&aHarvest Emergency Crops", "WHEAT", "farming", "harvest_crop", "WHEAT", profile(Math.max(6, playBase / 10), 2.0, 4.0, 7.0), 120),
                seed("&cHold The Session", "TOTEM_OF_UNDYING", "survival", "play_time", contextTarget, profile((int) Math.round(playBase * 1.6), 2.1, 4.2, 7.6), 150)
        );
    }

    private SeriesSeed travelSeries(String id, String title, String icon, String lore, String contextTarget, String pickupTarget, String useTarget, int walkBase) {
        return series(id, title, icon, lore,
                seed("&bWalk Distance", icon, "movement", "walk_distance", "ANY", profile(walkBase, 2.0, 4.0, 7.0), 100),
                seed("&fChain Jumps", "RABBIT_FOOT", "movement", "jump_count", "ANY", profile(Math.max(40, walkBase / 20), 2.0, 4.0, 7.0), 90),
                seed("&7Collect " + pickupTarget, pickupTarget, "collection", "pickup_item", pickupTarget, profile(Math.max(8, walkBase / 60), 2.0, 4.0, 7.0), 120),
                seed("&eUse " + useTarget, useTarget, "craftingandusage", "use_item", useTarget, profile(Math.max(4, walkBase / 120), 2.0, 3.8, 6.8), 150),
                seed("&eStay On The Route", "CLOCK", "survival", "play_time", contextTarget, profile(Math.max(18, walkBase / 120), 2.0, 4.0, 7.0), 105),
                seed("&7Break Travel Supplies", "OAK_LOG", "block", "block_break", "OAK_LOG", profile(Math.max(12, walkBase / 80), 2.0, 4.0, 7.0), 100),
                seed("&eCraft Travel Gear", "CHEST", "craftingandusage", "craft_item", useTarget, profile(Math.max(2, walkBase / 300), 2.0, 4.0, 7.0), 160),
                seed("&6Handle Road Pressure", "SHIELD", "damage", "take_damage", "MONSTER", profile(Math.max(16, walkBase / 60), 2.0, 4.0, 7.2), 120)
        );
    }

    private SeriesSeed pvpSeries(String id, String title, String icon, String lore, int killBase) {
        return series(id, title, icon, lore,
                seed("&cEliminate Players", icon, "combat", "player_kill", "PLAYER", profile(killBase, 2.0, 4.0, 7.0), 210),
                seed("&dDeal PvP Damage", "BLAZE_POWDER", "damage", "deal_damage", "PLAYER", profile(killBase * 80, 2.0, 4.2, 7.5), 170),
                seed("&4Take PvP Damage", "SHIELD", "damage", "take_damage", "PLAYER", profile(killBase * 50, 2.0, 4.0, 7.0), 130),
                seed("&eUse Golden Apples", "GOLDEN_APPLE", "craftingandusage", "use_item", "GOLDEN_APPLE", profile(Math.max(2, killBase / 2), 2.0, 4.0, 7.0), 185),
                seed("&bStay Mobile", "ENDER_PEARL", "movement", "jump_count", "ANY", profile(Math.max(10, killBase * 10), 2.0, 4.0, 7.0), 100),
                seed("&eUse Ender Pearls", "ENDER_PEARL", "craftingandusage", "use_item", "ENDER_PEARL", profile(Math.max(2, killBase / 2), 2.0, 4.0, 7.0), 180),
                seed("&ePlay Through Fights", "CLOCK", "survival", "play_time", "ANY", profile(Math.max(16, killBase * 4), 2.0, 4.0, 7.0), 115),
                seed("&6Fight While Hurt", "TOTEM_OF_UNDYING", "damage", "take_damage", "PLAYER", profile(Math.max(12, killBase * 40), 2.0, 4.0, 7.0), 150)
        );
    }

    private SeriesSeed builderSeries(String id, String title, String icon, String lore, String blockTarget, String pickupTarget, String craftTarget, int buildBase) {
        return series(id, title, icon, lore,
                seed("&7Break Source Blocks", blockTarget, "block", "block_break", blockTarget, profile(buildBase, 2.0, 4.0, 7.0), 110),
                seed("&6Collect Materials", pickupTarget, "collection", "pickup_item", pickupTarget, profile(Math.max(16, buildBase / 2), 2.0, 4.0, 7.0), 120),
                seed("&eCraft " + craftTarget, craftTarget, "craftingandusage", "craft_item", craftTarget, profile(Math.max(4, buildBase / 20), 2.0, 4.0, 7.0), 170),
                seed("&bMove On Site", "LEATHER_BOOTS", "movement", "walk_distance", "ANY", profile(buildBase * 14, 2.0, 4.0, 7.0), 85),
                seed("&eUse Build Tools", "STONECUTTER", "craftingandusage", "use_item", "STONECUTTER", profile(Math.max(2, buildBase / 30), 2.0, 4.0, 7.0), 160),
                seed("&eStay On Project", "CLOCK", "survival", "play_time", "ANY", profile(Math.max(20, buildBase / 6), 2.0, 4.0, 7.0), 105),
                seed("&6Collect Finishing Items", "LANTERN", "collection", "pickup_item", pickupTarget, profile(Math.max(20, buildBase / 2), 2.2, 4.2, 7.4), 125),
                seed("&aCraft Utility Blocks", "CHEST", "craftingandusage", "craft_item", "CHEST", profile(Math.max(2, buildBase / 28), 2.0, 4.0, 7.0), 155)
        );
    }

    private SeriesSeed collectSeries(String id, String title, String icon, String lore, String itemA, String itemB, String itemC, int collectBase) {
        return series(id, title, icon, lore,
                seed("&6Collect " + itemA, itemA, "collection", "pickup_item", itemA, profile(collectBase, 2.0, 4.0, 7.0), 120),
                seed("&6Collect " + itemB, itemB, "collection", "pickup_item", itemB, profile(Math.max(10, collectBase / 2), 2.0, 4.0, 7.0), 120),
                seed("&6Collect " + itemC, itemC, "collection", "pickup_item", itemC, profile(Math.max(8, collectBase / 3), 2.0, 4.0, 7.0), 125),
                seed("&bTravel For Supplies", "COMPASS", "movement", "walk_distance", "ANY", profile(collectBase * 18, 2.0, 4.0, 7.0), 90),
                seed("&eStay On Collection Run", "CLOCK", "survival", "play_time", "ANY", profile(Math.max(18, collectBase / 3), 2.0, 4.0, 7.0), 105),
                seed("&eCraft Utility Storage", "CHEST", "craftingandusage", "craft_item", "CHEST", profile(Math.max(2, collectBase / 24), 2.0, 4.0, 7.0), 150),
                seed("&7Break Source Materials", "IRON_PICKAXE", "block", "block_break", itemA, profile(Math.max(6, collectBase / 4), 2.0, 4.0, 7.0), 110),
                seed("&4Endure The Grind", "SHIELD", "damage", "take_damage", "MONSTER", profile(Math.max(14, collectBase / 3), 2.0, 4.0, 7.0), 115)
        );
    }

    private SeriesSeed craftSeries(String id, String title, String icon, String lore, String pickupTarget, String craftA, String craftB, String craftC, int craftBase) {
        return series(id, title, icon, lore,
                seed("&6Collect Ingredients", pickupTarget, "collection", "pickup_item", pickupTarget, profile(craftBase, 2.0, 4.0, 7.0), 120),
                seed("&eCraft " + craftA, craftA, "craftingandusage", "craft_item", craftA, profile(Math.max(4, craftBase / 8), 2.0, 4.0, 7.0), 170),
                seed("&eCraft " + craftB, craftB, "craftingandusage", "craft_item", craftB, profile(Math.max(3, craftBase / 10), 2.0, 4.0, 7.0), 170),
                seed("&eCraft " + craftC, craftC, "craftingandusage", "craft_item", craftC, profile(Math.max(2, craftBase / 12), 2.0, 4.0, 7.0), 175),
                seed("&bWalk For Supplies", "COMPASS", "movement", "walk_distance", "ANY", profile(craftBase * 18, 2.0, 4.0, 7.0), 90),
                seed("&eUse Crafted Tools", craftA, "craftingandusage", "use_item", craftA, profile(Math.max(2, craftBase / 12), 2.0, 4.0, 7.0), 155),
                seed("&eStay In Workshop", "CLOCK", "survival", "play_time", "ANY", profile(Math.max(18, craftBase / 4), 2.0, 4.0, 7.0), 110),
                seed("&7Break Base Materials", "IRON_PICKAXE", "block", "block_break", "STONE", profile(Math.max(10, craftBase / 3), 2.0, 4.0, 7.0), 100)
        );
    }

    private SeriesSeed smelterSeries(String id, String title, String icon, String lore, String fuelTarget, String rawTarget, String refinedTarget, String craftTarget, int rawBase) {
        return series(id, title, icon, lore,
                seed("&8Collect Fuel", fuelTarget, "collection", "pickup_item", fuelTarget, profile(Math.max(12, rawBase), 2.0, 4.0, 7.0), 115),
                seed("&6Collect Raw Input", rawTarget, "collection", "pickup_item", rawTarget, profile(rawBase, 2.0, 4.0, 7.0), 120),
                seed("&fCollect Refined Output", refinedTarget, "collection", "pickup_item", refinedTarget, profile(Math.max(10, rawBase / 2), 2.0, 4.0, 7.0), 130),
                seed("&eCraft " + craftTarget, craftTarget, "craftingandusage", "craft_item", craftTarget, profile(Math.max(2, rawBase / 20), 2.0, 4.0, 7.0), 165),
                seed("&7Break Raw Sources", "IRON_PICKAXE", "block", "block_break", rawTarget, profile(Math.max(10, rawBase / 2), 2.0, 4.0, 7.0), 110),
                seed("&bWalk Between Furnaces", "COMPASS", "movement", "walk_distance", "ANY", profile(rawBase * 16, 2.0, 4.0, 7.0), 85),
                seed("&eStay On Shift", "CLOCK", "survival", "play_time", "ANY", profile(Math.max(18, rawBase / 3), 2.0, 4.0, 7.0), 105),
                seed("&4Manage Heat Pressure", "SHIELD", "damage", "take_damage", "MONSTER", profile(Math.max(14, rawBase / 3), 2.0, 4.0, 7.0), 120)
        );
    }

    private SeriesSeed utilitySeries(String id, String title, String icon, String lore, String pickupTarget, String useTarget, String craftTarget, int base) {
        return series(id, title, icon, lore,
                seed("&6Collect Supplies", pickupTarget, "collection", "pickup_item", pickupTarget, profile(base, 2.0, 4.0, 7.0), 120),
                seed("&eUse " + useTarget, useTarget, "craftingandusage", "use_item", useTarget, profile(Math.max(4, base / 6), 2.0, 4.0, 7.0), 160),
                seed("&eCraft " + craftTarget, craftTarget, "craftingandusage", "craft_item", craftTarget, profile(Math.max(2, base / 12), 2.0, 4.0, 7.0), 170),
                seed("&bWalk Utility Routes", "COMPASS", "movement", "walk_distance", "ANY", profile(base * 18, 2.0, 4.0, 7.0), 90),
                seed("&eStay Prepared", "CLOCK", "survival", "play_time", "ANY", profile(Math.max(18, base / 2), 2.0, 4.0, 7.0), 105),
                seed("&7Break Support Blocks", "IRON_PICKAXE", "block", "block_break", "STONE", profile(Math.max(8, base / 3), 2.0, 4.0, 7.0), 105),
                seed("&6Collect Backup Items", "CHEST", "collection", "pickup_item", pickupTarget, profile(Math.max(10, base / 2), 2.0, 4.0, 7.0), 125),
                seed("&4Hold Pressure", "SHIELD", "damage", "take_damage", "MONSTER", profile(Math.max(12, base / 3), 2.0, 4.0, 7.0), 120)
        );
    }

    private SeriesSeed bossSeries(String id, String title, String icon, String lore, String killTarget, String pickupTarget, String useTarget, int killBase) {
        return series(id, title, icon, lore,
                seed("&cDefeat " + killTarget, icon, "combat", "mob_kill", killTarget, profile(Math.max(1, killBase), 2.0, 4.0, 7.0), 280),
                seed("&6Deal Elite Damage", "NETHERITE_SWORD", "damage", "deal_damage", "MONSTER", profile(Math.max(120, killBase * 120), 2.2, 4.6, 8.5), 180),
                seed("&4Survive Elite Damage", "SHIELD", "damage", "take_damage", "MONSTER", profile(Math.max(80, killBase * 80), 2.1, 4.3, 8.0), 160),
                seed("&7Collect Elite Drops", pickupTarget, "collection", "pickup_item", pickupTarget, profile(Math.max(2, killBase), 2.0, 4.0, 7.0), 170),
                seed("&eUse " + useTarget, useTarget, "craftingandusage", "use_item", useTarget, profile(Math.max(1, killBase / 2), 2.0, 4.0, 7.0), 190),
                seed("&bTravel Into Danger", "COMPASS", "movement", "walk_distance", "ANY", profile(Math.max(1800, killBase * 400), 2.0, 4.0, 7.0), 100),
                seed("&eStay In The Hunt", "CLOCK", "survival", "play_time", "ANY", profile(Math.max(24, killBase * 6), 2.0, 4.0, 7.0), 120),
                seed("&5Repeat Under Pressure", "TOTEM_OF_UNDYING", "damage", "take_damage", "MONSTER", profile(Math.max(100, killBase * 90), 2.2, 4.5, 8.2), 175)
        );
    }

    private SeriesSeed series(String id, String title, String icon, String lore, TaskSeed... tasks) {
        return new SeriesSeed(id, title, icon, lore, new ArrayList<TaskSeed>(Arrays.asList(tasks)));
    }

    private TaskSeed seed(String displayName, String icon, String family, String subtype, String target, int[] required, long rewardBase) {
        return new TaskSeed(displayName, icon, family, subtype, target, required, rewardBase);
    }

    private int[] profile(int easy, double mediumMultiplier, double hardMultiplier, double hellMultiplier) {
        return new int[] {
                rebalanceRequirement(Math.max(1, easy), 0),
                rebalanceRequirement(Math.max(2, (int) Math.round(easy * mediumMultiplier)), 1),
                rebalanceRequirement(Math.max(3, (int) Math.round(easy * hardMultiplier)), 2),
                rebalanceRequirement(Math.max(4, (int) Math.round(easy * hellMultiplier)), 3)
        };
    }

    private void addTieredAchievement(List<StarterAchievementSpec> specs, String typeId, int baseOrder, String idBase, String title, String icon, String flavorLore, int[][] requirements, List<TaskTemplate> templates) {
        for (int tier = 0; tier < DIFFICULTY_IDS.length; tier++) {
            List<GeneratedTaskSpec> tasks = new ArrayList<GeneratedTaskSpec>();
            long taskBaseReward = 90L + baseOrder * 2L;
            for (TaskTemplate template : templates) {
                int required = reserveGeneratedRequirement(
                        template.family,
                        template.subtype,
                        template.target,
                        rebalanceRequirement(requirements[tier][template.requirementIndex], tier),
                        tier
                );
                tasks.add(new GeneratedTaskSpec(
                        template.displayName + " &8(" + difficultyName(tier) + "&8)",
                        template.icon,
                        template.family,
                        template.subtype,
                        template.target,
                        required,
                        balancedTaskReward(taskBaseReward + template.rewardBase, tier, template.requirementIndex)
                ));
            }
            specs.add(new StarterAchievementSpec(
                    typeId,
                    "generated_" + typeId + "_" + idBase + "_" + difficultyId(tier),
                    title + " " + difficultyName(tier),
                    iconForDifficulty(tier, icon),
                    yj.core.compat.Legacy.list(
                            "&7Difficulty: " + difficultyName(tier),
                            difficultyLore(tier),
                            flavorLore,
                            "&8Each task in this route must be finished."
                    ),
                    difficultyId(tier),
                    difficultyName(tier),
                    tier * 10000 + baseOrder,
                    balancedAchievementReward(220L + baseOrder * 6L, tier, templates.size()),
                    repeatModeForTier(tier),
                    repeatLimitForTier(tier),
                    tasks
            ));
        }
    }

    private String iconForDifficulty(int tier, String baseIcon) {
        return baseIcon;
    }

    private List<TaskTemplate> tasks(TaskTemplate... templates) {
        return new ArrayList<TaskTemplate>(Arrays.asList(templates));
    }

    private TaskTemplate task(String displayName, String icon, String family, String subtype, String target, int requirementIndex, long rewardBase) {
        return new TaskTemplate(displayName, icon, family, subtype, target, requirementIndex, rewardBase);
    }

    private List<Map<String, Object>> moneyReward(long amount) {
        List<Map<String, Object>> rewards = new ArrayList<Map<String, Object>>();
        Map<String, Object> reward = new LinkedHashMap<String, Object>();
        reward.put("type", "money");
        reward.put("value", amount);
        rewards.add(reward);
        return rewards;
    }

    private String repeatModeForTier(int tier) {
        return tier == DIFFICULTY_IDS.length - 1 ? "unlimited" : "once";
    }

    private int repeatLimitForTier(int tier) {
        return tier == DIFFICULTY_IDS.length - 1 ? 999999 : 1;
    }

    private int rebalanceRequirement(int rawValue, int tier) {
        int[] range = requirementRange(tier);
        double score = requirementScore(rawValue);
        return interpolateRange(range[0], range[1], score);
    }

    private int[] requirementRange(int tier) {
        switch (Math.max(0, Math.min(3, tier))) {
            case 0: return new int[]{100, 1_000};
            case 1: return new int[]{1_000, 10_000};
            case 2: return new int[]{10_000, 100_000};
            default: return new int[]{500_000, 1_000_000};
        }
    }

    private int reserveGeneratedRequirement(TaskSeed task, int required, int tier) {
        return reserveGeneratedRequirement(task.family, task.subtype, task.target, required, tier);
    }

    private int reserveGeneratedRequirement(String family, String subtype, String target, int required, int tier) {
        int[] range = requirementRange(tier);
        int min = range[0];
        int max = range[1];
        int candidate = Math.max(min, Math.min(max, required));
        if (reserveGeneratedFingerprint(family, subtype, target, candidate)) {
            return candidate;
        }
        for (int offset = 1; offset <= (max - min); offset++) {
            int up = candidate + offset;
            if (up <= max && reserveGeneratedFingerprint(family, subtype, target, up)) {
                return up;
            }
            int down = candidate - offset;
            if (down >= min && reserveGeneratedFingerprint(family, subtype, target, down)) {
                return down;
            }
        }
        throw new IllegalStateException("Could not allocate unique achievement task fingerprint for "
                + normalizeId(family) + "/" + normalizeId(subtype) + "/" + normalizeTargetKey(target)
                + " in tier " + tier);
    }

    private boolean reserveGeneratedFingerprint(String family, String subtype, String target, int required) {
        return generationTaskFingerprints.add(taskFingerprint(family, subtype, target, required));
    }

    private long balancedTaskReward(long rawBase, int tier, int taskIndex) {
        long[] min = {20L, 180L, 2_500L, 18_000L};
        long[] max = {120L, 1_200L, 12_000L, 80_000L};
        double score = Math.min(1.0, rewardScore(rawBase) + Math.min(0.18, taskIndex * 0.03));
        return interpolateRange(min[tier], max[tier], score);
    }

    private long balancedAchievementReward(long rawBase, int tier, int taskCount) {
        long[] min = {150L, 1_400L, 12_000L, 45_000L};
        long[] max = {900L, 8_000L, 45_000L, 180_000L};
        double score = Math.min(1.0, rewardScore(rawBase) + Math.min(0.22, taskCount * 0.02));
        return interpolateRange(min[tier], max[tier], score);
    }

    private double requirementScore(int rawValue) {
        double raw = Math.max(1, rawValue);
        return Math.min(1.0, Math.log10(raw + 9.0) / 5.0);
    }

    private double rewardScore(long rawBase) {
        double raw = Math.max(1L, rawBase);
        return Math.min(1.0, Math.log10(raw + 9.0) / 3.5);
    }

    private int interpolateRange(int min, int max, double score) {
        if (max <= min) return min;
        return min + (int) Math.round((max - min) * Math.max(0.0, Math.min(1.0, score)));
    }

    private long interpolateRange(long min, long max, double score) {
        if (max <= min) return min;
        return min + Math.round((max - min) * Math.max(0.0, Math.min(1.0, score)));
    }

    private String difficultyName(int tier) {
        return DIFFICULTY_NAMES[Math.max(0, Math.min(DIFFICULTY_NAMES.length - 1, tier))];
    }

    private String difficultyId(int tier) {
        return DIFFICULTY_IDS[Math.max(0, Math.min(DIFFICULTY_IDS.length - 1, tier))];
    }

    private String difficultyLore(int tier) {
        return DIFFICULTY_LORES[Math.max(0, Math.min(DIFFICULTY_LORES.length - 1, tier))];
    }

    private String taskFingerprint(TaskDef task) {
        return taskFingerprint(task.family(), task.subtype(), task.target(), task.required());
    }

    private String taskFingerprint(String family, String subtype, String target, int required) {
        return normalizeId(family) + "|" + normalizeId(subtype) + "|" + normalizeTargetKey(target) + "|" + Math.max(1, required);
    }

    private String taskLaneKey(TaskDef task) {
        return normalizeId(task.family()) + "|" + normalizeId(task.subtype()) + "|" + normalizeTargetKey(task.target());
    }

    private String bindingRef(TaskBinding binding) {
        return binding.achievement().id() + "|" + binding.task().id();
    }

    private String normalizeTargetKey(String target) {
        String raw = target == null ? "ANY" : target.trim();
        return raw.isEmpty() ? "ANY" : raw.toUpperCase(Locale.ROOT);
    }

    private String difficultyIcon(int tier) {
        return DIFFICULTY_ICONS[Math.max(0, Math.min(DIFFICULTY_ICONS.length - 1, tier))];
    }

    @Override
    protected void onDisable() {
        if (progressFlushTask != null) {
            progressFlushTask.cancel();
            progressFlushTask = null;
        }
        if (passiveProgressTask != null) {
            passiveProgressTask.cancel();
            passiveProgressTask = null;
        }
        if (progressDirty && progressStore != null && progress != null) {
            progressDirty = false;
            progressStore.flushNow(progress);
        }
        for (Listener listener : compatListeners) {
            org.bukkit.event.HandlerList.unregisterAll(listener);
        }
        compatListeners.clear();
        activeLaneHeadCache.clear();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void registerPickupCompatListener() {
        final org.bukkit.plugin.PluginManager pm = plugin.getServer().getPluginManager();
        try {
            final Class<? extends Event> modern = (Class<? extends Event>) Class.forName("org.bukkit.event.entity.EntityPickupItemEvent");
            Listener listener = new Listener() {};
            pm.registerEvent(modern, listener, EventPriority.MONITOR, new org.bukkit.plugin.EventExecutor() {
                @Override
                public void execute(Listener ignored, Event event) {
                    try {
                        Object entity = modern.getMethod("getEntity").invoke(event);
                        if (!(entity instanceof Player)) return;
                        Object itemEntity = modern.getMethod("getItem").invoke(event);
                        if (itemEntity == null) return;
                        Object stack = itemEntity.getClass().getMethod("getItemStack").invoke(itemEntity);
                        if (!(stack instanceof ItemStack)) return;
                        handlePickup((Player) entity, (ItemStack) stack);
                    } catch (Throwable ignoredEx) {}
                }
            }, plugin, true);
            compatListeners.add(listener);
            return;
        } catch (Throwable ignored) {}

        try {
            final Class<? extends Event> legacy = (Class<? extends Event>) Class.forName("org.bukkit.event.player.PlayerPickupItemEvent");
            Listener listener = new Listener() {};
            pm.registerEvent(legacy, listener, EventPriority.MONITOR, new org.bukkit.plugin.EventExecutor() {
                @Override
                public void execute(Listener ignored, Event event) {
                    try {
                        Object playerObj = legacy.getMethod("getPlayer").invoke(event);
                        Object itemEntity = legacy.getMethod("getItem").invoke(event);
                        if (!(playerObj instanceof Player) || itemEntity == null) return;
                        Object stack = itemEntity.getClass().getMethod("getItemStack").invoke(itemEntity);
                        if (!(stack instanceof ItemStack)) return;
                        handlePickup((Player) playerObj, (ItemStack) stack);
                    } catch (Throwable ignoredEx) {}
                }
            }, plugin, true);
            compatListeners.add(listener);
        } catch (Throwable ignored) {}
    }

    // region data loading
    private void saveYaml(YamlConfiguration cfg, File file) {
        try {
            cfg.save(file);
            if (isDefinitionFile(file)) {
                invalidateDefinitionCache();
            }
        } catch (IOException e) { throw new RuntimeException(e); }
    }

    private void scheduleProgressFlush() {
        if (progressFlushTask != null) {
            progressFlushTask.cancel();
        }
        progressFlushTask = plugin.getServer().getScheduler().runTaskTimer(plugin, this::flushProgressIfDirty, 40L, 40L);
    }

    private void schedulePassiveProgress() {
        if (passiveProgressTask != null) {
            passiveProgressTask.cancel();
        }
        passiveProgressTask = plugin.getServer().getScheduler().runTaskTimer(plugin, new Runnable() {
            @Override
            public void run() {
                for (Player player : Bukkit.getOnlinePlayers()) {
                    for (TaskBinding binding : playTimeBindings) {
                        if (matchesContextTarget(binding.task().target(), player, null, null)) {
                            incrementTask(player, binding, 1);
                        }
                    }
                }
            }
        }, 1200L, 1200L);
    }

    private void markProgressDirty() {
        progressDirty = true;
    }

    private void flushProgressIfDirty() {
        if (!progressDirty || progress == null || progressStore == null) {
            return;
        }
        progressDirty = false;
        if (plugin.isEnabled()) {
            progressStore.queueSave(progress);
        } else {
            progressStore.flushNow(progress);
        }
    }

    private void refreshDefinitionCache(boolean force) {
        if (!force && !definitionCacheDirty) {
            return;
        }

        List<TypeDef> types = loadTypesFromDisk();
        Map<String, List<AchievementDef>> achievements = new LinkedHashMap<String, List<AchievementDef>>();
        Map<String, TypeDef> typeById = new LinkedHashMap<String, TypeDef>();
        Map<String, AchievementDef> achievementById = new LinkedHashMap<String, AchievementDef>();
        List<TaskBinding> mobKillBindings = new ArrayList<TaskBinding>();
        List<TaskBinding> playerKillBindings = new ArrayList<TaskBinding>();
        List<TaskBinding> minedBlockBindings = new ArrayList<TaskBinding>();
        List<TaskBinding> collectedItemBindings = new ArrayList<TaskBinding>();
        List<TaskBinding> dealtDamageBindings = new ArrayList<TaskBinding>();
        List<TaskBinding> takenDamageBindings = new ArrayList<TaskBinding>();
        List<TaskBinding> walkedBindings = new ArrayList<TaskBinding>();
        List<TaskBinding> jumpedBindings = new ArrayList<TaskBinding>();
        List<TaskBinding> harvestedBindings = new ArrayList<TaskBinding>();
        List<TaskBinding> bredBindings = new ArrayList<TaskBinding>();
        List<TaskBinding> craftedBindings = new ArrayList<TaskBinding>();
        List<TaskBinding> usedBindings = new ArrayList<TaskBinding>();
        List<TaskBinding> timedBindings = new ArrayList<TaskBinding>();
        Map<String, List<TaskBinding>> laneBindings = new LinkedHashMap<String, List<TaskBinding>>();
        Map<String, TaskBinding> bindingRefs = new LinkedHashMap<String, TaskBinding>();
        Map<String, String> taskFingerprintOwners = new LinkedHashMap<String, String>();
        Map<String, List<String>> duplicateConflicts = new LinkedHashMap<String, List<String>>();
        for (TypeDef type : types) {
            List<AchievementDef> typeAchievements = Collections.unmodifiableList(new ArrayList<AchievementDef>(loadAchievementsFromDisk(type.id())));
            achievements.put(type.id(), typeAchievements);
            typeById.put(normalizeId(type.id()), type);
            for (AchievementDef achievement : typeAchievements) {
                achievementById.put(normalizeId(achievement.id()), achievement);
                for (TaskDef task : achievement.tasks()) {
                    String fingerprint = taskFingerprint(task);
                    String owner = type.id() + "/" + achievement.id() + "/" + task.id();
                    String existingOwner = taskFingerprintOwners.get(fingerprint);
                    if (existingOwner != null) {
                        List<String> owners = duplicateConflicts.get(fingerprint);
                        if (owners == null) {
                            owners = new ArrayList<String>();
                            owners.add(existingOwner);
                            duplicateConflicts.put(fingerprint, owners);
                        }
                        owners.add(owner);
                        continue;
                    }
                    taskFingerprintOwners.put(fingerprint, owner);
                    TaskBinding binding = new TaskBinding(type, achievement, task);
                    bindingRefs.put(bindingRef(binding), binding);
                    List<TaskBinding> lane = laneBindings.get(taskLaneKey(task));
                    if (lane == null) {
                        lane = new ArrayList<TaskBinding>();
                        laneBindings.put(taskLaneKey(task), lane);
                    }
                    lane.add(binding);
                    indexBinding(binding, mobKillBindings, playerKillBindings, minedBlockBindings, collectedItemBindings,
                            dealtDamageBindings, takenDamageBindings, walkedBindings, jumpedBindings, harvestedBindings, bredBindings, craftedBindings, usedBindings, timedBindings);
                }
            }
        }

        cachedTypes = Collections.unmodifiableList(new ArrayList<TypeDef>(types));
        cachedAchievements = Collections.unmodifiableMap(achievements);
        cachedTypeById = Collections.unmodifiableMap(typeById);
        cachedAchievementById = Collections.unmodifiableMap(achievementById);
        combatMobKillBindings = Collections.unmodifiableList(mobKillBindings);
        combatPlayerKillBindings = Collections.unmodifiableList(playerKillBindings);
        blockBreakBindings = Collections.unmodifiableList(minedBlockBindings);
        pickupBindings = Collections.unmodifiableList(collectedItemBindings);
        dealDamageBindings = Collections.unmodifiableList(dealtDamageBindings);
        takeDamageBindings = Collections.unmodifiableList(takenDamageBindings);
        walkDistanceBindings = Collections.unmodifiableList(walkedBindings);
        jumpCountBindings = Collections.unmodifiableList(jumpedBindings);
        harvestCropBindings = Collections.unmodifiableList(harvestedBindings);
        breedAnimalBindings = Collections.unmodifiableList(bredBindings);
        craftItemBindings = Collections.unmodifiableList(craftedBindings);
        useItemBindings = Collections.unmodifiableList(usedBindings);
        playTimeBindings = Collections.unmodifiableList(timedBindings);
        bindingsByLane = freezeLaneBindings(laneBindings);
        bindingByRef = Collections.unmodifiableMap(new LinkedHashMap<String, TaskBinding>(bindingRefs));
        duplicateTaskConflicts = freezeDuplicateTaskConflicts(duplicateConflicts);
        if (!duplicateTaskConflicts.isEmpty()) {
            plugin.getLogger().warning("Detected " + duplicateTaskConflicts.size()
                    + " duplicate achievement task fingerprints. Duplicate bindings were skipped. Sample: "
                    + String.join(" | ", duplicateTaskConflictSamples(3)));
        }
        definitionCacheDirty = false;
    }

    public int duplicateTaskFingerprintCount() {
        return duplicateTaskConflicts.size();
    }

    public List<String> duplicateTaskConflictSamples(int limit) {
        List<String> samples = new ArrayList<String>();
        int remaining = Math.max(0, limit);
        for (Map.Entry<String, List<String>> entry : duplicateTaskConflicts.entrySet()) {
            if (remaining-- <= 0) {
                break;
            }
            samples.add(entry.getKey() + " => " + String.join(", ", entry.getValue()));
        }
        return samples;
    }

    private Map<String, List<String>> freezeDuplicateTaskConflicts(Map<String, List<String>> conflicts) {
        if (conflicts.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, List<String>> frozen = new LinkedHashMap<String, List<String>>();
        for (Map.Entry<String, List<String>> entry : conflicts.entrySet()) {
            frozen.put(entry.getKey(), Collections.unmodifiableList(new ArrayList<String>(entry.getValue())));
        }
        return Collections.unmodifiableMap(frozen);
    }

    private Map<String, List<TaskBinding>> freezeLaneBindings(Map<String, List<TaskBinding>> laneBindings) {
        if (laneBindings.isEmpty()) {
            return Collections.emptyMap();
        }
        Comparator<TaskBinding> comparator = new Comparator<TaskBinding>() {
            @Override
            public int compare(TaskBinding left, TaskBinding right) {
                int compare = Integer.compare(difficultyOrder(left.achievement().difficulty()), difficultyOrder(right.achievement().difficulty()));
                if (compare != 0) return compare;
                compare = Integer.compare(left.achievement().sortWeight(), right.achievement().sortWeight());
                if (compare != 0) return compare;
                compare = Integer.compare(left.task().required(), right.task().required());
                if (compare != 0) return compare;
                compare = left.achievement().id().compareToIgnoreCase(right.achievement().id());
                if (compare != 0) return compare;
                return left.task().id().compareToIgnoreCase(right.task().id());
            }
        };
        Map<String, List<TaskBinding>> frozen = new LinkedHashMap<String, List<TaskBinding>>();
        for (Map.Entry<String, List<TaskBinding>> entry : laneBindings.entrySet()) {
            List<TaskBinding> ordered = new ArrayList<TaskBinding>(entry.getValue());
            Collections.sort(ordered, comparator);
            frozen.put(entry.getKey(), Collections.unmodifiableList(ordered));
        }
        return Collections.unmodifiableMap(frozen);
    }

    private int difficultyOrder(String difficulty) {
        if (difficulty == null) return Integer.MAX_VALUE;
        String normalized = difficulty.trim().toLowerCase(Locale.ROOT);
        for (int i = 0; i < DIFFICULTY_IDS.length; i++) {
            if (DIFFICULTY_IDS[i].equals(normalized)) {
                return i;
            }
        }
        return Integer.MAX_VALUE;
    }

    private void invalidateDefinitionCache() {
        definitionCacheDirty = true;
    }

    private boolean isDefinitionFile(File file) {
        try {
            String path = file.getCanonicalPath();
            if (typesDir != null) {
                String typesPath = typesDir.getCanonicalPath() + File.separator;
                if (path.startsWith(typesPath)) {
                    return true;
                }
            }
            if (achievementsDir != null) {
                String achievementsPath = achievementsDir.getCanonicalPath() + File.separator;
                if (path.startsWith(achievementsPath)) {
                    return true;
                }
            }
        } catch (IOException ignored) {
            return false;
        }
        return false;
    }

    private List<TypeDef> loadTypes() {
        refreshDefinitionCache(false);
        return cachedTypes;
    }

    private List<TypeDef> loadTypesFromDisk() {
        List<TypeDef> list = new ArrayList<>();
        File[] files = typesDir.listFiles((d,n) -> n.toLowerCase(Locale.ROOT).endsWith(".yml"));
        if (files == null) return list;
        for (File file : files) {
            YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
            String id = cfg.getString("id", file.getName().replace(".yml", ""));
            list.add(new TypeDef(
                    id,
                    cfg.getString("display-name", id),
                    mat(cfg.getString("icon", "BOOK"), MaterialCompat.book()),
                    cfg.getStringList("lore"),
                    cfg.getInt("sort-weight", Integer.MAX_VALUE),
                    loadAccess(cfg, "access")
            ));
        }
        list.sort(Comparator.comparingInt(TypeDef::sortWeight).thenComparing(TypeDef::id));
        return list;
    }

    private List<AchievementDef> loadAchievements(String typeId) {
        refreshDefinitionCache(false);
        List<AchievementDef> list = cachedAchievements.get(typeId);
        return list == null ? Collections.<AchievementDef>emptyList() : list;
    }

    private List<AchievementDef> loadAchievementsFromDisk(String typeId) {
        List<AchievementDef> list = new ArrayList<>();
        File folder = new File(achievementsDir, typeId);
        folder.mkdirs();
        File[] files = folder.listFiles((d,n) -> n.toLowerCase(Locale.ROOT).endsWith(".yml"));
        if (files == null) return list;
        for (File file : files) {
            YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
            String id = cfg.getString("id", file.getName().replace(".yml", ""));
            List<TaskDef> tasks = new ArrayList<>();
            ConfigurationSection sec = cfg.getConfigurationSection("tasks");
            if (sec != null) {
                for (String key : sec.getKeys(false)) {
                    String base = "tasks." + key + ".";
                    tasks.add(new TaskDef(
                            key,
                            sec.getString(key + ".display-name", key),
                            mat(sec.getString(key + ".icon", "GREEN_WOOL"), MaterialCompat.limeWool()),
                            sec.getString(key + ".family", "combat"),
                            sec.getString(key + ".subtype", "mob_kill"),
                            sec.getString(key + ".target", "ANY"),
                            Math.max(1, sec.getInt(key + ".required", 1)),
                            loadRewards(cfg, base),
                            loadAccess(cfg, base + "access")
                    ));
                }
            }
            list.add(new AchievementDef(
                    typeId,
                    id,
                    cfg.getString("display-name", id),
                    mat(cfg.getString("icon", "PAPER"), MaterialCompat.paper()),
                    cfg.getStringList("lore"),
                    cfg.getString("difficulty", "easy"),
                    cfg.getString("difficulty-display", cfg.getString("difficulty", "easy")),
                    cfg.getInt("sort-weight", Integer.MAX_VALUE),
                    cfg.getBoolean("generated-default", false),
                    cfg.getInt("generator-version", 0),
                    loadRewards(cfg, ""),
                    cfg.getString("repeat-mode", "once"),
                    Math.max(1, cfg.getInt("repeat-limit", 1)),
                    loadAccess(cfg, "access"),
                    tasks
            ));
        }
        list.sort(Comparator.comparingInt(AchievementDef::sortWeight).thenComparing(AchievementDef::id));
        return list;
    }

    private AccessDef loadAccess(YamlConfiguration cfg, String path) {
        String mode = cfg.getString(path + ".mode", "all");
        List<String> values = cfg.getStringList(path + ".values");
        if (values.isEmpty()) {
            String single = cfg.getString(path + ".value");
            if (single != null && !yj.core.compat.Legacy.isBlank(single)) values = yj.core.compat.Legacy.list(single);
        }
        return new AccessDef(mode, values);
    }

    private List<RewardDef> loadRewards(YamlConfiguration cfg, String prefix) {
        List<RewardDef> rewards = new ArrayList<RewardDef>();
        List<?> raw = cfg.getList(prefix + "rewards", Collections.emptyList());
        for (Object entry : raw) {
            if (!(entry instanceof Map)) continue;
            Map<?, ?> map = (Map<?, ?>) entry;
            String type = String.valueOf(map.get("type"));
            if (!"money".equalsIgnoreCase(type)) continue;
            String value = map.get("value") == null ? "0" : String.valueOf(map.get("value"));
            rewards.add(new RewardDef("money", String.valueOf(Math.max(0L, parseLongSafe(value, 0L)))));
        }
        long legacyMoney = cfg.getLong(prefix + "reward-money", 0L);
        if (legacyMoney > 0 && rewards.stream().noneMatch(r -> r.isType("money") && String.valueOf(legacyMoney).equals(r.value()))) {
            rewards.add(new RewardDef("money", String.valueOf(legacyMoney)));
        }
        return rewards;
    }

    private AchievementDef findAchievement(String achievementId) {
        if (achievementId == null) return null;
        refreshDefinitionCache(false);
        return cachedAchievementById.get(normalizeId(achievementId));
    }

    private TypeDef findType(String typeId) {
        if (typeId == null) return null;
        refreshDefinitionCache(false);
        return cachedTypeById.get(normalizeId(typeId));
    }
    // endregion

    // region progress
    private String base(UUID uuid, String achievementId) {
        return "players." + uuid + ".achievements." + achievementId;
    }
    private String historyBase(UUID uuid) { return "players." + uuid + ".history"; }
    private String trackingBase(UUID uuid, String achievementId) { return base(uuid, achievementId) + ".tracking"; }
    private String taskHistoryBase(UUID uuid, String achievementId, String taskId) { return historyBase(uuid) + ".tasks." + achievementId + "." + taskId; }
    private String achievementHistoryBase(UUID uuid, String achievementId) { return historyBase(uuid) + ".achievements." + achievementId; }
    private boolean hasStoredAchievementState(UUID uuid, String achievementId) {
        String root = base(uuid, achievementId);
        return progress.contains(root + ".tasks")
                || progress.contains(root + ".cycles-completed")
                || progress.contains(root + ".permanent")
                || progress.contains(trackingBase(uuid, achievementId) + ".generator-version");
    }
    private void clearAchievementState(UUID uuid, String achievementId) {
        String root = base(uuid, achievementId);
        progress.set(root + ".tasks", null);
        progress.set(root + ".cycles-completed", 0);
        progress.set(root + ".permanent", false);
        progress.set(historyBase(uuid) + ".tasks." + achievementId, null);
        progress.set(historyBase(uuid) + ".achievements." + achievementId, null);
    }
    private void touchAchievementTracking(UUID uuid, String achievementId) {
        AchievementDef ach = findAchievement(achievementId);
        if (ach == null || progress == null) return;
        String tracking = trackingBase(uuid, achievementId);
        boolean changed = false;
        if (!progress.getBoolean(tracking + ".initialized", false)) {
            progress.set(tracking + ".initialized", true);
            changed = true;
        }
        if (progress.getBoolean(tracking + ".generated-default", false) != ach.generatedDefault()) {
            progress.set(tracking + ".generated-default", ach.generatedDefault());
            changed = true;
        }
        if (progress.getInt(tracking + ".generator-version", -1) != ach.generatorVersion()) {
            progress.set(tracking + ".generator-version", ach.generatorVersion());
            changed = true;
        }
        if (!progress.contains(tracking + ".activated-at")) {
            progress.set(tracking + ".activated-at", System.currentTimeMillis());
            changed = true;
        }
        if (changed) {
            markProgressDirty();
        }
    }
    private void ensureAchievementTracking(UUID uuid, String achievementId) {
        AchievementDef ach = findAchievement(achievementId);
        if (ach == null || progress == null) return;
        if (!ach.generatedDefault()) {
            return;
        }
        String tracking = trackingBase(uuid, achievementId);
        if (!hasStoredAchievementState(uuid, achievementId)) {
            return;
        }
        int storedVersion = progress.getInt(tracking + ".generator-version", -1);
        if (storedVersion == ach.generatorVersion()) {
            return;
        }
        clearAchievementState(uuid, achievementId);
        progress.set(tracking + ".initialized", true);
        progress.set(tracking + ".generated-default", true);
        progress.set(tracking + ".generator-version", ach.generatorVersion());
        progress.set(tracking + ".activated-at", System.currentTimeMillis());
        markProgressDirty();
    }
    private long taskProgress(UUID uuid, String achievementId, String taskId) {
        ensureAchievementTracking(uuid, achievementId);
        return progress.getLong(base(uuid, achievementId) + ".tasks." + taskId + ".progress", 0L);
    }
    private void setTaskProgress(UUID uuid, String achievementId, String taskId, long value) {
        ensureAchievementTracking(uuid, achievementId);
        progress.set(base(uuid, achievementId) + ".tasks." + taskId + ".progress", value);
        touchAchievementTracking(uuid, achievementId);
    }
    private boolean taskRewarded(UUID uuid, String achievementId, String taskId) {
        ensureAchievementTracking(uuid, achievementId);
        return progress.getBoolean(base(uuid, achievementId) + ".tasks." + taskId + ".rewarded", false);
    }
    private void setTaskRewarded(UUID uuid, String achievementId, String taskId, boolean val) {
        ensureAchievementTracking(uuid, achievementId);
        progress.set(base(uuid, achievementId) + ".tasks." + taskId + ".rewarded", val);
        touchAchievementTracking(uuid, achievementId);
    }
    private int completedCycles(UUID uuid, String achievementId) {
        ensureAchievementTracking(uuid, achievementId);
        return progress.getInt(base(uuid, achievementId) + ".cycles-completed", 0);
    }
    private void setCompletedCycles(UUID uuid, String achievementId, int value) {
        ensureAchievementTracking(uuid, achievementId);
        progress.set(base(uuid, achievementId) + ".cycles-completed", value);
        touchAchievementTracking(uuid, achievementId);
    }
    private boolean permanentlyCompleted(UUID uuid, String achievementId) {
        ensureAchievementTracking(uuid, achievementId);
        return progress.getBoolean(base(uuid, achievementId) + ".permanent", false);
    }
    private void setPermanentlyCompleted(UUID uuid, String achievementId, boolean value) {
        ensureAchievementTracking(uuid, achievementId);
        progress.set(base(uuid, achievementId) + ".permanent", value);
        touchAchievementTracking(uuid, achievementId);
    }
    private long nextCompletionOrder(UUID uuid) {
        String path = historyBase(uuid) + ".sequence";
        long next = progress.getLong(path, 0L) + 1L;
        progress.set(path, next);
        markProgressDirty();
        return next;
    }
    private void recordTaskCompletion(UUID uuid, AchievementDef ach, TaskDef task) {
        String base = taskHistoryBase(uuid, ach.id(), task.id());
        progress.set(base + ".completed-at", System.currentTimeMillis());
        progress.set(base + ".order", nextCompletionOrder(uuid));
        markProgressDirty();
    }
    private void recordAchievementCompletion(UUID uuid, AchievementDef ach) {
        String base = achievementHistoryBase(uuid, ach.id());
        progress.set(base + ".completed-at", System.currentTimeMillis());
        progress.set(base + ".order", nextCompletionOrder(uuid));
        markProgressDirty();
    }
    private long taskCompletedAt(UUID uuid, String achievementId, String taskId) {
        return progress.getLong(taskHistoryBase(uuid, achievementId, taskId) + ".completed-at", 0L);
    }
    private long taskCompletionOrder(UUID uuid, String achievementId, String taskId) {
        return progress.getLong(taskHistoryBase(uuid, achievementId, taskId) + ".order", 0L);
    }
    private long achievementCompletedAt(UUID uuid, String achievementId) {
        return progress.getLong(achievementHistoryBase(uuid, achievementId) + ".completed-at", 0L);
    }
    private long achievementCompletionOrder(UUID uuid, String achievementId) {
        return progress.getLong(achievementHistoryBase(uuid, achievementId) + ".order", 0L);
    }
    private void ensureCompletionHistory(Player player) {
        UUID uuid = player.getUniqueId();
        String historyRoot = historyBase(uuid);
        if (progress.getInt(historyRoot + ".backfill-version", 0) >= COMPLETION_HISTORY_BACKFILL_VERSION) {
            return;
        }
        long seedTime = System.currentTimeMillis();
        boolean changed = false;
        for (TypeDef type : loadTypes()) {
            for (AchievementDef ach : loadAchievements(type.id())) {
                for (TaskDef task : ach.tasks()) {
                    if (isTaskComplete(uuid, ach, task) && taskCompletedAt(uuid, ach.id(), task.id()) <= 0L) {
                        String base = taskHistoryBase(uuid, ach.id(), task.id());
                        progress.set(base + ".completed-at", seedTime);
                        progress.set(base + ".order", nextCompletionOrder(uuid));
                        changed = true;
                    }
                }
                boolean achievementWasCompleted = permanentlyCompleted(uuid, ach.id()) || completedCycles(uuid, ach.id()) > 0;
                if (achievementWasCompleted && achievementCompletedAt(uuid, ach.id()) <= 0L) {
                    String base = achievementHistoryBase(uuid, ach.id());
                    progress.set(base + ".completed-at", seedTime);
                    progress.set(base + ".order", nextCompletionOrder(uuid));
                    changed = true;
                }
            }
        }
        progress.set(historyRoot + ".backfill-version", COMPLETION_HISTORY_BACKFILL_VERSION);
        changed = true;
        if (changed) {
            markProgressDirty();
        }
    }

    private TaskDef findTask(AchievementDef ach, String taskId) {
        if (ach == null || taskId == null) return null;
        for (TaskDef task : ach.tasks()) {
            if (task.id().equalsIgnoreCase(taskId)) return task;
        }
        return null;
    }

    private boolean isTaskComplete(UUID uuid, AchievementDef ach, TaskDef task) {
        return taskProgress(uuid, ach.id(), task.id()) >= task.required();
    }

    private boolean isAchievementComplete(UUID uuid, AchievementDef ach) {
        if (ach.tasks().isEmpty()) return false;
        for (TaskDef task : ach.tasks()) {
            if (!isTaskComplete(uuid, ach, task)) return false;
        }
        return true;
    }

    private boolean isAchievementClaimable(UUID uuid, AchievementDef ach) {
        return !permanentlyCompleted(uuid, ach.id()) && isAchievementComplete(uuid, ach);
    }

    private void resetCycle(UUID uuid, AchievementDef ach) {
        for (TaskDef task : ach.tasks()) {
            progress.set(base(uuid, ach.id()) + ".tasks." + task.id() + ".progress", 0);
            progress.set(base(uuid, ach.id()) + ".tasks." + task.id() + ".rewarded", false);
        }
        invalidateAchievementLanes(uuid, ach);
        markProgressDirty();
    }
    // endregion

    // region access
    private RankModule rankModule() {
        return (RankModule) YJCorePlugin.get().modules().get("rank");
    }

    private boolean allowed(Player player, AccessDef access) {
        if (access == null || access.mode() == null || access.mode().equalsIgnoreCase("all")) return true;
        RankModule rm = rankModule();
        if (rm == null) return true;
        RankModule.RankDef playerRank = rm.getPlayerRank(player.getUniqueId());
        if (playerRank == null) return true;
        String playerId = playerRank.id();
        int pw = playerRank.weight();
        List<String> values = access.values();
        String mode = access.mode().toLowerCase(Locale.ROOT);
        if ("exact".equals(mode)) {
            return !values.isEmpty() && playerId.equalsIgnoreCase(values.get(0));
        }
        if ("higher".equals(mode)) {
            if (values.isEmpty()) return false;
            RankModule.RankDef ref = rm.getRankById(values.get(0));
            return ref != null && pw >= ref.weight();
        }
        if ("lower".equals(mode)) {
            if (values.isEmpty()) return false;
            RankModule.RankDef ref = rm.getRankById(values.get(0));
            return ref != null && pw <= ref.weight();
        }
        if ("range".equals(mode)) {
            return values.size() >= 2 && inRange(pw, rm, values.get(0), values.get(1));
        }
        if ("multi".equals(mode)) {
            for (String v : values) {
                if (v.equalsIgnoreCase(playerId)) return true;
            }
            return false;
        }
        return true;
    }

    private boolean inRange(int pw, RankModule rm, String a, String b) {
        RankModule.RankDef ra = rm.getRankById(a);
        RankModule.RankDef rb = rm.getRankById(b);
        if (ra == null || rb == null) return false;
        int min = Math.min(ra.weight(), rb.weight());
        int max = Math.max(ra.weight(), rb.weight());
        return pw >= min && pw <= max;
    }

    private String accessText(AccessDef access) {
        if (access == null || access.mode() == null || access.mode().equalsIgnoreCase("all")) return "all";
        return access.mode() + ":" + String.join(",", access.values());
    }

    private String rewardSummary(List<RewardDef> rewards) {
        if (rewards == null || rewards.isEmpty()) return "none";
        return rewards.stream().map(this::rewardText).collect(java.util.stream.Collectors.joining(", "));
    }

    private String rewardText(RewardDef reward) {
        if (reward == null) return "none";
        return "Money: " + NumberFormats.compact(Math.max(0L, parseLongSafe(reward.value(), 0L)));
    }
    // endregion

    // region gameplay
    private void awardTaskReward(Player player, AchievementDef ach, TaskDef task) {
        if ((task.rewards() == null || task.rewards().isEmpty()) || taskRewarded(player.getUniqueId(), ach.id(), task.id())) return;
        setTaskRewarded(player.getUniqueId(), ach.id(), task.id(), true);
        applyRewards(player, task.rewards());
        Msg.send(player, "achievements.task-reward-received", yj.core.compat.Legacy.map("reward", rewardSummary(task.rewards())));
    }

    private void incrementTask(Player player, TaskBinding binding, long amount) {
        if (amount <= 0) return;
        TypeDef type = binding.type();
        AchievementDef ach = binding.achievement();
        TaskDef task = binding.task();
        UUID uuid = player.getUniqueId();
        if (type != null && !allowed(player, type.access())) return;
        if (!allowed(player, ach.access()) || !allowed(player, task.access())) return;
        if (permanentlyCompleted(uuid, ach.id())) return;
        if (isTaskComplete(uuid, ach, task)) return;
        if (!isActiveLaneBinding(player, binding)) return;
        long current = taskProgress(uuid, ach.id(), task.id());
        if (current >= task.required()) return;
        long next = Math.min(task.required(), current + amount);
        if (next == current) return;
        setTaskProgress(uuid, ach.id(), task.id(), next);
        if (next >= task.required() && current < task.required()) {
            recordTaskCompletion(uuid, ach, task);
            Msg.send(player, "achievements.task-completed", yj.core.compat.Legacy.map("task", Msg.legacyToSection(task.displayName())));
            awardTaskReward(player, ach, task);
            invalidateActiveLane(uuid, taskLaneKey(task));
        }
        if (isAchievementClaimable(uuid, ach)) {
            Msg.send(player, "achievements.achievement-ready-to-claim", yj.core.compat.Legacy.map("achievement", Msg.legacyToSection(ach.displayName())));
        }
    }

    private boolean isActiveLaneBinding(Player player, TaskBinding binding) {
        TaskBinding active = activeLaneBinding(player, taskLaneKey(binding.task()));
        return active == null || sameTaskBinding(active, binding);
    }

    private TaskBinding activeLaneBinding(Player player, String laneKey) {
        List<TaskBinding> laneBindings = bindingsByLane.get(laneKey);
        if (laneBindings == null || laneBindings.isEmpty()) {
            return null;
        }
        UUID uuid = player.getUniqueId();
        Map<String, String> cache = activeLaneHeadCache.get(uuid);
        if (cache != null) {
            String cachedRef = cache.get(laneKey);
            if (cachedRef != null) {
                TaskBinding cached = bindingByRef.get(cachedRef);
                if (cached != null && laneKey.equals(taskLaneKey(cached.task())) && isLaneEligible(player, cached)) {
                    return cached;
                }
                cache.remove(laneKey);
            }
        }
        for (TaskBinding candidate : laneBindings) {
            if (!isLaneEligible(player, candidate)) {
                continue;
            }
            cacheActiveLane(uuid, laneKey, candidate);
            return candidate;
        }
        invalidateActiveLane(uuid, laneKey);
        return null;
    }

    private boolean isLaneEligible(Player player, TaskBinding binding) {
        TypeDef type = binding.type();
        AchievementDef ach = binding.achievement();
        TaskDef task = binding.task();
        UUID uuid = player.getUniqueId();
        if (type != null && !allowed(player, type.access())) return false;
        if (!allowed(player, ach.access()) || !allowed(player, task.access())) return false;
        if (permanentlyCompleted(uuid, ach.id())) return false;
        return !isTaskComplete(uuid, ach, task);
    }

    private void cacheActiveLane(UUID uuid, String laneKey, TaskBinding binding) {
        Map<String, String> cache = activeLaneHeadCache.get(uuid);
        if (cache == null) {
            cache = new HashMap<String, String>();
            activeLaneHeadCache.put(uuid, cache);
        }
        cache.put(laneKey, bindingRef(binding));
    }

    private void invalidateActiveLane(UUID uuid, String laneKey) {
        Map<String, String> cache = activeLaneHeadCache.get(uuid);
        if (cache == null) {
            return;
        }
        cache.remove(laneKey);
        if (cache.isEmpty()) {
            activeLaneHeadCache.remove(uuid);
        }
    }

    private void invalidateAchievementLanes(UUID uuid, AchievementDef ach) {
        for (TaskDef task : ach.tasks()) {
            invalidateActiveLane(uuid, taskLaneKey(task));
        }
    }

    private boolean sameTaskBinding(TaskBinding left, TaskBinding right) {
        return left.achievement().id().equalsIgnoreCase(right.achievement().id())
                && left.task().id().equalsIgnoreCase(right.task().id());
    }

    private boolean claimAchievement(Player player, AchievementDef ach, boolean silent) {
        if (!isAchievementClaimable(player.getUniqueId(), ach)) return false;
        applyRewards(player, ach.rewards());
        recordAchievementCompletion(player.getUniqueId(), ach);
        int cycles = completedCycles(player.getUniqueId(), ach.id()) + 1;
        setCompletedCycles(player.getUniqueId(), ach.id(), cycles);

        boolean hell = "hell".equalsIgnoreCase(ach.difficulty());
        boolean permanent = !hell;
        if (hell && ach.repeatMode().equalsIgnoreCase("limited") && cycles >= ach.repeatLimit()) {
            permanent = true;
        }

        if (permanent) setPermanentlyCompleted(player.getUniqueId(), ach.id(), true);
        else resetCycle(player.getUniqueId(), ach);
        invalidateAchievementLanes(player.getUniqueId(), ach);

        if (!silent) {
            Msg.send(player, "achievements.achievement-claimed", yj.core.compat.Legacy.map("achievement", Msg.legacyToSection(ach.displayName())));
        }
        return true;
    }

    private void claimAchievement(Player player, AchievementDef ach) {
        claimAchievement(player, ach, false);
    }

    private void claimAllAchievements(Player player) {
        List<AchievementDef> claimable = new ArrayList<AchievementDef>();
        for (TypeDef type : loadTypes()) {
            for (AchievementDef ach : loadAchievements(type.id())) {
                if (isAchievementClaimable(player.getUniqueId(), ach)) {
                    claimable.add(ach);
                }
            }
        }
        if (claimable.isEmpty()) {
            Msg.send(player, "achievements.no-achievements-to-claim");
            return;
        }
        int claimed = 0;
        for (AchievementDef ach : claimable) {
            if (claimAchievement(player, ach, true)) {
                claimed++;
            }
        }
        Msg.send(player, "achievements.claim-all-claimed", yj.core.compat.Legacy.map("count", String.valueOf(claimed)));
    }

    private void applyRewards(Player player, List<RewardDef> rewards) {
        if (rewards == null) return;
        for (RewardDef reward : rewards) {
            if (reward == null || reward.type() == null) continue;
            String type = reward.type().toLowerCase(Locale.ROOT);
            if (!"money".equals(type)) continue;
            BankModule bank = (BankModule) YJCorePlugin.get().modules().get("bank");
            if (bank != null) bank.addBalance(player.getUniqueId(), parseLongSafe(reward.value(), 0));
        }
    }
    // endregion

    // region player gui
    private void openPlayerMain(Player player) {
        MainHolder holder = new MainHolder(false);
        Inventory inv = TextCompat.createInventory(holder, 27, "§8Achievements");
        holder.inv = inv;
        inv.setItem(11, named(MaterialCompat.book(), "&aChallenges", yj.core.compat.Legacy.list("&7Browse achievement types")));
        inv.setItem(13, named(yj.core.compat.MaterialCompat.emeraldItem(), "&eClaim", yj.core.compat.Legacy.list("&7Claim ready achievements")));
        inv.setItem(15, named(yj.core.compat.MaterialCompat.netherStar(), "&bStatistics", yj.core.compat.Legacy.list("&7View your progress")));
        player.openInventory(inv);
    }

    private void openPlayerTypes(Player player) {
        openPlayerTypes(player, 1);
    }

    private void openPlayerTypes(Player player, int page) {
        List<TypeDef> types = loadTypes();
        int totalPages = pageCount(types.size());
        int safePage = clampPage(page, totalPages);
        List<TypeDef> visible = pageSlice(types, safePage);
        TypeListHolder holder = new TypeListHolder(false, visible, safePage, totalPages);
        int size = 54;
        Inventory inv = TextCompat.createInventory(holder, size, "§8Challenges");
        holder.inv = inv;
        int slot = 0;
        for (TypeDef type : visible) {
            List<AchievementDef> achs = loadAchievements(type.id());
            int total = 0, done = 0, claimable = 0;
            for (AchievementDef ach : achs) {
                total++;
                if (permanentlyCompleted(player.getUniqueId(), ach.id())) done++;
                else if (isAchievementClaimable(player.getUniqueId(), ach)) claimable++;
            }
            int percent = total == 0 ? 0 : done * 100 / total;
            boolean locked = !allowed(player, type.access());
            Material icon = typeStateMaterial(locked, done, total, claimable, type.icon());
            List<String> lore = new ArrayList<String>(type.lore());
            lore.addAll(yj.core.compat.Legacy.list(
                    "&7Completed: &a" + done,
                    "&7Incomplete: &f" + Math.max(0, total - done),
                    "&7Ready To Claim: &e" + claimable,
                    progressBar(percent)
            ));
            if (locked) lore.add("&cLocked by rank");
            inv.setItem(slot++, named(icon, type.displayName(), lore, locked));
        }
        if (safePage > 1) inv.setItem(45, named(MaterialCompat.arrow(), "&ePrevious Page", yj.core.compat.Legacy.list("&7Go to page " + (safePage - 1))));
        inv.setItem(49, named(MaterialCompat.barrier(), "&cBack", yj.core.compat.Legacy.list()));
        if (safePage < totalPages) inv.setItem(53, named(MaterialCompat.arrow(), "&eNext Page", yj.core.compat.Legacy.list("&7Go to page " + (safePage + 1))));
        player.openInventory(inv);
    }

    private void openPlayerAchievements(Player player, String typeId) {
        openPlayerAchievements(player, typeId, 1, 1);
    }

    private void openPlayerAchievements(Player player, String typeId, int page, int parentTypePage) {
        List<AchievementDef> achs = new ArrayList<AchievementDef>(loadAchievements(typeId));
        achs.sort(Comparator.comparingInt(AchievementDef::sortWeight).thenComparing(AchievementDef::id));
        int totalPages = pageCount(achs.size());
        int safePage = clampPage(page, totalPages);
        List<AchievementDef> visible = pageSlice(achs, safePage);
        AchievementListHolder holder = new AchievementListHolder(false, typeId, visible, safePage, totalPages, parentTypePage);
        int size = 54;
        Inventory inv = TextCompat.createInventory(holder, size, "§8Type: " + typeId);
        holder.inv = inv;
        int slot = 0;
        TypeDef type = findType(typeId);
        boolean typeLocked = type != null && !allowed(player, type.access());
        for (AchievementDef ach : visible) {
            int total = ach.tasks().size();
            int taskDone = 0;
            for (TaskDef task : ach.tasks()) if (isTaskComplete(player.getUniqueId(), ach, task)) taskDone++;
            int percent = total == 0 ? 0 : taskDone * 100 / total;
            boolean locked = typeLocked || !allowed(player, ach.access());
            List<String> lore = new ArrayList<String>(ach.lore());
            lore.addAll(yj.core.compat.Legacy.list(
                    "&7Difficulty: &f" + ach.difficultyDisplay(),
                    "&7Tasks: &f" + taskDone + " / " + total,
                    "&7Remaining: &f" + Math.max(0, total - taskDone),
                    progressBar(percent)
            ));
            if (!ach.rewards().isEmpty()) lore.add("&7Rewards: &f" + rewardSummary(ach.rewards()));
            if (permanentlyCompleted(player.getUniqueId(), ach.id())) lore.add("&aCompleted");
            else if (locked) lore.add("&cLocked");
            else if (isAchievementClaimable(player.getUniqueId(), ach)) lore.add("&eReady to claim");
            else lore.add("&7Available");
            inv.setItem(slot++, named(stateMaterial(player, ach, locked), ach.displayName(), lore, permanentlyCompleted(player.getUniqueId(), ach.id()) || isAchievementClaimable(player.getUniqueId(), ach)));
        }
        if (safePage > 1) inv.setItem(45, named(MaterialCompat.arrow(), "&ePrevious Page", yj.core.compat.Legacy.list("&7Go to page " + (safePage - 1))));
        inv.setItem(49, named(MaterialCompat.barrier(), "&cBack", yj.core.compat.Legacy.list()));
        if (safePage < totalPages) inv.setItem(53, named(MaterialCompat.arrow(), "&eNext Page", yj.core.compat.Legacy.list("&7Go to page " + (safePage + 1))));
        player.openInventory(inv);
    }

    private int playerAchievementStateOrder(Player player, AchievementDef ach) {
        TypeDef type = findType(ach.typeId());
        boolean locked = (type != null && !allowed(player, type.access())) || !allowed(player, ach.access());
        if (isAchievementClaimable(player.getUniqueId(), ach)) return 0;
        if (!locked && !permanentlyCompleted(player.getUniqueId(), ach.id())) return 1;
        if (locked) return 2;
        return 3;
    }

    private void openPlayerTasks(Player player, String typeId, String achievementId) {
        openPlayerTasks(player, typeId, achievementId, 1, 1);
    }

    private void openPlayerTasks(Player player, String typeId, String achievementId, int page, int parentAchievementPage) {
        AchievementDef ach = findAchievement(achievementId);
        if (ach == null) return;
        int totalPages = pageCount(ach.tasks().size());
        int safePage = clampPage(page, totalPages);
        List<TaskDef> visible = pageSlice(ach.tasks(), safePage);
        TasksHolder holder = new TasksHolder(false, typeId, achievementId, visible, safePage, totalPages, parentAchievementPage);
        int size = 54;
        Inventory inv = TextCompat.createInventory(holder, size, "§8Ach: " + achievementId);
        holder.inv = inv;
        TypeDef type = findType(typeId);
        boolean typeLocked = type != null && !allowed(player, type.access());
        int slot = 0;
        for (TaskDef task : visible) {
            boolean complete = isTaskComplete(player.getUniqueId(), ach, task);
            long current = taskProgress(player.getUniqueId(), ach.id(), task.id());
            boolean locked = typeLocked || !allowed(player, ach.access()) || !allowed(player, task.access());
            Material icon = taskStateMaterial(complete, locked, taskRewarded(player.getUniqueId(), ach.id(), task.id()), task.icon());
            ItemMeta meta = new ItemStack(icon).getItemMeta();
            TextCompat.setDisplayName(meta, task.displayName());
            List<String> lore = new ArrayList<String>();
            lore.add("&7Progress: &f" + NumberFormats.compact(current) + " &8/ &f" + NumberFormats.compact(task.required()));
            lore.add("&7Type: &f" + task.family() + "/" + task.subtype());
            lore.add("&7Target: &f" + task.target());
            if (!task.rewards().isEmpty()) lore.add("&7Task Rewards: &f" + rewardSummary(task.rewards()));
            if (locked) lore.add("&cLocked by rank");
            TextCompat.setLore(meta, lore);
            ItemStack item = new ItemStack(icon);
            if (complete) meta.addEnchant(org.bukkit.enchantments.Enchantment.UNBREAKING, 1, true);
            meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
            item.setItemMeta(meta);
            inv.setItem(slot++, item);
        }
        if (safePage > 1) inv.setItem(45, named(MaterialCompat.arrow(), "&ePrevious Page", yj.core.compat.Legacy.list("&7Go to page " + (safePage - 1))));
        inv.setItem(49, named(MaterialCompat.barrier(), "&cBack", yj.core.compat.Legacy.list()));
        if (isAchievementClaimable(player.getUniqueId(), ach)) inv.setItem(50, named(yj.core.compat.MaterialCompat.emeraldItem(), "&eClaim", yj.core.compat.Legacy.list("&7Claim this achievement"), true));
        if (safePage < totalPages) inv.setItem(53, named(MaterialCompat.arrow(), "&eNext Page", yj.core.compat.Legacy.list("&7Go to page " + (safePage + 1))));
        player.openInventory(inv);
    }

    private void openClaimGui(Player player) {
        openClaimGui(player, 1);
    }

    private void openClaimGui(Player player, int page) {
        List<AchievementDef> claimable = new ArrayList<>();
        for (TypeDef type : loadTypes()) for (AchievementDef ach : loadAchievements(type.id())) if (isAchievementClaimable(player.getUniqueId(), ach)) claimable.add(ach);
        int totalPages = pageCount(claimable.size());
        int safePage = clampPage(page, totalPages);
        List<AchievementDef> visible = pageSlice(claimable, safePage);
        ClaimHolder holder = new ClaimHolder(visible, safePage, totalPages);
        int size = 54;
        Inventory inv = TextCompat.createInventory(holder, size, "§8Claim");
        holder.inv = inv;
        int slot = 0;
        for (AchievementDef ach : visible) inv.setItem(slot++, named(yj.core.compat.MaterialCompat.emeraldItem(), ach.displayName(), yj.core.compat.Legacy.list("&7Rewards: &f" + rewardSummary(ach.rewards()), "&eClick to claim"), true));
        if (safePage > 1) inv.setItem(45, named(MaterialCompat.arrow(), "&ePrevious Page", yj.core.compat.Legacy.list("&7Go to page " + (safePage - 1))));
        inv.setItem(49, named(MaterialCompat.barrier(), "&cBack", yj.core.compat.Legacy.list()));
        if (!claimable.isEmpty()) inv.setItem(50, named(yj.core.compat.MaterialCompat.emeraldItem(), "&aClaim All", yj.core.compat.Legacy.list("&7Claim every ready achievement", "&7Count: &f" + claimable.size()), true));
        if (safePage < totalPages) inv.setItem(53, named(MaterialCompat.arrow(), "&eNext Page", yj.core.compat.Legacy.list("&7Go to page " + (safePage + 1))));
        player.openInventory(inv);
    }

    private void openStatsGui(Player player) {
        ensureCompletionHistory(player);
        int totalA = 0, totalT = 0, doneT = 0;
        for (TypeDef type : loadTypes()) {
            for (AchievementDef ach : loadAchievements(type.id())) {
                totalA++;
                for (TaskDef task : ach.tasks()) {
                    totalT++;
                    if (isTaskComplete(player.getUniqueId(), ach, task)) doneT++;
                }
            }
        }
        int completeA = completedAchievementEntries(player).size();
        int completeT = completedTaskEntries(player).size();
        MainHolder holder = new MainHolder(false);
        Inventory inv = TextCompat.createInventory(holder, 27, "§8Statistics");
        holder.inv = inv;
        inv.setItem(11, named(resolveStateMaterial("completed", yj.core.compat.MaterialCompat.emeraldItem()), "&aCompleted Achievements", yj.core.compat.Legacy.list("&7Completed: &f" + completeA, "&7Click to view newest first"), true));
        inv.setItem(13, named(resolveStateMaterial("completed", yj.core.compat.MaterialCompat.limeDye()), "&aCompleted Tasks", yj.core.compat.Legacy.list("&7Completed: &f" + completeT, "&7Click to view newest first"), true));
        inv.setItem(15, named(yj.core.compat.MaterialCompat.expBottle(), "&eProgress", yj.core.compat.Legacy.list(progressBar(totalT == 0 ? 0 : doneT * 100 / totalT))));
        inv.setItem(22, named(MaterialCompat.barrier(), "&cBack", yj.core.compat.Legacy.list()));
        player.openInventory(inv);
    }

    private List<CompletedTaskEntry> completedTaskEntries(Player player) {
        UUID uuid = player.getUniqueId();
        List<CompletedTaskEntry> entries = new ArrayList<CompletedTaskEntry>();
        ConfigurationSection history = progress.getConfigurationSection(historyBase(uuid) + ".tasks");
        if (history == null) {
            return entries;
        }
        for (String achievementId : history.getKeys(false)) {
            AchievementDef ach = findAchievement(achievementId);
            if (ach == null) continue;
            TypeDef type = findType(ach.typeId());
            if (type == null) continue;
            ConfigurationSection taskSection = history.getConfigurationSection(achievementId);
            if (taskSection == null) continue;
            for (String taskId : taskSection.getKeys(false)) {
                TaskDef task = findTask(ach, taskId);
                if (task == null) continue;
                long completedAt = taskCompletedAt(uuid, ach.id(), task.id());
                if (completedAt <= 0L) continue;
                entries.add(new CompletedTaskEntry(type, ach, task, completedAt, taskCompletionOrder(uuid, ach.id(), task.id())));
            }
        }
        entries.sort(Comparator.comparingLong(CompletedTaskEntry::completionOrder).reversed()
                .thenComparing(Comparator.comparingLong(CompletedTaskEntry::completedAt).reversed())
                .thenComparing(entry -> entry.achievement().id())
                .thenComparing(entry -> entry.task().id()));
        return entries;
    }

    private List<CompletedAchievementEntry> completedAchievementEntries(Player player) {
        UUID uuid = player.getUniqueId();
        List<CompletedAchievementEntry> entries = new ArrayList<CompletedAchievementEntry>();
        ConfigurationSection history = progress.getConfigurationSection(historyBase(uuid) + ".achievements");
        if (history == null) {
            return entries;
        }
        for (String achievementId : history.getKeys(false)) {
            AchievementDef ach = findAchievement(achievementId);
            if (ach == null) continue;
            TypeDef type = findType(ach.typeId());
            if (type == null) continue;
            long completedAt = achievementCompletedAt(uuid, ach.id());
            if (completedAt <= 0L) continue;
            entries.add(new CompletedAchievementEntry(type, ach, completedAt, achievementCompletionOrder(uuid, ach.id())));
        }
        entries.sort(Comparator.comparingLong(CompletedAchievementEntry::completionOrder).reversed()
                .thenComparing(Comparator.comparingLong(CompletedAchievementEntry::completedAt).reversed())
                .thenComparing(entry -> entry.achievement().id()));
        return entries;
    }

    private void openCompletedTasksGui(Player player) {
        openCompletedTasksGui(player, 1);
    }

    private void openCompletedTasksGui(Player player, int page) {
        ensureCompletionHistory(player);
        List<CompletedTaskEntry> entries = completedTaskEntries(player);
        int totalPages = pageCount(entries.size());
        int safePage = clampPage(page, totalPages);
        List<CompletedTaskEntry> visible = pageSlice(entries, safePage);
        CompletedTasksHolder holder = new CompletedTasksHolder(visible, safePage, totalPages);
        Inventory inv = TextCompat.createInventory(holder, 54, "§8Completed Tasks");
        holder.inv = inv;
        int slot = 0;
        for (CompletedTaskEntry entry : visible) {
            List<String> lore = new ArrayList<String>();
            lore.add("&7Achievement: &f" + Msg.legacyToSection(entry.achievement().displayName()));
            lore.add("&7Type: &f" + Msg.legacyToSection(entry.type().displayName()));
            lore.add("&7Family: &f" + entry.task().family() + "/" + entry.task().subtype());
            lore.add("&7Target: &f" + entry.task().target());
            lore.add("&7Progress: &a" + NumberFormats.compact(entry.task().required()) + " &8/ &a" + NumberFormats.compact(entry.task().required()));
            if (!entry.task().rewards().isEmpty()) lore.add("&7Reward: &f" + rewardSummary(entry.task().rewards()));
            lore.add("&7Completed: &f" + completionText(entry.completedAt()));
            inv.setItem(slot++, named(taskStateMaterial(true, false, true, entry.task().icon()), entry.task().displayName(), lore, true));
        }
        if (entries.isEmpty()) {
            inv.setItem(22, named(MaterialCompat.book(), "&7No completed tasks yet", yj.core.compat.Legacy.list("&7Finish tasks to see them here.")));
        }
        if (safePage > 1) inv.setItem(45, named(MaterialCompat.arrow(), "&ePrevious Page", yj.core.compat.Legacy.list("&7Go to page " + (safePage - 1))));
        inv.setItem(49, named(MaterialCompat.barrier(), "&cBack", yj.core.compat.Legacy.list("&7Return to statistics")));
        if (safePage < totalPages) inv.setItem(53, named(MaterialCompat.arrow(), "&eNext Page", yj.core.compat.Legacy.list("&7Go to page " + (safePage + 1))));
        player.openInventory(inv);
    }

    private void openCompletedAchievementsGui(Player player) {
        openCompletedAchievementsGui(player, 1);
    }

    private void openCompletedAchievementsGui(Player player, int page) {
        ensureCompletionHistory(player);
        List<CompletedAchievementEntry> entries = completedAchievementEntries(player);
        int totalPages = pageCount(entries.size());
        int safePage = clampPage(page, totalPages);
        List<CompletedAchievementEntry> visible = pageSlice(entries, safePage);
        CompletedAchievementsHolder holder = new CompletedAchievementsHolder(visible, safePage, totalPages);
        Inventory inv = TextCompat.createInventory(holder, 54, "§8Completed Achievements");
        holder.inv = inv;
        int slot = 0;
        for (CompletedAchievementEntry entry : visible) {
            List<String> lore = new ArrayList<String>();
            lore.add("&7Type: &f" + Msg.legacyToSection(entry.type().displayName()));
            lore.add("&7Difficulty: &f" + entry.achievement().difficulty());
            lore.add("&7Tasks: &f" + entry.achievement().tasks().size());
            if (!entry.achievement().rewards().isEmpty()) lore.add("&7Reward: &f" + rewardSummary(entry.achievement().rewards()));
            lore.add("&7Completed: &f" + completionText(entry.completedAt()));
            inv.setItem(slot++, named(resolveStateMaterial("completed", entry.achievement().icon()), entry.achievement().displayName(), lore, true));
        }
        if (entries.isEmpty()) {
            inv.setItem(22, named(MaterialCompat.book(), "&7No completed achievements yet", yj.core.compat.Legacy.list("&7Claim achievements to see them here.")));
        }
        if (safePage > 1) inv.setItem(45, named(MaterialCompat.arrow(), "&ePrevious Page", yj.core.compat.Legacy.list("&7Go to page " + (safePage - 1))));
        inv.setItem(49, named(MaterialCompat.barrier(), "&cBack", yj.core.compat.Legacy.list("&7Return to statistics")));
        if (safePage < totalPages) inv.setItem(53, named(MaterialCompat.arrow(), "&eNext Page", yj.core.compat.Legacy.list("&7Go to page " + (safePage + 1))));
        player.openInventory(inv);
    }
    // endregion

    // region admin gui
    private void openAdminTypes(Player player) {
        openAdminTypes(player, 1);
    }

    private void openAdminTypes(Player player, int page) {
        List<TypeDef> types = loadTypes();
        int totalPages = pageCount(types.size());
        int safePage = clampPage(page, totalPages);
        List<TypeDef> visible = pageSlice(types, safePage);
        TypeListHolder holder = new TypeListHolder(true, visible, safePage, totalPages);
        int size = 54;
        Inventory inv = TextCompat.createInventory(holder, size, "§8Ach Types");
        holder.inv = inv;
        int slot = 0;
        for (TypeDef type : visible) {
            inv.setItem(slot++, named(type.icon(), type.displayName(), yj.core.compat.Legacy.list(
                    "&7Left: open achievements",
                    "&7Right: edit type",
                    "&7Shift+Right: delete type",
                    "&7Access: &f" + accessText(type.access())
            )));
        }
        if (safePage > 1) inv.setItem(45, named(MaterialCompat.arrow(), "&ePrevious Page", yj.core.compat.Legacy.list("&7Go to page " + (safePage - 1))));
        inv.setItem(49, named(MaterialCompat.book(), "&eState Items", yj.core.compat.Legacy.list("&7Edit available/completed/claimable/locked items")));
        inv.setItem(50, named(yj.core.compat.MaterialCompat.anvil(), "&aAdd Type", yj.core.compat.Legacy.list("&7Create a new type")));
        inv.setItem(52, named(MaterialCompat.barrier(), "&cBack", yj.core.compat.Legacy.list("&7Close this menu")));
        if (safePage < totalPages) inv.setItem(53, named(MaterialCompat.arrow(), "&eNext Page", yj.core.compat.Legacy.list("&7Go to page " + (safePage + 1))));
        player.openInventory(inv);
    }

    private void openTypeEditor(Player player, String typeId) {
        TypeDef type = findType(typeId);
        if (type == null) return;
        TypeEditorHolder holder = new TypeEditorHolder(typeId);
        Inventory inv = TextCompat.createInventory(holder, 27, "§8Edit Type: " + typeId);
        holder.inv = inv;
        inv.setItem(9, named(type.icon(), "&eType Icon", yj.core.compat.Legacy.list("&7Current: &f" + type.icon().name(), "&aLeft click: open selector"), true));
        inv.setItem(11, named(MaterialCompat.nameTag(), "&bDisplay Name", yj.core.compat.Legacy.list("&7Current: " + type.displayName(), "&eClick to edit")));
        inv.setItem(13, named(yj.core.compat.MaterialCompat.ladder(), "&eRank Access", yj.core.compat.Legacy.list("&7Current: &f" + accessText(type.access()), "&aRight/Left: edit access"), isRestrictedAccess(type.access())));
        inv.setItem(22, named(MaterialCompat.barrier(), "&cBack", yj.core.compat.Legacy.list()));
        player.openInventory(inv);
    }

    private void openAdminAchievements(Player player, String typeId) {
        openAdminAchievements(player, typeId, 1, 1);
    }

    private void openAdminAchievements(Player player, String typeId, int page, int parentTypePage) {
        List<AchievementDef> achs = loadAchievements(typeId);
        int totalPages = pageCount(achs.size());
        int safePage = clampPage(page, totalPages);
        List<AchievementDef> visible = pageSlice(achs, safePage);
        AchievementListHolder holder = new AchievementListHolder(true, typeId, visible, safePage, totalPages, parentTypePage);
        int size = 54;
        Inventory inv = TextCompat.createInventory(holder, size, "§8Type: " + typeId);
        holder.inv = inv;
        int slot = 0;
        for (AchievementDef ach : visible) {
            inv.setItem(slot++, named(ach.icon(), ach.displayName(), yj.core.compat.Legacy.list(
                    "&7Left: open tasks",
                    "&7Right: edit achievement",
                    "&7Shift+Right: delete achievement",
                    "&7Rewards: &f" + rewardSummary(ach.rewards()),
                    "&7Repeat: &f" + ach.repeatMode() + (ach.repeatMode().equalsIgnoreCase("limited") ? " (" + ach.repeatLimit() + ")" : ""),
                    "&7Access: &f" + accessText(ach.access())
            )));
        }
        if (safePage > 1) inv.setItem(45, named(MaterialCompat.arrow(), "&ePrevious Page", yj.core.compat.Legacy.list("&7Go to page " + (safePage - 1))));
        inv.setItem(49, named(MaterialCompat.barrier(), "&cBack", yj.core.compat.Legacy.list()));
        inv.setItem(50, named(yj.core.compat.MaterialCompat.anvil(), "&aAdd Achievement", yj.core.compat.Legacy.list()));
        if (safePage < totalPages) inv.setItem(53, named(MaterialCompat.arrow(), "&eNext Page", yj.core.compat.Legacy.list("&7Go to page " + (safePage + 1))));
        player.openInventory(inv);
    }

    private void openAchievementEditor(Player player, String typeId, String achievementId) {
        AchievementDef ach = findAchievement(achievementId);
        if (ach == null) return;
        AchievementEditorHolder holder = new AchievementEditorHolder(typeId, achievementId);
        Inventory inv = TextCompat.createInventory(holder, 27, "§8Edit Ach: " + achievementId);
        holder.inv = inv;
        inv.setItem(8, named(ach.icon(), "&eAchievement Icon", yj.core.compat.Legacy.list("&7Current: &f" + ach.icon().name(), "&aLeft click: open selector"), true));
        inv.setItem(10, named(MaterialCompat.nameTag(), "&bDisplay Name", yj.core.compat.Legacy.list("&7Current: " + ach.displayName(), "&eClick to edit")));
        inv.setItem(12, named(yj.core.compat.MaterialCompat.goldIngot(), "&6Rewards", yj.core.compat.Legacy.list("&7Current: &f" + rewardSummary(ach.rewards()), "&aLeft click: manage rewards")));
        inv.setItem(14, named(yj.core.compat.MaterialCompat.repeater(), "&eRepeat Mode", yj.core.compat.Legacy.list("&7Current: &f" + ach.repeatMode(), "&aRight click: next mode", "&cLeft click: previous mode"), true));
        inv.setItem(16, named(yj.core.compat.MaterialCompat.clock(), "&eRepeat Limit", yj.core.compat.Legacy.list("&7Current: &f" + ach.repeatLimit(), "&eClick to edit (limited mode)")));
        inv.setItem(22, named(yj.core.compat.MaterialCompat.ladder(), "&eRank Access", yj.core.compat.Legacy.list("&7Current: &f" + accessText(ach.access()), "&aLeft click: open selector"), isRestrictedAccess(ach.access())));
        inv.setItem(26, named(MaterialCompat.barrier(), "&cBack", yj.core.compat.Legacy.list()));
        player.openInventory(inv);
    }

    private void openAdminTasks(Player player, String typeId, String achievementId) {
        openAdminTasks(player, typeId, achievementId, 1, 1);
    }

    private void openAdminTasks(Player player, String typeId, String achievementId, int page, int parentAchievementPage) {
        AchievementDef ach = findAchievement(achievementId);
        if (ach == null) return;
        int totalPages = pageCount(ach.tasks().size());
        int safePage = clampPage(page, totalPages);
        List<TaskDef> visible = pageSlice(ach.tasks(), safePage);
        TasksHolder holder = new TasksHolder(true, typeId, achievementId, visible, safePage, totalPages, parentAchievementPage);
        int size = 54;
        Inventory inv = TextCompat.createInventory(holder, size, "§8Ach: " + achievementId);
        holder.inv = inv;
        int slot = 0;
        for (TaskDef task : visible) {
            inv.setItem(slot++, named(task.icon(), task.displayName(), yj.core.compat.Legacy.list(
                    "&7Right: edit task",
                    "&7Shift+Right: delete task",
                    "&7Family: &f" + task.family(),
                    "&7Subtype: &f" + task.subtype(),
                    "&7Target: &f" + task.target(),
                    "&7Required: &f" + NumberFormats.compact(task.required()),
                    "&7Rewards: &f" + rewardSummary(task.rewards()),
                    "&7Access: &f" + accessText(task.access())
            )));
        }
        if (safePage > 1) inv.setItem(45, named(MaterialCompat.arrow(), "&ePrevious Page", yj.core.compat.Legacy.list("&7Go to page " + (safePage - 1))));
        inv.setItem(49, named(MaterialCompat.barrier(), "&cBack", yj.core.compat.Legacy.list()));
        inv.setItem(50, named(yj.core.compat.MaterialCompat.anvil(), "&aAdd Task", yj.core.compat.Legacy.list()));
        if (safePage < totalPages) inv.setItem(53, named(MaterialCompat.arrow(), "&eNext Page", yj.core.compat.Legacy.list("&7Go to page " + (safePage + 1))));
        player.openInventory(inv);
    }

    private void openTaskEditor(Player player, String typeId, String achievementId, String taskId) {
        AchievementDef ach = findAchievement(achievementId);
        if (ach == null) return;
        TaskDef task = ach.tasks().stream().filter(t -> t.id().equalsIgnoreCase(taskId)).findFirst().orElse(null);
        if (task == null) return;
        TaskEditorHolder holder = new TaskEditorHolder(typeId, achievementId, taskId);
        Inventory inv = TextCompat.createInventory(holder, 27, "§8Edit Task: " + taskId);
        holder.inv = inv;
        inv.setItem(8, named(task.icon(), "&eTask Icon", yj.core.compat.Legacy.list("&7Current: &f" + task.icon().name(), "&aLeft click: open selector"), true));
        inv.setItem(10, named(MaterialCompat.nameTag(), "&bDisplay Name", yj.core.compat.Legacy.list("&7Current: " + task.displayName(), "&eClick to edit")));
        inv.setItem(11, named(MaterialCompat.book(), "&eFamily", yj.core.compat.Legacy.list("&7Current: &f" + task.family(), "&aLeft click: open family selector"), true));
        inv.setItem(12, named(MaterialCompat.paper(), "&eSubtype", yj.core.compat.Legacy.list("&7Current: &f" + task.subtype(), "&aLeft click: open subtype selector"), true));
        inv.setItem(13, named(yj.core.compat.MaterialCompat.target(), "&eTarget", yj.core.compat.Legacy.list("&7Current: &f" + task.target(), "&aLeft click: open target selector")));
        inv.setItem(14, named(yj.core.compat.MaterialCompat.comparatorItem(), "&eRequired", yj.core.compat.Legacy.list("&7Current: &f" + NumberFormats.compact(task.required()), "&eClick to edit")));
        inv.setItem(15, named(yj.core.compat.MaterialCompat.goldIngot(), "&6Task Rewards", yj.core.compat.Legacy.list("&7Current: &f" + rewardSummary(task.rewards()), "&aLeft click: manage rewards")));
        inv.setItem(22, named(yj.core.compat.MaterialCompat.ladder(), "&eRank Access", yj.core.compat.Legacy.list("&7Current: &f" + accessText(task.access()), "&aLeft click: open selector"), isRestrictedAccess(task.access())));
        inv.setItem(26, named(MaterialCompat.barrier(), "&cBack", yj.core.compat.Legacy.list()));
        player.openInventory(inv);
    }

    private void openStateEditor(Player player) {
        StateEditorHolder holder = new StateEditorHolder();
        Inventory inv = TextCompat.createInventory(holder, 27, "§8State Items");
        holder.inv = inv;
        inv.setItem(10, named(mat(config.getString("states.available.material", "LIME_WOOL"), MaterialCompat.limeWool()), "&aAvailable", yj.core.compat.Legacy.list("&7Current: &f" + config.getString("states.available.material", "LIME_WOOL"), "&aLeft click: open selector"), true));
        inv.setItem(12, named(mat(config.getString("states.completed.material", "RED_WOOL"), MaterialCompat.redWool()), "&cCompleted", yj.core.compat.Legacy.list("&7Current: &f" + config.getString("states.completed.material", "RED_WOOL"), "&aLeft click: open selector"), true));
        inv.setItem(14, named(mat(config.getString("states.claimable.material", "EMERALD"), MaterialCompat.emerald()), "&eClaimable", yj.core.compat.Legacy.list("&7Current: &f" + config.getString("states.claimable.material", "EMERALD"), "&aLeft click: open selector"), true));
        inv.setItem(16, named(mat(config.getString("states.locked.material", "BLACK_WOOL"), MaterialCompat.blackWool()), "&8Locked", yj.core.compat.Legacy.list("&7Current: &f" + config.getString("states.locked.material", "BLACK_WOOL"), "&aLeft click: open selector"), true));
        inv.setItem(22, named(MaterialCompat.barrier(), "&cBack", yj.core.compat.Legacy.list()));
        player.openInventory(inv);
    }

    private void openMaterialSelector(Player player, String selector, String typeId, String achievementId, String taskId, String path, int page) {
        List<String> values = materialOptions();
        int safePage = Math.max(1, page);
        int perPage = 45;
        int start = (safePage - 1) * perPage;
        int end = Math.min(values.size(), start + perPage);
        List<String> currentPage = values.subList(Math.min(start, values.size()), end);
        SelectorHolder holder = new SelectorHolder(selector, typeId, achievementId, taskId, null, currentPage, safePage);
        holder.path = path;
        Inventory inv = TextCompat.createInventory(holder, 54, "§8Select Material " + safePage);
        holder.inv = inv;
        String current = currentMaterialFor(selector, typeId, achievementId, taskId, path);
        int slot = 0;
        for (String value : currentPage) {
            boolean selected = value.equalsIgnoreCase(current);
            inv.setItem(slot++, named(mat(value, MaterialCompat.paper()), "&e" + value, yj.core.compat.Legacy.list(selected ? "&aSelected" : "&7Click to select"), selected));
        }
        if (safePage > 1) inv.setItem(45, named(MaterialCompat.arrow(), "&ePrevious", yj.core.compat.Legacy.list()));
        if (end < values.size()) inv.setItem(53, named(MaterialCompat.arrow(), "&eNext", yj.core.compat.Legacy.list()));
        inv.setItem(49, named(MaterialCompat.barrier(), "&cBack", yj.core.compat.Legacy.list()));
        player.openInventory(inv);
    }

    private void openFamilySelector(Player player, String typeId, String achievementId, String taskId) {
        List<String> families = families();
        SelectorHolder holder = new SelectorHolder("family", typeId, achievementId, taskId, null, families, 1);
        Inventory inv = TextCompat.createInventory(holder, 27, "§8Select Family");
        holder.inv = inv;
        int slot = 0;
        for (String family : families) {
            boolean selected = family.equalsIgnoreCase(taskField(typeId, achievementId, taskId, "family", "combat"));
            inv.setItem(slot++, named(MaterialCompat.book(), "&e" + family, yj.core.compat.Legacy.list(selected ? "&aSelected" : "&7Click to select"), selected));
        }
        inv.setItem(22, named(MaterialCompat.barrier(), "&cBack", yj.core.compat.Legacy.list()));
        player.openInventory(inv);
    }

    private void openSubtypeSelector(Player player, String typeId, String achievementId, String taskId) {
        String family = taskField(typeId, achievementId, taskId, "family", "combat");
        List<String> values = subtypes(family);
        SelectorHolder holder = new SelectorHolder("subtype", typeId, achievementId, taskId, null, values, 1);
        Inventory inv = TextCompat.createInventory(holder, 27, "§8Select Subtype");
        holder.inv = inv;
        int slot = 0;
        for (String value : values) {
            boolean selected = value.equalsIgnoreCase(taskField(typeId, achievementId, taskId, "subtype", values.get(0)));
            inv.setItem(slot++, named(MaterialCompat.paper(), "&e" + value, yj.core.compat.Legacy.list(selected ? "&aSelected" : "&7Click to select"), selected));
        }
        inv.setItem(22, named(MaterialCompat.barrier(), "&cBack", yj.core.compat.Legacy.list()));
        player.openInventory(inv);
    }

    private void openTargetSelector(Player player, String typeId, String achievementId, String taskId) {
        openTargetSelector(player, typeId, achievementId, taskId, 1);
    }

    private void openTargetSelector(Player player, String typeId, String achievementId, String taskId, int page) {
        List<String> targets = targetOptions(taskField(typeId, achievementId, taskId, "family", "combat"), taskField(typeId, achievementId, taskId, "subtype", "mob_kill"));
        int totalPages = pageCount(targets.size());
        int safePage = clampPage(page, totalPages);
        List<String> visible = pageSlice(targets, safePage);
        SelectorHolder holder = new SelectorHolder("target", typeId, achievementId, taskId, null, visible, safePage);
        int size = 54;
        Inventory inv = TextCompat.createInventory(holder, size, "§8Select Target");
        holder.inv = inv;
        int slot = 0;
        String current = taskField(typeId, achievementId, taskId, "target", "ANY");
        for (String value : visible) {
            boolean selected = value.equalsIgnoreCase(current);
            inv.setItem(slot++, named(MaterialCompat.target(), "&e" + value, yj.core.compat.Legacy.list(selected ? "&aSelected" : "&7Click to select"), selected));
        }
        if (safePage > 1) inv.setItem(45, named(MaterialCompat.arrow(), "&ePrevious Page", yj.core.compat.Legacy.list("&7Go to page " + (safePage - 1))));
        inv.setItem(size - 5, named(MaterialCompat.barrier(), "&cBack", yj.core.compat.Legacy.list()));
        if (safePage < totalPages) inv.setItem(53, named(MaterialCompat.arrow(), "&eNext Page", yj.core.compat.Legacy.list("&7Go to page " + (safePage + 1))));
        player.openInventory(inv);
    }

    private void openTypeAccessSelector(Player player, String typeId) {
        openAccessModeSelector(player, AccessOwner.type(typeId));
    }

    private void openAchievementAccessSelector(Player player, String typeId, String achievementId) {
        openAccessModeSelector(player, AccessOwner.achievement(typeId, achievementId));
    }

    private void openTaskAccessSelector(Player player, String typeId, String achievementId, String taskId) {
        openAccessModeSelector(player, AccessOwner.task(typeId, achievementId, taskId));
    }

    private void openAccessModeSelector(Player player, AccessOwner owner) {
        List<String> modes = yj.core.compat.Legacy.list("all", "exact", "higher", "lower", "range", "multi");
        SelectorHolder holder = new SelectorHolder("access_mode", owner.typeId, owner.achievementId, owner.taskId, owner, modes, 1);
        Inventory inv = TextCompat.createInventory(holder, 27, "§8Access Mode");
        holder.inv = inv;
        AccessDef current = loadAccess(owner);
        int slot = 0;
        for (String mode : modes) {
            boolean selected = current != null && mode.equalsIgnoreCase(current.mode());
            inv.setItem(slot++, named(MaterialCompat.ladder(), "&e" + mode, yj.core.compat.Legacy.list(selected ? "&aSelected" : "&7Click to select"), selected));
        }
        inv.setItem(22, named(MaterialCompat.barrier(), "&cBack", yj.core.compat.Legacy.list()));
        player.openInventory(inv);
    }

    private void openAccessRanksSelector(Player player, AccessOwner owner, String mode, List<String> selected) {
        List<String> rankIds = rankModule() == null ? yj.core.compat.Legacy.list() : rankModule().getRankIds();
        SelectorHolder holder = new SelectorHolder("access_values:" + mode, owner.typeId, owner.achievementId, owner.taskId, owner, rankIds, 1);
        holder.selectedValues.addAll(selected);
        int size = pagedMenuSize(rankIds.size());
        Inventory inv = TextCompat.createInventory(holder, size, "§8Access Ranks");
        holder.inv = inv;
        int slot = 0;
        for (String rankId : rankIds) {
            boolean isSelected = holder.selectedValues.stream().anyMatch(v -> v.equalsIgnoreCase(rankId));
            inv.setItem(slot++, named(MaterialCompat.paper(), "&e" + rankId, yj.core.compat.Legacy.list(isSelected ? "&aSelected" : "&7Right click: select", isSelected ? "&cLeft click: remove" : "&7"), isSelected));
        }
        inv.setItem(size - 5, named(MaterialCompat.barrier(), "&cBack", yj.core.compat.Legacy.list("&7Save and return")));
        player.openInventory(inv);
    }

    private void openRewardsEditor(Player player, RewardOwner owner) {
        List<RewardDef> rewards = loadRewards(owner);
        RewardsHolder holder = new RewardsHolder(owner, rewards);
        int size = pagedMenuSize(rewards.size());
        Inventory inv = TextCompat.createInventory(holder, size, "§8Rewards");
        holder.inv = inv;
        int slot = 0;
        for (int i = 0; i < rewards.size(); i++) {
            RewardDef reward = rewards.get(i);
            inv.setItem(slot++, named(MaterialCompat.goldIngot(), "&6Reward #" + (i + 1), yj.core.compat.Legacy.list("&7Type: &fMoney", "&7Value: &a" + NumberFormats.compact(parseLongSafe(reward.value(), 0L)), "&aLeft click: edit amount", "&eRight click: keep money type", "&cShift+Right: delete"), false));
        }
        inv.setItem(size - 4, named(MaterialCompat.anvil(), "&aAdd Reward", yj.core.compat.Legacy.list("&7Create a new money reward")));
        inv.setItem(size - 1, named(MaterialCompat.barrier(), "&cBack", yj.core.compat.Legacy.list()));
        player.openInventory(inv);
    }

    private void openRewardTypeSelector(Player player, RewardOwner owner, int index) {
        List<String> types = yj.core.compat.Legacy.list("money");
        SelectorHolder holder = new SelectorHolder("reward_type:" + index, owner.typeId, owner.achievementId, owner.taskId, owner.toAccessOwner(), types, 1);
        Inventory inv = TextCompat.createInventory(holder, 27, "§8Reward Type");
        holder.inv = inv;
        int slot = 0;
        List<RewardDef> rewards = loadRewards(owner);
        String current = index < rewards.size() ? rewards.get(index).type() : "money";
        for (String type : types) {
            boolean selected = type.equalsIgnoreCase(current);
            inv.setItem(slot++, named(MaterialCompat.goldIngot(), "&6" + type, yj.core.compat.Legacy.list(selected ? "&aSelected" : "&7Click to select"), selected));
        }
        inv.setItem(22, named(MaterialCompat.barrier(), "&cBack", yj.core.compat.Legacy.list()));
        player.openInventory(inv);
    }

    private void openRewardValueEditor(Player player, RewardOwner owner, int index) {
        List<RewardDef> rewards = loadRewards(owner);
        if (index >= rewards.size()) return;
        updateReward(owner, index, new RewardDef("money", String.valueOf(Math.max(0L, parseLongSafe(rewards.get(index).value(), 0L)))));
        openMoneyRewardSelector(player, owner, index);
    }

    private int pageCount(int entries) {
        return Math.max(1, (entries + 44) / 45);
    }

    private int pagedMenuSize(int entries) {
        return Math.max(27, Math.min(54, ((entries + 8) / 9) * 9 + 9));
    }

    private int clampPage(int page, int totalPages) {
        return Math.max(1, Math.min(page, totalPages));
    }

    private <T> List<T> pageSlice(List<T> values, int page) {
        int totalPages = pageCount(values.size());
        int safePage = clampPage(page, totalPages);
        int start = (safePage - 1) * 45;
        int end = Math.min(values.size(), start + 45);
        if (start >= end) return new ArrayList<T>();
        return new ArrayList<T>(values.subList(start, end));
    }

    private void openMoneyRewardSelector(Player player, RewardOwner owner, int index) {
        List<String> amounts = yj.core.compat.Legacy.list("50", "100", "250", "500", "1K", "2.5K", "5K", "10K", "25K", "50K");
        SelectorHolder holder = new SelectorHolder("reward_money:" + index, owner.typeId, owner.achievementId, owner.taskId, owner.toAccessOwner(), amounts, 1);
        Inventory inv = TextCompat.createInventory(holder, 27, "§8Reward Money");
        holder.inv = inv;
        String current = index < loadRewards(owner).size() ? loadRewards(owner).get(index).value() : "0";
        int slot = 0;
        for (String amount : amounts) {
            long numeric = parseCompactNumber(amount);
            boolean selected = String.valueOf(numeric).equals(current);
            inv.setItem(slot++, named(MaterialCompat.goldIngot(), "&6" + amount, yj.core.compat.Legacy.list(selected ? "&aSelected" : "&7Click to set amount", "&7Money: &a" + NumberFormats.compact(numeric)), selected));
        }
        inv.setItem(22, named(MaterialCompat.barrier(), "&cBack", yj.core.compat.Legacy.list()));
        player.openInventory(inv);
    }
    // endregion

    // region clicks
    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player)) return;
        Player player = (Player) event.getWhoClicked();
        InventoryHolder rawHolder = event.getInventory().getHolder();
        if (!(rawHolder instanceof BaseHolder)) return;
        BaseHolder holder = (BaseHolder) rawHolder;
        event.setCancelled(true);
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= event.getInventory().getSize()) return;

        if (holder instanceof MainHolder) {
            String title = TextCompat.inventoryTitle(event);
            if (title.equals("§8Achievements")) {
                if (slot == 11) openPlayerTypes(player);
                else if (slot == 13) openClaimGui(player);
                else if (slot == 15) openStatsGui(player);
            } else if (title.equals("§8Statistics")) {
                if (slot == 11) openCompletedAchievementsGui(player);
                else if (slot == 13) openCompletedTasksGui(player);
                else if (slot == 22) openPlayerMain(player);
            }
            return;
        }
        if (holder instanceof CompletedTasksHolder) {
            CompletedTasksHolder h = (CompletedTasksHolder) holder;
            if (slot == 45 && h.page > 1) { openCompletedTasksGui(player, h.page - 1); return; }
            if (slot == 49) { openStatsGui(player); return; }
            if (slot == 53 && h.page < h.totalPages) { openCompletedTasksGui(player, h.page + 1); return; }
            return;
        }
        if (holder instanceof CompletedAchievementsHolder) {
            CompletedAchievementsHolder h = (CompletedAchievementsHolder) holder;
            if (slot == 45 && h.page > 1) { openCompletedAchievementsGui(player, h.page - 1); return; }
            if (slot == 49) { openStatsGui(player); return; }
            if (slot == 53 && h.page < h.totalPages) { openCompletedAchievementsGui(player, h.page + 1); return; }
            return;
        }
        if (holder instanceof TypeListHolder) {
            TypeListHolder h = (TypeListHolder) holder;
            if (h.admin) {
                if (slot == 45 && h.page > 1) {
                    openAdminTypes(player, h.page - 1);
                    return;
                }
                if (slot == 50) {
                    pendingInput.put(player.getUniqueId(), new PendingInput(InputKind.ADD_TYPE, null, null, null));
                    player.closeInventory();
                    Msg.send(player, "achievements.admin.type-name-input");
                    return;
                }
                if (slot == 49) {
                    openStateEditor(player);
                    return;
                }
                if (slot == 52) { player.closeInventory(); return; }
                if (slot == 53 && h.page < h.totalPages) { openAdminTypes(player, h.page + 1); return; }
                if (slot < h.types.size()) {
                    TypeDef type = h.types.get(slot);
                    if (event.isShiftClick() && event.isRightClick()) {
                        deleteType(type.id());
                        Msg.send(player, "achievements.admin.deleted-type", yj.core.compat.Legacy.map("type", type.id()));
                        openAdminTypes(player, h.page);
                    } else if (event.isRightClick()) {
                        openTypeEditor(player, type.id());
                    } else {
                        openAdminAchievements(player, type.id(), 1, h.page);
                    }
                }
            } else {
                if (slot == 45 && h.page > 1) { openPlayerTypes(player, h.page - 1); return; }
                if (slot == 49) { openPlayerMain(player); return; }
                if (slot == 53 && h.page < h.totalPages) { openPlayerTypes(player, h.page + 1); return; }
                if (slot < h.types.size()) {
                    TypeDef type = h.types.get(slot);
                    if (allowed(player, type.access())) openPlayerAchievements(player, type.id(), 1, h.page);
                }
            }
            return;
        }
        if (holder instanceof TypeEditorHolder) {
            TypeEditorHolder h = (TypeEditorHolder) holder;
            if (slot == 9) {
                openMaterialSelector(player, "icon_type", h.typeId, null, null, null, 1);
            } else if (slot == 11) {
                pendingInput.put(player.getUniqueId(), new PendingInput(InputKind.SET_TYPE_NAME, h.typeId, null, null));
                player.closeInventory();
                Msg.send(player, "achievements.admin.type-name-input");
            } else if (slot == 13) {
                openTypeAccessSelector(player, h.typeId);
            } else if (slot == 22) {
                openAdminTypes(player);
            }
            return;
        }
        if (holder instanceof AchievementListHolder) {
            AchievementListHolder h = (AchievementListHolder) holder;
            if (h.admin) {
                if (slot == 45 && h.page > 1) { openAdminAchievements(player, h.typeId, h.page - 1, h.parentPage); return; }
                if (slot == 50) {
                    pendingInput.put(player.getUniqueId(), new PendingInput(InputKind.ADD_ACHIEVEMENT, h.typeId, null, null));
                    player.closeInventory();
                    Msg.send(player, "achievements.admin.achievement-name-input");
                    return;
                }
                if (slot == 49) { openAdminTypes(player, h.parentPage); return; }
                if (slot == 53 && h.page < h.totalPages) { openAdminAchievements(player, h.typeId, h.page + 1, h.parentPage); return; }
                if (slot < h.achievements.size()) {
                    AchievementDef ach = h.achievements.get(slot);
                    if (event.isShiftClick() && event.isRightClick()) {
                        deleteAchievement(h.typeId, ach.id());
                        Msg.send(player, "achievements.admin.deleted-achievement", yj.core.compat.Legacy.map("achievement", ach.id()));
                        openAdminAchievements(player, h.typeId, h.page, h.parentPage);
                    } else if (event.isRightClick()) {
                        openAchievementEditor(player, h.typeId, ach.id());
                    } else {
                        openAdminTasks(player, h.typeId, ach.id(), 1, h.page);
                    }
                }
            } else {
                if (slot == 45 && h.page > 1) { openPlayerAchievements(player, h.typeId, h.page - 1, h.parentPage); return; }
                if (slot == 49) { openPlayerTypes(player, h.parentPage); return; }
                if (slot == 53 && h.page < h.totalPages) { openPlayerAchievements(player, h.typeId, h.page + 1, h.parentPage); return; }
                if (slot < h.achievements.size()) openPlayerTasks(player, h.typeId, h.achievements.get(slot).id(), 1, h.page);
            }
            return;
        }
        if (holder instanceof AchievementEditorHolder) {
            AchievementEditorHolder h = (AchievementEditorHolder) holder;
            if (slot == 8) {
                openMaterialSelector(player, "icon_achievement", h.typeId, h.achievementId, null, null, 1);
            } else if (slot == 10) {
                pendingInput.put(player.getUniqueId(), new PendingInput(InputKind.SET_ACH_NAME, h.typeId, h.achievementId, null));
                player.closeInventory();
                Msg.send(player, "achievements.admin.achievement-name-input");
            } else if (slot == 12) {
                openRewardsEditor(player, RewardOwner.achievement(h.typeId, h.achievementId));
            } else if (slot == 14) {
                if (event.isRightClick()) {
                    cycleAchievementRepeatMode(h.typeId, h.achievementId, true);
                } else if (event.isLeftClick()) {
                    cycleAchievementRepeatMode(h.typeId, h.achievementId, false);
                } else {
                    return;
                }
                openAchievementEditor(player, h.typeId, h.achievementId);
            } else if (slot == 16) {
                pendingInput.put(player.getUniqueId(), new PendingInput(InputKind.SET_ACH_REPEAT_LIMIT, h.typeId, h.achievementId, null));
                player.closeInventory();
                Msg.send(player, "achievements.admin.repeat-limit-input");
            } else if (slot == 22) {
                openAchievementAccessSelector(player, h.typeId, h.achievementId);
            } else if (slot == 26) {
                openAdminAchievements(player, h.typeId);
            }
            return;
        }
        if (holder instanceof TasksHolder) {
            TasksHolder h = (TasksHolder) holder;
            if (h.admin) {
                if (slot == 45 && h.page > 1) { openAdminTasks(player, h.typeId, h.achievementId, h.page - 1, h.parentPage); return; }
                if (slot == 50) {
                    pendingInput.put(player.getUniqueId(), new PendingInput(InputKind.ADD_TASK, h.typeId, h.achievementId, null));
                    player.closeInventory();
                    Msg.send(player, "achievements.admin.task-name-input");
                    return;
                }
                if (slot == 49) { openAdminAchievements(player, h.typeId, h.parentPage, 1); return; }
                if (slot == 53 && h.page < h.totalPages) { openAdminTasks(player, h.typeId, h.achievementId, h.page + 1, h.parentPage); return; }
                if (slot < h.tasks.size()) {
                    TaskDef task = h.tasks.get(slot);
                    if (event.isShiftClick() && event.isRightClick()) {
                        deleteTask(h.typeId, h.achievementId, task.id());
                        Msg.send(player, "achievements.admin.deleted-task", yj.core.compat.Legacy.map("task", task.id()));
                        openAdminTasks(player, h.typeId, h.achievementId, h.page, h.parentPage);
                    } else if (event.isRightClick()) {
                        openTaskEditor(player, h.typeId, h.achievementId, task.id());
                    }
                }
            } else {
                if (slot == 45 && h.page > 1) { openPlayerTasks(player, h.typeId, h.achievementId, h.page - 1, h.parentPage); return; }
                if (slot == 49) { openPlayerAchievements(player, h.typeId, h.parentPage, 1); return; }
                if (slot == 50) {
                    AchievementDef ach = findAchievement(h.achievementId);
                    if (ach != null) {
                        claimAchievement(player, ach);
                        openPlayerTasks(player, h.typeId, h.achievementId, h.page, h.parentPage);
                    }
                }
                if (slot == 53 && h.page < h.totalPages) { openPlayerTasks(player, h.typeId, h.achievementId, h.page + 1, h.parentPage); return; }
            }
            return;
        }
        if (holder instanceof TaskEditorHolder) {
            TaskEditorHolder h = (TaskEditorHolder) holder;
            if (slot == 8) {
                openMaterialSelector(player, "icon_task", h.typeId, h.achievementId, h.taskId, null, 1);
            } else if (slot == 10) {
                pendingInput.put(player.getUniqueId(), new PendingInput(InputKind.SET_TASK_NAME, h.typeId, h.achievementId, h.taskId));
                player.closeInventory();
                Msg.send(player, "achievements.admin.task-name-input");
            } else if (slot == 11) {
                openFamilySelector(player, h.typeId, h.achievementId, h.taskId);
            } else if (slot == 12) {
                openSubtypeSelector(player, h.typeId, h.achievementId, h.taskId);
            } else if (slot == 13) {
                openTargetSelector(player, h.typeId, h.achievementId, h.taskId);
            } else if (slot == 14) {
                pendingInput.put(player.getUniqueId(), new PendingInput(InputKind.SET_TASK_REQUIRED, h.typeId, h.achievementId, h.taskId));
                player.closeInventory();
                Msg.send(player, "achievements.admin.required-input");
            } else if (slot == 15) {
                openRewardsEditor(player, RewardOwner.task(h.typeId, h.achievementId, h.taskId));
            } else if (slot == 22) {
                openTaskAccessSelector(player, h.typeId, h.achievementId, h.taskId);
            } else if (slot == 26) {
                openAdminTasks(player, h.typeId, h.achievementId);
            }
            return;
        }
        if (holder instanceof StateEditorHolder) {
            if (slot == 10) openMaterialSelector(player, "state_material:available", null, null, null, "states.available.material", 1);
            else if (slot == 12) openMaterialSelector(player, "state_material:completed", null, null, null, "states.completed.material", 1);
            else if (slot == 14) openMaterialSelector(player, "state_material:claimable", null, null, null, "states.claimable.material", 1);
            else if (slot == 16) openMaterialSelector(player, "state_material:locked", null, null, null, "states.locked.material", 1);
            else if (slot == 22) openAdminTypes(player);
            return;
        }
        if (holder instanceof SelectorHolder) {
            SelectorHolder h = (SelectorHolder) holder;
            if (slot == 45 && h.page > 1 && (h.selector.startsWith("icon_") || h.selector.startsWith("state_material:"))) {
                openMaterialSelector(player, h.selector, h.typeId, h.achievementId, h.taskId, h.path, h.page - 1);
                return;
            }
            if (slot == 53 && (h.selector.startsWith("icon_") || h.selector.startsWith("state_material:"))) {
                openMaterialSelector(player, h.selector, h.typeId, h.achievementId, h.taskId, h.path, h.page + 1);
                return;
            }
            if ("target".equals(h.selector) && slot == 45 && h.page > 1) {
                openTargetSelector(player, h.typeId, h.achievementId, h.taskId, h.page - 1);
                return;
            }
            if ("target".equals(h.selector) && slot == 53) {
                openTargetSelector(player, h.typeId, h.achievementId, h.taskId, h.page + 1);
                return;
            }
            if (slot == event.getInventory().getSize() - 5 || slot == 22 || slot == 49) {
                if ("family".equals(h.selector)) openTaskEditor(player, h.typeId, h.achievementId, h.taskId);
                else if ("subtype".equals(h.selector)) openTaskEditor(player, h.typeId, h.achievementId, h.taskId);
                else if ("target".equals(h.selector)) openTaskEditor(player, h.typeId, h.achievementId, h.taskId);
                else if ("access_mode".equals(h.selector)) reopenAccessOwner(player, h.accessOwner);
                else if (h.selector.startsWith("access_values:")) {
                    String mode = h.selector.substring("access_values:".length());
                    if ("multi".equalsIgnoreCase(mode) && !h.selectedValues.isEmpty()) {
                        saveAccess(player, h.accessOwner, new AccessDef(mode, h.selectedValues));
                        ActionMessages.saved(player, "access " + mode);
                        return;
                    }
                    if ("range".equalsIgnoreCase(mode) && h.selectedValues.size() >= 2) {
                        saveAccess(player, h.accessOwner, new AccessDef(mode, h.selectedValues.subList(0, 2)));
                        ActionMessages.saved(player, "access " + mode);
                        return;
                    }
                    reopenAccessOwner(player, h.accessOwner);
                }
                else if (h.selector.startsWith("icon_type")) openTypeEditor(player, h.typeId);
                else if (h.selector.startsWith("icon_achievement")) openAchievementEditor(player, h.typeId, h.achievementId);
                else if (h.selector.startsWith("icon_task")) openTaskEditor(player, h.typeId, h.achievementId, h.taskId);
                else if (h.selector.startsWith("state_material:")) openStateEditor(player);
                else if (h.selector.startsWith("reward_")) openRewardsEditor(player, RewardOwner.from(h.typeId, h.achievementId, h.taskId));
                return;
            }
            if (slot >= h.values.size()) return;
            String value = h.values.get(slot);
            if ("family".equals(h.selector)) {
                setTaskField(h.typeId, h.achievementId, h.taskId, "family", value, () -> openTaskEditor(player, h.typeId, h.achievementId, h.taskId));
                setTaskField(h.typeId, h.achievementId, h.taskId, "subtype", subtypes(value).get(0), () -> {});
                setTaskField(h.typeId, h.achievementId, h.taskId, "target", "ANY", () -> {});
                ActionMessages.selected(player, "family " + value);
                return;
            }
            if ("subtype".equals(h.selector)) {
                setTaskField(h.typeId, h.achievementId, h.taskId, "subtype", value, () -> openTaskEditor(player, h.typeId, h.achievementId, h.taskId));
                ActionMessages.selected(player, "subtype " + value);
                return;
            }
            if ("target".equals(h.selector)) {
                setTaskField(h.typeId, h.achievementId, h.taskId, "target", value, () -> openTaskEditor(player, h.typeId, h.achievementId, h.taskId));
                ActionMessages.selected(player, "target " + value);
                return;
            }
            if ("access_mode".equals(h.selector)) {
                if ("all".equalsIgnoreCase(value)) {
                    saveAccess(player, h.accessOwner, new AccessDef("all", yj.core.compat.Legacy.list()));
                    ActionMessages.selected(player, "access mode all");
                } else {
                    openAccessRanksSelector(player, h.accessOwner, value, yj.core.compat.Legacy.list());
                }
                return;
            }
            if (h.selector.startsWith("access_values:")) {
                String mode = h.selector.substring("access_values:".length());
                if ("exact".equalsIgnoreCase(mode) || "higher".equalsIgnoreCase(mode) || "lower".equalsIgnoreCase(mode)) {
                    saveAccess(player, h.accessOwner, new AccessDef(mode, yj.core.compat.Legacy.list(value)));
                    ActionMessages.selected(player, "access " + mode + " " + value);
                    return;
                }
                if ("range".equalsIgnoreCase(mode)) {
                    if (h.selectedValues.stream().noneMatch(v -> v.equalsIgnoreCase(value))) h.selectedValues.add(value);
                    if (h.selectedValues.size() >= 2) {
                        saveAccess(player, h.accessOwner, new AccessDef(mode, h.selectedValues.subList(0, 2)));
                        ActionMessages.selected(player, "access range " + String.join(", ", h.selectedValues.subList(0, 2)));
                    } else {
                        openAccessRanksSelector(player, h.accessOwner, mode, h.selectedValues);
                    }
                    return;
                }
                if ("multi".equalsIgnoreCase(mode)) {
                    if (GuiCompat.isEnable(event.getClick())) {
                        if (h.selectedValues.stream().noneMatch(v -> v.equalsIgnoreCase(value))) h.selectedValues.add(value);
                    } else if (GuiCompat.isDisable(event.getClick())) {
                        h.selectedValues.removeIf(v -> v.equalsIgnoreCase(value));
                    }
                    openAccessRanksSelector(player, h.accessOwner, mode, h.selectedValues);
                    if (event.getClick().isShiftClick()) {
                        saveAccess(player, h.accessOwner, new AccessDef(mode, h.selectedValues));
                    }
                    return;
                }
            }
            if (h.selector.startsWith("reward_type:")) {
                int index = Integer.parseInt(h.selector.substring("reward_type:".length()));
                updateReward(RewardOwner.from(h.typeId, h.achievementId, h.taskId), index, new RewardDef("money", "0"));
                ActionMessages.selected(player, "reward type " + value);
                openRewardsEditor(player, RewardOwner.from(h.typeId, h.achievementId, h.taskId));
                return;
            }
            if (h.selector.startsWith("reward_money:")) {
                int index = Integer.parseInt(h.selector.substring("reward_money:".length()));
                long amount = parseCompactNumber(value);
                updateReward(RewardOwner.from(h.typeId, h.achievementId, h.taskId), index, new RewardDef("money", String.valueOf(amount)));
                ActionMessages.saved(player, "money reward " + NumberFormats.compact(amount));
                openRewardsEditor(player, RewardOwner.from(h.typeId, h.achievementId, h.taskId));
                return;
            }
            if (h.selector.startsWith("icon_") || h.selector.startsWith("state_material:")) {
                saveMaterialSelection(h.selector, h.typeId, h.achievementId, h.taskId, h.path, value);
                ActionMessages.saved(player, "material " + value);
                if (h.selector.startsWith("icon_type")) openTypeEditor(player, h.typeId);
                else if (h.selector.startsWith("icon_achievement")) openAchievementEditor(player, h.typeId, h.achievementId);
                else if (h.selector.startsWith("icon_task")) openTaskEditor(player, h.typeId, h.achievementId, h.taskId);
                else openStateEditor(player);
                return;
            }
        }
        if (holder instanceof RewardsHolder) {
            RewardsHolder h = (RewardsHolder) holder;
            if (slot == event.getInventory().getSize() - 4) {
                List<RewardDef> rewards = new ArrayList<RewardDef>(loadRewards(h.owner));
                rewards.add(new RewardDef("money", "0"));
                saveRewards(h.owner, rewards);
                ActionMessages.saved(player, "new reward");
                openRewardsEditor(player, h.owner);
                return;
            }
            if (slot == event.getInventory().getSize() - 1) {
                reopenRewardOwner(player, h.owner);
                return;
            }
            if (slot >= h.rewards.size()) return;
            if (event.isShiftClick() && event.isRightClick()) {
                List<RewardDef> rewards = new ArrayList<RewardDef>(loadRewards(h.owner));
                rewards.remove(slot);
                saveRewards(h.owner, rewards);
                ActionMessages.removed(player, "reward #" + (slot + 1));
                openRewardsEditor(player, h.owner);
                return;
            }
            if (event.isRightClick()) {
                openRewardTypeSelector(player, h.owner, slot);
            } else {
                openRewardValueEditor(player, h.owner, slot);
            }
            return;
        }
        if (holder instanceof ClaimHolder) {
            ClaimHolder h = (ClaimHolder) holder;
            if (slot == 45 && h.page > 1) { openClaimGui(player, h.page - 1); return; }
            if (slot == 49) { openPlayerMain(player); return; }
            if (slot == 50) { claimAllAchievements(player); openClaimGui(player, h.page); return; }
            if (slot == 53 && h.page < h.totalPages) { openClaimGui(player, h.page + 1); return; }
            if (slot < h.achievements.size()) {
                claimAchievement(player, h.achievements.get(slot));
                openClaimGui(player, h.page);
            }
        }
    }
    // endregion

    // region chat input
    @EventHandler
    public void onChat(AsyncPlayerChatEvent event) {
        PendingInput input = pendingInput.get(event.getPlayer().getUniqueId());
        if (input == null) return;
        event.setCancelled(true);
        String text = event.getMessage().trim();
        if (text.equalsIgnoreCase("cancel")) {
            pendingInput.remove(event.getPlayer().getUniqueId());
            Msg.send(event.getPlayer(), "general.command-cancelled");
            return;
        }
        pendingInput.remove(event.getPlayer().getUniqueId());
        Bukkit.getScheduler().runTask(plugin, new Runnable() {
            @Override
            public void run() {
                switch (input.kind) {
                    case ADD_TYPE:
                        handleAddType(event.getPlayer(), text);
                        break;
                    case ADD_ACHIEVEMENT:
                        handleAddAchievement(event.getPlayer(), input.typeId, text);
                        break;
                    case ADD_TASK:
                        handleAddTask(event.getPlayer(), input.typeId, input.achievementId, text);
                        break;
                    case SET_TYPE_NAME:
                        setTypeField(input.typeId, "display-name", "&a" + text, new Runnable() { public void run() { openTypeEditor(event.getPlayer(), input.typeId); } });
                        break;
                    case SET_TYPE_ACCESS:
                        setTypeAccess(input.typeId, text, event.getPlayer());
                        break;
                    case SET_ACH_NAME:
                        setAchievementField(input.typeId, input.achievementId, "display-name", "&a" + text, new Runnable() { public void run() { openAchievementEditor(event.getPlayer(), input.typeId, input.achievementId); } });
                        break;
                    case SET_ACH_REWARD:
                        updateReward(RewardOwner.achievement(input.typeId, input.achievementId), 0, new RewardDef("money", String.valueOf(Math.max(0, parseLongSafe(text, 0)))));
                        openAchievementEditor(event.getPlayer(), input.typeId, input.achievementId);
                        break;
                    case SET_ACH_REPEAT_LIMIT:
                        setAchievementLong(input.typeId, input.achievementId, "repeat-limit", Math.max(1, parseLongSafe(text, 1)), new Runnable() { public void run() { openAchievementEditor(event.getPlayer(), input.typeId, input.achievementId); } });
                        break;
                    case SET_ACH_ACCESS:
                        setAchievementAccess(input.typeId, input.achievementId, text, event.getPlayer());
                        break;
                    case SET_TASK_NAME:
                        setTaskField(input.typeId, input.achievementId, input.taskId, "display-name", "&a" + text, new Runnable() { public void run() { openTaskEditor(event.getPlayer(), input.typeId, input.achievementId, input.taskId); } });
                        break;
                    case SET_TASK_TARGET:
                        setTaskField(input.typeId, input.achievementId, input.taskId, "target", text.toUpperCase(Locale.ROOT), new Runnable() { public void run() { openTaskEditor(event.getPlayer(), input.typeId, input.achievementId, input.taskId); } });
                        break;
                    case SET_TASK_REQUIRED:
                        setTaskLong(input.typeId, input.achievementId, input.taskId, "required", Math.max(1, parseLongSafe(text, 1)), new Runnable() { public void run() { openTaskEditor(event.getPlayer(), input.typeId, input.achievementId, input.taskId); } });
                        break;
                    case SET_TASK_REWARD:
                        updateReward(RewardOwner.task(input.typeId, input.achievementId, input.taskId), 0, new RewardDef("money", String.valueOf(Math.max(0, parseLongSafe(text, 0)))));
                        openTaskEditor(event.getPlayer(), input.typeId, input.achievementId, input.taskId);
                        break;
                    case SET_TASK_ACCESS:
                        setTaskAccess(input.typeId, input.achievementId, input.taskId, text, event.getPlayer());
                        break;
                    case SET_REWARD_PERMISSION:
                        updateReward(RewardOwner.from(input.typeId, input.achievementId, input.taskId), input.rewardIndex, new RewardDef("money", String.valueOf(Math.max(0L, parseLongSafe(text, 0L)))));
                        openRewardsEditor(event.getPlayer(), RewardOwner.from(input.typeId, input.achievementId, input.taskId));
                        break;
                    case SET_REWARD_COMMAND:
                        updateReward(RewardOwner.from(input.typeId, input.achievementId, input.taskId), input.rewardIndex, new RewardDef("money", String.valueOf(Math.max(0L, parseLongSafe(text, 0L)))));
                        openRewardsEditor(event.getPlayer(), RewardOwner.from(input.typeId, input.achievementId, input.taskId));
                        break;
                    default:
                        break;
                }
            }
        });
    }
    // endregion

    // region mutation helpers
    private void handleAddType(Player player, String text) {
        String id = sanitizeId(text);
        File file = new File(typesDir, id + ".yml");
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        cfg.set("id", id); cfg.set("display-name", "&a" + text); cfg.set("icon", "GREEN_WOOL"); cfg.set("access.mode", "all"); cfg.set("access.values", yj.core.compat.Legacy.list());
        saveYaml(cfg, file);
        Msg.send(player, "achievements.admin.created-type", yj.core.compat.Legacy.map("type", id));
        openAdminTypes(player);
    }

    private void handleAddAchievement(Player player, String typeId, String text) {
        String id = sanitizeId(text);
        File folder = new File(achievementsDir, typeId); folder.mkdirs();
        File file = new File(folder, id + ".yml");
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        cfg.set("id", id); cfg.set("display-name", "&a" + text); cfg.set("icon", "PAPER"); cfg.set("reward-money", 0); cfg.set("rewards", new ArrayList<Map<String, Object>>()); cfg.set("repeat-mode", "once"); cfg.set("repeat-limit", 1); cfg.set("access.mode", "all"); cfg.set("access.values", yj.core.compat.Legacy.list());
        saveYaml(cfg, file);
        Msg.send(player, "achievements.admin.created-achievement", yj.core.compat.Legacy.map("achievement", id));
        openAdminAchievements(player, typeId);
    }

    private void handleAddTask(Player player, String typeId, String achievementId, String text) {
        String id = sanitizeId(text);
        File file = achievementFile(typeId, achievementId);
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        String base = "tasks." + id + ".";
        cfg.set(base + "display-name", "&a" + text);
        cfg.set(base + "icon", "GREEN_WOOL");
        cfg.set(base + "family", "combat");
        cfg.set(base + "subtype", "mob_kill");
        cfg.set(base + "target", "ANY");
        cfg.set(base + "required", 10);
        cfg.set(base + "reward-money", 0);
        cfg.set(base + "rewards", new ArrayList<Map<String, Object>>());
        cfg.set(base + "access.mode", "all");
        cfg.set(base + "access.values", yj.core.compat.Legacy.list());
        saveYaml(cfg, file);
        Msg.send(player, "achievements.admin.created-task", yj.core.compat.Legacy.map("task", id));
        openAdminTasks(player, typeId, achievementId);
    }

    private File achievementFile(String typeId, String achievementId) { return new File(new File(achievementsDir, typeId), achievementId + ".yml"); }
    private String taskField(String typeId, String achievementId, String taskId, String key, String fallback) {
        return YamlConfiguration.loadConfiguration(achievementFile(typeId, achievementId)).getString("tasks." + taskId + "." + key, fallback);
    }

    private AccessDef loadAccess(AccessOwner owner) {
        if (owner.taskId != null) return loadAccess(YamlConfiguration.loadConfiguration(achievementFile(owner.typeId, owner.achievementId)), "tasks." + owner.taskId + ".access");
        if (owner.achievementId != null) return loadAccess(YamlConfiguration.loadConfiguration(achievementFile(owner.typeId, owner.achievementId)), "access");
        return loadAccess(YamlConfiguration.loadConfiguration(new File(typesDir, owner.typeId + ".yml")), "access");
    }

    private void saveAccess(Player player, AccessOwner owner, AccessDef access) {
        if (owner.taskId != null) {
            File file = achievementFile(owner.typeId, owner.achievementId);
            YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
            applyAccess(cfg, "tasks." + owner.taskId + ".access", access);
            saveYaml(cfg, file);
            openTaskEditor(player, owner.typeId, owner.achievementId, owner.taskId);
            return;
        }
        if (owner.achievementId != null) {
            File file = achievementFile(owner.typeId, owner.achievementId);
            YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
            applyAccess(cfg, "access", access);
            saveYaml(cfg, file);
            openAchievementEditor(player, owner.typeId, owner.achievementId);
            return;
        }
        File file = new File(typesDir, owner.typeId + ".yml");
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        applyAccess(cfg, "access", access);
        saveYaml(cfg, file);
        openTypeEditor(player, owner.typeId);
    }

    private List<RewardDef> loadRewards(RewardOwner owner) {
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(achievementFile(owner.typeId, owner.achievementId));
        return owner.taskId == null ? loadRewards(cfg, "") : loadRewards(cfg, "tasks." + owner.taskId + ".");
    }

    private void saveRewards(RewardOwner owner, List<RewardDef> rewards) {
        File file = achievementFile(owner.typeId, owner.achievementId);
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        String prefix = owner.taskId == null ? "" : "tasks." + owner.taskId + ".";
        List<Map<String, Object>> raw = new ArrayList<Map<String, Object>>();
        long firstMoney = 0L;
        for (RewardDef reward : rewards) {
            if (reward == null || !reward.isType("money")) continue;
            Map<String, Object> map = new LinkedHashMap<String, Object>();
            long amount = Math.max(0L, parseLongSafe(reward.value(), 0L));
            map.put("type", "money");
            map.put("value", String.valueOf(amount));
            raw.add(map);
            if (firstMoney == 0L) firstMoney = amount;
        }
        cfg.set(prefix + "rewards", raw);
        cfg.set(prefix + "reward-money", firstMoney);
        saveYaml(cfg, file);
    }

    private void updateReward(RewardOwner owner, int index, RewardDef replacement) {
        List<RewardDef> rewards = new ArrayList<RewardDef>(loadRewards(owner));
        while (index >= rewards.size()) rewards.add(new RewardDef("money", "0"));
        long amount = Math.max(0L, parseLongSafe(replacement.value(), 0L));
        rewards.set(index, new RewardDef("money", String.valueOf(amount)));
        saveRewards(owner, rewards);
    }

    private void reopenAccessOwner(Player player, AccessOwner owner) {
        if (owner.taskId != null) openTaskEditor(player, owner.typeId, owner.achievementId, owner.taskId);
        else if (owner.achievementId != null) openAchievementEditor(player, owner.typeId, owner.achievementId);
        else openTypeEditor(player, owner.typeId);
    }

    private void reopenRewardOwner(Player player, RewardOwner owner) {
        if (owner.taskId != null) openTaskEditor(player, owner.typeId, owner.achievementId, owner.taskId);
        else openAchievementEditor(player, owner.typeId, owner.achievementId);
    }

    private void setTypeField(String typeId, String path, Object value, Runnable reopen) {
        File file = new File(typesDir, typeId + ".yml");
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        cfg.set(path, value); saveYaml(cfg, file); reopen.run();
    }
    private void setAchievementField(String typeId, String achievementId, String path, Object value, Runnable reopen) {
        File file = achievementFile(typeId, achievementId); YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file); cfg.set(path, value); saveYaml(cfg, file); reopen.run(); }
    private void setAchievementLong(String typeId, String achievementId, String path, long value, Runnable reopen) { setAchievementField(typeId, achievementId, path, value, reopen); }
    private void setTaskField(String typeId, String achievementId, String taskId, String key, Object value, Runnable reopen) {
        File file = achievementFile(typeId, achievementId); YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file); cfg.set("tasks." + taskId + "." + key, value); saveYaml(cfg, file); reopen.run(); }
    private void setTaskLong(String typeId, String achievementId, String taskId, String key, long value, Runnable reopen) { setTaskField(typeId, achievementId, taskId, key, value, reopen); }

    private void setTypeAccess(String typeId, String text, Player player) {
        File file = new File(typesDir, typeId + ".yml");
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        applyAccess(cfg, "access", parseAccess(text)); saveYaml(cfg, file); openTypeEditor(player, typeId);
    }
    private void setAchievementAccess(String typeId, String achievementId, String text, Player player) {
        File file = achievementFile(typeId, achievementId); YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        applyAccess(cfg, "access", parseAccess(text)); saveYaml(cfg, file); openAchievementEditor(player, typeId, achievementId);
    }
    private void setTaskAccess(String typeId, String achievementId, String taskId, String text, Player player) {
        File file = achievementFile(typeId, achievementId); YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        applyAccess(cfg, "tasks." + taskId + ".access", parseAccess(text)); saveYaml(cfg, file); openTaskEditor(player, typeId, achievementId, taskId);
    }

    private void applyAccess(YamlConfiguration cfg, String path, AccessDef access) {
        cfg.set(path + ".mode", access.mode());
        cfg.set(path + ".values", access.values());
    }

    private AccessDef parseAccess(String text) {
        String lower = text.trim();
        if (lower.equalsIgnoreCase("all")) return new AccessDef("all", yj.core.compat.Legacy.list());
        String[] parts = lower.split(":", 2);
        String mode = parts[0].trim().toLowerCase(Locale.ROOT);
        List<String> values = parts.length > 1 ? Arrays.stream(parts[1].split(",")).map(String::trim).filter(s -> !yj.core.compat.Legacy.isBlank(s)).collect(java.util.stream.Collectors.toList()) : yj.core.compat.Legacy.list();
        return new AccessDef(mode, values);
    }
    private List<String> targetOptions(String family, String subtype) {
        LinkedHashSet<String> values = new LinkedHashSet<String>();
        values.add("ANY");
        if ("combat".equalsIgnoreCase(family) && "mob_kill".equalsIgnoreCase(subtype)) {
            for (EntityType type : EntityType.values()) {
                if (type.isAlive() && type.isSpawnable() && !"PLAYER".equals(type.name())) values.add(type.name());
            }
            return new ArrayList<String>(values);
        }
        if ("combat".equalsIgnoreCase(family) && "player_kill".equalsIgnoreCase(subtype)) {
            values.add("PLAYER");
            return new ArrayList<String>(values);
        }
        if ("combat".equalsIgnoreCase(family) && "animal_kill".equalsIgnoreCase(subtype)) {
            for (EntityType type : EntityType.values()) {
                String name = type.name();
                if (Arrays.asList("COW","SHEEP","CHICKEN","PIG","HORSE","DONKEY","MULE","RABBIT","LLAMA","CAMEL","GOAT","BEE","FOX","WOLF","CAT").contains(name)) values.add(name);
            }
            return new ArrayList<String>(values);
        }
        if ("farming".equalsIgnoreCase(family) && "breed_animal".equalsIgnoreCase(subtype)) {
            values.add("ANIMAL");
            values.addAll(Arrays.asList("COW", "SHEEP", "PIG", "CHICKEN", "RABBIT", "HORSE", "CAMEL", "GOAT"));
            return new ArrayList<String>(values);
        }
        if ("farming".equalsIgnoreCase(family) && "harvest_crop".equalsIgnoreCase(subtype)) {
            values.add("CROP");
            values.addAll(Arrays.asList("WHEAT", "CARROT", "POTATO", "BEETROOT", "NETHER_WART", "PUMPKIN", "MELON"));
            return new ArrayList<String>(values);
        }
        if ("survival".equalsIgnoreCase(family)) {
            values.addAll(Arrays.asList("ANY", "NORMAL", "NETHER", "THE_END"));
            return new ArrayList<String>(values);
        }
        if ("damage".equalsIgnoreCase(family)) {
            values.add("PLAYER");
            values.add("MONSTER");
            values.add("ANIMAL");
            return new ArrayList<String>(values);
        }
        if ("rank".equalsIgnoreCase(family)) {
            RankModule rm = rankModule();
            if (rm != null) values.addAll(rm.getRankIds());
            return new ArrayList<String>(values);
        }
        if ("block".equalsIgnoreCase(family) || "collection".equalsIgnoreCase(family) || "craftingandusage".equalsIgnoreCase(family)) {
            for (Material material : Material.values()) {
                if (material.isItem() || material.isBlock()) values.add(material.name());
                if (values.size() >= 90) break;
            }
            return new ArrayList<String>(values);
        }
        if ("movement".equalsIgnoreCase(family)) {
            values.add("ANY");
            return new ArrayList<String>(values);
        }
        return new ArrayList<String>(values);
    }
    private List<String> materialOptions() {
        List<String> out = new ArrayList<String>();
        for (Material material : Material.values()) {
            if (!material.isLegacy()) out.add(material.name());
        }
        Collections.sort(out);
        return out;
    }
    private String currentMaterialFor(String selector, String typeId, String achievementId, String taskId, String path) {
        if (selector.startsWith("state_material:")) {
            return config.getString(path, "PAPER");
        }
        if (selector.startsWith("icon_type")) {
            return YamlConfiguration.loadConfiguration(new File(typesDir, typeId + ".yml")).getString("icon", "BOOK");
        }
        if (selector.startsWith("icon_achievement")) {
            return YamlConfiguration.loadConfiguration(achievementFile(typeId, achievementId)).getString("icon", "PAPER");
        }
        if (selector.startsWith("icon_task")) {
            return YamlConfiguration.loadConfiguration(achievementFile(typeId, achievementId)).getString("tasks." + taskId + ".icon", "GREEN_WOOL");
        }
        return "PAPER";
    }
    private void saveMaterialSelection(String selector, String typeId, String achievementId, String taskId, String path, String materialName) {
        if (selector.startsWith("state_material:")) {
            config.set(path, materialName);
            saveYaml(config, configFile);
            return;
        }
        if (selector.startsWith("icon_type")) {
            File file = new File(typesDir, typeId + ".yml");
            YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
            cfg.set("icon", materialName);
            saveYaml(cfg, file);
            return;
        }
        if (selector.startsWith("icon_achievement")) {
            File file = achievementFile(typeId, achievementId);
            YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
            cfg.set("icon", materialName);
            saveYaml(cfg, file);
            return;
        }
        if (selector.startsWith("icon_task")) {
            File file = achievementFile(typeId, achievementId);
            YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
            cfg.set("tasks." + taskId + ".icon", materialName);
            saveYaml(cfg, file);
        }
    }

    private void cycleAchievementRepeatMode(String typeId, String achievementId, boolean forward) {
        File file = achievementFile(typeId, achievementId);
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        List<String> modes = yj.core.compat.Legacy.list("once", "limited", "unlimited");
        String current = cfg.getString("repeat-mode", "once").toLowerCase(Locale.ROOT);
        int index = Math.max(0, modes.indexOf(current));
        int nextIndex = cycleIndex(index, modes.size(), forward);
        cfg.set("repeat-mode", modes.get(nextIndex));
        saveYaml(cfg, file);
    }

    private List<String> families() {
        return new ArrayList<String>(DEFAULT_SUPPORTED_FAMILIES);
    }
    private int cycleIndex(int currentIndex, int size, boolean forward) {
        if (size <= 0) return 0;
        if (forward) return (currentIndex + 1) % size;
        return (currentIndex - 1 + size) % size;
    }
    private boolean isRestrictedAccess(AccessDef access) {
        return access != null && !"all".equalsIgnoreCase(access.mode());
    }
    private List<String> subtypes(String family) {
        String f = family.toLowerCase(Locale.ROOT);
        if ("combat".equals(f)) return yj.core.compat.Legacy.list("mob_kill", "player_kill", "animal_kill", "boss_kill");
        if ("block".equals(f)) return yj.core.compat.Legacy.list("block_break");
        if ("collection".equals(f)) return yj.core.compat.Legacy.list("pickup_item");
        if ("damage".equals(f)) return yj.core.compat.Legacy.list("deal_damage", "take_damage");
        if ("movement".equals(f)) return yj.core.compat.Legacy.list("walk_distance", "jump_count");
        if ("survival".equals(f)) return yj.core.compat.Legacy.list("play_time");
        if ("farming".equals(f)) return yj.core.compat.Legacy.list("harvest_crop", "breed_animal");
        if ("craftingandusage".equals(f)) return yj.core.compat.Legacy.list("craft_item", "use_item");
        return yj.core.compat.Legacy.list("generic");
    }
    private void cycleTaskFamily(String typeId, String achievementId, String taskId, boolean forward) {
        File file = achievementFile(typeId, achievementId);
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        String current = cfg.getString("tasks." + taskId + ".family", "combat");
        List<String> families = families();
        int index = Math.max(0, families.indexOf(current));
        String next = families.get(cycleIndex(index, families.size(), forward));
        cfg.set("tasks." + taskId + ".family", next);
        cfg.set("tasks." + taskId + ".subtype", subtypes(next).get(0));
        cfg.set("tasks." + taskId + ".target", "ANY");
        saveYaml(cfg, file);
    }
    private void cycleTaskSubtype(String typeId, String achievementId, String taskId, boolean forward) {
        File file = achievementFile(typeId, achievementId);
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        String family = cfg.getString("tasks." + taskId + ".family", "combat");
        String current = cfg.getString("tasks." + taskId + ".subtype", subtypes(family).get(0));
        List<String> list = subtypes(family);
        int index = Math.max(0, list.indexOf(current));
        cfg.set("tasks." + taskId + ".subtype", list.get(cycleIndex(index, list.size(), forward)));
        saveYaml(cfg, file);
    }
    // endregion

    // region trackers
    @EventHandler
    public void onEntityDeath(EntityDeathEvent event) {
        Player killer = event.getEntity().getKiller();
        if (killer == null) return;
        if (event.getEntity() instanceof Player) {
            for (TaskBinding binding : combatPlayerKillBindings) {
                if (matchesTarget(binding.task().target(), "PLAYER")) {
                    incrementTask(killer, binding, 1);
                }
            }
            return;
        }
        EntityType type = event.getEntity().getType();
        for (TaskBinding binding : combatMobKillBindings) {
            if (matchesTarget(binding.task().target(), targetCategory(event.getEntity()), type.name())) {
                incrementTask(killer, binding, 1);
            }
        }
    }

    @EventHandler
    public void onBlockBreak(BlockBreakEvent event) {
        Player player = event.getPlayer();
        Material block = event.getBlock().getType();
        for (TaskBinding binding : blockBreakBindings) {
            if (matchesTarget(binding.task().target(), block.name())) {
                incrementTask(player, binding, 1);
            }
        }
        if (isMatureCrop(event.getBlock().getBlockData())) {
            for (TaskBinding binding : harvestCropBindings) {
                if (matchesTarget(binding.task().target(), "CROP", block.name())) {
                    incrementTask(player, binding, 1);
                }
            }
        }
    }

    private void handlePickup(Player player, ItemStack stack) {
        if (player == null || stack == null) return;
        Material picked = stack.getType();
        int amount = stack.getAmount();
        for (TaskBinding binding : pickupBindings) {
            if (matchesTarget(binding.task().target(), picked.name())) {
                incrementTask(player, binding, amount);
            }
        }
    }

    @EventHandler
    public void onDamageByEntity(EntityDamageByEntityEvent event) {
        Player dealer = damageDealer(event.getDamager());
        long amount = Math.max(1L, Math.round(event.getFinalDamage()));
        if (dealer != null) {
            String targetCategory = targetCategory(event.getEntity());
            String targetType = event.getEntity().getType().name();
            for (TaskBinding binding : dealDamageBindings) {
                if (matchesTarget(binding.task().target(), targetCategory, targetType)) {
                    incrementTask(dealer, binding, amount);
                }
            }
        }
        if (event.getEntity() instanceof Player) {
            Player victim = (Player) event.getEntity();
            String source = damageSourceTarget(event.getDamager(), dealer);
            String sourceType = event.getDamager().getType().name();
            for (TaskBinding binding : takeDamageBindings) {
                if (matchesTarget(binding.task().target(), source, sourceType)) {
                    incrementTask(victim, binding, amount);
                }
            }
        }
    }

    @EventHandler
    public void onPlayerMove(PlayerMoveEvent event) {
        if (event.getTo() == null || event.getFrom().getWorld() != event.getTo().getWorld()) return;
        if (sameBlock(event.getFrom(), event.getTo())) return;
        Player player = event.getPlayer();
        long whole = Math.max(1L, (long) Math.floor(event.getFrom().distance(event.getTo())));
        for (TaskBinding binding : walkDistanceBindings) {
            incrementTask(player, binding, whole);
        }
        if (event.getTo().getBlockY() > event.getFrom().getBlockY() && event.getTo().getY() - event.getFrom().getY() > 0.419D) {
            for (TaskBinding binding : jumpCountBindings) {
                incrementTask(player, binding, 1);
            }
        }
    }

    @EventHandler
    public void onBreed(EntityBreedEvent event) {
        if (!(event.getBreeder() instanceof Player)) {
            return;
        }
        Player player = (Player) event.getBreeder();
        String type = event.getEntityType().name();
        for (TaskBinding binding : breedAnimalBindings) {
            if (matchesTarget(binding.task().target(), "ANIMAL", type)) {
                incrementTask(player, binding, 1);
            }
        }
    }

    @EventHandler
    public void onCraft(CraftItemEvent event) {
        if (!(event.getWhoClicked() instanceof Player) || event.getCurrentItem() == null) {
            return;
        }
        Player player = (Player) event.getWhoClicked();
        ItemStack result = event.getCurrentItem();
        if (MaterialCompat.isAirLikeItem(result)) {
            return;
        }
        long amount = Math.max(1, result.getAmount());
        for (TaskBinding binding : craftItemBindings) {
            if (matchesTarget(binding.task().target(), result.getType().name())) {
                incrementTask(player, binding, amount);
            }
        }
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != null && event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Action action = event.getAction();
        if (action == Action.PHYSICAL) {
            return;
        }
        ItemStack item = event.getItem();
        if (MaterialCompat.isAirLikeItem(item)) {
            return;
        }
        for (TaskBinding binding : useItemBindings) {
            if (matchesTarget(binding.task().target(), item.getType().name())) {
                incrementTask(event.getPlayer(), binding, 1);
            }
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        refreshDefinitionCache(false);
    }

    private Player damageDealer(Entity entity) {
        if (entity instanceof Player) return (Player) entity;
        if (entity instanceof Projectile) {
            Projectile projectile = (Projectile) entity;
            if (projectile.getShooter() instanceof Player) return (Player) projectile.getShooter();
        }
        return null;
    }

    private String damageSourceTarget(Entity damager, Player resolvedDealer) {
        if (resolvedDealer != null) {
            return "PLAYER";
        }
        return targetCategory(damager);
    }

    private String targetCategory(Entity entity) {
        if (entity instanceof Player) return "PLAYER";
        switch (entity.getType()) {
            case COW:
            case SHEEP:
            case CHICKEN:
            case PIG:
            case HORSE:
            case DONKEY:
            case MULE:
            case RABBIT:
            case LLAMA:
                return "ANIMAL";
            default:
                return "MONSTER";
        }
    }

    private boolean matchesTarget(String configuredTarget, String... actualTargets) {
        if (configuredTarget == null || configuredTarget.equalsIgnoreCase("ANY")) {
            return true;
        }
        for (String actualTarget : actualTargets) {
            if (actualTarget != null && configuredTarget.equalsIgnoreCase(actualTarget)) {
                return true;
            }
        }
        return false;
    }

    private boolean matchesContextTarget(String configuredTarget, Player player, Material block, EntityType entityType) {
        if (configuredTarget == null || configuredTarget.equalsIgnoreCase("ANY")) {
            return true;
        }
        List<String> actualTargets = new ArrayList<String>();
        if (player != null) {
            actualTargets.add(player.getWorld().getEnvironment().name());
            actualTargets.add(player.getWorld().getName().toUpperCase(Locale.ROOT));
        }
        if (block != null) {
            actualTargets.add(block.name());
        }
        if (entityType != null) {
            actualTargets.add(entityType.name());
        }
        return matchesTarget(configuredTarget, actualTargets.toArray(new String[0]));
    }

    private boolean isMatureCrop(org.bukkit.block.data.BlockData data) {
        if (!(data instanceof Ageable)) {
            return false;
        }
        Ageable ageable = (Ageable) data;
        return ageable.getAge() >= ageable.getMaximumAge();
    }

    private boolean sameBlock(org.bukkit.Location from, org.bukkit.Location to) {
        return from.getBlockX() == to.getBlockX()
                && from.getBlockY() == to.getBlockY()
                && from.getBlockZ() == to.getBlockZ();
    }

    private void indexBinding(TaskBinding binding,
                              List<TaskBinding> mobKillBindings,
                              List<TaskBinding> playerKillBindings,
                              List<TaskBinding> minedBlockBindings,
                              List<TaskBinding> collectedItemBindings,
                              List<TaskBinding> dealtDamageBindings,
                              List<TaskBinding> takenDamageBindings,
                              List<TaskBinding> walkedBindings,
                              List<TaskBinding> jumpedBindings,
                              List<TaskBinding> harvestedBindings,
                              List<TaskBinding> bredBindings,
                              List<TaskBinding> craftedBindings,
                              List<TaskBinding> usedBindings,
                              List<TaskBinding> timedBindings) {
        String family = normalizeId(binding.task().family());
        String subtype = normalizeId(binding.task().subtype());
        if ("combat".equals(family) && "mob_kill".equals(subtype)) {
            mobKillBindings.add(binding);
            return;
        }
        if ("combat".equals(family) && "player_kill".equals(subtype)) {
            playerKillBindings.add(binding);
            return;
        }
        if ("block".equals(family) && "block_break".equals(subtype)) {
            minedBlockBindings.add(binding);
            return;
        }
        if ("collection".equals(family) && "pickup_item".equals(subtype)) {
            collectedItemBindings.add(binding);
            return;
        }
        if ("damage".equals(family) && "deal_damage".equals(subtype)) {
            dealtDamageBindings.add(binding);
            return;
        }
        if ("damage".equals(family) && "take_damage".equals(subtype)) {
            takenDamageBindings.add(binding);
            return;
        }
        if ("movement".equals(family) && "walk_distance".equals(subtype)) {
            walkedBindings.add(binding);
            return;
        }
        if ("movement".equals(family) && "jump_count".equals(subtype)) {
            jumpedBindings.add(binding);
            return;
        }
        if ("farming".equals(family) && "harvest_crop".equals(subtype)) {
            harvestedBindings.add(binding);
            return;
        }
        if ("farming".equals(family) && "breed_animal".equals(subtype)) {
            bredBindings.add(binding);
            return;
        }
        if ("craftingandusage".equals(family) && "craft_item".equals(subtype)) {
            craftedBindings.add(binding);
            return;
        }
        if ("craftingandusage".equals(family) && "use_item".equals(subtype)) {
            usedBindings.add(binding);
            return;
        }
        if ("survival".equals(family) && "play_time".equals(subtype)) {
            timedBindings.add(binding);
        }
    }

    private String normalizeId(String input) {
        return input == null ? "" : input.toLowerCase(Locale.ROOT);
    }
    // endregion

    // region misc helpers
    private void deleteType(String typeId) { File file = new File(typesDir, typeId + ".yml"); if (file.exists()) file.delete(); File folder = new File(achievementsDir, typeId); if (folder.exists()) deleteRecursive(folder); invalidateDefinitionCache(); }
    private void deleteAchievement(String typeId, String achievementId) { File file = achievementFile(typeId, achievementId); if (file.exists()) file.delete(); invalidateDefinitionCache(); }
    private void deleteTask(String typeId, String achievementId, String taskId) { File file = achievementFile(typeId, achievementId); YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file); cfg.set("tasks." + taskId, null); saveYaml(cfg, file); }
    private void deleteRecursive(File file) { if (file.isDirectory()) { File[] children = file.listFiles(); if (children != null) for (File child : children) deleteRecursive(child); } file.delete(); }
    private String sanitizeId(String input) { return input.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("_+", "_").replaceAll("^_|_$", ""); }
    private Material mat(String name, Material fallback) { try { return Material.valueOf(name.toUpperCase(Locale.ROOT)); } catch (Exception e) { return fallback; } }
    private long parseLongSafe(String text, long fallback) { try { return Long.parseLong(text.trim()); } catch (Exception ignored) { return fallback; } }
    private long parseCompactNumber(String text) {
        if (text == null) return 0L;
        String normalized = text.trim().toUpperCase(Locale.ROOT).replace(",", "");
        if (normalized.isEmpty()) return 0L;
        long multiplier = 1L;
        if (normalized.endsWith("K")) {
            multiplier = 1_000L;
            normalized = normalized.substring(0, normalized.length() - 1);
        } else if (normalized.endsWith("M")) {
            multiplier = 1_000_000L;
            normalized = normalized.substring(0, normalized.length() - 1);
        } else if (normalized.endsWith("B")) {
            multiplier = 1_000_000_000L;
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        try {
            return Math.max(0L, Math.round(Double.parseDouble(normalized) * multiplier));
        } catch (Exception ignored) {
            return 0L;
        }
    }
    private ItemStack named(Material material, String name, List<String> lore) { return named(material, name, lore, false); }
    private ItemStack named(Material material, String name, List<String> lore, boolean glow) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        TextCompat.setDisplayName(meta, name);
        TextCompat.setLore(meta, lore);
        if (glow) {
            meta.addEnchant(org.bukkit.enchantments.Enchantment.UNBREAKING, 1, true);
            meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        }
        item.setItemMeta(meta);
        return item;
    }
    private String progressBar(int percent) {
        int filled = Math.max(0, Math.min(10, (int) Math.round(percent / 10.0)));
        String color = percent >= 100 ? "&a" : percent >= 80 ? "&6" : percent >= 50 ? "&e" : percent >= 25 ? "&c" : "&4";
        return color + yj.core.compat.Legacy.repeat("█", filled) + "&8" + yj.core.compat.Legacy.repeat("░", 10 - filled) + " &f" + percent + "%";
    }
    private String completionText(long completedAt) {
        if (completedAt <= 0L) {
            return "N/A";
        }
        return COMPLETION_FORMATTER.format(Instant.ofEpochMilli(completedAt));
    }
    private Material stateMaterial(Player player, AchievementDef ach, boolean locked) {
        String state = permanentlyCompleted(player.getUniqueId(), ach.id()) ? "completed" : (locked ? "locked" : (isAchievementClaimable(player.getUniqueId(), ach) ? "claimable" : "available"));
        return resolveStateMaterial(state, ach.icon());
    }
    private Material taskStateMaterial(boolean complete, boolean locked, boolean rewarded, Material fallback) {
        String state = locked ? "locked" : (rewarded || complete ? "completed" : "available");
        return resolveStateMaterial(state, fallback);
    }
    private Material typeStateMaterial(boolean locked, int done, int total, int claimable, Material fallback) {
        String state = locked ? "locked" : (claimable > 0 ? "claimable" : (total > 0 && done >= total ? "completed" : "available"));
        return resolveStateMaterial(state, fallback);
    }
    private Material resolveStateMaterial(String state, Material thematicFallback) {
        String configured = config.getString("states." + state + ".material", "THEMATIC");
        if ("available".equalsIgnoreCase(state) || "THEMATIC".equalsIgnoreCase(configured)) {
            return thematicFallback;
        }
        return mat(configured, thematicFallback);
    }
    private String title(String c) { return c; }
    // endregion

    private enum InputKind {
        ADD_TYPE, ADD_ACHIEVEMENT, ADD_TASK,
        SET_TYPE_NAME, SET_TYPE_ACCESS,
        SET_ACH_NAME, SET_ACH_REWARD, SET_ACH_REPEAT_LIMIT, SET_ACH_ACCESS,
        SET_TASK_NAME, SET_TASK_TARGET, SET_TASK_REQUIRED, SET_TASK_REWARD, SET_TASK_ACCESS,
        SET_REWARD_PERMISSION, SET_REWARD_COMMAND
    }

    private static final class PendingInput {
        private final InputKind kind;
        private final String typeId;
        private final String achievementId;
        private final String taskId;
        private final int rewardIndex;
        private PendingInput(InputKind kind, String typeId, String achievementId, String taskId) { this(kind, typeId, achievementId, taskId, -1); }
        private PendingInput(InputKind kind, String typeId, String achievementId, String taskId, int rewardIndex) { this.kind = kind; this.typeId = typeId; this.achievementId = achievementId; this.taskId = taskId; this.rewardIndex = rewardIndex; }
        public InputKind kind() { return kind; }
        public String typeId() { return typeId; }
        public String achievementId() { return achievementId; }
        public String taskId() { return taskId; }
    }
    private static final class AccessOwner {
        private final String typeId;
        private final String achievementId;
        private final String taskId;
        private AccessOwner(String typeId, String achievementId, String taskId) { this.typeId = typeId; this.achievementId = achievementId; this.taskId = taskId; }
        private static AccessOwner type(String typeId) { return new AccessOwner(typeId, null, null); }
        private static AccessOwner achievement(String typeId, String achievementId) { return new AccessOwner(typeId, achievementId, null); }
        private static AccessOwner task(String typeId, String achievementId, String taskId) { return new AccessOwner(typeId, achievementId, taskId); }
    }
    private static final class RewardOwner {
        private final String typeId;
        private final String achievementId;
        private final String taskId;
        private RewardOwner(String typeId, String achievementId, String taskId) { this.typeId = typeId; this.achievementId = achievementId; this.taskId = taskId; }
        private static RewardOwner achievement(String typeId, String achievementId) { return new RewardOwner(typeId, achievementId, null); }
        private static RewardOwner task(String typeId, String achievementId, String taskId) { return new RewardOwner(typeId, achievementId, taskId); }
        private static RewardOwner from(String typeId, String achievementId, String taskId) { return new RewardOwner(typeId, achievementId, taskId); }
        private AccessOwner toAccessOwner() { return taskId == null ? AccessOwner.achievement(typeId, achievementId) : AccessOwner.task(typeId, achievementId, taskId); }
    }
    public static final class AccessDef {
        private final String mode;
        private final List<String> values;
        public AccessDef(String mode, List<String> values) { this.mode = mode; this.values = values; }
        public String mode() { return mode; }
        public List<String> values() { return values; }
    }
    public static final class TypeDef {
        private final String id; private final String displayName; private final Material icon; private final List<String> lore; private final int sortWeight; private final AccessDef access;
        public TypeDef(String id, String displayName, Material icon, List<String> lore, int sortWeight, AccessDef access) { this.id = id; this.displayName = displayName; this.icon = icon; this.lore = lore == null ? Collections.<String>emptyList() : lore; this.sortWeight = sortWeight; this.access = access; }
        public String id() { return id; } public String displayName() { return displayName; } public Material icon() { return icon; } public List<String> lore() { return lore; } public int sortWeight() { return sortWeight; } public AccessDef access() { return access; }
    }
    public static final class RewardDef {
        private final String type;
        private final String value;
        public RewardDef(String type, String value) { this.type = type == null ? "money" : type; this.value = value == null ? "" : value; }
        public String type() { return type; }
        public String value() { return value; }
        public boolean isType(String expected) { return expected != null && type.equalsIgnoreCase(expected); }
    }
    public static final class TaskDef {
        private final String id; private final String displayName; private final Material icon; private final String family; private final String subtype; private final String target; private final int required; private final List<RewardDef> rewards; private final AccessDef access;
        public TaskDef(String id, String displayName, Material icon, String family, String subtype, String target, int required, List<RewardDef> rewards, AccessDef access) { this.id = id; this.displayName = displayName; this.icon = icon; this.family = family; this.subtype = subtype; this.target = target; this.required = required; this.rewards = rewards; this.access = access; }
        public String id() { return id; } public String displayName() { return displayName; } public Material icon() { return icon; } public String family() { return family; } public String subtype() { return subtype; } public String target() { return target; } public int required() { return required; } public List<RewardDef> rewards() { return rewards; } public AccessDef access() { return access; }
    }
    public static final class AchievementDef {
        private final String typeId; private final String id; private final String displayName; private final Material icon; private final List<String> lore; private final String difficulty; private final String difficultyDisplay; private final int sortWeight; private final boolean generatedDefault; private final int generatorVersion; private final List<RewardDef> rewards; private final String repeatMode; private final int repeatLimit; private final AccessDef access; private final List<TaskDef> tasks;
        public AchievementDef(String typeId, String id, String displayName, Material icon, List<String> lore, String difficulty, String difficultyDisplay, int sortWeight, boolean generatedDefault, int generatorVersion, List<RewardDef> rewards, String repeatMode, int repeatLimit, AccessDef access, List<TaskDef> tasks) { this.typeId = typeId; this.id = id; this.displayName = displayName; this.icon = icon; this.lore = lore == null ? Collections.<String>emptyList() : lore; this.difficulty = difficulty; this.difficultyDisplay = difficultyDisplay; this.sortWeight = sortWeight; this.generatedDefault = generatedDefault; this.generatorVersion = generatorVersion; this.rewards = rewards; this.repeatMode = repeatMode; this.repeatLimit = repeatLimit; this.access = access; this.tasks = tasks; }
        public String typeId() { return typeId; } public String id() { return id; } public String displayName() { return displayName; } public Material icon() { return icon; } public List<String> lore() { return lore; } public String difficulty() { return difficulty; } public String difficultyDisplay() { return difficultyDisplay; } public int sortWeight() { return sortWeight; } public boolean generatedDefault() { return generatedDefault; } public int generatorVersion() { return generatorVersion; } public List<RewardDef> rewards() { return rewards; } public String repeatMode() { return repeatMode; } public int repeatLimit() { return repeatLimit; } public AccessDef access() { return access; } public List<TaskDef> tasks() { return tasks; }
    }
    private static final class TaskBinding {
        private final TypeDef type;
        private final AchievementDef achievement;
        private final TaskDef task;
        private TaskBinding(TypeDef type, AchievementDef achievement, TaskDef task) {
            this.type = type;
            this.achievement = achievement;
            this.task = task;
        }
        private TypeDef type() { return type; }
        private AchievementDef achievement() { return achievement; }
        private TaskDef task() { return task; }
    }

    private static final class GeneratedTaskSpec {
        private final String displayName;
        private final String icon;
        private final String family;
        private final String subtype;
        private final String target;
        private final int required;
        private final long rewardMoney;

        private GeneratedTaskSpec(String displayName, String icon, String family, String subtype, String target, int required, long rewardMoney) {
            this.displayName = displayName;
            this.icon = icon;
            this.family = family;
            this.subtype = subtype;
            this.target = target;
            this.required = required;
            this.rewardMoney = rewardMoney;
        }
    }

    private static final class TaskSeed {
        private final String displayName;
        private final String icon;
        private final String family;
        private final String subtype;
        private final String target;
        private final int[] required;
        private final long rewardBase;

        private TaskSeed(String displayName, String icon, String family, String subtype, String target, int[] required, long rewardBase) {
            this.displayName = displayName;
            this.icon = icon;
            this.family = family;
            this.subtype = subtype;
            this.target = target;
            this.required = required;
            this.rewardBase = rewardBase;
        }
    }

    private static final class SeriesSeed {
        private final String id;
        private final String title;
        private final String icon;
        private final String lore;
        private final List<TaskSeed> tasks;

        private SeriesSeed(String id, String title, String icon, String lore, List<TaskSeed> tasks) {
            this.id = id;
            this.title = title;
            this.icon = icon;
            this.lore = lore;
            this.tasks = tasks;
        }
    }

    private static final class StarterTypeSpec {
        private final String id;
        private final String displayName;
        private final String icon;
        private final int sortWeight;
        private final List<String> lore;

        private StarterTypeSpec(String id, String displayName, String icon, int sortWeight, List<String> lore) {
            this.id = id;
            this.displayName = displayName;
            this.icon = icon;
            this.sortWeight = sortWeight;
            this.lore = lore;
        }
    }

    private static final class StarterAchievementSpec {
        private final String typeId;
        private final String id;
        private final String displayName;
        private final String icon;
        private final List<String> lore;
        private final String difficultyId;
        private final String difficultyDisplay;
        private final int sortWeight;
        private final long achievementMoney;
        private final String repeatMode;
        private final int repeatLimit;
        private final List<GeneratedTaskSpec> tasks;

        private StarterAchievementSpec(String typeId, String id, String displayName, String icon, List<String> lore, String difficultyId, String difficultyDisplay, int sortWeight, long achievementMoney, String repeatMode, int repeatLimit, List<GeneratedTaskSpec> tasks) {
            this.typeId = typeId;
            this.id = id;
            this.displayName = displayName;
            this.icon = icon;
            this.lore = lore;
            this.difficultyId = difficultyId;
            this.difficultyDisplay = difficultyDisplay;
            this.sortWeight = sortWeight;
            this.achievementMoney = achievementMoney;
            this.repeatMode = repeatMode;
            this.repeatLimit = repeatLimit;
            this.tasks = tasks;
        }
    }

    private static final class TaskTemplate {
        private final String displayName;
        private final String icon;
        private final String family;
        private final String subtype;
        private final String target;
        private final int requirementIndex;
        private final long rewardBase;

        private TaskTemplate(String displayName, String icon, String family, String subtype, String target, int requirementIndex, long rewardBase) {
            this.displayName = displayName;
            this.icon = icon;
            this.family = family;
            this.subtype = subtype;
            this.target = target;
            this.requirementIndex = requirementIndex;
            this.rewardBase = rewardBase;
        }
    }

    private abstract static class BaseHolder implements InventoryHolder { Inventory inv; @Override public Inventory getInventory() { return inv; } }
    private static final class MainHolder extends BaseHolder { final boolean admin; MainHolder(boolean admin) { this.admin = admin; } }
    private static final class CompletedTasksHolder extends BaseHolder { final List<CompletedTaskEntry> entries; final int page; final int totalPages; CompletedTasksHolder(List<CompletedTaskEntry> entries, int page, int totalPages){ this.entries=entries; this.page=page; this.totalPages=totalPages; } }
    private static final class CompletedAchievementsHolder extends BaseHolder { final List<CompletedAchievementEntry> entries; final int page; final int totalPages; CompletedAchievementsHolder(List<CompletedAchievementEntry> entries, int page, int totalPages){ this.entries=entries; this.page=page; this.totalPages=totalPages; } }
    private static final class TypeListHolder extends BaseHolder { final boolean admin; final List<TypeDef> types; final int page; final int totalPages; TypeListHolder(boolean admin, List<TypeDef> types, int page, int totalPages){ this.admin=admin; this.types=types; this.page=page; this.totalPages=totalPages; } }
    private static final class TypeEditorHolder extends BaseHolder { final String typeId; TypeEditorHolder(String typeId){ this.typeId=typeId; } }
    private static final class AchievementListHolder extends BaseHolder { final boolean admin; final String typeId; final List<AchievementDef> achievements; final int page; final int totalPages; final int parentPage; AchievementListHolder(boolean admin, String typeId, List<AchievementDef> achievements, int page, int totalPages, int parentPage){ this.admin=admin; this.typeId=typeId; this.achievements=achievements; this.page=page; this.totalPages=totalPages; this.parentPage=parentPage; } }
    private static final class AchievementEditorHolder extends BaseHolder { final String typeId; final String achievementId; AchievementEditorHolder(String typeId, String achievementId){ this.typeId=typeId; this.achievementId=achievementId; } }
    private static final class TasksHolder extends BaseHolder { final boolean admin; final String typeId; final String achievementId; final List<TaskDef> tasks; final int page; final int totalPages; final int parentPage; TasksHolder(boolean admin, String typeId, String achievementId, List<TaskDef> tasks, int page, int totalPages, int parentPage){ this.admin=admin; this.typeId=typeId; this.achievementId=achievementId; this.tasks=tasks; this.page=page; this.totalPages=totalPages; this.parentPage=parentPage; } }
    private static final class TaskEditorHolder extends BaseHolder { final String typeId; final String achievementId; final String taskId; TaskEditorHolder(String typeId, String achievementId, String taskId){ this.typeId=typeId; this.achievementId=achievementId; this.taskId=taskId; } }
    private static final class SelectorHolder extends BaseHolder {
        final String selector; final String typeId; final String achievementId; final String taskId; final AccessOwner accessOwner; final List<String> values; final int page; final List<String> selectedValues = new ArrayList<String>(); String path;
        SelectorHolder(String selector, String typeId, String achievementId, String taskId, AccessOwner accessOwner, List<String> values, int page) { this.selector = selector; this.typeId = typeId; this.achievementId = achievementId; this.taskId = taskId; this.accessOwner = accessOwner; this.values = values; this.page = page; }
    }
    private static final class StateEditorHolder extends BaseHolder {}
    private static final class RewardsHolder extends BaseHolder { final RewardOwner owner; final List<RewardDef> rewards; RewardsHolder(RewardOwner owner, List<RewardDef> rewards){ this.owner = owner; this.rewards = rewards; } }
    private static final class ClaimHolder extends BaseHolder { final List<AchievementDef> achievements; final int page; final int totalPages; ClaimHolder(List<AchievementDef> achievements, int page, int totalPages){ this.achievements=achievements; this.page=page; this.totalPages=totalPages; } }
    private static final class CompletedTaskEntry {
        private final TypeDef type;
        private final AchievementDef achievement;
        private final TaskDef task;
        private final long completedAt;
        private final long completionOrder;
        private CompletedTaskEntry(TypeDef type, AchievementDef achievement, TaskDef task, long completedAt, long completionOrder) {
            this.type = type;
            this.achievement = achievement;
            this.task = task;
            this.completedAt = completedAt;
            this.completionOrder = completionOrder;
        }
        public TypeDef type() { return type; }
        public AchievementDef achievement() { return achievement; }
        public TaskDef task() { return task; }
        public long completedAt() { return completedAt; }
        public long completionOrder() { return completionOrder; }
    }
    private static final class CompletedAchievementEntry {
        private final TypeDef type;
        private final AchievementDef achievement;
        private final long completedAt;
        private final long completionOrder;
        private CompletedAchievementEntry(TypeDef type, AchievementDef achievement, long completedAt, long completionOrder) {
            this.type = type;
            this.achievement = achievement;
            this.completedAt = completedAt;
            this.completionOrder = completionOrder;
        }
        public TypeDef type() { return type; }
        public AchievementDef achievement() { return achievement; }
        public long completedAt() { return completedAt; }
        public long completionOrder() { return completionOrder; }
    }
}
