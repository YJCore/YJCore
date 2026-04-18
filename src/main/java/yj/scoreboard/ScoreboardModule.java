package yj.scoreboard;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Animals;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.ScoreboardManager;
import org.bukkit.scheduler.BukkitTask;
import yj.bank.BankModule;
import yj.clan.ClanModule;
import yj.core.YJCorePlugin;
import yj.core.config.ConfigFiles;
import yj.core.compat.TextCompat;
import yj.rank.RankModule;
import yj.core.module.AbstractModule;
import yj.core.security.Admins;
import yj.core.storage.SqliteYamlDocument;
import yj.core.util.Msg;
import yj.core.util.NumberFormats;

import java.io.File;
import java.io.IOException;
import java.util.*;

public final class ScoreboardModule extends AbstractModule implements Listener {
    private File toggleFile;
    private YamlConfiguration toggleCfg;
    private File statsFile;
    private YamlConfiguration statsCfg;
    private SqliteYamlDocument statsStore;
    private boolean globalEnabled = true;
    private final Set<UUID> playerOverridesOff = new HashSet<>();
    private final Set<UUID> playerOverridesOn = new HashSet<>();
    private String title = "&6YJCore";
    private List<String> lines = yj.core.compat.Legacy.list();
    private BukkitTask updateTask;
    private BukkitTask statsFlushTask;
    private boolean statsDirty;
    private final Map<UUID, BoardSnapshot> lastRenderedBoards = new HashMap<UUID, BoardSnapshot>();
    private long updateIntervalTicks = 40L;
    private boolean usesPlayerPing;
    private boolean usesAveragePing;

    public ScoreboardModule(JavaPlugin plugin) { super(plugin, "Scoreboard"); }
    @Override public String id() { return "scoreboard"; }

    @Override protected void onEnable(File folder) {
        File cfgFile = new File(folder, "config.yml");
        Map<String, Object> defaults = new LinkedHashMap<String, Object>();
        defaults.put("enabled-by-default", true);
        defaults.put("title", "&6YJCore");
        defaults.put("update-interval-ticks", 40);
        defaults.put("lines", yj.core.compat.Legacy.list(
                "&7Name: %player_rank_colored_name%",
                "&7⚑ Clan: &f%player_clan_or_na%",
                "&6⛃ Money: &a%player_money%",
                "&e⚔ K/D: &f%player_kd_pvp%",
                "&c☠ Death: &f%player_pvp_deaths%",
                "&a⚔ Kill: &f%player_pvp_kills%",
                "&b☄ Ping: &f%player_ping%"
        ));
        YamlConfiguration cfg = ConfigFiles.ensureDefaults(cfgFile, defaults);
        title = cfg.getString("title", "&6YJCore");
        lines = cfg.getStringList("lines");
        updateIntervalTicks = Math.max(20L, cfg.getLong("update-interval-ticks", 40L));
        refreshPlaceholderUsage();

        toggleFile = new File(folder, "toggles.yml");
        toggleCfg = ensureYaml(toggleFile);
        globalEnabled = toggleCfg.getBoolean("global-enabled", true);
        for (String raw : toggleCfg.getStringList("player-off")) {
            try { playerOverridesOff.add(UUID.fromString(raw)); } catch (Exception ignored) {}
        }
        for (String raw : toggleCfg.getStringList("player-on")) {
            try { playerOverridesOn.add(UUID.fromString(raw)); } catch (Exception ignored) {}
        }

        statsFile = new File(folder, "scoreboard.db.yml");
        statsStore = new SqliteYamlDocument(plugin, YJCorePlugin.get().storage(), "scoreboard", "stats", 100L);
        statsCfg = statsStore.load(statsFile);

        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        bindCommand("sb", new SbCommand());
        updateTask = Bukkit.getScheduler().runTaskTimer(plugin, this::updateAllScoreboards, 20L, updateIntervalTicks);
        statsFlushTask = Bukkit.getScheduler().runTaskTimer(plugin, this::flushStatsIfDirty, 100L, 100L);
    }


    @Override
    protected void onDisable() {
        if (updateTask != null) {
            updateTask.cancel();
            updateTask = null;
        }
        if (statsFlushTask != null) {
            statsFlushTask.cancel();
            statsFlushTask = null;
        }
        flushStatsIfDirty();
        if (statsStore != null && statsCfg != null) {
            statsStore.flushNow(statsCfg);
        }
    }

    private void saveToggles() {
        toggleCfg.set("global-enabled", globalEnabled);
        toggleCfg.set("player-off", playerOverridesOff.stream().map(UUID::toString).collect(java.util.stream.Collectors.toList()));
        toggleCfg.set("player-on", playerOverridesOn.stream().map(UUID::toString).collect(java.util.stream.Collectors.toList()));
        saveYaml(toggleCfg, toggleFile);
    }

    private void saveYaml(YamlConfiguration cfg, File file) {
        try {
            cfg.save(file);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private void saveStats() {
        if (statsStore != null) {
            statsStore.queueSave(statsCfg);
        }
    }

    private void flushStatsIfDirty() {
        if (!statsDirty) {
            return;
        }
        statsDirty = false;
        saveStats();
    }

    private String statPath(UUID uuid, String key) {
        return uuid + "." + key;
    }

    public int getStat(UUID uuid, String key) {
        return statsCfg.getInt(statPath(uuid, key), 0);
    }

    private void incrementStat(UUID uuid, String key) {
        statsCfg.set(statPath(uuid, key), getStat(uuid, key) + 1);
        statsDirty = true;
    }

    private boolean isVisibleFor(Player player) {
        UUID uuid = player.getUniqueId();
        if (playerOverridesOn.contains(uuid)) return true;
        if (playerOverridesOff.contains(uuid)) return false;
        return globalEnabled;
    }

    private void updateAllScoreboards() {
        int onlineCount = Bukkit.getOnlinePlayers().size();
        int averagePing = usesAveragePing ? averagePing() : 0;
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (isVisibleFor(player)) {
                render(player, onlineCount, averagePing);
            } else {
                clear(player);
            }
        }
    }

    private void clear(Player player) {
        lastRenderedBoards.remove(player.getUniqueId());
        ScoreboardManager manager = Bukkit.getScoreboardManager();
        if (manager != null && player.getScoreboard() != manager.getMainScoreboard()) {
            player.setScoreboard(manager.getMainScoreboard());
        }
    }

    private void render(Player player, int onlineCount, int averagePing) {
        BoardSnapshot snapshot = snapshotFor(player, onlineCount, averagePing);
        BoardSnapshot previous = lastRenderedBoards.get(player.getUniqueId());
        if (snapshot.equals(previous) && hasSidebar(player.getScoreboard())) {
            return;
        }
        lastRenderedBoards.put(player.getUniqueId(), snapshot);
        ScoreboardManager manager = Bukkit.getScoreboardManager();
        if (manager == null) return;
        Scoreboard board = manager.getNewScoreboard();
        Objective objective = TextCompat.registerSidebarObjective(board, "yjcore", snapshot.title);
        if (objective == null) return;
        objective.setDisplaySlot(DisplaySlot.SIDEBAR);
        RankModule rankModule = (RankModule) YJCorePlugin.get().modules().get("rank");
        if (rankModule != null) {
            rankModule.decorateScoreboard(board);
        }

        int score = snapshot.lines.size();
        int idx = 0;
        for (String raw : snapshot.lines) {
            String unique = ensureUnique(raw, idx++);
            objective.getScore(unique).setScore(score--);
        }
        player.setScoreboard(board);
    }

    private boolean hasSidebar(Scoreboard scoreboard) {
        return scoreboard != null && scoreboard.getObjective(DisplaySlot.SIDEBAR) != null;
    }

    private BoardSnapshot snapshotFor(Player player, int onlineCount, int averagePing) {
        List<String> resolved = new ArrayList<String>();
        for (String line : lines) {
            if (line == null || yj.core.compat.Legacy.isBlank(line)) continue;
            resolved.add(applyPlaceholders(player, line, onlineCount, averagePing));
        }
        return new BoardSnapshot(Msg.legacyToSection(title), resolved);
    }

    private String ensureUnique(String text, int index) {
        String suffix = ChatColor.values()[index % ChatColor.values().length].toString();
        return text + suffix;
    }

    private String applyPlaceholders(Player player, String line, int onlineCount, int averagePing) {
        BankModule bank = (BankModule) YJCorePlugin.get().modules().get("bank");
        ClanModule clan = (ClanModule) YJCorePlugin.get().modules().get("clan");
        int pvpKills = getStat(player.getUniqueId(), "pvp-kills");
        int pvpDeaths = getStat(player.getUniqueId(), "pvp-deaths");
        int monsterKills = getStat(player.getUniqueId(), "monster-kills");
        int animalKills = getStat(player.getUniqueId(), "animal-kills");
        int playerPing = usesPlayerPing ? safePing(player) : 0;
        double kd = pvpDeaths <= 0 ? pvpKills : ((double) pvpKills / (double) pvpDeaths);

        String out = line;
        RankModule rank = (RankModule) YJCorePlugin.get().modules().get("rank");
        out = out.replace("%player_rank_colored_name%", rank == null ? player.getName() : rank.getColoredPlayerName(player));
        out = out.replace("%player_clan_or_na%", clan == null ? "N/A" : clan.getClanNameOrNa(player.getUniqueId()));
        out = out.replace("%player_money%", NumberFormats.compact(bank == null ? 0 : bank.getBalance(player.getUniqueId())));
        out = out.replace("%player_kd_pvp%", String.format(java.util.Locale.US, "%.2f", kd));
        out = out.replace("%player_pvp_deaths%", String.valueOf(pvpDeaths));
        out = out.replace("%player_pvp_kills%", String.valueOf(pvpKills));
        out = out.replace("%player_kills_monster%", String.valueOf(monsterKills));
        out = out.replace("%player_kills_animal%", String.valueOf(animalKills));
        out = out.replace("%server_online%", String.valueOf(onlineCount));
        out = out.replace("%server_max_players%", String.valueOf(Bukkit.getMaxPlayers()));
        out = out.replace("%player_world%", player.getWorld().getName());
        out = out.replace("%player_x%", String.valueOf(player.getLocation().getBlockX()));
        out = out.replace("%player_y%", String.valueOf(player.getLocation().getBlockY()));
        out = out.replace("%player_z%", String.valueOf(player.getLocation().getBlockZ()));
        out = out.replace("%player_health%", String.valueOf((int) Math.ceil(player.getHealth())));
        out = out.replace("%player_food%", String.valueOf(player.getFoodLevel()));
        out = out.replace("%player_level%", String.valueOf(player.getLevel()));
        out = out.replace("%player_xp%", String.valueOf(player.getTotalExperience()));
        out = out.replace("%player_ping%", playerPing + "ms");
        out = out.replace("%server_avg_ping%", averagePing + "ms");
        return Msg.legacyToSection(out);
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (isVisibleFor(event.getPlayer())) render(event.getPlayer(), Bukkit.getOnlinePlayers().size(), usesAveragePing ? averagePing() : 0);
        }, 10L);
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        clear(event.getPlayer());
    }

    @EventHandler
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player victim = event.getEntity();
        Player killer = victim.getKiller();
        if (killer != null) {
            incrementStat(killer.getUniqueId(), "pvp-kills");
            incrementStat(victim.getUniqueId(), "pvp-deaths");
        }
    }

    @EventHandler
    public void onEntityDeath(EntityDeathEvent event) {
        Player killer = event.getEntity().getKiller();
        if (killer == null) return;
        Entity entity = event.getEntity();
        if (entity instanceof Player) return;
        if (entity instanceof Monster) {
            incrementStat(killer.getUniqueId(), "monster-kills");
        } else if (entity instanceof Animals) {
            incrementStat(killer.getUniqueId(), "animal-kills");
        }
    }

    private int safePing(Player player) {
        if (player == null) return 0;
        try {
            return Math.max(0, player.getPing());
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private int averagePing() {
        int total = 0;
        int count = 0;
        for (Player player : Bukkit.getOnlinePlayers()) {
            int ping = safePing(player);
            if (ping < 0) continue;
            total += ping;
            count++;
        }
        return count <= 0 ? 0 : (int) Math.round((double) total / (double) count);
    }

    private void refreshPlaceholderUsage() {
        usesPlayerPing = false;
        usesAveragePing = false;
        for (String line : lines) {
            if (line == null) {
                continue;
            }
            if (line.contains("%player_ping%")) {
                usesPlayerPing = true;
            }
            if (line.contains("%server_avg_ping%")) {
                usesAveragePing = true;
            }
        }
    }

    private final class SbCommand implements CommandExecutor {
        @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!Admins.hasAdmin(sender)) {
                Msg.send(sender, "general.no-permission");
                return true;
            }
            if (args.length < 1) return true;
            String mode = args[0].toLowerCase(Locale.ROOT);
            if (args.length == 1) {
                if (mode.equals("on")) {
                    globalEnabled = true;
                    saveToggles();
                    Msg.send(sender, "scoreboard.enabled-all");
                    updateAllScoreboards();
                    return true;
                }
                if (mode.equals("off")) {
                    globalEnabled = false;
                    saveToggles();
                    Msg.send(sender, "scoreboard.disabled-all");
                    updateAllScoreboards();
                    return true;
                }
            }
            if (args.length == 2) {
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    Msg.send(sender, "general.player-not-found");
                    return true;
                }
                if (mode.equals("off")) {
                    playerOverridesOn.remove(target.getUniqueId());
                    playerOverridesOff.add(target.getUniqueId());
                }
                if (mode.equals("on")) {
                    playerOverridesOff.remove(target.getUniqueId());
                    playerOverridesOn.add(target.getUniqueId());
                }
                saveToggles();
                updateAllScoreboards();
                if (mode.equals("on")) Msg.send(sender, "scoreboard.enabled-player", yj.core.compat.Legacy.map("player", target.getName()));
                else Msg.send(sender, "scoreboard.disabled-player", yj.core.compat.Legacy.map("player", target.getName()));
            }
            return true;
        }
    }

    private static final class BoardSnapshot {
        private final String title;
        private final List<String> lines;

        private BoardSnapshot(String title, List<String> lines) {
            this.title = title;
            this.lines = Collections.unmodifiableList(new ArrayList<String>(lines));
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof BoardSnapshot)) return false;
            BoardSnapshot that = (BoardSnapshot) other;
            return Objects.equals(title, that.title) && Objects.equals(lines, that.lines);
        }

        @Override
        public int hashCode() {
            return Objects.hash(title, lines);
        }
    }
}
