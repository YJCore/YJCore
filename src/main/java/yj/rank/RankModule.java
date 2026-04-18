package yj.rank;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import yj.clan.ClanModule;
import yj.core.YJCorePlugin;
import yj.core.config.ConfigFiles;
import yj.core.module.AbstractModule;
import yj.core.security.Admins;
import yj.core.storage.SqliteYamlDocument;
import yj.core.util.Msg;
import yj.core.util.RankProfiles;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

public final class RankModule extends AbstractModule implements Listener {
    private final Map<String, RankDef> ranks = new LinkedHashMap<String, RankDef>();
    private File playersFile;
    private YamlConfiguration playersCfg;
    private SqliteYamlDocument playersStore;
    private File playerPermsFolder;
    private YamlConfiguration playerPermsCfg;
    private SqliteYamlDocument playerPermsStore;
    private File configFile;
    private YamlConfiguration config;

    public RankModule(JavaPlugin plugin) {
        super(plugin, "Rank");
    }

    @Override
    public String id() {
        return "rank";
    }

    @Override
    protected void onEnable(File folder) {
        File ranksFolder = new File(folder, "Ranks");
        this.playerPermsFolder = new File(folder, "Players");
        ranksFolder.mkdirs();
        this.playersFile = new File(folder, "player-ranks.yml");
        this.playersStore = new SqliteYamlDocument(plugin, YJCorePlugin.get().storage(), "rank", "players", 60L);
        this.playersCfg = playersStore.load(playersFile);
        this.playerPermsStore = new SqliteYamlDocument(plugin, YJCorePlugin.get().storage(), "rank", "player-permissions", 60L);
        this.playerPermsCfg = loadPlayerPermissionStore();
        this.configFile = new File(folder, "config.yml");
        this.config = ConfigFiles.ensureDefaults(configFile, defaultConfigValues());
        if (RankChatSupport.ensureConfigDefaults(config)) saveYaml(config, configFile);

        createDefaultRankFilesIfMissing(ranksFolder);
        loadRanks(ranksFolder);

        RankCommand exec = new RankCommand();
        bindCommand("rank", exec);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        Bukkit.getScheduler().runTask(plugin, this::applyVisualsToAllOnline);
    }

    @Override
    protected void onDisable() {
        if (playersStore != null && playersCfg != null) {
            playersStore.flushNow(playersCfg);
        }
        if (playerPermsStore != null && playerPermsCfg != null) {
            playerPermsStore.flushNow(playerPermsCfg);
        }
    }

    private Map<String, Object> defaultConfigValues() {
        Map<String, Object> defaults = new LinkedHashMap<String, Object>();
        defaults.put("chat.enabled", true);
        defaults.put("chat.format", "{clan}{prefix}{player}&8 » {message}");
        defaults.put("chat.clan-format", "&8[&b{clan}&8] ");
        defaults.put("chat.empty-clan", "");
        defaults.put("chat.default-message-color", "&f");
        defaults.put("chat.strip-disallowed-codes", true);
        return defaults;
    }

    private void createDefaultRankFilesIfMissing(File ranksFolder) {
        File[] files = ranksFolder.listFiles((dir, name) -> name.toLowerCase(Locale.ROOT).endsWith(".yml"));
        if (files != null && files.length > 0) return;
        createDefaultRankFile(new File(ranksFolder, "Copper.yml"), 0, true, "&cCopper", "&c", "&c", RankProfiles.allowChatColors("Copper"), RankProfiles.allowChatFormatting("Copper"));
        createDefaultRankFile(new File(ranksFolder, "Iron.yml"), 10, false, "&7Iron", "&7", "&7", RankProfiles.allowChatColors("Iron"), RankProfiles.allowChatFormatting("Iron"));
        createDefaultRankFile(new File(ranksFolder, "Gold.yml"), 20, false, "&6Gold", "&6", "&6", RankProfiles.allowChatColors("Gold"), RankProfiles.allowChatFormatting("Gold"));
        createDefaultRankFile(new File(ranksFolder, "Diamond.yml"), 40, false, "&bDiamond", "&b", "&b", RankProfiles.allowChatColors("Diamond"), RankProfiles.allowChatFormatting("Diamond"));
        createDefaultRankFile(new File(ranksFolder, "Emerald.yml"), 50, false, "&aEmerald", "&a", "&a", RankProfiles.allowChatColors("Emerald"), RankProfiles.allowChatFormatting("Emerald"));
        createDefaultRankFile(new File(ranksFolder, "Netherite.yml"), 60, false, "&5Netherite", "&5", "&5", RankProfiles.allowChatColors("Netherite"), RankProfiles.allowChatFormatting("Netherite"));
    }

    private void createDefaultRankFile(File file, int weight, boolean defaultRank, String name, String color, String chatColor, boolean allowColors, boolean allowFormatting) {
        if (file.exists()) return;
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        cfg.set("weight", weight);
        cfg.set("default", defaultRank);
        cfg.set("name", name);
        cfg.set("name-color", color);
        cfg.set("chat-color", chatColor);
        cfg.set("tag-color", color);
        cfg.set("tab-color", color);
        cfg.set("prefix", "");
        cfg.set("suffix", "");
        cfg.set("chat.allow-colors", allowColors);
        cfg.set("chat.allow-formatting", allowFormatting);
        cfg.set("permissions", RankProfiles.rankPermissions(file.getName().replace(".yml", "")));
        saveYaml(cfg, file);
    }

    private void loadRanks(File ranksFolder) {
        ranks.clear();
        File[] files = ranksFolder.listFiles((dir, name) -> name.toLowerCase(Locale.ROOT).endsWith(".yml"));
        if (files == null) return;
        Arrays.sort(files, Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER));
        for (File file : files) {
            YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
            String id = file.getName().substring(0, file.getName().length() - 4);
            String fallbackColor = cfg.getString("tag-color", cfg.getString("chat-color", "&7"));
            boolean changed = RankChatSupport.ensureRankDefaults(
                    cfg,
                    id,
                    RankChatSupport.defaultRankName(id),
                    cfg.getBoolean("default", false),
                    fallbackColor,
                    defaultMessageColor()
            );
            if (changed) {
                saveYaml(cfg, file);
            }
            RankDef def = new RankDef(
                    id,
                    cfg.getInt("weight", 0),
                    cfg.getBoolean("default", false),
                    cfg.getString("name", RankChatSupport.defaultRankName(id)),
                    cfg.getString("name-color", fallbackColor),
                    cfg.getString("chat-color", defaultMessageColor()),
                    cfg.getString("tag-color", fallbackColor),
                    cfg.getString("tab-color", fallbackColor),
                    cfg.getString("prefix", ""),
                    cfg.getString("suffix", ""),
                    cfg.getBoolean("chat.allow-colors", true),
                    cfg.getBoolean("chat.allow-formatting", true),
                    new LinkedHashSet<String>(cfg.getStringList("permissions"))
            );
            ranks.put(id.toLowerCase(Locale.ROOT), def);
        }
    }

    private void savePlayers() {
        playersStore.queueSave(playersCfg);
    }

    private void saveYaml(YamlConfiguration cfg, File file) {
        try {
            cfg.save(file);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        ensurePlayerRank(event.getPlayer().getUniqueId(), event.getPlayer().getName());
        Bukkit.getScheduler().runTask(plugin, () -> applyVisuals(event.getPlayer()));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onChat(AsyncPlayerChatEvent event) {
        if (!config.getBoolean("chat.enabled", true)) return;
        Player player = event.getPlayer();
        String storedName = playersCfg.getString(player.getUniqueId() + ".name");
        if (!playersCfg.contains(player.getUniqueId() + ".rank") || !Objects.equals(storedName, player.getName())) {
            ensurePlayerRank(player.getUniqueId(), player.getName());
        }
        RankDef rank = getPlayerRank(player.getUniqueId());
        String preparedMessage = RankChatSupport.prepareMessage(
                event.getMessage(),
                rank == null || rank.allowColors(),
                rank == null || rank.allowFormatting(),
                config.getBoolean("chat.strip-disallowed-codes", true),
                rank == null ? defaultMessageColor() : rank.chatColor()
        );
        event.setMessage(preparedMessage);
        event.setFormat(buildChatFormat(player, rank));
    }

    public void ensurePlayerRank(UUID uuid, String lastKnownName) {
        boolean changed = false;
        String rankPath = uuid + ".rank";
        if (!playersCfg.contains(rankPath)) {
            RankDef def = getDefaultRank();
            playersCfg.set(rankPath, def == null ? "Copper" : def.id());
            changed = true;
        }
        String namePath = uuid + ".name";
        if (!Objects.equals(playersCfg.getString(namePath), lastKnownName)) {
            playersCfg.set(namePath, lastKnownName);
            changed = true;
        }
        if (changed) {
            savePlayers();
        }
    }

    public RankDef getDefaultRank() {
        RankDef explicit = ranks.values().stream().filter(RankDef::isDefaultRank).findFirst().orElse(null);
        if (explicit != null) return explicit;
        return ranks.values().stream().min(Comparator.comparingInt(RankDef::weight)).orElse(null);
    }

    public RankDef getRankById(String id) {
        if (id == null) return getDefaultRank();
        return ranks.getOrDefault(id.toLowerCase(Locale.ROOT), getDefaultRank());
    }

    public String getPlayerRankId(UUID uuid) {
        String raw = playersCfg.getString(uuid + ".rank");
        RankDef def = getRankById(raw);
        return def == null ? "Copper" : def.id();
    }

    public RankDef getPlayerRank(UUID uuid) {
        return getRankById(getPlayerRankId(uuid));
    }

    public void setPlayerRank(UUID uuid, String lastKnownName, String rankId) {
        RankDef def = getRankById(rankId);
        if (def == null) return;
        playersCfg.set(uuid + ".rank", def.id());
        playersCfg.set(uuid + ".name", lastKnownName);
        savePlayers();
        Player online = Bukkit.getPlayer(uuid);
        if (online != null) {
            applyVisuals(online);
        }
    }

    public void resetPlayerRank(UUID uuid, String lastKnownName) {
        RankDef def = getDefaultRank();
        if (def == null) return;
        setPlayerRank(uuid, lastKnownName, def.id());
    }

    public Set<String> getEffectivePermissions(UUID uuid) {
        RankDef playerRank = getPlayerRank(uuid);
        int weight = playerRank == null ? 0 : playerRank.weight();
        LinkedHashSet<String> perms = new LinkedHashSet<String>();
        ranks.values().stream()
                .sorted(Comparator.comparingInt(RankDef::weight))
                .filter(rank -> rank.weight() <= weight)
                .forEach(rank -> perms.addAll(rank.permissions()));
        perms.addAll(getPlayerExtraPermissions(uuid));
        return perms;
    }

    public Set<String> getPlayerExtraPermissions(UUID uuid) {
        String name = playersCfg.getString(uuid + ".name", uuid.toString());
        return new LinkedHashSet<String>(playerPermsCfg.getStringList(playerPermPath(name)));
    }

    public void addPlayerPermission(UUID uuid, String playerName, String permission) {
        String path = playerPermPath(playerName);
        List<String> permissions = new ArrayList<String>(playerPermsCfg.getStringList(path));
        if (!permissions.contains(permission)) {
            permissions.add(permission);
            playerPermsCfg.set(playerPermNamePath(playerName), playerName);
            playerPermsCfg.set(path, permissions);
            playerPermsStore.queueSave(playerPermsCfg);
        }
    }

    public void removePlayerPermission(UUID uuid, String permission) {
        String name = playersCfg.getString(uuid + ".name", uuid.toString());
        String path = playerPermPath(name);
        List<String> permissions = new ArrayList<String>(playerPermsCfg.getStringList(path));
        permissions.removeIf(p -> p.equalsIgnoreCase(permission));
        playerPermsCfg.set(playerPermNamePath(name), name);
        playerPermsCfg.set(path, permissions);
        playerPermsStore.queueSave(playerPermsCfg);
    }

    private YamlConfiguration loadPlayerPermissionStore() {
        if (YJCorePlugin.get().storage().readDocument("rank", "player-permissions") != null) {
            archiveLegacyPermissionFiles();
            return playerPermsStore.load(null);
        }
        YamlConfiguration cfg = new YamlConfiguration();
        File[] files = playerPermsFolder.listFiles((dir, name) -> name.toLowerCase(Locale.ROOT).endsWith(".yml"));
        if (files != null) {
            for (File file : files) {
                YamlConfiguration legacy = YamlConfiguration.loadConfiguration(file);
                String playerName = legacy.getString("name", file.getName().replace(".yml", ""));
                cfg.set(playerPermNamePath(playerName), playerName);
                cfg.set(playerPermPath(playerName), legacy.getStringList("permissions"));
            }
        }
        playerPermsStore.flushNow(cfg);
        archiveLegacyPermissionFiles();
        return cfg;
    }

    private void archiveLegacyPermissionFiles() {
        File[] files = playerPermsFolder.listFiles((dir, name) -> name.toLowerCase(Locale.ROOT).endsWith(".yml"));
        if (files == null) {
            return;
        }
        String expectedContent = YJCorePlugin.get().storage().readDocument("rank", "player-permissions");
        for (File file : files) {
            YJCorePlugin.get().storage().archiveLegacyFile("rank", "player-permissions", file, expectedContent);
        }
        File[] leftovers = playerPermsFolder.listFiles();
        if (leftovers != null && leftovers.length == 0) {
            playerPermsFolder.delete();
        }
    }

    private String playerPermKey(String playerName) {
        return yj.core.compat.Legacy.isBlank(playerName) ? "unknown" : playerName.replaceAll("[^A-Za-z0-9_-]", "_").toLowerCase(Locale.ROOT);
    }

    private String playerPermPath(String playerName) {
        return "players." + playerPermKey(playerName) + ".permissions";
    }

    private String playerPermNamePath(String playerName) {
        return "players." + playerPermKey(playerName) + ".name";
    }

    public String getColoredPlayerName(Player player) {
        RankDef rank = getPlayerRank(player.getUniqueId());
        String color = rank == null ? "&7" : rank.nameColor();
        return Msg.legacyToSection(color + player.getName());
    }

    public void applyVisuals(Player player) {
        if (player == null) return;
        RankDef rank = getPlayerRank(player.getUniqueId());
        String nameColor = rank == null ? "&7" : rank.nameColor();
        String tabColor = rank == null ? "&7" : rank.tabColor();
        player.setDisplayName(Msg.color(nameColor + player.getName()));
        player.setPlayerListName(Msg.color(tabColor + player.getName()));
        applyTeamVisuals(Bukkit.getScoreboardManager() == null ? null : Bukkit.getScoreboardManager().getMainScoreboard(), player, rank);
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            Scoreboard board = viewer.getScoreboard();
            if (board != null) {
                applyTeamVisuals(board, player, rank);
            }
        }
    }

    public void applyVisualsToAllOnline() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            applyVisuals(player);
        }
    }

    public void decorateScoreboard(Scoreboard scoreboard) {
        if (scoreboard == null) return;
        for (Player online : Bukkit.getOnlinePlayers()) {
            applyTeamVisuals(scoreboard, online, getPlayerRank(online.getUniqueId()));
        }
    }

    private void applyTeamVisuals(Scoreboard scoreboard, Player player, RankDef rank) {
        if (scoreboard == null || player == null) return;
        String teamName = ("yjrank_" + player.getUniqueId().toString().replace("-", "")).substring(0, 16);
        Team team = scoreboard.getTeam(teamName);
        if (team == null) {
            team = scoreboard.registerNewTeam(teamName);
        }
        try {
            if (!team.hasEntry(player.getName())) {
                for (String entry : new ArrayList<String>(team.getEntries())) {
                    if (entry.equalsIgnoreCase(player.getName())) team.removeEntry(entry);
                }
                team.addEntry(player.getName());
            }
        } catch (Throwable ignored) {
        }
        String prefix = rank == null ? "&7" : rank.tagColor();
        String suffix = rank == null ? "" : rank.suffix();
        team.setPrefix(Msg.color(prefix));
        team.setSuffix(Msg.color(suffix));
        try {
            org.bukkit.ChatColor chatColor = org.bukkit.ChatColor.getByChar(Msg.color(prefix).replace("§", "").isEmpty() ? '7' : Character.toLowerCase(Msg.color(prefix).replace("§", "").charAt(0)));
            if (chatColor != null) team.setColor(chatColor);
        } catch (Throwable ignored) {
        }
    }

    private String buildChatFormat(Player player, RankDef rank) {
        String template = RankChatSupport.escapeFormatLiteral(config.getString("chat.format", "{clan}{prefix}{player}{suffix}&8: {message}"));
        String clan = RankChatSupport.escapeFormatLiteral(resolveClanDisplay(player));
        String prefix = RankChatSupport.escapeFormatLiteral(rank == null ? "" : Msg.color(rank.prefix()));
        String playerName = RankChatSupport.escapeFormatLiteral(getColoredPlayerName(player));
        String suffix = RankChatSupport.escapeFormatLiteral(rank == null ? "" : Msg.color(rank.suffix()));
        String rankName = RankChatSupport.escapeFormatLiteral(rank == null ? "" : Msg.color(rank.displayName()));
        return Msg.color(template)
                .replace("{clan}", clan)
                .replace("{prefix}", prefix)
                .replace("{player}", playerName)
                .replace("{suffix}", suffix)
                .replace("{rank}", rankName)
                .replace("{message}", "%2$s");
    }

    private String resolveClanDisplay(Player player) {
        ClanModule clanModule = (ClanModule) YJCorePlugin.get().modules().get("clan");
        if (clanModule == null) {
            return Msg.color(config.getString("chat.empty-clan", ""));
        }
        String clanTag = clanModule.getClanTagOrEmpty(player.getUniqueId());
        if (yj.core.compat.Legacy.isBlank(clanTag)) {
            return Msg.color(config.getString("chat.empty-clan", ""));
        }
        String clanFormat = config.getString("chat.clan-format", "&8[&b{clan}&8] ");
        return Msg.color(clanFormat.replace("{clan}", clanTag));
    }

    private String defaultMessageColor() {
        return config.getString("chat.default-message-color", "&f");
    }

    public List<String> getRankIds() {
        return getRanks().stream().map(RankDef::id).collect(Collectors.toList());
    }

    public Collection<RankDef> getRanks() {
        return ranks.values().stream().sorted(Comparator.comparingInt(RankDef::weight)).collect(Collectors.toList());
    }

    public static final class RankDef {
        private final String id;
        private final int weight;
        private final boolean defaultRank;
        private final String displayName;
        private final String nameColor;
        private final String chatColor;
        private final String tagColor;
        private final String tabColor;
        private final String prefix;
        private final String suffix;
        private final boolean allowColors;
        private final boolean allowFormatting;
        private final Set<String> permissions;

        public RankDef(String id, int weight, boolean defaultRank, String displayName, String nameColor, String chatColor, String tagColor, String tabColor, String prefix, String suffix, boolean allowColors, boolean allowFormatting, Set<String> permissions) {
            this.id = id;
            this.weight = weight;
            this.defaultRank = defaultRank;
            this.displayName = displayName;
            this.nameColor = nameColor;
            this.chatColor = chatColor;
            this.tagColor = tagColor;
            this.tabColor = tabColor;
            this.prefix = prefix;
            this.suffix = suffix;
            this.allowColors = allowColors;
            this.allowFormatting = allowFormatting;
            this.permissions = permissions;
        }

        public String id() { return id; }
        public int weight() { return weight; }
        public boolean isDefaultRank() { return defaultRank; }
        public String displayName() { return displayName; }
        public String nameColor() { return nameColor; }
        public String chatColor() { return chatColor; }
        public String tagColor() { return tagColor; }
        public String tabColor() { return tabColor; }
        public String prefix() { return prefix; }
        public String suffix() { return suffix; }
        public boolean allowColors() { return allowColors; }
        public boolean allowFormatting() { return allowFormatting; }
        public Set<String> permissions() { return permissions; }
    }

    private final class RankCommand implements TabExecutor {
        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!Admins.hasAdmin(sender)) {
                Msg.send(sender, "general.no-permission");
                return true;
            }
            if (args.length == 0 || args[0].equalsIgnoreCase("help")) {
                Msg.send(sender, "rank.help.list");
                Msg.send(sender, "rank.help.info");
                Msg.send(sender, "rank.help.set");
                Msg.send(sender, "rank.help.reset");
                Msg.send(sender, "rank.help.remove");
                Msg.send(sender, "rank.help.perms-add");
                Msg.send(sender, "rank.help.perms-remove");
                Msg.send(sender, "rank.help.perms-list");
                Msg.send(sender, "rank.help.playerinfo");
                return true;
            }

            String sub = args[0].toLowerCase(Locale.ROOT);
            if ("list".equals(sub)) {
                String list = getRanks().stream().map(RankDef::id).collect(Collectors.joining(", "));
                Msg.send(sender, "rank.list", yj.core.compat.Legacy.map("ranks", list));
                return true;
            }
            if ("info".equals(sub)) {
                if (args.length < 2) return true;
                RankDef rank = getRankById(args[1]);
                if (rank == null) {
                    Msg.send(sender, "rank.no-rank-found");
                    return true;
                }
                Msg.send(sender, "rank.info.rank", yj.core.compat.Legacy.map("rank", rank.id()));
                Msg.send(sender, "rank.info.weight", yj.core.compat.Legacy.map("weight", String.valueOf(rank.weight())));
                Msg.send(sender, "rank.info.default", yj.core.compat.Legacy.map("default", String.valueOf(rank.isDefaultRank())));
                Msg.send(sender, "rank.info.display", yj.core.compat.Legacy.map("display", rank.displayName()));
                Msg.send(sender, "rank.info.permissions", yj.core.compat.Legacy.map("permissions", String.join(", ", rank.permissions())));
                return true;
            }
            if ("set".equals(sub)) {
                if (args.length < 3) return true;
                OfflinePlayer target = Bukkit.getOfflinePlayer(args[1]);
                RankDef rank = getRankById(args[2]);
                if (rank == null) {
                    Msg.send(sender, "rank.no-rank-found");
                    return true;
                }
                setPlayerRank(target.getUniqueId(), target.getName() == null ? args[1] : target.getName(), rank.id());
                Msg.send(sender, "rank.set-success", yj.core.compat.Legacy.map("rank", rank.id(), "player", target.getName() == null ? args[1] : target.getName()));
                return true;
            }
            if ("reset".equals(sub)) {
                if (args.length < 2) return true;
                OfflinePlayer target = Bukkit.getOfflinePlayer(args[1]);
                resetPlayerRank(target.getUniqueId(), target.getName() == null ? args[1] : target.getName());
                Msg.send(sender, "rank.reset-success", yj.core.compat.Legacy.map("player", target.getName() == null ? args[1] : target.getName()));
                return true;
            }
            if ("remove".equals(sub)) {
                if (args.length < 2) return true;
                OfflinePlayer target = Bukkit.getOfflinePlayer(args[1]);
                playersCfg.set(target.getUniqueId() + ".rank", null);
                savePlayers();
                Msg.send(sender, "rank.remove-success", yj.core.compat.Legacy.map("player", target.getName() == null ? args[1] : target.getName()));
                return true;
            }
            if ("perms".equals(sub)) {
                if (args.length < 3) return true;
                OfflinePlayer target = Bukkit.getOfflinePlayer(args[2]);
                String permSub = args[1].toLowerCase(Locale.ROOT);
                if ("add".equals(permSub)) {
                    if (args.length < 4) return true;
                    addPlayerPermission(target.getUniqueId(), target.getName() == null ? args[2] : target.getName(), args[3]);
                    Msg.send(sender, "rank.perms-added", yj.core.compat.Legacy.map("permission", args[3], "player", target.getName() == null ? args[2] : target.getName()));
                    return true;
                }
                if ("remove".equals(permSub)) {
                    if (args.length < 4) return true;
                    removePlayerPermission(target.getUniqueId(), args[3]);
                    Msg.send(sender, "rank.perms-removed", yj.core.compat.Legacy.map("permission", args[3], "player", target.getName() == null ? args[2] : target.getName()));
                    return true;
                }
                if ("list".equals(permSub)) {
                    Set<String> perms = getPlayerExtraPermissions(target.getUniqueId());
                    Msg.send(sender, "rank.extra-permissions", yj.core.compat.Legacy.map("player", target.getName() == null ? args[2] : target.getName(), "permissions", String.join(", ", perms)));
                    return true;
                }
                return true;
            }
            if ("playerinfo".equals(sub)) {
                if (args.length < 2) return true;
                OfflinePlayer target = Bukkit.getOfflinePlayer(args[1]);
                String rankId = getPlayerRankId(target.getUniqueId());
                Set<String> effective = getEffectivePermissions(target.getUniqueId());
                Msg.send(sender, "rank.player-info-line-player", yj.core.compat.Legacy.map("player", target.getName() == null ? args[1] : target.getName()));
                Msg.send(sender, "rank.player-info-line-rank", yj.core.compat.Legacy.map("rank", rankId));
                Msg.send(sender, "rank.player-info-line-effective", yj.core.compat.Legacy.map("permissions", String.join(", ", effective)));
                return true;
            }
            return true;
        }

        @Override
        public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
            if (!Admins.hasAdmin(sender)) return yj.core.compat.Legacy.list();
            List<String> players = org.bukkit.Bukkit.getOnlinePlayers().stream().map(Player::getName).sorted().collect(Collectors.toList());
            if (args.length == 1) {
                return yj.core.compat.Legacy.list("help", "list", "info", "set", "reset", "remove", "perms", "playerinfo")
                        .stream().filter(s -> s.startsWith(args[0].toLowerCase(Locale.ROOT))).collect(Collectors.toList());
            }
            if (args.length == 2) {
                String sub = args[0].toLowerCase(Locale.ROOT);
                if (yj.core.compat.Legacy.list("set", "reset", "remove", "playerinfo").contains(sub)) {
                    return players.stream().filter(s -> s.toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT))).collect(Collectors.toList());
                }
                if (sub.equals("info")) {
                    return getRankIds().stream().filter(s -> s.toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT))).collect(Collectors.toList());
                }
                if (sub.equals("perms")) {
                    return yj.core.compat.Legacy.list("add", "remove", "list").stream().filter(s -> s.startsWith(args[1].toLowerCase(Locale.ROOT))).collect(Collectors.toList());
                }
            }
            if (args.length == 3 && args[0].equalsIgnoreCase("set")) {
                return getRankIds().stream().filter(s -> s.toLowerCase(Locale.ROOT).startsWith(args[2].toLowerCase(Locale.ROOT))).collect(Collectors.toList());
            }
            if (args.length == 3 && args[0].equalsIgnoreCase("perms")) {
                return players.stream().filter(s -> s.toLowerCase(Locale.ROOT).startsWith(args[2].toLowerCase(Locale.ROOT))).collect(Collectors.toList());
            }
            return yj.core.compat.Legacy.list();
        }
    }
}
