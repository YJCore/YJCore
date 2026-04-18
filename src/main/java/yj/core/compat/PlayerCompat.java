package yj.core.compat;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.lang.reflect.Method;

public final class PlayerCompat {
    private PlayerCompat() {}

    public static ItemStack getMainHand(Player player) {
        try {
            Method m = player.getInventory().getClass().getMethod("getItemInMainHand");
            Object o = m.invoke(player.getInventory());
            return o instanceof ItemStack ? (ItemStack) o : null;
        } catch (Throwable ignored) {
            try {
                Method m = player.getInventory().getClass().getMethod("getItemInHand");
                Object o = m.invoke(player.getInventory());
                return o instanceof ItemStack ? (ItemStack) o : null;
            } catch (Throwable ignored2) {
                return null;
            }
        }
    }


    public static void setMainHand(Player player, ItemStack item) {
        try {
            Method m = player.getInventory().getClass().getMethod("setItemInMainHand", ItemStack.class);
            m.invoke(player.getInventory(), item);
            return;
        } catch (Throwable ignored) {
        }
        try {
            Method m = player.getInventory().getClass().getMethod("setItemInHand", ItemStack.class);
            m.invoke(player.getInventory(), item);
        } catch (Throwable ignored) {
        }
    }

}
