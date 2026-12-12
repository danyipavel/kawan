package app.kawan.shared.security;

import app.kawan.shared.error.ApiException;
import java.util.List;
import java.util.UUID;

/**
 * The logged-in user, reloaded from the database on every request (so role, location and account changes apply
 * at once). {@code tenantId} is null only for PLATFORM_ADMIN. For a MEMBER {@code locationIds} is empty.
 * {@code enrolmentPending} is true for STAFF/ADMIN/PLATFORM_ADMIN without TOTP: such a session may only enrol.
 */
public record AuthUser(UUID userId, Role role, UUID tenantId, List<UUID> locationIds, String language, boolean totpEnrolled,
                       boolean enrolmentPending) {

    /** The tenant, or {@code 404 NOT_FOUND} for a user without one (PLATFORM_ADMIN on tenant data, REQ-PLT-001). */
    public UUID tenantIdOrNotFound() {
        if (tenantId == null) throw ApiException.notFound();
        return tenantId;
    }

    public boolean is(Role r) { return role == r; }

    public boolean hasLocation(UUID locationId) { return locationIds.contains(locationId); }
}
