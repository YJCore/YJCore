package yj.core.compat;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.block.Block;
import org.bukkit.block.Skull;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.lang.reflect.Method;
import java.util.UUID;

@SuppressWarnings("deprecation")
public final class HeadCompat {
    private HeadCompat() {}

    public static Material playerHeadMaterial() {
        try { return Material.valueOf("PLAYER_HEAD"); } catch (Throwable ignored) { return Material.valueOf("SKULL_ITEM"); }
    }

    public static Material playerWallHeadMaterial() {
        try { return Material.valueOf("PLAYER_WALL_HEAD"); } catch (Throwable ignored) { return Material.valueOf("SKULL"); }
    }

    public static ItemStack createPlayerHeadItem(String playerName, UUID uuid) {
        Material mat = playerHeadMaterial();
        ItemStack item;
        if ("SKULL_ITEM".equals(mat.name())) item = new ItemStack(mat, 1, (short) 3);
        else item = new ItemStack(mat);
        ItemMeta raw = item.getItemMeta();
        if (raw instanceof SkullMeta) {
            SkullMeta meta = (SkullMeta) raw;
            applyOwner(meta, playerName, uuid);
            item.setItemMeta(meta);
        }
        return item;
    }

    public static void placePlayerHead(Block block, String playerName, UUID uuid) {
        Material mat = playerHeadMaterial();
        block.setType(mat);
        if (block.getState() instanceof Skull) {
            Skull skull = (Skull) block.getState();
            applyOwner(skull, playerName, uuid);
            skull.update(true, false);
        }
    }

    private static void applyOwner(Object skull, String playerName, UUID uuid) {
        try {
            Method m = skull.getClass().getMethod("setOwningPlayer", OfflinePlayer.class);
            if (uuid != null) { m.invoke(skull, Bukkit.getOfflinePlayer(uuid)); return; }
            return;
        } catch (Throwable ignored) {}
        try {
            Method m = skull.getClass().getMethod("setOwner", String.class);
            m.invoke(skull, playerName);
        } catch (Throwable ignored) {}
    }
}
