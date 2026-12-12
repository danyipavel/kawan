package app.kawan.shared.validation;

import java.util.Locale;
import java.util.regex.Pattern;

/** Field rules shared by all modules (wave1.md section 1 and 13.3). */
public final class Text {
    private static final Pattern EMAIL = Pattern.compile(
        "^[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+$");
    private static final Pattern E164 = Pattern.compile("^\\+[0-9]{8,15}$");

    private Text() {}

    /** Trimmed value, or null. */
    public static String trim(String s) {
        return s == null ? null : s.strip();
    }

    /** Length in Unicode code points after trimming; -1 for null. */
    public static int length(String s) {
        if (s == null) return -1;
        String t = s.strip();
        return t.codePointCount(0, t.length());
    }

    /** Whether the trimmed length is within [min, max] code points (null is never valid). */
    public static boolean lengthBetween(String s, int min, int max) {
        int n = length(s);
        return n >= min && n <= max;
    }

    /** RFC 5322 basic syntax, at most 254 characters. */
    public static boolean isEmail(String s) {
        if (s == null) return false;
        String t = s.strip();
        return t.length() <= 254 && EMAIL.matcher(t).matches();
    }

    /** Emails are stored trimmed and lower case. */
    public static String normalizeEmail(String s) {
        return s == null ? null : s.strip().toLowerCase(Locale.ROOT);
    }

    /** E.164: {@code +} and 8–15 digits. */
    public static boolean isE164(String s) {
        return s != null && E164.matcher(s.strip()).matches();
    }

    /** Contact links on public pages: only {@code https:}, {@code tel:} and {@code mailto:} (NFR-004). */
    public static boolean isSafeContactLink(String s) {
        if (s == null || !s.equals(s.strip()) || s.isEmpty()) return false;
        String lower = s.toLowerCase(Locale.ROOT);
        if (lower.startsWith("https://")) return lower.length() > "https://".length() && !lower.contains(" ");
        if (lower.startsWith("tel:")) return s.substring(4).matches("\\+?[0-9 ()-]{3,20}");
        if (lower.startsWith("mailto:")) return isEmail(s.substring(7));
        return false;
    }
}
