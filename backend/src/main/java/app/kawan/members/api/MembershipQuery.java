package app.kawan.members.api;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Members, memberships and credits for the bookings and check-in module. Every method runs in (or joins) a
 * {@link app.kawan.shared.tenancy.TenantTx} of {@code tenantId}; IDs of other tenants are simply not found.
 * Dates are dates in the tenant's zone ({@link #zone(UUID)}).
 */
public interface MembershipQuery {

    /** The time zone memberships are evaluated in: the zone of the tenant's first location, default Asia/Makassar. */
    ZoneId zone(UUID tenantId);

    /** Today in {@link #zone(UUID)} by the injected clock. */
    LocalDate today(UUID tenantId);

    Optional<MemberInfo> member(UUID tenantId, UUID memberId);

    /** MB-005 / 13.3: a restricted member gets {@code 403 MEMBER_RESTRICTED} on booking and check-in. */
    boolean isRestricted(UUID tenantId, UUID memberId);

    /** All memberships and day passes of the member, oldest first, status evaluated for today. */
    List<MembershipInfo> memberships(UUID tenantId, UUID memberId);

    /**
     * The membership or day pass that gives the member access on {@code date} (BK-003, CI-001, PL-005): a
     * membership with {@code start <= date <= end}, of an ACTIVE member. A regular membership is preferred over a
     * day pass. Empty means {@code NO_ACTIVE_MEMBERSHIP} (booking) or {@code NO_ACCESS_TODAY} (check-in).
     */
    Optional<MembershipInfo> accessOn(UUID tenantId, UUID memberId, LocalDate date);

    /**
     * The period of the membership that contains {@code date}, with the period's credits, credits already reserved
     * in it and its price (13.3: a future period has the plan's full credits minus credits reserved in it).
     */
    CreditPeriod periodOn(UUID tenantId, UUID membershipId, LocalDate date);

    /**
     * Reserves credits for a booking on {@code date} in the period containing that date: {@code used =
     * min(available, required)} (BK-004, 13.3), recorded against {@code bookingId}. Locks the membership row, so
     * concurrent bookings cannot overspend. Returns the hundredths used (0 if none are available).
     */
    long reserveCredits(UUID tenantId, UUID membershipId, LocalDate date, UUID bookingId, long requiredHundredths);

    /** Returns a booking's credits to the period they were taken from (BK-005, MB-003, PL-004); returns the amount. */
    long releaseCredits(UUID tenantId, UUID bookingId);

    /** Credits currently reserved by a booking (0 if none). */
    long reservedFor(UUID tenantId, UUID bookingId);
}
