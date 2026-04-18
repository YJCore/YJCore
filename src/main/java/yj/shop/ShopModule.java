package yj.shop;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import yj.bank.BankModule;
import yj.core.YJCorePlugin;
import yj.core.compat.GuiCompat;
import yj.core.compat.HeadCompat;
import yj.core.compat.Legacy;
import yj.core.compat.MaterialCompat;
import yj.core.compat.TextCompat;
import yj.core.config.ConfigFiles;
import yj.core.module.AbstractModule;
import yj.core.security.Admins;
import yj.core.storage.SqliteYamlDocument;
import yj.core.util.ActionMessages;
import yj.core.util.Msg;
import yj.core.util.NumberFormats;
import yj.core.util.RankProfiles;
import yj.rank.RankModule;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

public final class ShopModule extends AbstractModule implements Listener {
    private static final String GUI_SHOP = "§8Shop";
    private static final String GUI_SYSTEM_SELL = "§8Shop Sell";
    private static final String GUI_SYSTEM_CONFIRM = "§8Confirm Sell";
    private static final String GUI_RANKS = "§8Rank Shop";
    private static final String GUI_ADMIN = "§8Shop Admin";
    private static final String GUI_ADMIN_RANKS = "§8Shop Rank Admin";
    private static final String GUI_ADMIN_ITEMS = "§8Shop Price Admin";
    private static final String GUI_PLAYER_SELL = "§8Player Sell";
    private static final String GUI_PLAYER_SELL_CONFIRM = "§8Confirm Player Sell";
    private static final String GUI_OFFERS = "§8Incoming Offers";
    private static final String GUI_OFFER_PREFIX = "§8Offer ";
    private static final String GUI_SELL_LIST = "§8Sell List";
    private static final String GUI_OUTGOING = "§8Outgoing Offers";
    private static final String GUI_RECLAIMS = "§8Reclaims";

    private File configFile;
    private YamlConfiguration config;
    private File itemsFile;
    private YamlConfiguration itemsCfg;
    private File ranksFile;
    private YamlConfiguration ranksCfg;
    private File offersFile;
    private YamlConfiguration offersCfg;
    private SqliteYamlDocument offersStore;
    private File reclaimsFile;
    private YamlConfiguration reclaimsCfg;
    private SqliteYamlDocument reclaimsStore;

    private final Map<UUID, SessionInventoryHolder> activeSessions = new LinkedHashMap<UUID, SessionInventoryHolder>();
    private final Map<UUID, PendingPriceEdit> pendingPriceEdits = new LinkedHashMap<UUID, PendingPriceEdit>();

    public ShopModule(JavaPlugin plugin) {
        super(plugin, "Shop");
    }

    @Override
    public String id() {
        return "shop";
    }

    @Override
    protected void onEnable(File folder) {
        this.configFile = new File(folder, "config.yml");
        this.itemsFile = new File(folder, "items.yml");
        this.ranksFile = new File(folder, "ranks.yml");
        this.offersFile = new File(folder, "offers.yml");
        this.reclaimsFile = new File(folder, "reclaims.yml");

        this.config = ConfigFiles.ensureDefaults(configFile, defaultConfigValues());
        this.itemsCfg = ensureYaml(itemsFile);
        this.ranksCfg = ensureYaml(ranksFile);
        this.offersStore = new SqliteYamlDocument(plugin, YJCorePlugin.get().storage(), "shop", "offers", 40L);
        this.reclaimsStore = new SqliteYamlDocument(plugin, YJCorePlugin.get().storage(), "shop", "reclaims", 40L);
        this.offersCfg = offersStore.load(offersFile);
        this.reclaimsCfg = reclaimsStore.load(reclaimsFile);

        ensureItemDefaults();
        ensureRankDefaults();

        ShopCommand exec = new ShopCommand();
        bindCommand("shop", exec);
        bindCommand("sell", exec);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    @Override
    protected void onDisable() {
        if (offersStore != null && offersCfg != null) {
            offersStore.flushNow(offersCfg);
        }
        if (reclaimsStore != null && reclaimsCfg != null) {
            reclaimsStore.flushNow(reclaimsCfg);
        }
    }

    private Map<String, Object> defaultConfigValues() {
        Map<String, Object> defaults = new LinkedHashMap<String, Object>();
        defaults.put("system-sell.enabled", true);
        defaults.put("system-sell.input-slots", 45);
        defaults.put("system-sell.min-total", 1);
        defaults.put("player-sell.enabled", true);
        defaults.put("player-sell.min-price", 1);
        defaults.put("rank-shop.enabled", true);
        return defaults;
    }

    private void ensureItemDefaults() {
        boolean changed = false;
        if (!itemsCfg.isConfigurationSection("items")) {
            itemsCfg.createSection("items");
            changed = true;
        }
        for (Material material : Material.values()) {
            if (material == null || material.isLegacy()) continue;
            if (!isGuiSafeMaterial(material)) continue;
            String base = "items." + material.name() + ".";
            changed |= putIfMissing(itemsCfg, base + "material", material.name());
            changed |= putIfMissing(itemsCfg, base + "display-name", prettify(material.name()));
            changed |= putIfMissing(itemsCfg, base + "sell-price", defaultSellPrice(material));
            changed |= putIfMissing(itemsCfg, base + "enabled", !MaterialCompat.isAirLike(material));
        }
        if (changed) ConfigFiles.save(itemsCfg, itemsFile);
    }

    private void ensureRankDefaults() {
        RankModule rankModule = rankModule();
        boolean changed = false;
        if (rankModule != null) {
            for (RankModule.RankDef rank : rankModule.getRanks()) {
                String base = "ranks." + rank.id() + ".";
                changed |= putIfMissing(ranksCfg, base + "display-name", rank.displayName());
                changed |= putIfMissing(ranksCfg, base + "icon", defaultRankIcon(rank.id()));
                changed |= putIfMissing(ranksCfg, base + "price", defaultRankPrice(rank.id(), rank.weight()));
                changed |= putIfMissing(ranksCfg, base + "enabled", !rank.isDefaultRank());
            }
        }
        if (changed) ConfigFiles.save(ranksCfg, ranksFile);
    }

    private boolean putIfMissing(YamlConfiguration cfg, String path, Object value) {
        if (cfg.contains(path)) return false;
        cfg.set(path, value);
        return true;
    }

    private RankModule rankModule() {
        return (RankModule) YJCorePlugin.get().modules().get("rank");
    }

    private BankModule bankModule() {
        return (BankModule) YJCorePlugin.get().modules().get("bank");
    }

    private String prettify(String input) {
        String[] parts = input.toLowerCase(Locale.ROOT).split("_");
        StringBuilder out = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty()) continue;
            if (out.length() > 0) out.append(' ');
            out.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return out.toString();
    }

    private long defaultSellPrice(Material material) {
        String name = material.name();
        if (MaterialCompat.isAirLike(material)) return 0L;
        long rare = rareArtifactValue(name);
        if (rare > 0L) return rare;

        long exact = exactResourceValue(name);
        if (exact > 0L) return exact;

        long compressed = compressedResourceValue(name);
        if (compressed > 0L) return compressed;

        long gear = gearValue(name);
        if (gear > 0L) return gear;

        long crafted = craftedValue(name);
        if (crafted > 0L) return crafted;

        long natural = naturalValue(name);
        if (natural > 0L) return natural;

        if (material.getMaxDurability() > 0) return 150L;
        return 8L;
    }

    private long exactResourceValue(String name) {
        if ("NETHERITE_INGOT".equals(name)) return 4_000L;
        if ("ANCIENT_DEBRIS".equals(name)) return 950L;
        if ("NETHERITE_SCRAP".equals(name)) return 900L;
        if ("DIAMOND".equals(name)) return 450L;
        if ("EMERALD".equals(name)) return 500L;
        if ("GOLD_INGOT".equals(name)) return 120L;
        if ("IRON_INGOT".equals(name)) return 90L;
        if ("COPPER_INGOT".equals(name)) return 60L;
        if ("RAW_GOLD".equals(name)) return 85L;
        if ("RAW_IRON".equals(name)) return 65L;
        if ("RAW_COPPER".equals(name)) return 45L;
        if ("GOLD_NUGGET".equals(name)) return 13L;
        if ("IRON_NUGGET".equals(name)) return 10L;
        if ("COPPER_BLOCK".equals(name)) return 540L;
        if ("AMETHYST_SHARD".equals(name)) return 70L;
        if ("QUARTZ".equals(name) || "NETHER_QUARTZ".equals(name)) return 45L;
        if ("LAPIS_LAZULI".equals(name)) return 35L;
        if ("REDSTONE".equals(name)) return 18L;
        if ("COAL".equals(name) || "CHARCOAL".equals(name)) return 22L;
        if ("BLAZE_ROD".equals(name)) return 320L;
        if ("BREEZE_ROD".equals(name)) return 2_400L;
        if ("HEAVY_CORE".equals(name)) return 14_000L;
        if ("ENDER_PEARL".equals(name)) return 170L;
        if ("ECHO_SHARD".equals(name)) return 1_200L;
        if ("HEART_OF_THE_SEA".equals(name)) return 9_000L;
        if ("TOTEM_OF_UNDYING".equals(name)) return 8_000L;
        if ("GHAST_TEAR".equals(name)) return 700L;
        if ("SLIME_BALL".equals(name)) return 80L;
        if ("PRISMARINE_SHARD".equals(name)) return 55L;
        if ("PRISMARINE_CRYSTALS".equals(name)) return 80L;
        if ("NETHER_STAR".equals(name)) return 25_000L;
        if ("ENCHANTED_GOLDEN_APPLE".equals(name)) return 80_000L;
        if ("ELYTRA".equals(name)) return 18_000L;
        if ("TRIDENT".equals(name)) return 12_000L;
        if ("MACE".equals(name)) return exactResourceValue("HEAVY_CORE") + exactResourceValue("BREEZE_ROD");
        return 0L;
    }

    private long compressedResourceValue(String name) {
        if (name.endsWith("_BLOCK")) {
            String base = name.substring(0, name.length() - 6);
            if ("DIAMOND".equals(base)) return exactResourceValue("DIAMOND") * 9L;
            if ("EMERALD".equals(base)) return exactResourceValue("EMERALD") * 9L;
            if ("GOLD".equals(base)) return exactResourceValue("GOLD_INGOT") * 9L;
            if ("IRON".equals(base)) return exactResourceValue("IRON_INGOT") * 9L;
            if ("NETHERITE".equals(base)) return exactResourceValue("NETHERITE_INGOT") * 9L;
            if ("RAW_GOLD".equals(base)) return exactResourceValue("RAW_GOLD") * 9L;
            if ("RAW_IRON".equals(base)) return exactResourceValue("RAW_IRON") * 9L;
            if ("RAW_COPPER".equals(base)) return exactResourceValue("RAW_COPPER") * 9L;
            if ("COAL".equals(base)) return exactResourceValue("COAL") * 9L;
            if ("REDSTONE".equals(base)) return exactResourceValue("REDSTONE") * 9L;
            if ("LAPIS".equals(base) || "LAPIS_LAZULI".equals(base)) return exactResourceValue("LAPIS_LAZULI") * 9L;
            if ("AMETHYST".equals(base)) return exactResourceValue("AMETHYST_SHARD") * 4L;
        }
        return 0L;
    }

    private long gearValue(String name) {
        long materialUnit = gearMaterialUnit(name);
        if (materialUnit <= 0L) return 0L;

        if (name.endsWith("_HELMET")) return materialUnit * 5L;
        if (name.endsWith("_CHESTPLATE")) return materialUnit * 8L;
        if (name.endsWith("_LEGGINGS")) return materialUnit * 7L;
        if (name.endsWith("_BOOTS")) return materialUnit * 4L;
        if (name.endsWith("_SWORD")) return materialUnit * 2L;
        if (name.endsWith("_PICKAXE")) return materialUnit * 3L;
        if (name.endsWith("_AXE")) return materialUnit * 3L;
        if (name.endsWith("_SHOVEL")) return materialUnit;
        if (name.endsWith("_HOE")) return materialUnit * 2L;
        if (name.endsWith("_HORSE_ARMOR")) return materialUnit * 6L;
        return 0L;
    }

    private long gearMaterialUnit(String name) {
        if (name.startsWith("NETHERITE_")) return exactResourceValue("NETHERITE_INGOT");
        if (name.startsWith("DIAMOND_")) return exactResourceValue("DIAMOND");
        if (name.startsWith("EMERALD_")) return exactResourceValue("EMERALD");
        if (name.startsWith("GOLDEN_") || name.startsWith("GOLD_")) return exactResourceValue("GOLD_INGOT");
        if (name.startsWith("IRON_") || name.startsWith("CHAINMAIL_")) return exactResourceValue("IRON_INGOT");
        if (name.startsWith("COPPER_")) return exactResourceValue("COPPER_INGOT");
        if (name.startsWith("STONE_")) return naturalValue("COBBLESTONE");
        if (name.startsWith("WOODEN_")) return craftedValue("OAK_PLANKS");
        return 0L;
    }

    private long craftedValue(String name) {
        if (name.endsWith("_PLANKS")) return 2L;
        if (name.endsWith("_STAIRS")) return 3L;
        if (name.endsWith("_SLAB")) return 1L;
        if (name.endsWith("_BUTTON")) return 1L;
        if (name.endsWith("_PRESSURE_PLATE")) return 2L;
        if (name.endsWith("_FENCE")) return 2L;
        if (name.endsWith("_FENCE_GATE")) return 4L;
        if (name.endsWith("_DOOR")) return 3L;
        if (name.endsWith("_TRAPDOOR")) return 2L;
        if (name.endsWith("_SIGN") || name.endsWith("_HANGING_SIGN")) return 3L;
        if (name.endsWith("_BOAT")) return 5L;
        if (name.endsWith("_CHEST_BOAT")) return 13L;
        if (name.endsWith("_LOG") || name.endsWith("_WOOD") || name.endsWith("_STEM") || name.endsWith("_HYPHAE")) return 8L;
        if ("STICK".equals(name)) return 1L;
        if ("BOW".equals(name)) return 90L;
        if ("CROSSBOW".equals(name)) return 180L;
        if ("SHIELD".equals(name)) return exactResourceValue("IRON_INGOT") + 6L * craftedValue("OAK_PLANKS");
        if ("SHEARS".equals(name)) return exactResourceValue("IRON_INGOT") * 2L;
        if ("FLINT_AND_STEEL".equals(name)) return exactResourceValue("IRON_INGOT") + 30L;
        if ("BUCKET".equals(name)) return exactResourceValue("IRON_INGOT") * 3L;
        if ("HOPPER".equals(name)) return exactResourceValue("IRON_INGOT") * 5L + 20L;
        if ("ANVIL".equals(name)) return exactResourceValue("IRON_INGOT") * 31L;
        if ("CHAIN".equals(name)) return exactResourceValue("IRON_INGOT") + exactResourceValue("IRON_NUGGET") * 2L;
        if ("LANTERN".equals(name)) return exactResourceValue("IRON_NUGGET") * 8L + 30L;
        if ("SOUL_LANTERN".equals(name)) return craftedValue("LANTERN") + 20L;
        if ("TORCH".equals(name)) return exactResourceValue("COAL");
        if ("SOUL_TORCH".equals(name)) return exactResourceValue("COAL") + 10L;
        if ("GLASS".equals(name)) return 4L;
        if ("GLASS_PANE".equals(name)) return 1L;
        if ("BRICKS".equals(name)) return 16L;
        if ("STONE_BRICKS".equals(name)) return 8L;
        if ("SMOOTH_STONE".equals(name)) return 5L;
        if ("CUT_COPPER".equals(name)) return exactResourceValue("COPPER_INGOT") * 4L;
        if ("COPPER_GRATE".equals(name)) return exactResourceValue("COPPER_INGOT") * 4L;
        if ("LIGHTNING_ROD".equals(name)) return exactResourceValue("COPPER_INGOT") * 3L;
        return 0L;
    }

    private long naturalValue(String name) {
        if (name.contains("_ORE")) return 140L;
        if (name.contains("STONE")) return 4L;
        if (name.contains("COBBLESTONE")) return 4L;
        if (name.contains("DEEPSLATE")) return 5L;
        if (name.contains("BLACKSTONE")) return 5L;
        if (name.contains("DIRT")) return 2L;
        if (name.contains("GRASS_BLOCK")) return 3L;
        if (name.contains("SAND")) return 3L;
        if (name.contains("GRAVEL")) return 3L;
        if (name.contains("NETHERRACK")) return 4L;
        if (name.contains("END_STONE")) return 6L;
        if (name.contains("WHEAT")) return 8L;
        if (name.contains("CARROT")) return 8L;
        if (name.contains("POTATO")) return 8L;
        if (name.contains("BEETROOT")) return 8L;
        if (name.contains("SEEDS")) return 2L;
        if (name.contains("STRING")) return 18L;
        if (name.contains("LEATHER")) return 45L;
        if (name.contains("RABBIT_HIDE")) return 12L;
        if (name.contains("FEATHER")) return 10L;
        if (name.contains("BONE")) return 12L;
        if (name.contains("SPIDER_EYE")) return 25L;
        if (name.contains("ROTTEN_FLESH")) return 10L;
        if (name.contains("ENDER_EYE")) return exactResourceValue("ENDER_PEARL") + exactResourceValue("BLAZE_ROD") / 2L;
        return 0L;
    }

    private long rareArtifactValue(String name) {
        if ("MACE".equals(name)) return exactResourceValue("HEAVY_CORE") + exactResourceValue("BREEZE_ROD");
        if ("RECOVERY_COMPASS".equals(name)) return exactResourceValue("ECHO_SHARD") * 8L + 200L;
        if ("BEACON".equals(name)) return exactResourceValue("NETHER_STAR") + compressedResourceValue("OBSIDIAN_BLOCK");
        if ("DRAGON_HEAD".equals(name)) return 50_000L;
        if ("SHULKER_BOX".equals(name) || name.endsWith("_SHULKER_BOX")) return 7_500L;
        if ("ENDER_CHEST".equals(name)) return 6_000L;
        return 0L;
    }

    private String defaultRankIcon(String rankId) {
        return RankProfiles.shopRankIcon(rankId);
    }

    private long defaultRankPrice(String rankId, int weight) {
        return RankProfiles.shopRankPrice(rankId, weight);
    }

    private long unitPrice(ItemStack item) {
        if (MaterialCompat.isAirLikeItem(item)) return 0L;
        String base = "items." + item.getType().name() + ".";
        if (!itemsCfg.getBoolean(base + "enabled", true)) return 0L;
        long price = itemsCfg.getLong(base + "sell-price", 0L);
        if (item.getType().getMaxDurability() > 0) {
            ItemMeta meta = item.getItemMeta();
            if (meta instanceof Damageable) {
                int max = item.getType().getMaxDurability();
                int damage = ((Damageable) meta).getDamage();
                double ratio = Math.max(0.02D, ((double) max - (double) damage) / (double) max);
                price = Math.max(1L, (long) Math.floor(price * ratio));
            }
        }
        return price;
    }

    private long totalPrice(Collection<ItemStack> items) {
        long total = 0L;
        for (ItemStack item : items) {
            if (MaterialCompat.isAirLikeItem(item)) continue;
            total += unitPrice(item) * item.getAmount();
        }
        return total;
    }

    private ItemStack named(Material material, String name, boolean glow, List<String> lore) {
        ItemStack item = new ItemStack(isGuiSafeMaterial(material) ? material : MaterialCompat.paper());
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return item;
        TextCompat.setDisplayName(meta, name);
        TextCompat.setLore(meta, lore);
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        GuiCompat.applyGlow(meta, glow);
        item.setItemMeta(meta);
        return item;
    }

    private Material materialOr(String configured, Material fallback) {
        Material matched = Material.matchMaterial(configured);
        if (matched == null) return fallback;
        return isGuiSafeMaterial(matched) ? matched : fallback;
    }

    private boolean isGuiSafeMaterial(Material material) {
        if (material == null || MaterialCompat.isAirLike(material)) return false;
        try {
            new ItemStack(material);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private String offlineName(UUID uuid, String fallback) {
        OfflinePlayer player = Bukkit.getOfflinePlayer(uuid);
        return player == null || player.getName() == null ? fallback : player.getName();
    }

    private ItemStack cursorItem(InventoryClickEvent event) {
        try {
            return event.getCursor();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private ItemStack selectedIconItem(Player player, InventoryClickEvent event) {
        ItemStack cursor = cursorItem(event);
        if (!MaterialCompat.isAirLikeItem(cursor)) return cursor;
        try {
            ItemStack mainHand = player.getInventory().getItemInMainHand();
            if (!MaterialCompat.isAirLikeItem(mainHand)) return mainHand;
        } catch (Throwable ignored) {
        }
        try {
            ItemStack legacyHand = player.getItemInHand();
            if (!MaterialCompat.isAirLikeItem(legacyHand)) return legacyHand;
        } catch (Throwable ignored) {
        }
        return null;
    }

    private void beginPriceEdit(Player player, PendingPriceEdit edit) {
        pendingPriceEdits.put(player.getUniqueId(), edit);
        player.closeInventory();
        Msg.send(player, "shop.price-chat-input", Legacy.map("target", edit.targetLabel));
    }

    private long parseCompactNumber(String raw) {
        if (raw == null) throw new IllegalArgumentException("empty");
        String value = raw.trim().toUpperCase(Locale.ROOT);
        if (value.isEmpty()) throw new IllegalArgumentException("empty");
        String[] suffixes = new String[]{"K", "M", "B", "T", "QA", "QI"};
        long[] multipliers = new long[]{1_000L, 1_000_000L, 1_000_000_000L, 1_000_000_000_000L, 1_000_000_000_000_000L, 1_000_000_000_000_000_000L};
        long multiplier = 1L;
        for (int i = 0; i < suffixes.length; i++) {
            if (value.endsWith(suffixes[i])) {
                multiplier = multipliers[i];
                value = value.substring(0, value.length() - suffixes[i].length()).trim();
                break;
            }
        }
        long number = Long.parseLong(value);
        return Math.multiplyExact(number, multiplier);
    }

    private void reopenPendingEditor(Player player, PendingPriceEdit edit) {
        if (edit.kind == PendingEditKind.ITEM) openItemAdmin(player, edit.page);
        else openRankAdmin(player);
    }

    private void openMain(Player player) {
        Inventory inv = TextCompat.createInventory(new MainHolder(), 27, GUI_SHOP);
        inv.setItem(11, named(MaterialCompat.hopper(), "&6Sell To System", false, Legacy.list("&7Use /shop sell", "&aOpen sell chest")));
        inv.setItem(13, named(MaterialCompat.paper(), "&bRank Shop", false, Legacy.list("&7Browse and buy ranks")));
        inv.setItem(15, named(HeadCompat.playerHeadMaterial(), "&eOffers", false, Legacy.list("&7Incoming player offers", "&aOpen offers")));
        inv.setItem(22, named(MaterialCompat.book(), "&dSell List", false, Legacy.list("&7Outgoing offers and reclaims")));
        if (Admins.hasAdmin(player)) inv.setItem(26, named(MaterialCompat.anvil(), "&cAdmin", false, Legacy.list("&7Edit prices and rank shop")));
        player.openInventory(inv);
    }

    private void openAdmin(Player player) {
        Inventory inv = TextCompat.createInventory(new AdminHolder(), 27, GUI_ADMIN);
        inv.setItem(11, named(MaterialCompat.book(), "&eItem Prices", false, Legacy.list("&7Edit item sell prices")));
        inv.setItem(15, named(MaterialCompat.paper(), "&bRank Shop", false, Legacy.list("&7Edit rank prices and icons")));
        inv.setItem(22, GuiCompat.backItem("&7Return to shop"));
        player.openInventory(inv);
    }

    private void openSystemSell(Player player) {
        SessionInventoryHolder holder = new SessionInventoryHolder(SessionType.SYSTEM_SELL, player.getUniqueId(), null, 0L);
        Inventory inv = TextCompat.createInventory(holder, 54, GUI_SYSTEM_SELL);
        holder.inventory = inv;
        refreshSessionFooter(holder);
        inv.setItem(53, GuiCompat.backItem("&7Return to shop"));
        activeSessions.put(player.getUniqueId(), holder);
        player.openInventory(inv);
    }

    private void openSystemConfirm(Player player, SessionInventoryHolder source) {
        long total = totalPrice(sessionItems(source.inventory));
        Inventory inv = TextCompat.createInventory(new ConfirmHolder(SessionType.SYSTEM_SELL_CONFIRM), 27, GUI_SYSTEM_CONFIRM);
        inv.setItem(11, named(MaterialCompat.emerald(), "&aConfirm Sale", total >= config.getLong("system-sell.min-total", 1L), Legacy.list("&7You will receive: &a" + NumberFormats.compact(total))));
        inv.setItem(13, named(MaterialCompat.paper(), "&eSale Total", false, Legacy.list("&7Items: &f" + countNonAir(sessionItems(source.inventory)), "&7Money: &a" + NumberFormats.compact(total))));
        inv.setItem(15, named(MaterialCompat.barrier(), "&cCancel", false, Legacy.list("&7Return to sell chest")));
        player.openInventory(inv);
    }

    private void openRankShop(Player player) {
        RankModule rankModule = rankModule();
        if (rankModule == null) {
            Msg.send(player, "general.rank-module-not-ready");
            return;
        }
        List<RankModule.RankDef> ranks = new ArrayList<RankModule.RankDef>(rankModule.getRanks());
        int size = Math.max(27, ((ranks.size() + 8) / 9) * 9 + 9);
        Inventory inv = TextCompat.createInventory(new RankShopHolder(false), size, GUI_RANKS);
        long balance = bankModule() == null ? 0L : bankModule().getBalance(player.getUniqueId());
        RankModule.RankDef current = rankModule.getPlayerRank(player.getUniqueId());
        int slot = 0;
        for (RankModule.RankDef rank : ranks) {
            String base = "ranks." + rank.id() + ".";
            Material icon = materialOr(ranksCfg.getString(base + "icon", defaultRankIcon(rank.id())), MaterialCompat.paper());
            long price = ranksCfg.getLong(base + "price", defaultRankPrice(rank.id(), rank.weight()));
            boolean enabled = ranksCfg.getBoolean(base + "enabled", !rank.isDefaultRank());
            boolean ownedOrLower = current != null && rank.weight() <= current.weight();
            boolean affordable = balance >= price;
            inv.setItem(slot++, named(icon, ranksCfg.getString(base + "display-name", rank.displayName()), enabled && affordable && !ownedOrLower, Legacy.list(
                    "&7Rank: &f" + rank.id(),
                    "&7Price: &6" + NumberFormats.compact(price),
                    enabled ? "&aAvailable" : "&cDisabled",
                    ownedOrLower ? "&7Already owned or lower tier" : (affordable ? "&aRight click: buy" : "&cNot enough money")
            )));
        }
        inv.setItem(size - 5, GuiCompat.backItem("&7Return to shop"));
        if (Admins.hasAdmin(player)) inv.setItem(size - 1, named(MaterialCompat.anvil(), "&cEdit Ranks", false, Legacy.list("&7Open rank admin")));
        player.openInventory(inv);
    }

    private void openRankAdmin(Player player) {
        RankModule rankModule = rankModule();
        if (rankModule == null) return;
        List<RankModule.RankDef> ranks = new ArrayList<RankModule.RankDef>(rankModule.getRanks());
        int size = Math.max(27, ((ranks.size() + 8) / 9) * 9 + 9);
        Inventory inv = TextCompat.createInventory(new RankShopHolder(true), size, GUI_ADMIN_RANKS);
        int slot = 0;
        for (RankModule.RankDef rank : ranks) {
            String base = "ranks." + rank.id() + ".";
            Material icon = materialOr(ranksCfg.getString(base + "icon", defaultRankIcon(rank.id())), MaterialCompat.paper());
            boolean enabled = ranksCfg.getBoolean(base + "enabled", !rank.isDefaultRank());
            inv.setItem(slot++, named(icon, ranksCfg.getString(base + "display-name", rank.displayName()), enabled, Legacy.list(
                    "&7Price: &6" + NumberFormats.compact(ranksCfg.getLong(base + "price", defaultRankPrice(rank.id(), rank.weight()))),
                    enabled ? "&aEnabled" : "&cDisabled",
                    "&aRight click with item on cursor: change icon",
                    "&eShift+Right: enable/disable",
                    "&6Left click: set price in chat"
            )));
        }
        inv.setItem(size - 5, GuiCompat.backItem("&7Return to admin"));
        player.openInventory(inv);
    }

    private void openItemAdmin(Player player, int page) {
        List<String> ids = itemIds();
        int safePage = Math.max(1, page);
        int perPage = 45;
        int start = (safePage - 1) * perPage;
        int end = Math.min(ids.size(), start + perPage);
        Inventory inv = TextCompat.createInventory(new ItemAdminHolder(safePage), 54, GUI_ADMIN_ITEMS + " " + safePage);
        int slot = 0;
        for (String id : ids.subList(Math.min(start, ids.size()), end)) {
            String base = "items." + id + ".";
            Material material = materialOr(itemsCfg.getString(base + "material", id), MaterialCompat.paper());
            boolean enabled = itemsCfg.getBoolean(base + "enabled", true);
            inv.setItem(slot++, named(material, "&e" + id, enabled, Legacy.list(
                    "&7Sell price: &a" + NumberFormats.compact(itemsCfg.getLong(base + "sell-price", 0L)),
                    enabled ? "&aEnabled" : "&cDisabled",
                    "&aRight click with item on cursor: change icon",
                    "&eShift+Right: enable/disable",
                    "&6Left click: set price in chat"
            )));
        }
        if (safePage > 1) inv.setItem(45, named(MaterialCompat.arrow(), "&ePrevious", false, Legacy.list()));
        if (end < ids.size()) inv.setItem(53, named(MaterialCompat.arrow(), "&eNext", false, Legacy.list()));
        inv.setItem(49, GuiCompat.backItem("&7Return to admin"));
        player.openInventory(inv);
    }

    private void openPlayerSell(Player player, UUID target, String targetName, long price) {
        SessionInventoryHolder holder = new SessionInventoryHolder(SessionType.PLAYER_SELL, player.getUniqueId(), target, price);
        Inventory inv = TextCompat.createInventory(holder, 54, GUI_PLAYER_SELL);
        holder.inventory = inv;
        refreshSessionFooter(holder);
        inv.setItem(53, GuiCompat.backItem("&7Close and return items"));
        activeSessions.put(player.getUniqueId(), holder);
        player.openInventory(inv);
    }

    private void openPlayerSellConfirm(Player player, SessionInventoryHolder source, String targetName) {
        Inventory inv = TextCompat.createInventory(new ConfirmHolder(SessionType.PLAYER_SELL_CONFIRM), 27, GUI_PLAYER_SELL_CONFIRM);
        inv.setItem(11, named(MaterialCompat.emerald(), "&aConfirm Offer", true, Legacy.list("&7Buyer: &f" + targetName, "&7Price: &6" + NumberFormats.compact(source.price))));
        inv.setItem(13, named(MaterialCompat.paper(), "&eOffer Summary", false, Legacy.list("&7Items: &f" + countNonAir(sessionItems(source.inventory)), "&7Price: &6" + NumberFormats.compact(source.price))));
        inv.setItem(15, named(MaterialCompat.barrier(), "&cCancel", false, Legacy.list("&7Return to offer chest")));
        player.openInventory(inv);
    }

    private void openIncomingOffers(Player player) {
        List<OfferData> offers = incomingOffers(player.getUniqueId());
        int size = Math.max(27, ((offers.size() + 8) / 9) * 9 + 9);
        Inventory inv = TextCompat.createInventory(new OffersHolder(false), size, GUI_OFFERS);
        int slot = 0;
        for (OfferData offer : offers) {
            ItemStack head = HeadCompat.createPlayerHeadItem(offer.sellerName, offer.seller);
            ItemMeta meta = head.getItemMeta();
            if (meta != null) {
                TextCompat.setDisplayName(meta, "&e" + offer.sellerName);
                TextCompat.setLore(meta, Legacy.list("&7Price: &6" + NumberFormats.compact(offer.price), "&7Items: &f" + countNonAir(offer.items), "&aRight click: open"));
                head.setItemMeta(meta);
            }
            inv.setItem(slot++, head);
        }
        inv.setItem(size - 5, GuiCompat.backItem("&7Return to shop"));
        player.openInventory(inv);
    }

    private void openOfferView(Player player, OfferData offer) {
        Inventory inv = TextCompat.createInventory(new OfferViewHolder(offer.id), 54, GUI_OFFER_PREFIX + offer.sellerName);
        int slot = 0;
        for (ItemStack item : offer.items) {
            if (slot >= 45) break;
            inv.setItem(slot++, item);
        }
        inv.setItem(49, named(MaterialCompat.emerald(), "&aAccept", true, Legacy.list("&7Pay: &6" + NumberFormats.compact(offer.price))));
        inv.setItem(53, named(MaterialCompat.barrier(), "&cReject", false, Legacy.list("&7Reject and return items")));
        inv.setItem(45, GuiCompat.backItem("&7Return to offers"));
        player.openInventory(inv);
    }

    private void openSellList(Player player) {
        Inventory inv = TextCompat.createInventory(new SellListHolder(), 27, GUI_SELL_LIST);
        inv.setItem(11, named(MaterialCompat.paper(), "&eOutgoing Offers", false, Legacy.list("&7Pending offers you can cancel")));
        inv.setItem(15, named(MaterialCompat.chest(), "&aReclaims", false, Legacy.list("&7Returned items waiting for you")));
        inv.setItem(22, GuiCompat.backItem("&7Return to shop"));
        player.openInventory(inv);
    }

    private void openOutgoingOffers(Player player) {
        List<OfferData> offers = outgoingOffers(player.getUniqueId());
        int size = Math.max(27, ((offers.size() + 8) / 9) * 9 + 9);
        Inventory inv = TextCompat.createInventory(new OffersHolder(true), size, GUI_OUTGOING);
        int slot = 0;
        for (OfferData offer : offers) {
            ItemStack head = HeadCompat.createPlayerHeadItem(offer.targetName, offer.target);
            ItemMeta meta = head.getItemMeta();
            if (meta != null) {
                TextCompat.setDisplayName(meta, "&e" + offer.targetName);
                TextCompat.setLore(meta, Legacy.list("&7Price: &6" + NumberFormats.compact(offer.price), "&7Status: &f" + offer.status, "&cLeft click: cancel"));
                head.setItemMeta(meta);
            }
            inv.setItem(slot++, head);
        }
        inv.setItem(size - 5, GuiCompat.backItem("&7Return to sell list"));
        player.openInventory(inv);
    }

    private void openReclaims(Player player) {
        List<ReclaimData> reclaims = getReclaims(player.getUniqueId());
        int size = Math.max(27, ((reclaims.size() + 8) / 9) * 9 + 9);
        Inventory inv = TextCompat.createInventory(new ReclaimsHolder(), size, GUI_RECLAIMS);
        int slot = 0;
        for (ReclaimData reclaim : reclaims) {
            ItemStack icon = reclaim.items.isEmpty() ? new ItemStack(MaterialCompat.chest()) : reclaim.items.get(0).clone();
            ItemMeta meta = icon.getItemMeta();
            if (meta != null) {
                TextCompat.setDisplayName(meta, "&a" + reclaim.reason);
                TextCompat.setLore(meta, Legacy.list("&7Items: &f" + countNonAir(reclaim.items), "&aRight click: reclaim"));
                icon.setItemMeta(meta);
            }
            inv.setItem(slot++, icon);
        }
        inv.setItem(size - 5, GuiCompat.backItem("&7Return to sell list"));
        player.openInventory(inv);
    }

    private void fillBottomControls(Inventory inv, String line1, String line2, String line3) {
        for (int i = 45; i < 54; i++) inv.setItem(i, named(MaterialCompat.blackPane(), "&8", false, Legacy.list()));
        inv.setItem(46, named(MaterialCompat.paper(), "&eInfo", false, Legacy.list(line1, line2, line3)));
    }

    private void refreshSessionFooter(SessionInventoryHolder holder) {
        if (holder == null || holder.inventory == null) return;
        Inventory inv = holder.inventory;
        long total = totalPrice(sessionItems(inv));
        if (holder.type == SessionType.SYSTEM_SELL) {
            fillBottomControls(inv,
                    "&7Place items in the top 45 slots",
                    "&7Current total: &a" + NumberFormats.compact(total),
                    "&aRight click sell button to continue");
            inv.setItem(49, named(MaterialCompat.emerald(), "&aSell Items", total > 0L, Legacy.list(
                    "&7Current total: &a" + NumberFormats.compact(total),
                    total > 0L ? "&aReady to continue" : "&cPut items first"
            )));
            return;
        }
        String targetName = offlineName(holder.target, "Player");
        fillBottomControls(inv,
                "&7Selling to: &f" + targetName,
                "&7Offer price: &6" + NumberFormats.compact(holder.price),
                "&7Items in offer: &f" + countNonAir(sessionItems(inv)));
        inv.setItem(49, named(MaterialCompat.emerald(), "&aCreate Offer", countNonAir(sessionItems(inv)) > 0, Legacy.list(
                "&7Target: &f" + targetName,
                "&7Price: &6" + NumberFormats.compact(holder.price),
                "&7Items: &f" + countNonAir(sessionItems(inv))
        )));
    }

    private List<ItemStack> sessionItems(Inventory inventory) {
        List<ItemStack> out = new ArrayList<ItemStack>();
        for (int i = 0; i < 45; i++) {
            ItemStack item = inventory.getItem(i);
            if (!MaterialCompat.isAirLikeItem(item)) out.add(item.clone());
        }
        return out;
    }

    private int countNonAir(Collection<ItemStack> items) {
        int total = 0;
        for (ItemStack item : items) {
            if (!MaterialCompat.isAirLikeItem(item)) total += item.getAmount();
        }
        return total;
    }

    private void clearSessionItems(Inventory inventory) {
        for (int i = 0; i < 45; i++) inventory.setItem(i, null);
    }

    private void returnItems(Player player, List<ItemStack> items, String reason) {
        if (player == null || items.isEmpty()) return;
        Map<Integer, ItemStack> overflow = player.getInventory().addItem(items.toArray(new ItemStack[0]));
        if (!overflow.isEmpty()) {
            addReclaim(player.getUniqueId(), reason, new ArrayList<ItemStack>(overflow.values()));
            Msg.send(player, "shop.items-restored");
        }
    }

    private void addReclaim(UUID uuid, String reason, List<ItemStack> items) {
        String id = UUID.randomUUID().toString();
        String base = "players." + uuid + ".entries." + id + ".";
        reclaimsCfg.set(base + "reason", reason);
        reclaimsCfg.set(base + "items", items);
        reclaimsStore.queueSave(reclaimsCfg);
    }

    private List<ReclaimData> getReclaims(UUID uuid) {
        List<ReclaimData> out = new ArrayList<ReclaimData>();
        ConfigurationSection section = reclaimsCfg.getConfigurationSection("players." + uuid + ".entries");
        if (section == null) return out;
        for (String id : section.getKeys(false)) {
            List<ItemStack> items = new ArrayList<ItemStack>();
            for (Object obj : reclaimsCfg.getList("players." + uuid + ".entries." + id + ".items", Collections.emptyList())) {
                if (obj instanceof ItemStack) items.add((ItemStack) obj);
            }
            out.add(new ReclaimData(id, reclaimsCfg.getString("players." + uuid + ".entries." + id + ".reason", "Reclaim"), items));
        }
        return out;
    }

    private void removeReclaim(UUID uuid, String id) {
        reclaimsCfg.set("players." + uuid + ".entries." + id, null);
        reclaimsStore.queueSave(reclaimsCfg);
    }

    private void createOffer(Player seller, UUID target, String targetName, long price, List<ItemStack> items) {
        String id = UUID.randomUUID().toString();
        String base = "offers." + id + ".";
        offersCfg.set(base + "seller", seller.getUniqueId().toString());
        offersCfg.set(base + "seller-name", seller.getName());
        offersCfg.set(base + "target", target.toString());
        offersCfg.set(base + "target-name", targetName);
        offersCfg.set(base + "price", price);
        offersCfg.set(base + "status", "pending");
        offersCfg.set(base + "created-at", System.currentTimeMillis());
        offersCfg.set(base + "items", items);
        offersStore.queueSave(offersCfg);
    }

    private OfferData offer(String id) {
        String base = "offers." + id + ".";
        if (!offersCfg.contains(base + "seller")) return null;
        List<ItemStack> items = new ArrayList<ItemStack>();
        for (Object obj : offersCfg.getList(base + "items", Collections.emptyList())) {
            if (obj instanceof ItemStack) items.add((ItemStack) obj);
        }
        return new OfferData(
                id,
                UUID.fromString(offersCfg.getString(base + "seller")),
                offersCfg.getString(base + "seller-name", "Unknown"),
                UUID.fromString(offersCfg.getString(base + "target")),
                offersCfg.getString(base + "target-name", "Unknown"),
                offersCfg.getLong(base + "price", 0L),
                offersCfg.getString(base + "status", "pending"),
                items
        );
    }

    private List<OfferData> incomingOffers(UUID target) {
        return allOffers().stream()
                .filter(offer -> offer.target.equals(target))
                .filter(offer -> "pending".equalsIgnoreCase(offer.status))
                .collect(Collectors.toList());
    }

    private List<OfferData> outgoingOffers(UUID seller) {
        return allOffers().stream()
                .filter(offer -> offer.seller.equals(seller))
                .filter(offer -> "pending".equalsIgnoreCase(offer.status))
                .collect(Collectors.toList());
    }

    private List<OfferData> allOffers() {
        List<OfferData> out = new ArrayList<OfferData>();
        ConfigurationSection section = offersCfg.getConfigurationSection("offers");
        if (section == null) return out;
        for (String id : section.getKeys(false)) {
            OfferData offer = offer(id);
            if (offer != null) out.add(offer);
        }
        return out;
    }

    private void setOfferStatus(String id, String status) {
        offersCfg.set("offers." + id + ".status", status);
        offersStore.queueSave(offersCfg);
    }

    private List<String> itemIds() {
        ConfigurationSection section = itemsCfg.getConfigurationSection("items");
        if (section == null) return new ArrayList<String>();
        List<String> ids = new ArrayList<String>(section.getKeys(false));
        Collections.sort(ids);
        return ids;
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player)) return;
        Player player = (Player) event.getWhoClicked();
        Inventory top = event.getView().getTopInventory();
        InventoryHolder holder = top == null ? null : top.getHolder();

        if (holder instanceof MainHolder) {
            event.setCancelled(true);
            if (event.getSlot() == 11) openSystemSell(player);
            else if (event.getSlot() == 13) openRankShop(player);
            else if (event.getSlot() == 15) openIncomingOffers(player);
            else if (event.getSlot() == 22) openSellList(player);
            else if (event.getSlot() == 26 && Admins.hasAdmin(player)) openAdmin(player);
            return;
        }

        if (holder instanceof AdminHolder) {
            event.setCancelled(true);
            if (event.getSlot() == 11) openItemAdmin(player, 1);
            else if (event.getSlot() == 15) openRankAdmin(player);
            else if (event.getSlot() == 22) openMain(player);
            return;
        }

        if (holder instanceof SessionInventoryHolder) {
            SessionInventoryHolder session = (SessionInventoryHolder) holder;
            if (event.getRawSlot() >= 45 && event.getRawSlot() < 54) event.setCancelled(true);
            if (event.getRawSlot() == 49) {
                event.setCancelled(true);
                if (countNonAir(sessionItems(session.inventory)) <= 0) {
                    Msg.send(player, "shop.no-items");
                    return;
                }
                session.suppressCloseReturn = true;
                if (session.type == SessionType.SYSTEM_SELL) openSystemConfirm(player, session);
                else if (session.type == SessionType.PLAYER_SELL) openPlayerSellConfirm(player, session, offlineName(session.target, "Player"));
            } else if (event.getRawSlot() == 53) {
                event.setCancelled(true);
                closeAndReturn(player, session, "Cancelled offer");
                openMain(player);
            } else {
                Bukkit.getScheduler().runTask(plugin, () -> refreshSessionFooter(session));
            }
            return;
        }

        if (holder instanceof ConfirmHolder) {
            event.setCancelled(true);
            ConfirmHolder confirm = (ConfirmHolder) holder;
            SessionInventoryHolder source = activeSessions.get(player.getUniqueId());
            if (source == null) {
                player.closeInventory();
                return;
            }
            if (event.getSlot() == 11) {
                if (confirm.type == SessionType.SYSTEM_SELL_CONFIRM) {
                    long total = totalPrice(sessionItems(source.inventory));
                    if (total < config.getLong("system-sell.min-total", 1L)) {
                        Msg.send(player, "shop.total-too-low");
                        return;
                    }
                    clearSessionItems(source.inventory);
                    activeSessions.remove(player.getUniqueId());
                    player.closeInventory();
                    BankModule bank = bankModule();
                    if (bank != null) bank.addBalance(player.getUniqueId(), total);
                    Msg.send(player, "shop.system-sale-complete", Legacy.map("amount", NumberFormats.compact(total)));
                } else if (confirm.type == SessionType.PLAYER_SELL_CONFIRM) {
                    if (source.price < config.getLong("player-sell.min-price", 1L)) {
                        Msg.send(player, "shop.invalid-price");
                        return;
                    }
                    createOffer(player, source.target, offlineName(source.target, "Player"), source.price, sessionItems(source.inventory));
                    clearSessionItems(source.inventory);
                    activeSessions.remove(player.getUniqueId());
                    player.closeInventory();
                    Msg.send(player, "shop.offer-sent", Legacy.map("player", offlineName(source.target, "Player"), "amount", NumberFormats.compact(source.price)));
                    TextCompat.sendClickableLine(player, null, YJCorePlugin.get().lang().tr(player, "shop.open-sell-list"), "/sell list");
                    Player target = Bukkit.getPlayer(source.target);
                    if (target != null) {
                        Msg.send(target, "shop.offer-received", Legacy.map("player", player.getName(), "amount", NumberFormats.compact(source.price)));
                        TextCompat.sendClickablePair(
                                target,
                                null,
                                YJCorePlugin.get().lang().tr(target, "shop.open-offers"),
                                "/shop offers",
                                YJCorePlugin.get().lang().tr(target, "shop.dismiss-offer"),
                                "/shop offers"
                        );
                    }
                }
            } else if (event.getSlot() == 15) {
                source.suppressCloseReturn = true;
                player.openInventory(source.inventory);
                Bukkit.getScheduler().runTask(plugin, () -> refreshSessionFooter(source));
            }
            return;
        }

        if (holder instanceof RankShopHolder) {
            event.setCancelled(true);
            RankShopHolder rankHolder = (RankShopHolder) holder;
            RankModule rankModule = rankModule();
            if (rankModule == null) return;
            List<RankModule.RankDef> ranks = new ArrayList<RankModule.RankDef>(rankModule.getRanks());
            int backSlot = top.getSize() - 5;
            int adminSlot = top.getSize() - 1;
            if (event.getSlot() == backSlot) {
                if (rankHolder.admin) openAdmin(player);
                else openMain(player);
                return;
            }
            if (!rankHolder.admin && event.getSlot() == adminSlot && Admins.hasAdmin(player)) {
                openRankAdmin(player);
                return;
            }
            if (event.getSlot() < 0 || event.getSlot() >= ranks.size()) return;

            RankModule.RankDef rank = ranks.get(event.getSlot());
            String base = "ranks." + rank.id() + ".";
            if (rankHolder.admin) {
                if (event.isShiftClick() && event.isRightClick()) {
                    boolean enabled = !ranksCfg.getBoolean(base + "enabled", !rank.isDefaultRank());
                    ranksCfg.set(base + "enabled", enabled);
                    ConfigFiles.save(ranksCfg, ranksFile);
                    if (enabled) ActionMessages.enabled(player, "rank shop for " + rank.id());
                    else ActionMessages.disabled(player, "rank shop for " + rank.id());
                    openRankAdmin(player);
                    return;
                }
                if (event.isRightClick()) {
                    ItemStack selected = selectedIconItem(player, event);
                    if (MaterialCompat.isAirLikeItem(selected)) {
                        Msg.send(player, "shop.icon-cursor-required");
                    } else {
                        ranksCfg.set(base + "icon", selected.getType().name());
                        ConfigFiles.save(ranksCfg, ranksFile);
                        ActionMessages.selected(player, "rank icon for " + rank.id());
                    }
                    openRankAdmin(player);
                    return;
                }
                if (event.isLeftClick()) {
                    beginPriceEdit(player, PendingPriceEdit.rank(rank.id()));
                    return;
                }
            }

            if (!ranksCfg.getBoolean(base + "enabled", !rank.isDefaultRank())) {
                Msg.send(player, "shop.rank-disabled");
                return;
            }
            RankModule.RankDef current = rankModule.getPlayerRank(player.getUniqueId());
            if (current != null && rank.weight() <= current.weight()) {
                Msg.send(player, "shop.rank-owned");
                return;
            }
            long price = ranksCfg.getLong(base + "price", defaultRankPrice(rank.id(), rank.weight()));
            BankModule bank = bankModule();
            if (bank == null || !bank.removeBalance(player.getUniqueId(), price)) {
                Msg.send(player, "shop.not-enough-money");
                return;
            }
            rankModule.setPlayerRank(player.getUniqueId(), player.getName(), rank.id());
            Msg.send(player, "shop.rank-bought", Legacy.map("rank", rank.id(), "amount", NumberFormats.compact(price)));
            openRankShop(player);
            return;
        }

        if (holder instanceof ItemAdminHolder) {
            event.setCancelled(true);
            ItemAdminHolder itemHolder = (ItemAdminHolder) holder;
            List<String> ids = itemIds();
            int start = (itemHolder.page - 1) * 45;
            int end = Math.min(ids.size(), start + 45);
            if (event.getSlot() == 45 && itemHolder.page > 1) {
                openItemAdmin(player, itemHolder.page - 1);
                return;
            }
            if (event.getSlot() == 53 && end < ids.size()) {
                openItemAdmin(player, itemHolder.page + 1);
                return;
            }
            if (event.getSlot() == 49) {
                openAdmin(player);
                return;
            }
            if (event.getSlot() < 0 || event.getSlot() >= end - start) return;

            String id = ids.get(start + event.getSlot());
            String base = "items." + id + ".";
            if (event.isShiftClick() && event.isRightClick()) {
                boolean enabled = !itemsCfg.getBoolean(base + "enabled", true);
                itemsCfg.set(base + "enabled", enabled);
                ConfigFiles.save(itemsCfg, itemsFile);
                if (enabled) ActionMessages.enabled(player, "item selling for " + id);
                else ActionMessages.disabled(player, "item selling for " + id);
                openItemAdmin(player, itemHolder.page);
                return;
            }
            if (event.isRightClick()) {
                ItemStack selected = selectedIconItem(player, event);
                if (MaterialCompat.isAirLikeItem(selected)) {
                    Msg.send(player, "shop.icon-cursor-required");
                } else {
                    itemsCfg.set(base + "material", selected.getType().name());
                    ConfigFiles.save(itemsCfg, itemsFile);
                    ActionMessages.selected(player, "shop item icon for " + id);
                }
                openItemAdmin(player, itemHolder.page);
                return;
            }
            if (event.isLeftClick()) {
                beginPriceEdit(player, PendingPriceEdit.item(id, itemHolder.page));
                return;
            }
        }

        if (holder instanceof OffersHolder) {
            event.setCancelled(true);
            OffersHolder offersHolder = (OffersHolder) holder;
            if (event.getSlot() == top.getSize() - 5) {
                if (offersHolder.outgoing) openSellList(player);
                else openMain(player);
                return;
            }
            List<OfferData> offers = offersHolder.outgoing ? outgoingOffers(player.getUniqueId()) : incomingOffers(player.getUniqueId());
            if (event.getSlot() < 0 || event.getSlot() >= offers.size()) return;
            OfferData offer = offers.get(event.getSlot());
            if (offersHolder.outgoing) {
                addReclaim(player.getUniqueId(), "Cancelled outgoing offer", offer.items);
                setOfferStatus(offer.id, "cancelled");
                Msg.send(player, "shop.offer-cancelled", Legacy.map("player", offer.targetName));
                openOutgoingOffers(player);
            } else {
                openOfferView(player, offer);
            }
            return;
        }

        if (holder instanceof OfferViewHolder) {
            event.setCancelled(true);
            OfferData offer = offer(((OfferViewHolder) holder).offerId);
            if (offer == null) {
                player.closeInventory();
                return;
            }
            if (event.getSlot() == 45) {
                openIncomingOffers(player);
                return;
            }
            if (event.getSlot() == 53) {
                setOfferStatus(offer.id, "rejected");
                addReclaim(offer.seller, "Rejected offer to " + offer.targetName, offer.items);
                Player seller = Bukkit.getPlayer(offer.seller);
                if (seller != null) Msg.send(seller, "shop.offer-rejected-seller", Legacy.map("player", offer.targetName));
                Msg.send(player, "shop.offer-rejected-buyer", Legacy.map("player", offer.sellerName));
                openIncomingOffers(player);
                return;
            }
            if (event.getSlot() == 49) {
                BankModule bank = bankModule();
                if (bank == null || !bank.removeBalance(player.getUniqueId(), offer.price)) {
                    Msg.send(player, "shop.not-enough-money");
                    return;
                }
                bank.addBalance(offer.seller, offer.price);
                Map<Integer, ItemStack> overflow = player.getInventory().addItem(offer.items.toArray(new ItemStack[0]));
                if (!overflow.isEmpty()) addReclaim(player.getUniqueId(), "Overflow from accepted offer", new ArrayList<ItemStack>(overflow.values()));
                setOfferStatus(offer.id, "completed");
                Player seller = Bukkit.getPlayer(offer.seller);
                if (seller != null) Msg.send(seller, "shop.offer-accepted-seller", Legacy.map("player", offer.targetName, "amount", NumberFormats.compact(offer.price)));
                Msg.send(player, "shop.offer-accepted-buyer", Legacy.map("player", offer.sellerName, "amount", NumberFormats.compact(offer.price)));
                openIncomingOffers(player);
            }
            return;
        }

        if (holder instanceof SellListHolder) {
            event.setCancelled(true);
            if (event.getSlot() == 11) openOutgoingOffers(player);
            else if (event.getSlot() == 15) openReclaims(player);
            else if (event.getSlot() == 22) openMain(player);
            return;
        }

        if (holder instanceof ReclaimsHolder) {
            event.setCancelled(true);
            if (event.getSlot() == top.getSize() - 5) {
                openSellList(player);
                return;
            }
            List<ReclaimData> reclaims = getReclaims(player.getUniqueId());
            if (event.getSlot() < 0 || event.getSlot() >= reclaims.size()) return;
            ReclaimData reclaim = reclaims.get(event.getSlot());
            Map<Integer, ItemStack> overflow = player.getInventory().addItem(reclaim.items.toArray(new ItemStack[0]));
            if (overflow.isEmpty()) {
                removeReclaim(player.getUniqueId(), reclaim.id);
                Msg.send(player, "shop.reclaim-complete");
            } else {
                reclaimsCfg.set("players." + player.getUniqueId() + ".entries." + reclaim.id + ".items", new ArrayList<ItemStack>(overflow.values()));
                reclaimsStore.queueSave(reclaimsCfg);
                Msg.send(player, "shop.reclaim-overflow");
            }
            openReclaims(player);
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        InventoryHolder holder = event.getView().getTopInventory().getHolder();
        if (holder instanceof SessionInventoryHolder) {
            SessionInventoryHolder session = (SessionInventoryHolder) holder;
            for (int raw : event.getRawSlots()) {
                if (raw >= 45 && raw < 54) {
                    event.setCancelled(true);
                    return;
                }
            }
            Bukkit.getScheduler().runTask(plugin, () -> refreshSessionFooter(session));
            return;
        }
        if (holder instanceof MainHolder
                || holder instanceof AdminHolder
                || holder instanceof ConfirmHolder
                || holder instanceof RankShopHolder
                || holder instanceof ItemAdminHolder
                || holder instanceof OffersHolder
                || holder instanceof OfferViewHolder
                || holder instanceof SellListHolder
                || holder instanceof ReclaimsHolder) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player)) return;
        InventoryHolder holder = event.getView().getTopInventory().getHolder();
        if (holder instanceof SessionInventoryHolder) {
            SessionInventoryHolder session = (SessionInventoryHolder) holder;
            if (session.suppressCloseReturn) {
                session.suppressCloseReturn = false;
                return;
            }
            if (activeSessions.remove(session.owner) != null) {
                returnItems((Player) event.getPlayer(), sessionItems(event.getInventory()), "Closed " + session.type.name().toLowerCase(Locale.ROOT));
                clearSessionItems(event.getInventory());
            }
        }
    }

    @EventHandler
    public void onPriceChat(AsyncPlayerChatEvent event) {
        PendingPriceEdit edit = pendingPriceEdits.remove(event.getPlayer().getUniqueId());
        if (edit == null) return;
        event.setCancelled(true);
        String message = event.getMessage();
        if ("cancel".equalsIgnoreCase(message)) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                Msg.send(event.getPlayer(), "general.command-cancelled");
                reopenPendingEditor(event.getPlayer(), edit);
            });
            return;
        }
        try {
            long value = parseCompactNumber(message);
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (edit.kind == PendingEditKind.ITEM) {
                    itemsCfg.set("items." + edit.targetId + ".sell-price", value);
                    ConfigFiles.save(itemsCfg, itemsFile);
                    ActionMessages.saved(event.getPlayer(), "item price for " + edit.targetId);
                    openItemAdmin(event.getPlayer(), edit.page);
                } else {
                    ranksCfg.set("ranks." + edit.targetId + ".price", value);
                    ConfigFiles.save(ranksCfg, ranksFile);
                    ActionMessages.saved(event.getPlayer(), "rank price for " + edit.targetId);
                    openRankAdmin(event.getPlayer());
                }
            });
        } catch (Exception ignored) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                Msg.send(event.getPlayer(), "shop.invalid-compact-number");
                reopenPendingEditor(event.getPlayer(), edit);
            });
        }
    }

    private void closeAndReturn(Player player, SessionInventoryHolder session, String reason) {
        activeSessions.remove(player.getUniqueId());
        returnItems(player, sessionItems(session.inventory), reason);
        clearSessionItems(session.inventory);
        player.closeInventory();
    }

    private final class ShopCommand implements TabExecutor {
        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!(sender instanceof Player)) {
                Msg.send(sender, "general.players-only");
                return true;
            }
            Player player = (Player) sender;

            if ("sell".equalsIgnoreCase(label)) {
                if (args.length == 0 || "list".equalsIgnoreCase(args[0])) {
                    openSellList(player);
                    return true;
                }
                if (args.length < 2) {
                    Msg.send(player, "shop.sell-usage");
                    return true;
                }
                if (!config.getBoolean("player-sell.enabled", true)) {
                    Msg.send(player, "shop.player-sell-disabled");
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[0]);
                if (target == null) {
                    Msg.send(player, "general.player-not-found");
                    return true;
                }
                long price;
                try {
                    price = parseCompactNumber(args[1]);
                } catch (Exception ex) {
                    Msg.send(player, "shop.invalid-compact-number");
                    return true;
                }
                if (price < config.getLong("player-sell.min-price", 1L)) {
                    Msg.send(player, "shop.invalid-price");
                    return true;
                }
                openPlayerSell(player, target.getUniqueId(), target.getName(), price);
                return true;
            }

            if (args.length == 0) {
                if (!Admins.hasAdmin(player)) {
                    Msg.send(player, "general.no-permission");
                    return true;
                }
                openMain(player);
                return true;
            }
            if ("sell".equalsIgnoreCase(args[0])) {
                if (!config.getBoolean("system-sell.enabled", true)) {
                    Msg.send(player, "shop.system-sell-disabled");
                    return true;
                }
                openSystemSell(player);
                return true;
            }
            if ("rank".equalsIgnoreCase(args[0])) {
                if (!config.getBoolean("rank-shop.enabled", true)) {
                    Msg.send(player, "shop.rank-disabled");
                    return true;
                }
                openRankShop(player);
                return true;
            }
            if ("offers".equalsIgnoreCase(args[0])) {
                openIncomingOffers(player);
                return true;
            }
            if ("admin".equalsIgnoreCase(args[0]) && Admins.hasAdmin(player)) {
                openAdmin(player);
                return true;
            }
            if (!Admins.hasAdmin(player)) {
                Msg.send(player, "general.no-permission");
                return true;
            }
            openMain(player);
            return true;
        }

        @Override
        public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
            if ("sell".equalsIgnoreCase(alias)) {
                if (args.length == 1) {
                    List<String> out = Bukkit.getOnlinePlayers().stream().map(Player::getName).sorted().collect(Collectors.toList());
                    out.add("list");
                    return out.stream().filter(value -> value.toLowerCase(Locale.ROOT).startsWith(args[0].toLowerCase(Locale.ROOT))).collect(Collectors.toList());
                }
                return Collections.emptyList();
            }
            if (args.length == 1) {
                List<String> out = new ArrayList<String>(Arrays.asList("sell", "rank", "offers"));
                if (Admins.hasAdmin(sender)) out.add("admin");
                return out.stream().filter(value -> value.startsWith(args[0].toLowerCase(Locale.ROOT))).collect(Collectors.toList());
            }
            return Collections.emptyList();
        }
    }

    private enum SessionType {
        SYSTEM_SELL,
        SYSTEM_SELL_CONFIRM,
        PLAYER_SELL,
        PLAYER_SELL_CONFIRM
    }

    private enum PendingEditKind {
        ITEM,
        RANK
    }

    private static final class MainHolder implements InventoryHolder {
        @Override public Inventory getInventory() { return null; }
    }

    private static final class AdminHolder implements InventoryHolder {
        @Override public Inventory getInventory() { return null; }
    }

    private static final class RankShopHolder implements InventoryHolder {
        private final boolean admin;
        private RankShopHolder(boolean admin) { this.admin = admin; }
        @Override public Inventory getInventory() { return null; }
    }

    private static final class ItemAdminHolder implements InventoryHolder {
        private final int page;
        private ItemAdminHolder(int page) { this.page = page; }
        @Override public Inventory getInventory() { return null; }
    }

    private static final class SessionInventoryHolder implements InventoryHolder {
        private final SessionType type;
        private final UUID owner;
        private final UUID target;
        private final long price;
        private Inventory inventory;
        private boolean suppressCloseReturn;

        private SessionInventoryHolder(SessionType type, UUID owner, UUID target, long price) {
            this.type = type;
            this.owner = owner;
            this.target = target;
            this.price = price;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private static final class ConfirmHolder implements InventoryHolder {
        private final SessionType type;
        private ConfirmHolder(SessionType type) { this.type = type; }
        @Override public Inventory getInventory() { return null; }
    }

    private static final class OffersHolder implements InventoryHolder {
        private final boolean outgoing;
        private OffersHolder(boolean outgoing) { this.outgoing = outgoing; }
        @Override public Inventory getInventory() { return null; }
    }

    private static final class OfferViewHolder implements InventoryHolder {
        private final String offerId;
        private OfferViewHolder(String offerId) { this.offerId = offerId; }
        @Override public Inventory getInventory() { return null; }
    }

    private static final class SellListHolder implements InventoryHolder {
        @Override public Inventory getInventory() { return null; }
    }

    private static final class ReclaimsHolder implements InventoryHolder {
        @Override public Inventory getInventory() { return null; }
    }

    private static final class PendingPriceEdit {
        private final PendingEditKind kind;
        private final String targetId;
        private final String targetLabel;
        private final int page;

        private PendingPriceEdit(PendingEditKind kind, String targetId, String targetLabel, int page) {
            this.kind = kind;
            this.targetId = targetId;
            this.targetLabel = targetLabel;
            this.page = page;
        }

        private static PendingPriceEdit item(String itemId, int page) {
            return new PendingPriceEdit(PendingEditKind.ITEM, itemId, itemId, page);
        }

        private static PendingPriceEdit rank(String rankId) {
            return new PendingPriceEdit(PendingEditKind.RANK, rankId, rankId, 1);
        }
    }

    private static final class OfferData {
        private final String id;
        private final UUID seller;
        private final String sellerName;
        private final UUID target;
        private final String targetName;
        private final long price;
        private final String status;
        private final List<ItemStack> items;

        private OfferData(String id, UUID seller, String sellerName, UUID target, String targetName, long price, String status, List<ItemStack> items) {
            this.id = id;
            this.seller = seller;
            this.sellerName = sellerName;
            this.target = target;
            this.targetName = targetName;
            this.price = price;
            this.status = status;
            this.items = items;
        }
    }

    private static final class ReclaimData {
        private final String id;
        private final String reason;
        private final List<ItemStack> items;

        private ReclaimData(String id, String reason, List<ItemStack> items) {
            this.id = id;
            this.reason = reason;
            this.items = items;
        }
    }
}
