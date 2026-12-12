package app.kawan.platform.auth;

import app.kawan.shared.state.ResettableState;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * Remembers which TOTP time steps each account has used, for as long as such a code could still be accepted,
 * so a code is accepted at most once (REQ-PLT-002). In memory, per instance.
 */
@Component
class TotpReplayGuard implements ResettableState {
    private final Clock clock;
    private final Map<UUID, Map<Long, Instant>> used = new ConcurrentHashMap<>();

    TotpReplayGuard(Clock clock) {
        this.clock = clock;
    }

    /** Marks the step as used; false when it had been used before. */
    boolean markUsed(UUID userId, long step) {
        Instant now = clock.instant();
        Map<Long, Instant> steps = used.computeIfAbsent(userId, k -> new ConcurrentHashMap<>());
        steps.entrySet().removeIf(e -> !now.isBefore(e.getValue()));
        // a code of step s is acceptable until the end of step s + 1 (one step of drift)
        Instant expiry = Instant.ofEpochSecond((step + 2) * TotpCodes.STEP_SECONDS);
        return steps.putIfAbsent(step, expiry.isAfter(now) ? expiry : now.plusSeconds(TotpCodes.STEP_SECONDS)) == null;
    }

    @Override
    public void reset() {
        used.clear();
    }
}
