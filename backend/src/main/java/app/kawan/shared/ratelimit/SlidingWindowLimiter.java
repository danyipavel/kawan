package app.kawan.shared.ratelimit;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * "At most {@code max} events per key within {@code window}" with the section 1 "within" rule: an event at
 * {@code t} counts while {@code now < t + window}. The ({@code max}+1)-th event inside the window is refused.
 * Keys are kept in memory only (never persisted or logged); use an HMAC of a client address as key where the
 * requirement asks for it. Create instances through {@link RateLimiters}, so tests can reset them.
 */
public final class SlidingWindowLimiter {
    private static final int SWEEP_THRESHOLD = 10_000;

    private final Clock clock;
    private final int max;
    private final Duration window;
    private final Map<String, Deque<Instant>> events = new ConcurrentHashMap<>();

    SlidingWindowLimiter(Clock clock, int max, Duration window) {
        this.clock = clock;
        this.max = max;
        this.window = window;
    }

    /** Records an event for the key and returns true, or returns false (recording nothing) when over the limit. */
    public boolean tryAcquire(String key) {
        Instant now = clock.instant();
        if (events.size() > SWEEP_THRESHOLD) sweep(now);
        Deque<Instant> q = events.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (q) {
            prune(q, now);
            if (q.size() >= max) return false;
            q.addLast(now);
            return true;
        }
    }

    /** Events of the key currently inside the window. */
    public int count(String key) {
        Deque<Instant> q = events.get(key);
        if (q == null) return 0;
        synchronized (q) {
            prune(q, clock.instant());
            return q.size();
        }
    }

    void reset() { events.clear(); }

    private void prune(Deque<Instant> q, Instant now) {
        while (!q.isEmpty() && (!now.isBefore(q.peekFirst().plus(window)) || q.peekFirst().isAfter(now.plus(window)))) {
            q.removeFirst();
        }
    }

    private void sweep(Instant now) {
        events.entrySet().removeIf(e -> {
            synchronized (e.getValue()) {
                prune(e.getValue(), now);
                return e.getValue().isEmpty();
            }
        });
    }
}
