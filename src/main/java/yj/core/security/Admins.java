package yj.core.security;

import org.bukkit.command.CommandSender;

public final class Admins {
    public static final String PERMISSION = "yj.core.admin";

    private Admins() {}

    public static boolean hasAdmin(CommandSender sender) {
        return sender.isOp() || sender.hasPermission(PERMISSION);
    }
}
