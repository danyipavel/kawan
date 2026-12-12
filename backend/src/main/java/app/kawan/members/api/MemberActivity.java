package app.kawan.members.api;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Implemented by the bookings / check-in module: data the members module shows or exports. Called inside a
 * {@code TenantTx} of {@code tenantId}. Without an implementation: no check-ins and no bookings.
 */
public interface MemberActivity {

    /** Date (location zone) of the member's first check-in, for {@code monthsOfStay} (CI-003). */
    Optional<LocalDate> firstCheckinDate(UUID tenantId, UUID memberId);

    /** The member's bookings for the MB-005 export (JSON-serialisable maps; each with at least {@code id}). */
    List<Map<String, Object>> exportBookings(UUID tenantId, UUID memberId);

    /** The member's check-ins for the MB-005 export (JSON-serialisable maps). */
    List<Map<String, Object>> exportCheckins(UUID tenantId, UUID memberId);
}
