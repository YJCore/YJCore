package yj.core.util;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import yj.core.YJCorePlugin;
import yj.core.compat.TextCompat;

import java.util.Map;

public final class Msg {
    private Msg() {}

    public static void send(Player player, String key) {
        TextCompat.send(player, YJCorePlugin.get().lang().tr(player, key));
    }

    public static void send(Player player, String key, Map<String, String> placeholders) {
        TextCompat.send(player, YJCorePlugin.get().lang().tr(player.getUniqueId(), key, placeholders));
    }

    public static void send(CommandSender sender, String key) {
        TextCompat.send(sender, YJCorePlugin.get().lang().tr(sender, key));
    }

    public static void send(CommandSender sender, String key, Map<String, String> placeholders) {
        TextCompat.send(sender, YJCorePlugin.get().lang().tr(sender, key, placeholders));
    }

    public static void sendRaw(CommandSender sender, String raw) {
        TextCompat.send(sender, raw);
    }

    public static String legacyToSection(String legacy) {
        return TextCompat.color(legacy);
    }

    public static String color(String legacy) {
        return TextCompat.color(legacy);
    }
}
