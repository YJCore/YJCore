package yj.core.compat;

import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.List;

public final class GuiCompat {
    private GuiCompat() {}

    public enum ClickAction {
        ENABLE,
        DISABLE,
        OTHER
    }

    public static ClickAction action(ClickType clickType) {
        if (clickType == null) return ClickAction.OTHER;
        if (clickType.isRightClick()) return ClickAction.ENABLE;
        if (clickType.isLeftClick()) return ClickAction.DISABLE;
        return ClickAction.OTHER;
    }

    public static boolean isEnable(ClickType clickType) {
        return action(clickType) == ClickAction.ENABLE;
    }

    public static boolean isDisable(ClickType clickType) {
        return action(clickType) == ClickAction.DISABLE;
    }

    public static ItemStack item(Material material, String name, boolean glow, List<String> lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return item;
        TextCompat.setDisplayName(meta, name);
        if (lore != null) TextCompat.setLore(meta, lore);
        applyGlow(meta, glow);
        item.setItemMeta(meta);
        return item;
    }

    public static ItemStack backItem(String loreLine) {
        return item(MaterialCompat.barrier(), "&cBack", false, Legacy.list(loreLine));
    }

    public static void applyGlow(ItemMeta meta, boolean glow) {
        if (meta == null) return;
        if (glow) {
            meta.addEnchant(Enchantment.UNBREAKING, 1, true);
            meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
            return;
        }
        try {
            meta.removeEnchant(Enchantment.UNBREAKING);
        } catch (Throwable ignored) {
        }
        meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
    }
}
