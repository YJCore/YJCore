package yj.core.util;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

public final class NumberFormats {
    private static final DecimalFormat ONE_DECIMAL = new DecimalFormat("0.#", DecimalFormatSymbols.getInstance(Locale.US));

    private NumberFormats() {}

    public static String compact(long value) {
        long abs = Math.abs(value);
        if (abs < 1000L) {
            return String.valueOf(value);
        }
        return format(value, 1_000_000_000L, "B", 1_000_000L, "M", 1_000L, "K");
    }

    private static String format(long value, long billions, String billionSuffix, long millions, String millionSuffix, long thousands, String thousandSuffix) {
        long abs = Math.abs(value);
        if (abs >= billions) {
            return ONE_DECIMAL.format(value / (double) billions) + billionSuffix;
        }
        if (abs >= millions) {
            return ONE_DECIMAL.format(value / (double) millions) + millionSuffix;
        }
        return ONE_DECIMAL.format(value / (double) thousands) + thousandSuffix;
    }
}
