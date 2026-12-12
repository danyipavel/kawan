package app.kawan.shared.ratelimit;

import app.kawan.shared.state.ResettableState;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.stereotype.Component;

/**
 * Factory for in-memory sliding-window limiters bound to the injected clock. Hold the returned limiter in a field:
 * <pre>
 * this.submissions = rateLimiters.create(5, Duration.ofMinutes(1));
 * if (!submissions.tryAcquire(clientKey)) throw new ApiException(ErrorCode.RATE_LIMITED);
 * </pre>
 * Limits are per application instance.
 */
@Component
public class RateLimiters implements ResettableState {
    private final Clock clock;
    private final List<SlidingWindowLimiter> created = new CopyOnWriteArrayList<>();

    public RateLimiters(Clock clock) {
        this.clock = clock;
    }

    public SlidingWindowLimiter create(int max, Duration window) {
        SlidingWindowLimiter limiter = new SlidingWindowLimiter(clock, max, window);
        created.add(limiter);
        return limiter;
    }

    @Override
    public void reset() {
        created.forEach(SlidingWindowLimiter::reset);
    }
}
