package yj.core.compat;

import org.bukkit.Material;

public final class MaterialCompat {
    private MaterialCompat() {}

    public static boolean isAirLike(Material material) {
        if (material == null) return false;
        String name = material.name();
        return "AIR".equals(name) || "CAVE_AIR".equals(name) || "VOID_AIR".equals(name);
    }

    public static boolean isAirLikeItem(org.bukkit.inventory.ItemStack item) {
        return item == null || isAirLike(item.getType());
    }

    public static Material first(String... names) {
        if (names == null) return Material.STONE;
        for (String name : names) {
            if (name == null) continue;
            try {
                Material material = Material.matchMaterial(name);
                if (material != null) return material;
            } catch (Throwable ignored) {
            }
            try {
                Material material = Material.valueOf(name);
                if (material != null) return material;
            } catch (Throwable ignored) {
            }
        }
        return Material.STONE;
    }

    public static boolean is(Material material, String... names) {
        if (material == null) return false;
        String actual = material.name();
        for (String name : names) {
            if (actual.equalsIgnoreCase(name)) return true;
        }
        return false;
    }

    public static Material cobweb() { return first("COBWEB", "WEB"); }
    public static Material fireCharge() { return first("FIRE_CHARGE", "FIREBALL"); }
    public static Material enderEye() { return first("ENDER_EYE", "EYE_OF_ENDER"); }
    public static Material endPortalFrame() { return first("END_PORTAL_FRAME", "ENDER_PORTAL_FRAME"); }
    public static Material blackPane() { return first("BLACK_STAINED_GLASS_PANE", "STAINED_GLASS_PANE", "THIN_GLASS"); }
    public static Material limeWool() { return first("LIME_WOOL", "WOOL"); }
    public static Material redWool() { return first("RED_WOOL", "WOOL"); }
    public static Material yellowWool() { return first("YELLOW_WOOL", "WOOL"); }
    public static Material blackWool() { return first("BLACK_WOOL", "WOOL"); }

    public static Material compass() { return first("COMPASS"); }
    public static Material enderChest() { return first("ENDER_CHEST"); }
    public static Material paper() { return first("PAPER"); }
    public static Material map() { return first("MAP", "EMPTY_MAP"); }
    public static Material book() { return first("BOOK"); }
    public static Material hopper() { return first("HOPPER"); }
    public static Material nameTag() { return first("NAME_TAG", "PAPER"); }
    public static Material arrow() { return first("ARROW"); }
    public static Material barrier() { return first("BARRIER", "BEDROCK"); }
    public static Material netherrack() { return first("NETHERRACK"); }
    public static Material emerald() { return first("EMERALD"); }
    public static Material chest() { return first("CHEST"); }
    public static Material obsidian() { return first("OBSIDIAN"); }
    public static Material flintAndSteel() { return first("FLINT_AND_STEEL"); }

    public static Material sign() { return first("OAK_SIGN", "SIGN"); }
    public static Material emeraldItem() { return first("EMERALD"); }
    public static Material netherStar() { return first("NETHER_STAR", "STAR"); }
    public static Material anvil() { return first("ANVIL"); }
    public static Material ladder() { return first("LADDER"); }
    public static Material repeater() { return first("REPEATER", "DIODE"); }
    public static Material clock() { return first("CLOCK", "WATCH"); }
    public static Material target() { return first("TARGET", "PAPER"); }
    public static Material comparatorItem() { return first("COMPARATOR", "REDSTONE_COMPARATOR", "PAPER"); }
    public static Material goldIngot() { return first("GOLD_INGOT"); }
    public static Material expBottle() { return first("EXPERIENCE_BOTTLE", "EXP_BOTTLE"); }
    public static Material limeDye() { return first("LIME_DYE", "INK_SACK"); }

}
