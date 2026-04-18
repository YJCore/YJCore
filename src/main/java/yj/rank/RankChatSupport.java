package yj.rank;

import org.bukkit.configuration.file.YamlConfiguration;
import yj.core.util.Msg;

import java.util.Locale;

public final class RankChatSupport {
    private RankChatSupport() {}

    public static boolean ensureConfigDefaults(YamlConfiguration cfg) {
        boolean changed = false;
        changed |= putIfMissing(cfg, "chat.enabled", true);
        changed |= putIfMissing(cfg, "chat.format", "{clan}{prefix}{player}&8 » {message}");
        changed |= putIfMissing(cfg, "chat.clan-format", "&8[&b{clan}&8] ");
        changed |= putIfMissing(cfg, "chat.empty-clan", "");
        changed |= putIfMissing(cfg, "chat.default-message-color", "&f");
        changed |= putIfMissing(cfg, "chat.strip-disallowed-codes", true);
        return changed;
    }

    public static boolean ensureRankDefaults(YamlConfiguration cfg, String rankId, String defaultName, boolean defaultRank, String fallbackColor, String defaultMessageColor) {
        boolean changed = false;
        String legacyChatColor = cfg.getString("chat-color", fallbackColor);
        String legacyMessageColor = cfg.getString("message-color", legacyChatColor);

        changed |= putIfMissing(cfg, "weight", 0);
        changed |= putIfMissing(cfg, "default", defaultRank);
        changed |= putIfMissing(cfg, "name", defaultName);
        changed |= putIfMissing(cfg, "name-color", legacyChatColor);
        changed |= putIfMissing(cfg, "chat-color", legacyMessageColor == null ? defaultMessageColor : legacyMessageColor);
        changed |= putIfMissing(cfg, "tag-color", fallbackColor);
        changed |= putIfMissing(cfg, "tab-color", fallbackColor);
        changed |= putIfMissing(cfg, "prefix", "");
        changed |= putIfMissing(cfg, "suffix", "");
        changed |= putIfMissing(cfg, "chat.allow-colors", true);
        changed |= putIfMissing(cfg, "chat.allow-formatting", true);
        if (cfg.contains("chat-format")) {
            cfg.set("chat-format", null);
            changed = true;
        }
        if (cfg.contains("message-color") && !cfg.contains("chat.message-color")) {
            cfg.set("message-color", null);
            changed = true;
        }
        return changed;
    }

    public static String prepareMessage(String input, boolean allowColors, boolean allowFormatting, boolean stripDisallowedCodes, String defaultMessageColor) {
        if (input == null) input = "";
        StringBuilder out = new StringBuilder();
        boolean hasAllowedColor = false;
        for (int i = 0; i < input.length(); i++) {
            char current = input.charAt(i);
            if (current == '&' && i + 1 < input.length()) {
                char code = Character.toLowerCase(input.charAt(i + 1));
                if (isRecognized(code)) {
                    boolean allowed = isAllowed(code, allowColors, allowFormatting);
                    if (allowed) {
                        out.append('§').append(code);
                        if (isColor(code)) hasAllowedColor = true;
                    } else if (!stripDisallowedCodes) {
                        out.append('&').append(input.charAt(i + 1));
                    }
                    i++;
                    continue;
                }
            }
            out.append(current);
        }
        String message = out.toString();
        String fallback = isBlank(defaultMessageColor) ? "&f" : defaultMessageColor;
        if (!hasAllowedColor) {
            message = Msg.color(fallback) + message;
        }
        return message;
    }

    public static String escapeFormatLiteral(String input) {
        if (input == null) return "";
        return input.replace("%", "%%");
    }

    private static boolean putIfMissing(YamlConfiguration cfg, String path, Object value) {
        if (cfg.contains(path)) return false;
        cfg.set(path, value);
        return true;
    }

    private static boolean isAllowed(char code, boolean allowColors, boolean allowFormatting) {
        if (isColor(code)) return allowColors;
        if (isFormatting(code)) return allowFormatting;
        if (code == 'r') return allowColors || allowFormatting;
        return false;
    }

    private static boolean isRecognized(char code) {
        return isColor(code) || isFormatting(code) || code == 'r';
    }

    private static boolean isColor(char code) {
        return (code >= '0' && code <= '9') || (code >= 'a' && code <= 'f');
    }

    private static boolean isFormatting(char code) {
        return code == 'k' || code == 'l' || code == 'm' || code == 'n' || code == 'o';
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    public static String defaultRankName(String rankId) {
        if (isBlank(rankId)) return "&7Rank";
        String lower = rankId.toLowerCase(Locale.ROOT);
        return "&f" + Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
    }
}
