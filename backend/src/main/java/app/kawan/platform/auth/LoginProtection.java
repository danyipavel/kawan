package app.kawan.platform.auth;

import app.kawan.shared.ratelimit.RateLimiters;
import app.kawan.shared.ratelimit.SlidingWindowLimiter;
import app.kawan.shared.state.ResettableState;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * REQ-PLT-002 brute-force protection, in memory per instance:
 * <ul>
 *   <li>throttling: more than 20 attempts from one client within 1 minute answer 429;</li>
 *   <li>lockout: the 5th failure for one email within 15 minutes locks it for 15 minutes (423). Keyed by the
 *       normalised email, so unknown emails are counted and locked exactly like real accounts (13.3).</li>
 * </ul>
 */
@Component
class LoginProtection implements ResettableState {
    static final int MAX_ATTEMPTS_PER_CLIENT = 20;
    static final Duration CLIENT_WINDOW = Duration.ofMinutes(1);
    static final int MAX_FAILURES = 5;
    static final Duration FAILURE_WINDOW = Duration.ofMinutes(15);
    static final Duration LOCK_DURATION = Duration.ofMinutes(15);
    private static final int SWEEP_THRESHOLD = 10_000;

    private final Clock clock;
    private final SlidingWindowLimiter perClient;
    private final Map<String, Deque<Instant>> failures = new ConcurrentHashMap<>();
    private final Map<String, Instant> lockedUntil = new ConcurrentHashMap<>();

    LoginProtection(Clock clock, RateLimiters rateLimiters) {
        this.clock = clock;
        this.perClient = rateLimiters.create(MAX_ATTEMPTS_PER_CLIENT, CLIENT_WINDOW);
    }

    /** Counts an attempt of the client; false when it is over the limit. */
    boolean allowAttempt(String clientKey) {
        return perClient.tryAcquire(clientKey);
    }

    boolean isLocked(String email) {
        Instant until = lockedUntil.get(email);
        if (until == null) return false;
        if (clock.instant().isBefore(until)) return true;
        lockedUntil.remove(email, until);
        return false;
    }

    /** Records a failure; returns true when this failure locked the account. */
    boolean recordFailure(String email) {
        Instant now = clock.instant();
        if (failures.size() > SWEEP_THRESHOLD) sweep(now);
        Deque<Instant> q = failures.computeIfAbsent(email, k -> new ArrayDeque<>());
        synchronized (q) {
            while (!q.isEmpty() && !now.isBefore(q.peekFirst().plus(FAILURE_WINDOW))) q.removeFirst();
            q.addLast(now);
            if (q.size() >= MAX_FAILURES) {
                q.clear();
                lockedUntil.put(email, now.plus(LOCK_DURATION));
                return true;
            }
            return false;
        }
    }

    void recordSuccess(String email) {
        failures.remove(email);
    }

    private void sweep(Instant now) {
        failures.entrySet().removeIf(e -> {
            synchronized (e.getValue()) {
                return e.getValue().isEmpty() || !now.isBefore(e.getValue().peekLast().plus(FAILURE_WINDOW));
            }
        });
        lockedUntil.entrySet().removeIf(e -> !now.isBefore(e.getValue()));
    }

    @Override
    public void reset() {
        failures.clear();
        lockedUntil.clear();
    }
}
