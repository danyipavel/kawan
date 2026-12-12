package app.kawan.members.api;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Implemented by the bookings module. The members module calls it inside a {@code TenantTx} of {@code tenantId}
 * (join it). Cancelled bookings return their credits in full ({@link MembershipQuery#releaseCredits}). Without an
 * implementation the calls are no-ops.
 */
public interface FutureBookingsCanceller {

    /**
     * MB-003 deactivation and MB-005 erasure: cancel the member's bookings that start after {@code now}; a booking
     * in progress stays.
     */
    void cancelBookingsStartingAfter(UUID tenantId, UUID memberId, Instant now);

    /**
     * PL-004: the membership ended (the day after {@code endDate} began); cancel the member's bookings on dates after
     * {@code endDate} that are not covered by another membership or day pass of the member.
     */
    void cancelBookingsAfterMembershipEnd(UUID tenantId, UUID memberId, UUID membershipId, LocalDate endDate);
}
