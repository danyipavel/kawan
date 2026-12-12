package app.kawan.bookings;

import app.kawan.members.api.Credits;
import app.kawan.members.api.FutureBookingsCanceller;
import app.kawan.members.api.MemberActivity;
import app.kawan.members.api.MemberCharges;
import app.kawan.members.api.MembershipQuery;
import app.kawan.shared.tenancy.TenantTx;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * The members module's hooks: cancelling future bookings (MB-003, MB-005, PL-004) with credits returned in full,
 * uninvoiced charges (MB-005, MB-006) and the activity shown in the profile and the export (CI-003, MB-005). Called
 * inside a TenantTx of the tenant (joined here).
 */
@Component
class BookingHooks implements FutureBookingsCanceller, MemberCharges, MemberActivity {
    private final TenantTx tenantTx;
    private final BookingStore store;
    private final MembershipQuery memberships;
    private final Clock clock;

    BookingHooks(TenantTx tenantTx, BookingStore store, MembershipQuery memberships, Clock clock) {
        this.tenantTx = tenantTx;
        this.store = store;
        this.memberships = memberships;
        this.clock = clock;
    }

    private void cancelWithFullRefund(UUID tenantId, BookingStore.Booking b) {
        long returned = memberships.releaseCredits(tenantId, b.id());
        store.cancel(b.id(), true, returned, null, clock.instant());
    }

    @Override
    public void cancelBookingsStartingAfter(UUID tenantId, UUID memberId, Instant now) {
        tenantTx.run(tenantId, () -> {
            for (BookingStore.Booking b : store.lockActiveStartingAfter(memberId, now)) cancelWithFullRefund(tenantId, b);
        });
    }

    @Override
    public void cancelBookingsAfterMembershipEnd(UUID tenantId, UUID memberId, UUID membershipId, LocalDate endDate) {
        tenantTx.run(tenantId, () -> {
            for (BookingStore.Booking b : store.lockActiveAfterDate(memberId, endDate)) {
                if (memberships.accessOn(tenantId, memberId, b.bookingDate()).isPresent()) continue; // covered by another one
                cancelWithFullRefund(tenantId, b);
            }
        });
    }

    /** 1a: a booking whose current charge is above 0 (not removed by a refunding cancellation) is not yet invoiced. */
    @Override
    public boolean hasUninvoicedCharges(UUID tenantId, UUID memberId) {
        return tenantTx.call(tenantId, () -> store.hasCharges(memberId));
    }

    @Override
    public Optional<LocalDate> firstCheckinDate(UUID tenantId, UUID memberId) {
        return tenantTx.call(tenantId, () -> store.firstCheckinDate(memberId));
    }

    @Override
    public List<Map<String, Object>> exportBookings(UUID tenantId, UUID memberId) {
        return tenantTx.call(tenantId, () -> store.ofMember(memberId).stream().map(b -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", b.id().toString());
            row.put("resourceId", b.resourceId().toString());
            row.put("locationId", b.locationId().toString());
            row.put("date", b.bookingDate().toString());
            row.put("startUtc", b.startAt().toString());
            row.put("endUtc", b.endAt().toString());
            row.put("status", b.status());
            row.put("creditsUsed", Credits.format(b.creditsUsed()));
            row.put("creditsReturned", Credits.format(b.creditsReturned()));
            row.put("priceMinor", b.priceMinor());
            row.put("chargeMinor", b.chargeMinor());
            row.put("currency", b.currency());
            row.put("createdAt", b.createdAt().toString());
            row.put("cancelledAt", b.cancelledAt() == null ? null : b.cancelledAt().toString());
            return row;
        }).toList());
    }

    @Override
    public List<Map<String, Object>> exportCheckins(UUID tenantId, UUID memberId) {
        return tenantTx.call(tenantId, () -> store.checkinsOfMember(memberId).stream().map(c -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", c.id().toString());
            row.put("locationId", c.locationId().toString());
            row.put("date", c.date().toString());
            row.put("at", c.at().toString());
            return row;
        }).toList());
    }
}
