package yj.core.compat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class Legacy {
    private Legacy() {}

    public static <T> List<T> list() {
        return new ArrayList<T>();
    }

    @SafeVarargs
    public static <T> List<T> list(T... items) {
        ArrayList<T> out = new ArrayList<T>();
        if (items != null) {
            out.addAll(Arrays.asList(items));
        }
        return out;
    }

    public static Map<String, String> map(Object... keyValues) {
        HashMap<String, String> out = new HashMap<String, String>();
        if (keyValues == null) return out;
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            String key = String.valueOf(keyValues[i]);
            String value = String.valueOf(keyValues[i + 1]);
            out.put(key, value);
        }
        return out;
    }

    public static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    public static String repeat(String value, int count) {
        if (count <= 0 || value == null || value.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < count; i++) sb.append(value);
        return sb.toString();
    }
}
