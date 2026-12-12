package app.kawan.bookings;

import app.kawan.members.api.MemberInfo;
import app.kawan.members.api.MembershipQuery;
import app.kawan.platform.api.LocationInfo;
import app.kawan.platform.api.LocationQuery;
import app.kawan.shared.error.ApiException;
import app.kawan.shared.error.ErrorCode;
import app.kawan.shared.security.AuthUser;
import app.kawan.shared.security.CurrentUser;
import app.kawan.shared.security.Role;
import app.kawan.shared.tenancy.CrossTenantGuard;
import app.kawan.shared.tenancy.TenantTx;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REQ-CI-001 check-in by the location's QR token (MEMBER) and REQ-CI-002 the presence list (STAFF of the location,
 * ADMIN). "Today" is the location's date. Check-in does not depend on opening hours; a refused check-in sends no
 * notification.
 */
@RestController
class CheckinController {
    private final TenantTx tenantTx;
    private final BookingStore store;
    private final MembershipQuery memberships;
    private final LocationQuery locations;
    private final CrossTenantGuard guard;
    private final Clock clock;

    CheckinController(TenantTx tenantTx, BookingStore store, MembershipQuery memberships, LocationQuery locations,
                      CrossTenantGuard guard, Clock clock) {
        this.tenantTx = tenantTx;
        this.store = store;
        this.memberships = memberships;
        this.locations = locations;
        this.guard = guard;
        this.clock = clock;
    }

    @PostMapping("/api/v1/checkin/{token}")
    Map<String, Object> checkin(@PathVariable String token) {
        AuthUser user = CurrentUser.require();
        if (user.role() != Role.MEMBER) throw ApiException.forbidden();
        UUID tenantId = user.tenantIdOrNotFound();
        UUID memberId = user.userId();
        LocationInfo location = locations.findByCheckinToken(tenantId, token).orElseThrow(ApiException::notFound);
        BookingStore.Checkin c = tenantTx.call(tenantId, () -> {
            Instant now = clock.instant();
            LocalDate today = LocalDate.ofInstant(now, location.timeZone());
            MemberInfo member = memberships.member(tenantId, memberId).orElseThrow(ApiException::notFound);
            if (member.restricted()) throw new ApiException(ErrorCode.MEMBER_RESTRICTED);
            if (memberships.accessOn(tenantId, memberId, today).isEmpty()) throw new ApiException(ErrorCode.NO_ACCESS_TODAY);
            return store.checkin(tenantId, location.id(), memberId, today, now);
        });
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("checkinId", c.id());
        out.put("at", c.at().toString());
        out.put("locationId", c.locationId());
        out.put("date", c.date().toString());
        return out;
    }

    @GetMapping("/api/v1/staff/locations/{locationId}/presence")
    List<Map<String, Object>> presence(@PathVariable UUID locationId) {
        AuthUser user = CurrentUser.require();
        UUID tenantId = user.tenantIdOrNotFound();
        LocationInfo location = locations.find(tenantId, locationId).orElseThrow(() -> guard.notFound("location", locationId));
        if (!BookingController.canUseLocation(user, location.id())) throw ApiException.notFound();
        return tenantTx.call(tenantId, () -> {
            LocalDate today = LocalDate.ofInstant(clock.instant(), location.timeZone());
            return store.checkinsOn(location.id(), today).stream().map(c -> {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("checkinId", c.id());
                row.put("memberId", c.memberId());
                row.put("fullName", memberships.member(tenantId, c.memberId()).map(MemberInfo::fullName).orElse(null));
                row.put("at", c.at().toString());
                return row;
            }).toList();
        });
    }
}
