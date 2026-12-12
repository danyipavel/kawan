package app.kawan.shared.web;

import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;

/** Per-request correlation ID: in every problem response, in the {@code X-Correlation-Id} header and in the log MDC. */
public final class CorrelationId {
    public static final String ATTRIBUTE = CorrelationId.class.getName();
    public static final String HEADER = "X-Correlation-Id";
    public static final String MDC_KEY = "correlationId";

    private CorrelationId() {}

    public static String of(HttpServletRequest request) {
        Object id = request.getAttribute(ATTRIBUTE);
        if (id instanceof String s) return s;
        String fresh = UUID.randomUUID().toString();
        request.setAttribute(ATTRIBUTE, fresh);
        return fresh;
    }
}
