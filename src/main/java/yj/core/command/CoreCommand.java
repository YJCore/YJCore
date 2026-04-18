package yj.core.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import yj.core.YJCorePlugin;
import yj.core.compat.Legacy;
import yj.core.module.Module;
import yj.core.readiness.ReadinessReport;
import yj.core.security.Admins;
import yj.core.util.Msg;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public final class CoreCommand implements TabExecutor {
    private final YJCorePlugin plugin;

    public CoreCommand(YJCorePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0 || (args.length == 1 && "help".equalsIgnoreCase(args[0]))) {
            sendHelp(sender);
            return true;
        }
        if (!Admins.hasAdmin(sender)) {
            Msg.send(sender, "general.no-permission");
            return true;
        }
        if (args.length == 2 && "restart".equalsIgnoreCase(args[1])) {
            Module module = plugin.modules().get(args[0]);
            if (module != null) {
                module.restart();
                plugin.refreshReadinessReport();
                Msg.send(sender, "general.module-restarted", Legacy.map("module", args[0]));
                return true;
            }
            Msg.send(sender, "general.module-not-found", Legacy.map("module", args[0]));
            return true;
        }
        if (args.length == 1 && "modules".equalsIgnoreCase(args[0])) {
            Msg.send(sender, "general.module-list", Legacy.map("modules", String.join(", ", plugin.modules().ids())));
            return true;
        }
        if (args.length == 1 && ("validate".equalsIgnoreCase(args[0]) || "health".equalsIgnoreCase(args[0]) || "smoke".equalsIgnoreCase(args[0]))) {
            ReadinessReport report = plugin.refreshReadinessReport();
            if ("smoke".equalsIgnoreCase(args[0])) {
                Msg.send(sender, "general.readiness-smoke");
            }
            Msg.send(sender, "general.readiness-summary", Legacy.map(
                    "ok", String.valueOf(report.count(ReadinessReport.Status.OK)),
                    "warn", String.valueOf(report.count(ReadinessReport.Status.WARN)),
                    "fail", String.valueOf(report.count(ReadinessReport.Status.FAIL))
            ));
            for (ReadinessReport.Item item : report.getItems()) {
                if (item.getStatus() == ReadinessReport.Status.FAIL || item.getStatus() == ReadinessReport.Status.WARN) {
                    Msg.send(sender, "general.readiness-item", Legacy.map(
                            "status", item.getStatus().name(),
                            "id", item.getId(),
                            "message", item.getMessage()
                    ));
                }
            }
            return true;
        }
        Msg.send(sender, "general.usage-core-restart");
        return true;
    }

    private void sendHelp(CommandSender sender) {
        Msg.send(sender, "general.help.header");
        if (Admins.hasAdmin(sender)) {
            Msg.send(sender, "general.help.admin-title");
            Msg.send(sender, "general.help.admin-modules");
            Msg.send(sender, "general.help.admin-validate");
            Msg.send(sender, "general.help.admin-smoke");
            Msg.send(sender, "general.help.admin-restart");
            Msg.sendRaw(sender, "");
        }
        Msg.send(sender, "general.help.player-title");
        Msg.send(sender, "general.help.player-ar");
        Msg.send(sender, "general.help.player-en");
        Msg.send(sender, "general.help.player-rank");
        Msg.send(sender, "general.help.player-ach");
        Msg.send(sender, "general.help.player-ec");
        Msg.send(sender, "general.help.player-tpa");
        Msg.send(sender, "general.help.player-death");
        Msg.send(sender, "general.help.player-home");
        Msg.send(sender, "general.help.player-sb");
        Msg.send(sender, "general.help.player-clan");
        Msg.send(sender, "general.help.player-bank");
        Msg.send(sender, "general.help.player-bal");
        Msg.send(sender, "general.help.player-shop");
        Msg.send(sender, "general.help.player-sell");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            List<String> base = new ArrayList<String>();
            base.add("help");
            if (Admins.hasAdmin(sender)) {
                base.addAll(plugin.modules().ids());
                base.add("modules");
                base.add("validate");
                base.add("health");
                base.add("smoke");
            }
            List<String> out = new ArrayList<String>();
            String q = args[0].toLowerCase(Locale.ROOT);
            for (String option : base) {
                if (option.toLowerCase(Locale.ROOT).startsWith(q)) out.add(option);
            }
            Collections.sort(out);
            return out;
        }
        if (!Admins.hasAdmin(sender)) return Legacy.list();
        if (args.length == 2 && !"modules".equalsIgnoreCase(args[0]) && !"validate".equalsIgnoreCase(args[0]) && !"health".equalsIgnoreCase(args[0]) && !"smoke".equalsIgnoreCase(args[0])) {
            List<String> out = new ArrayList<String>();
            String q = args[1].toLowerCase(Locale.ROOT);
            for (String option : Legacy.list("restart")) {
                if (option.startsWith(q)) out.add(option);
            }
            return out;
        }
        return Legacy.list();
    }
}
