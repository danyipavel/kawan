package app.kawan.platform.api;

import java.util.UUID;

/**
 * Login accounts of members, for the members module (REQ-PLT-006). All methods must be called inside a
 * {@link app.kawan.shared.tenancy.TenantTx} of {@code tenantId} and join it; mails are sent after commit.
 * The account ID may be the member ID (recommended), so {@code /auth/me} userId equals the member's ID.
 */
public interface MemberAccounts {
    /**
     * Creates a MEMBER account (no password yet) and mails a single-use invitation valid 72 hours. Throws
     * {@code 409 EMAIL_TAKEN} if any account of the tenant (member, staff or admin) has the email.
     */
    void createMemberAccount(UUID tenantId, UUID accountId, String email, String language);

    /** Changes the login email (rectification); {@code 409 EMAIL_TAKEN} if another account of the tenant has it. */
    void changeEmail(UUID tenantId, UUID accountId, String email);

    /** Disables the account and ends its sessions (deactivation keeps the email). */
    void disable(UUID tenantId, UUID accountId);

    /** Erasure (MB-005): deletes email and name from the account, disables it and ends its sessions. */
    void erase(UUID tenantId, UUID accountId);
}
