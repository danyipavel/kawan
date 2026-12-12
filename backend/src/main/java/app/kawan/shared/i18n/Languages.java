package app.kawan.shared.i18n;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Supported languages ({@code en} default, {@code id}, {@code cs}) and Accept-Language negotiation (I18N-001, 13.3). */
public final class Languages {
    public static final String DEFAULT = "en";
    public static final Set<String> SUPPORTED = Set.of("en", "id", "cs");

    private Languages() {}

    public static boolean isSupported(String lang) {
        return lang != null && SUPPORTED.contains(lang.toLowerCase(Locale.ROOT));
    }

    /** The supported language, or {@link #DEFAULT}. */
    public static String orDefault(String lang) {
        return isSupported(lang) ? lang.toLowerCase(Locale.ROOT) : DEFAULT;
    }

    /**
     * The highest-q supported primary subtag of an Accept-Language header; ties keep header order; {@code q=0}
     * entries are ignored; nothing supported gives {@link #DEFAULT}.
     */
    public static String negotiate(String acceptLanguage) {
        if (acceptLanguage == null || acceptLanguage.isBlank()) return DEFAULT;
        record Entry(String primary, double q, int index) {}
        List<Entry> entries = new ArrayList<>();
        String[] parts = acceptLanguage.split(",");
        for (int i = 0; i < parts.length && i < 50; i++) {
            String[] tokens = parts[i].trim().split(";");
            String tag = tokens[0].trim();
            if (tag.isEmpty()) continue;
            double q = 1.0;
            for (int t = 1; t < tokens.length; t++) {
                String p = tokens[t].trim();
                if (p.startsWith("q=") || p.startsWith("Q=")) {
                    try { q = Double.parseDouble(p.substring(2).trim()); } catch (NumberFormatException e) { q = 0; }
                }
            }
            if (q <= 0) continue;
            String primary = tag.split("-")[0].toLowerCase(Locale.ROOT);
            if (SUPPORTED.contains(primary)) entries.add(new Entry(primary, q, i));
        }
        return entries.stream()
            .sorted((a, b) -> a.q() != b.q() ? Double.compare(b.q(), a.q()) : Integer.compare(a.index(), b.index()))
            .map(Entry::primary).findFirst().orElse(DEFAULT);
    }
}
