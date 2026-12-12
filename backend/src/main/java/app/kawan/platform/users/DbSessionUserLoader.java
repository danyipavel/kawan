package app.kawan.platform.users;

import app.kawan.shared.security.AuthUser;
import app.kawan.shared.security.SessionUserLoader;
import app.kawan.shared.tenancy.PlatformTx;
import app.kawan.shared.tenancy.TenantTx;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Reloads the session's account per request: in its tenant's TenantTx, or PlatformTx for PLATFORM_ADMIN. */
@Component
class DbSessionUserLoader implements SessionUserLoader {
    private final UserStore users;
    private final TenantTx tenantTx;
    private final PlatformTx platformTx;

    DbSessionUserLoader(UserStore users, TenantTx tenantTx, PlatformTx platformTx) {
        this.users = users;
        this.tenantTx = tenantTx;
        this.platformTx = platformTx;
    }

    @Override
    public Optional<AuthUser> load(UUID userId, UUID tenantId, int sessionEpoch) {
        return tenantId == null ? platformTx.call(() -> loadInScope(userId, null, sessionEpoch))
            : tenantTx.call(tenantId, () -> loadInScope(userId, tenantId, sessionEpoch));
    }

    private Optional<AuthUser> loadInScope(UUID userId, UUID tenantId, int sessionEpoch) {
        Optional<UserRow> row = users.find(userId);
        if (row.isEmpty()) return Optional.empty();
        UserRow u = row.get();
        if (!u.active() || u.sessionEpoch() != sessionEpoch) return Optional.empty();
        if (tenantId == null ? u.tenantId() != null : !tenantId.equals(u.tenantId())) return Optional.empty();
        List<UUID> locations = u.tenantId() == null ? List.of() : users.locationIds(userId);
        boolean pending = u.role().requiresTotp() && !u.totpEnrolled();
        return Optional.of(new AuthUser(u.id(), u.role(), u.tenantId(), locations, u.language(), u.totpEnrolled(), pending));
    }
}
