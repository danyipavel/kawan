package app.kawan.members.api;

import java.time.LocalDate;
import java.util.UUID;

/**
 * A membership or day pass. {@code endDate} is inclusive and null while open-ended; {@code status} is evaluated for
 * the date the query was made for (normally today in the tenant's zone).
 */
public record MembershipInfo(UUID id, UUID memberId, UUID planId, AccessType accessType, PlanPeriod period,
                             String currency, LocalDate startDate, LocalDate endDate, MembershipStatus status) {

    public boolean isDayPass() { return accessType == AccessType.DAY_PASS; }

    /** Whether the membership gives access on {@code date} (start <= date <= end). */
    public boolean covers(LocalDate date) {
        return !date.isBefore(startDate) && (endDate == null || !date.isAfter(endDate));
    }
}
