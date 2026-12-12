package app.kawan.members;

import app.kawan.members.api.FutureBookingsCanceller;
import app.kawan.members.api.MemberActivity;
import app.kawan.members.api.MemberCharges;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** The hooks other modules implement; every call is a no-op (or "nothing") while no implementation exists. */
@Component
class Hooks {
    private final ObjectProvider<FutureBookingsCanceller> cancellers;
    private final ObjectProvider<MemberCharges> charges;
    private final ObjectProvider<MemberActivity> activity;

    Hooks(ObjectProvider<FutureBookingsCanceller> cancellers, ObjectProvider<MemberCharges> charges,
          ObjectProvider<MemberActivity> activity) {
        this.cancellers = cancellers;
        this.charges = charges;
        this.activity = activity;
    }

    void cancelBookingsStartingAfter(UUID tenantId, UUID memberId, Instant now) {
        cancellers.orderedStream().forEach(c -> c.cancelBookingsStartingAfter(tenantId, memberId, now));
    }

    void cancelBookingsAfterMembershipEnd(UUID tenantId, UUID memberId, UUID membershipId, LocalDate endDate) {
        cancellers.orderedStream().forEach(c -> c.cancelBookingsAfterMembershipEnd(tenantId, memberId, membershipId, endDate));
    }

    boolean hasUninvoicedCharges(UUID tenantId, UUID memberId) {
        return charges.orderedStream().anyMatch(c -> c.hasUninvoicedCharges(tenantId, memberId));
    }

    Optional<LocalDate> firstCheckinDate(UUID tenantId, UUID memberId) {
        return activity.orderedStream().map(a -> a.firstCheckinDate(tenantId, memberId)).flatMap(Optional::stream)
            .min(LocalDate::compareTo);
    }

    List<Map<String, Object>> exportBookings(UUID tenantId, UUID memberId) {
        List<Map<String, Object>> all = new ArrayList<>();
        activity.orderedStream().forEach(a -> all.addAll(a.exportBookings(tenantId, memberId)));
        return all;
    }

    List<Map<String, Object>> exportCheckins(UUID tenantId, UUID memberId) {
        List<Map<String, Object>> all = new ArrayList<>();
        activity.orderedStream().forEach(a -> all.addAll(a.exportCheckins(tenantId, memberId)));
        return all;
    }
}
