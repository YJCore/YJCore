package yj.tpa;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import yj.core.YJCorePlugin;
import yj.core.config.ConfigFiles;
import yj.core.module.AbstractModule;
import yj.core.compat.TextCompat;
import yj.core.util.Msg;

import java.io.File;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class TpaModule extends AbstractModule {
    private final Map<UUID, UUID> incoming = new HashMap<>(); // target -> sender
    private final Map<UUID, Long> cooldowns = new HashMap<>();
    private long expireSeconds = 60;
    private long cooldownSeconds = 60;

    public TpaModule(JavaPlugin plugin) { super(plugin, "TPA"); }
    @Override public String id() { return "tpa"; }
    @Override protected void onEnable(File folder) {
        File cfg = new File(folder, "config.yml");
        java.util.Map<String, Object> defaults = new java.util.LinkedHashMap<String, Object>();
        defaults.put("request-expire-seconds", 60);
        defaults.put("send-cooldown-seconds", 60);
        org.bukkit.configuration.file.YamlConfiguration yc = ConfigFiles.ensureDefaults(cfg, defaults);
        expireSeconds = yc.getLong("request-expire-seconds", 60);
        cooldownSeconds = yc.getLong("send-cooldown-seconds", 60);
        TpaRequestCommand req = new TpaRequestCommand();
        bindCommand("tpa", req);
        bindCommand("tpa_accept_internal", new TpaAcceptCommand());
        bindCommand("tpa_deny_internal", new TpaDenyCommand());
    }

    private final class TpaRequestCommand implements TabExecutor {
        @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!(sender instanceof Player)) { Msg.send(sender, "general.players-only"); return true; }
            Player player = (Player) sender;
            if (args.length != 1) return true;
            Player target = Bukkit.getPlayerExact(args[0]);
            if (target == null) {
                Msg.send(player, "general.player-not-found");
                return true;
            }
            if (target.getUniqueId().equals(player.getUniqueId())) {
                Msg.send(player, "tpa.no-self-request");
                return true;
            }
            long now = System.currentTimeMillis();
            long last = cooldowns.getOrDefault(player.getUniqueId(), 0L);
            long waitMs = cooldownSeconds * 1000L - (now - last);
            if (waitMs > 0) {
                Msg.send(player, "tpa.cooldown", yj.core.compat.Legacy.map("seconds", String.valueOf(waitMs / 1000L + 1)));
                return true;
            }
            cooldowns.put(player.getUniqueId(), now);
            incoming.put(target.getUniqueId(), player.getUniqueId());
            Msg.send(player, "tpa.request-sent", yj.core.compat.Legacy.map("target", target.getName()));
            TextCompat.sendClickablePair(target,
                    YJCorePlugin.get().lang().tr(target.getUniqueId(), "tpa.request-received", yj.core.compat.Legacy.map("player", player.getName())),
                    YJCorePlugin.get().lang().tr(target.getUniqueId(), "tpa.buttons.accept"),
                    "/tpa_accept_internal " + player.getName(),
                    YJCorePlugin.get().lang().tr(target.getUniqueId(), "tpa.buttons.deny"),
                    "/tpa_deny_internal " + player.getName());
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                UUID current = incoming.get(target.getUniqueId());
                if (current != null && current.equals(player.getUniqueId())) {
                    incoming.remove(target.getUniqueId());
                    if (player.isOnline()) Msg.send(player, "tpa.request-expired");
                }
            }, expireSeconds * 20L);
            return true;
        }

        @Override
        public java.util.List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
            if (args.length == 1) {
                String self = sender.getName();
                return org.bukkit.Bukkit.getOnlinePlayers().stream()
                        .map(org.bukkit.entity.Player::getName)
                        .filter(n -> !n.equalsIgnoreCase(self))
                        .filter(n -> n.toLowerCase(java.util.Locale.ROOT).startsWith(args[0].toLowerCase(java.util.Locale.ROOT)))
                        .sorted()
                        .collect(java.util.stream.Collectors.toList());
            }
            return java.util.Collections.emptyList();
        }
    }

    private final class TpaAcceptCommand implements CommandExecutor {
        @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!(sender instanceof Player) || args.length != 1) return true;
            Player target = (Player) sender;
            UUID senderUuid = incoming.remove(target.getUniqueId());
            if (senderUuid == null) return true;
            Player requester = Bukkit.getPlayer(senderUuid);
            if (requester == null) return true;
            requester.teleport(target.getLocation());
            Msg.send(requester, "tpa.request-accepted");
            return true;
        }
    }

    private final class TpaDenyCommand implements CommandExecutor {
        @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!(sender instanceof Player) || args.length != 1) return true;
            Player target = (Player) sender;
            UUID senderUuid = incoming.remove(target.getUniqueId());
            if (senderUuid == null) return true;
            Player requester = Bukkit.getPlayer(senderUuid);
            if (requester != null) Msg.send(requester, "tpa.request-denied");
            return true;
        }

    }
}
