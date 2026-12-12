package app.kawan.shared.security;

import app.kawan.shared.error.ApiException;
import app.kawan.shared.error.ErrorCode;
import java.util.Optional;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Access to the logged-in user of the current request. Never take tenant or location from headers, paths or
 * bodies: use {@code CurrentUser.require().tenantIdOrNotFound()} (or {@code TenantTx.inCurrentTenant}).
 */
public final class CurrentUser {
    private CurrentUser() {}

    public static Optional<AuthUser> get() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        return a != null && a.getPrincipal() instanceof AuthUser u ? Optional.of(u) : Optional.empty();
    }

    /** The user, or {@code 401 UNAUTHENTICATED}. */
    public static AuthUser require() {
        return get().orElseThrow(() -> new ApiException(ErrorCode.UNAUTHENTICATED));
    }
}
