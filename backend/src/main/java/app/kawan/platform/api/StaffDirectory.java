package app.kawan.platform.api;

import java.util.List;
import java.util.UUID;

/**
 * Staff and admin accounts of a tenant for notifications and access checks (wellbeing escalation mails, readiness).
 * Methods run in (or join) a TenantTx of {@code tenantId}.
 */
public interface StaffDirectory {
    record StaffMember(UUID userId, String role, String email, String language, List<UUID> locationIds) {}

    /** Active ADMIN accounts of the tenant. */
    List<StaffMember> admins(UUID tenantId);

    /** Active STAFF and ADMIN accounts of the tenant. */
    List<StaffMember> staffAndAdmins(UUID tenantId);
}
