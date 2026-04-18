package yj.core.util;

import org.bukkit.Material;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public final class RankProfiles {
    private RankProfiles() {}

    public static List<String> ordered() {
        return Arrays.asList("Copper", "Iron", "Gold", "Diamond", "Emerald", "Netherite", "NetheritePink");
    }

    public static int homeLimit(String rankId) {
        switch (key(rankId)) {
            case "copper": return 1;
            case "iron": return 2;
            case "gold": return 3;
            case "diamond": return 5;
            case "emerald": return 7;
            case "netherite":
            case "netheritepink":
                return 10;
            default: return 1;
        }
    }

    public static long dailyReward(String rankId) {
        switch (key(rankId)) {
            case "copper": return 250L;
            case "iron": return 500L;
            case "gold": return 1_200L;
            case "diamond": return 3_000L;
            case "emerald": return 7_000L;
            case "netherite":
            case "netheritepink":
                return 15_000L;
            default: return 150L;
        }
    }

    public static int enderChestLevel(String rankId) {
        switch (key(rankId)) {
            case "copper":
            case "iron":
                return 1;
            case "gold":
            case "diamond":
                return 2;
            case "emerald":
            case "netherite":
            case "netheritepink":
                return 3;
            default:
                return 1;
        }
    }

    public static int deathChance(String rankId) {
        switch (key(rankId)) {
            case "copper": return 55;
            case "iron": return 65;
            case "gold": return 75;
            case "diamond": return 85;
            case "emerald": return 92;
            case "netherite":
            case "netheritepink":
                return 97;
            default: return 45;
        }
    }

    public static int deathMax(String rankId) {
        switch (key(rankId)) {
            case "copper": return 1;
            case "iron": return 1;
            case "gold": return 2;
            case "diamond": return 2;
            case "emerald": return 3;
            case "netherite":
            case "netheritepink":
                return 4;
            default: return 1;
        }
    }

    public static boolean portalNether(String rankId) {
        switch (key(rankId)) {
            case "gold":
            case "diamond":
            case "emerald":
            case "netherite":
            case "netheritepink":
                return true;
            default:
                return false;
        }
    }

    public static boolean portalEnd(String rankId) {
        switch (key(rankId)) {
            case "emerald":
            case "netherite":
            case "netheritepink":
                return true;
            default:
                return false;
        }
    }

    public static long shopRankPrice(String rankId, int fallbackWeight) {
        switch (key(rankId)) {
            case "copper": return 0L;
            case "iron": return 50_000L;
            case "gold": return 250_000L;
            case "diamond": return 2_000_000L;
            case "emerald": return 100_000_000L;
            case "netherite": return 1_000_000_000L;
            case "netheritepink": return 1_000_000_000L;
            default: return Math.max(10_000L, fallbackWeight * 25_000L);
        }
    }

    public static String shopRankIcon(String rankId) {
        switch (key(rankId)) {
            case "copper": return "COPPER_INGOT";
            case "iron": return "IRON_INGOT";
            case "gold": return "GOLD_INGOT";
            case "diamond": return "DIAMOND";
            case "emerald": return "EMERALD";
            case "netherite": return "NETHERITE_INGOT";
            case "netheritepink": return "PINK_DYE";
            default: return "PAPER";
        }
    }

    public static List<String> rankPermissions(String rankId) {
        switch (key(rankId)) {
            case "gold":
                return Collections.singletonList("yj.rank.chat.colors");
            case "diamond":
                return Arrays.asList("yj.rank.chat.colors", "yj.rank.chat.formatting");
            case "emerald":
            case "netherite":
            case "netheritepink":
                return Arrays.asList("yj.rank.chat.colors", "yj.rank.chat.formatting");
            default:
                return Collections.emptyList();
        }
    }

    public static boolean allowChatColors(String rankId) {
        switch (key(rankId)) {
            case "gold":
            case "diamond":
            case "emerald":
            case "netherite":
            case "netheritepink":
                return true;
            default:
                return false;
        }
    }

    public static boolean allowChatFormatting(String rankId) {
        switch (key(rankId)) {
            case "diamond":
            case "emerald":
            case "netherite":
            case "netheritepink":
                return true;
            default:
                return false;
        }
    }

    private static String key(String rankId) {
        return rankId == null ? "" : rankId.toLowerCase(Locale.ROOT);
    }
}
