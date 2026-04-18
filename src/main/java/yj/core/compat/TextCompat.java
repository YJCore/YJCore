package yj.core.compat;

import net.md_5.bungee.api.ChatColor;
import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.command.CommandSender;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.meta.ItemMeta;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

public final class TextCompat {
    private TextCompat() {}

    public static String color(String text) {
        return text == null ? "" : ChatColor.translateAlternateColorCodes('&', text);
    }

    public static void send(CommandSender sender, String text) {
        sender.sendMessage(color(text));
    }

    public static void sendClickablePair(Player player, String prefix, String leftText, String leftCommand, String rightText, String rightCommand) {
        if (prefix != null && !prefix.isEmpty()) {
            player.sendMessage(color(prefix));
        }
        TextComponent left = new TextComponent(TextComponent.fromLegacyText(color(leftText)));
        left.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, leftCommand));
        TextComponent spacer = new TextComponent(" ");
        TextComponent right = new TextComponent(TextComponent.fromLegacyText(color(rightText)));
        right.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, rightCommand));
        player.spigot().sendMessage(new BaseComponent[]{left, spacer, right});
    }

    public static void sendClickableLine(Player player, String prefix, String text, String command) {
        if (prefix != null && !prefix.isEmpty()) {
            player.sendMessage(color(prefix));
        }
        TextComponent line = new TextComponent(TextComponent.fromLegacyText(color(text)));
        line.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command));
        player.spigot().sendMessage(new BaseComponent[]{line});
    }

    public static void sendActionBar(Player player, String text) {
        if (player == null) {
            return;
        }
        String colored = color(text);
        if (colored.isEmpty()) {
            return;
        }
        try {
            Method modern = player.getClass().getMethod("sendActionBar", String.class);
            modern.invoke(player, colored);
            return;
        } catch (Throwable ignored) {
        }
        try {
            player.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(colored));
            return;
        } catch (Throwable ignored) {
        }
        try {
            Class<?> chatMessageTypeClass = Class.forName("net.md_5.bungee.api.ChatMessageType");
            Object actionBar = java.lang.Enum.valueOf((Class) chatMessageTypeClass, "ACTION_BAR");
            java.lang.reflect.Method m = player.spigot().getClass().getMethod("sendMessage", chatMessageTypeClass, BaseComponent[].class);
            m.invoke(player.spigot(), actionBar, TextComponent.fromLegacyText(colored));
        } catch (Throwable ignored) {
        }
    }


    public static Inventory createInventory(InventoryHolder holder, int size, String title) {
        return org.bukkit.Bukkit.createInventory(holder, size, safeInventoryTitle(title));
    }

    public static Inventory createInventory(int size, String title) {
        return org.bukkit.Bukkit.createInventory(null, size, safeInventoryTitle(title));
    }

    public static String safeInventoryTitle(String title) {
        String colored = color(title);
        if (colored == null) return "";
        // Older versions are picky about title length; keep it conservative.
        return colored.length() > 32 ? colored.substring(0, 32) : colored;
    }

    public static String inventoryTitle(InventoryClickEvent event) {
        try {
            return event.getView().getTitle();
        } catch (Throwable ignored) {
            try {
                Method m = event.getInventory().getClass().getMethod("getTitle");
                Object o = m.invoke(event.getInventory());
                return o == null ? "" : String.valueOf(o);
            } catch (Throwable ignored2) {
                return "";
            }
        }
    }

    public static void setDisplayName(ItemMeta meta, String text) {
        meta.setDisplayName(color(text));
    }

    public static String getDisplayName(ItemMeta meta) {
        return meta != null && meta.hasDisplayName() ? meta.getDisplayName() : "";
    }

    public static void setLore(ItemMeta meta, List<String> lore) {
        List<String> colored = new ArrayList<String>();
        if (lore != null) {
            for (String line : lore) {
                colored.add(color(line));
            }
        }
        meta.setLore(colored);
    }


    public static Objective registerSidebarObjective(Scoreboard board, String name, String title) {
        String colored = color(title);
        try {
            java.lang.reflect.Method modern = board.getClass().getMethod("registerNewObjective", String.class, String.class, String.class);
            Object objective = modern.invoke(board, name, "dummy", colored);
            return objective instanceof Objective ? (Objective) objective : null;
        } catch (Throwable ignored) {
        }
        try {
            Objective objective = board.registerNewObjective(name, "dummy");
            objective.setDisplayName(colored);
            return objective;
        } catch (Throwable ignored) {
            return null;
        }
    }

}
