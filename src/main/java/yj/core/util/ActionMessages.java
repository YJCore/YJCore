package yj.core.util;

import org.bukkit.command.CommandSender;
import yj.core.compat.Legacy;

public final class ActionMessages {
    private ActionMessages() {}

    public static void selected(CommandSender sender, String item) {
        Msg.sendRaw(sender, "&aSelected successfully: &f" + item);
    }

    public static void saved(CommandSender sender, String item) {
        Msg.sendRaw(sender, "&aSaved successfully: &f" + item);
    }

    public static void enabled(CommandSender sender, String item) {
        Msg.sendRaw(sender, "&aEnabled successfully: &f" + item);
    }

    public static void disabled(CommandSender sender, String item) {
        Msg.sendRaw(sender, "&cDisabled successfully: &f" + item);
    }

    public static void removed(CommandSender sender, String item) {
        Msg.sendRaw(sender, "&cRemoved successfully: &f" + item);
    }

    public static void deselected(CommandSender sender, String item) {
        Msg.sendRaw(sender, "&cDeselected successfully: &f" + item);
    }

    public static void reset(CommandSender sender, String item) {
        Msg.sendRaw(sender, "&cReset " + item);
    }

    public static java.util.Map<String, String> placeholders(String key, String value) {
        return Legacy.map(key, value);
    }
}
