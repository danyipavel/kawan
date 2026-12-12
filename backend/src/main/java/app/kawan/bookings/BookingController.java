package app.kawan.bookings;

import app.kawan.members.api.Credits;
import app.kawan.members.api.MemberInfo;
import app.kawan.members.api.MembershipInfo;
import app.kawan.members.api.MembershipQuery;
import app.kawan.platform.api.LocationInfo;
import app.kawan.platform.api.LocationQuery;
import app.kawan.shared.audit.AuditAction;
import app.kawan.shared.audit.AuditService;
import app.kawan.shared.error.ApiException;
import app.kawan.shared.error.ErrorCode;
import app.kawan.shared.error.FieldErrors;
import app.kawan.shared.security.AuthUser;
import app.kawan.shared.security.CurrentUser;
import app.kawan.shared.security.Role;
import app.kawan.shared.tenancy.CrossTenantGuard;
import app.kawan.shared.tenancy.TenantTx;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * REQ-BK-002..005: create, read and cancel bookings. A MEMBER books for themselves; STAFF and ADMIN book for a member
 * named by {@code memberId}. STAFF act only on resources of their locations (others answer 404), ADMIN on every
 * location of the tenant.
 *
 * <p>Validation order (BK-003 with 13.3): body fields (422 VALIDATION_FAILED), resource and member (404), then
 * 1 INVALID_TIME_RANGE, 2 BOOKING_IN_PAST, 3 OUTSIDE_OPENING_HOURS, restricted member (403 MEMBER_RESTRICTED),
 * 4 NO_ACTIVE_MEMBERSHIP, 5 BOOKING_CONFLICT (enforced by the exclusion constraint {@code booking_no_overlap}).
 */
@RestController
class BookingController {
    record BookBody(Object resourceId, String start, String end, Object memberId) {}
    record CancelBody(Boolean refund) {}

    static final Duration FREE_CANCELLATION = Duration.ofHours(24);
    private static final String EXCLUSION_VIOLATION = "23P01";

    private final TenantTx tenantTx;
    private final BookingStore store;
    private final MembershipQuery memberships;
    private final LocationQuery locations;
    private final CrossTenantGuard guard;
    private final AuditService audit;
    private final Clock clock;

    BookingController(TenantTx tenantTx, BookingStore store, MembershipQuery memberships, LocationQuery locations,
                      CrossTenantGuard guard, AuditService audit, Clock clock) {
        this.tenantTx = tenantTx;
        this.store = store;
        this.memberships = memberships;
        this.locations = locations;
        this.guard = guard;
        this.audit = audit;
        this.clock = clock;
    }

    // ---------- helpers ----------

    private static UUID uuid(Object value) {
        if (!(value instanceof String s)) return null;
        try {
            return UUID.fromString(s.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static LocalDateTime localDateTime(String value) {
        if (value == null) return null;
        try {
            return LocalDateTime.parse(value.strip());
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** Whether the staff user may act on the location (ADMIN: all of the tenant, STAFF: assigned locations). */
    static boolean canUseLocation(AuthUser user, UUID locationId) {
        return user.role() == Role.ADMIN || (user.role() == Role.STAFF && user.hasLocation(locationId));
    }

    private static boolean onQuarterHour(LocalDateTime t) {
        return t.getMinute() % 15 == 0 && t.getSecond() == 0 && t.getNano() == 0;
    }

    /** {@code round_half_up(a × b / c)} without overflow. */
    static long mulDivHalfUp(long a, long b, long c) {
        return BigDecimal.valueOf(a).multiply(BigDecimal.valueOf(b)).divide(BigDecimal.valueOf(c), 0, RoundingMode.HALF_UP)
            .longValueExact();
    }

    /** {@code ceil(a × b / c)} without overflow. */
    static long mulDivCeil(long a, long b, long c) {
        return BigDecimal.valueOf(a).multiply(BigDecimal.valueOf(b)).divide(BigDecimal.valueOf(c), 0, RoundingMode.CEILING)
            .longValueExact();
    }

    private static boolean isExclusionViolation(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql && EXCLUSION_VIOLATION.equals(sql.getSQLState())) return true;
        }
        return false;
    }

    static Map<String, Object> view(BookingStore.Booking b, ZoneId zone) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", b.id());
        out.put("status", b.status());
        out.put("resourceId", b.resourceId());
        out.put("locationId", b.locationId());
        out.put("memberId", b.memberId());
        out.put("start", LocalDateTime.ofInstant(b.startAt(), zone).toString());
        out.put("end", LocalDateTime.ofInstant(b.endAt(), zone).toString());
        out.put("startUtc", b.startAt().toString());
        out.put("endUtc", b.endAt().toString());
        out.put("creditsUsed", Credits.format(b.creditsUsed()));
        out.put("creditsReturned", Credits.format(b.creditsReturned()));
        out.put("priceMinor", b.priceMinor());
        out.put("chargeMinor", b.chargeMinor());
        out.put("currency", b.currency());
        out.put("createdAt", b.createdAt().toString());
        out.put("cancelledAt", b.cancelledAt() == null ? null : b.cancelledAt().toString());
        return out;
    }

    private ZoneId zoneOf(UUID tenantId, UUID locationId) {
        return locations.find(tenantId, locationId).map(LocationInfo::timeZone).orElseGet(() -> memberships.zone(tenantId));
    }

    // ---------- BK-002..004 create ----------

    @PostMapping("/api/v1/bookings")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Object> create(@RequestBody(required = false) BookBody body) {
        AuthUser user = CurrentUser.require();
        UUID tenantId = user.tenantIdOrNotFound();
        BookBody b = body == null ? new BookBody(null, null, null, null) : body;

        FieldErrors errors = new FieldErrors();
        UUID resourceId = uuid(b.resourceId());
        errors.check(resourceId != null, "resourceId");
        LocalDateTime start = localDateTime(b.start());
        errors.check(start != null, "start");
        LocalDateTime end = localDateTime(b.end());
        errors.check(end != null, "end");
        UUID memberId;
        if (user.role() == Role.MEMBER) {
            if (b.memberId() != null && !user.userId().equals(uuid(b.memberId()))) throw ApiException.forbidden();
            memberId = user.userId();
        } else if (user.role() == Role.STAFF || user.role() == Role.ADMIN) {
            memberId = uuid(b.memberId());
            errors.check(memberId != null, "memberId");
        } else {
            throw ApiException.notFound();
        }
        errors.throwIfAny();

        BookingStore.Resource resource = tenantTx.call(tenantId, () -> store.findResource(resourceId))
            .orElseThrow(() -> guard.notFound("resource", resourceId));
        if (user.role() != Role.MEMBER && !canUseLocation(user, resource.locationId())) throw ApiException.notFound();
        MemberInfo member = memberships.member(tenantId, memberId).orElseThrow(() -> guard.notFound("member", memberId));
        LocationInfo location = locations.find(tenantId, resource.locationId()).orElseThrow(ApiException::notFound);
        ZoneId zone = location.timeZone();

        // 1. INVALID_TIME_RANGE
        if (!end.isAfter(start) || !start.toLocalDate().equals(end.toLocalDate()) || !onQuarterHour(start) || !onQuarterHour(end)
            || Duration.between(start, end).toMinutes() < 15) {
            throw new ApiException(ErrorCode.INVALID_TIME_RANGE);
        }
        Instant startAt = start.atZone(zone).toInstant();
        Instant endAt = end.atZone(zone).toInstant();
        Instant now = clock.instant();
        // 2. BOOKING_IN_PAST (start == now is allowed)
        if (startAt.isBefore(now)) throw new ApiException(ErrorCode.BOOKING_IN_PAST);
        // 3. OUTSIDE_OPENING_HOURS (the location's hours; a weekday without hours is closed)
        LocationInfo.OpeningHours hours = location.openingHours().get(start.getDayOfWeek());
        if (hours == null || start.toLocalTime().isBefore(hours.open()) || end.toLocalTime().isAfter(hours.close())) {
            throw new ApiException(ErrorCode.OUTSIDE_OPENING_HOURS);
        }
        // 13.3: restricted members after step 3, before step 4
        if (member.restricted()) throw new ApiException(ErrorCode.MEMBER_RESTRICTED);
        // 4. NO_ACTIVE_MEMBERSHIP
        LocalDate date = start.toLocalDate();
        MembershipInfo membership = memberships.accessOn(tenantId, memberId, date)
            .orElseThrow(() -> new ApiException(ErrorCode.NO_ACTIVE_MEMBERSHIP));

        // 5. BOOKING_CONFLICT, then credits first and the charge (BK-004, 13.3)
        long minutes = Duration.between(start, end).toMinutes();
        long price = mulDivHalfUp(resource.hourlyPriceMinor(), minutes, 60);
        long required = mulDivCeil(resource.creditsPerHour(), minutes, 60);
        UUID id = UUID.randomUUID();
        BookingStore.Booking booked = tenantTx.call(tenantId, () -> {
            store.lockResource(resource.id());
            try {
                store.insertBooking(tenantId, id, resource.id(), resource.locationId(), memberId, membership.id(), startAt, endAt,
                    date, price, resource.currency(), user.userId(), now);
            } catch (DataAccessException e) {
                if (isExclusionViolation(e)) throw new ApiException(ErrorCode.BOOKING_CONFLICT);
                throw e;
            }
            long used = required == 0 ? 0 : memberships.reserveCredits(tenantId, membership.id(), date, id, required);
            long charge = required == 0 ? price : mulDivHalfUp(price, required - used, required);
            store.setCharge(id, used, charge);
            return store.findBooking(id).orElseThrow();
        });
        return view(booked, zone);
    }

    // ---------- read ----------

    /** The booking if the caller may see it: 404 for other tenants and other locations (STAFF), 403 for other members. */
    private BookingStore.Booking visible(AuthUser user, UUID tenantId, UUID id, boolean lock) {
        Optional<BookingStore.Booking> found = tenantTx.call(tenantId, () -> lock ? store.lockBooking(id) : store.findBooking(id));
        BookingStore.Booking b = found.orElseThrow(() -> guard.notFound("booking", id));
        if (user.role() == Role.MEMBER) {
            if (!b.memberId().equals(user.userId())) throw ApiException.forbidden();
        } else if (!canUseLocation(user, b.locationId())) {
            throw ApiException.notFound();
        }
        return b;
    }

    @GetMapping("/api/v1/bookings/{id}")
    Map<String, Object> read(@PathVariable UUID id) {
        AuthUser user = CurrentUser.require();
        UUID tenantId = user.tenantIdOrNotFound();
        BookingStore.Booking b = visible(user, tenantId, id, false);
        return view(b, zoneOf(tenantId, b.locationId()));
    }

    // ---------- BK-005 cancel ----------

    @PostMapping("/api/v1/bookings/{id}/cancel")
    Map<String, Object> cancel(@PathVariable UUID id, @RequestBody(required = false) CancelBody body) {
        AuthUser user = CurrentUser.require();
        UUID tenantId = user.tenantIdOrNotFound();
        boolean refundRequested = body != null && Boolean.TRUE.equals(body.refund());
        visible(user, tenantId, id, false);
        BookingStore.Booking cancelled = tenantTx.call(tenantId, () -> {
            BookingStore.Booking b = visible(user, tenantId, id, true);
            Instant now = clock.instant();
            if (b.cancelled() || !now.isBefore(b.startAt())) throw new ApiException(ErrorCode.CANCELLATION_NOT_ALLOWED);
            boolean moreThan24h = b.startAt().isAfter(now.plus(FREE_CANCELLATION));
            boolean staffRefund = !moreThan24h && refundRequested && user.role() != Role.MEMBER;
            boolean refund = moreThan24h || staffRefund;
            long returned = refund ? memberships.releaseCredits(tenantId, id) : 0;
            store.cancel(id, refund, returned, user.userId(), now);
            if (staffRefund) audit.record(AuditAction.BOOKING_REFUNDED, id);
            return store.findBooking(id).orElseThrow();
        });
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", cancelled.id());
        out.put("status", cancelled.status());
        out.put("creditsReturned", Credits.format(cancelled.creditsReturned()));
        out.put("chargeMinor", cancelled.chargeMinor());
        out.put("currency", cancelled.currency());
        return out;
    }
}
