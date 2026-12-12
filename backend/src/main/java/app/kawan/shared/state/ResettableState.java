package app.kawan.shared.state;

/**
 * In-memory, clock-bound state (rate limiters, lockout counters, TOTP replay caches, per-client keys).
 *
 * <p>Every bean holding such state implements this interface. Production never calls {@link #reset()}; the
 * validation tests do before each test, because they move the injected clock back to the same instant and would
 * otherwise see the counters of earlier tests. Module rate limiters (WB-001, WB-004) must implement it too, or use
 * {@link app.kawan.shared.ratelimit.RateLimiters}, which already does.
 */
public interface ResettableState {
    /** Forgets all state. */
    void reset();
}
