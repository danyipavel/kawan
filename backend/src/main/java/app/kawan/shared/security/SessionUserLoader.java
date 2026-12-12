package app.kawan.shared.security;

import java.util.Optional;
import java.util.UUID;

/** Loads the user of a session on every request (implemented by the platform users package). */
public interface SessionUserLoader {
    /**
     * The current state of the account, or empty when it no longer exists, is not active, or its session epoch
     * changed (password reset, 2FA reset, disabled).
     */
    Optional<AuthUser> load(UUID userId, UUID tenantId, int sessionEpoch);
}
