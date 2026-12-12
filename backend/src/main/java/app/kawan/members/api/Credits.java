package app.kawan.members.api;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Credits are stored as hundredths (long) and shown as strings with two decimals ("2.00"). */
public final class Credits {
    private Credits() {}

    public static String format(long hundredths) {
        return BigDecimal.valueOf(hundredths, 2).toPlainString();
    }

    /** Parses "2.00", "2.5" or "2"; null for anything else (more than two decimals, not a number). */
    public static Long parse(Object value) {
        if (value == null) return null;
        BigDecimal d;
        try {
            d = value instanceof Number n ? new BigDecimal(n.toString()) : new BigDecimal(value.toString().strip());
        } catch (NumberFormatException e) {
            return null;
        }
        if (d.stripTrailingZeros().scale() > 2) return null;
        try {
            return d.setScale(2, RoundingMode.UNNECESSARY).unscaledValue().longValueExact();
        } catch (ArithmeticException e) {
            return null;
        }
    }
}
