package app.kawan.platform.api;

import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

/**
 * Wellbeing protocol training (REQ-WB-005, 13.3): a record with a passed quiz is valid from {@code trainedOn}
 * through the day before the same date 12 months later (month arithmetic with the end-of-month clamp).
 * Methods run in (or join) a TenantTx of {@code tenantId}; {@code on} is the date in the relevant location's zone.
 */
public interface TrainingQuery {
    boolean isTrained(UUID tenantId, UUID userId, LocalDate on);

    /** Same as {@link #isTrained(UUID, UUID, LocalDate)} for the tenant of the running TenantTx. */
    boolean isTrained(UUID userId, LocalDate on);

    /** Active STAFF and ADMIN users of the tenant with valid training on the date. */
    Set<UUID> trainedUsers(UUID tenantId, LocalDate on);
}
