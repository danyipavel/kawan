package app.kawan.members.api;

import java.util.UUID;

/**
 * Implemented by the bookings module (1a) and later invoicing (1b): whether the member has charges not yet
 * invoiced or unpaid invoices. Such a member cannot be erased ({@code 409 ERASURE_BLOCKED}, MB-005) nor erased by
 * retention (MB-006). Called inside a {@code TenantTx} of {@code tenantId}. Without an implementation: false.
 */
public interface MemberCharges {
    boolean hasUninvoicedCharges(UUID tenantId, UUID memberId);
}
