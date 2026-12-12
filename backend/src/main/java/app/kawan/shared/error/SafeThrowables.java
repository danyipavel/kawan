package app.kawan.shared.error;

/** Describes a throwable for logs without its messages (which may contain personal data or SQL values). */
public final class SafeThrowables {
    private SafeThrowables() {}

    public static String describe(Throwable t) {
        StringBuilder sb = new StringBuilder();
        int depth = 0;
        for (Throwable c = t; c != null && depth < 6; c = c.getCause(), depth++) {
            if (depth > 0) sb.append(" <- ");
            sb.append(c.getClass().getName());
            for (StackTraceElement e : c.getStackTrace()) {
                if (e.getClassName().startsWith("app.kawan.")) {
                    sb.append(" at ").append(e.getClassName()).append('.').append(e.getMethodName()).append(':').append(e.getLineNumber());
                    break;
                }
            }
            if (c.getCause() == c) break;
        }
        return sb.toString();
    }
}
