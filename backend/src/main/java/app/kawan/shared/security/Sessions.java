package app.kawan.shared.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Session lifecycle. Limits (REQ-PLT-002) are measured with the injected clock: idle more than 30 minutes or older
 * than 12 hours answers {@code 401 SESSION_EXPIRED}.
 */
public final class Sessions {
    public static final Duration IDLE_LIMIT = Duration.ofMinutes(30);
    public static final Duration ABSOLUTE_LIMIT = Duration.ofHours(12);

    static final String USER_ID = "kawan.userId";
    static final String TENANT_ID = "kawan.tenantId";
    static final String EPOCH = "kawan.epoch";
    static final String CREATED_AT = "kawan.createdAt";
    static final String LAST_SEEN = "kawan.lastSeen";

    private Sessions() {}

    /** Starts a session for the user with a new session ID (the old session, if any, is invalidated). */
    public static void start(HttpServletRequest request, UUID userId, UUID tenantId, int epoch, Instant now) {
        HttpSession old = request.getSession(false);
        if (old != null) {
            try { old.invalidate(); } catch (IllegalStateException ignored) { /* already invalid */ }
        }
        HttpSession session = request.getSession(true);
        session.setAttribute(USER_ID, userId);
        if (tenantId != null) session.setAttribute(TENANT_ID, tenantId);
        session.setAttribute(EPOCH, epoch);
        session.setAttribute(CREATED_AT, now);
        session.setAttribute(LAST_SEEN, now);
    }

    public static void end(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            try { session.invalidate(); } catch (IllegalStateException ignored) { /* already invalid */ }
        }
    }

    static boolean expired(HttpSession session, Instant now) {
        Instant created = (Instant) session.getAttribute(CREATED_AT);
        Instant lastSeen = (Instant) session.getAttribute(LAST_SEEN);
        if (created == null || lastSeen == null) return true;
        return now.isAfter(lastSeen.plus(IDLE_LIMIT)) || now.isAfter(created.plus(ABSOLUTE_LIMIT));
    }
}
