package app.kawan.bookings;

import app.kawan.members.api.Credits;
import app.kawan.platform.api.LocationInfo;
import app.kawan.platform.api.LocationQuery;
import app.kawan.shared.error.FieldErrors;
import app.kawan.shared.security.CurrentUser;
import app.kawan.shared.tenancy.CrossTenantGuard;
import app.kawan.shared.tenancy.TenantTx;
import app.kawan.shared.validation.Text;
import java.time.Clock;
import java.util.Currency;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** REQ-BK-001: bookable resources of a location (ADMIN). Resources use the location's opening hours. */
@RestController
class ResourceController {
    record ResourceBody(String name, String kind, Integer capacity, Long hourlyPriceMinor, String currency, Object creditsPerHour) {}

    static final Set<String> KINDS = Set.of("MEETING_ROOM", "DESK", "PHONE_BOOTH");
    static final long MAX_PRICE = 100_000_000L;
    static final long MAX_CREDITS_PER_HOUR = 10_000L; // 100.00

    private final TenantTx tenantTx;
    private final BookingStore store;
    private final LocationQuery locations;
    private final CrossTenantGuard guard;
    private final Clock clock;

    ResourceController(TenantTx tenantTx, BookingStore store, LocationQuery locations, CrossTenantGuard guard, Clock clock) {
        this.tenantTx = tenantTx;
        this.store = store;
        this.locations = locations;
        this.guard = guard;
        this.clock = clock;
    }

    static boolean isCurrency(String code) {
        if (code == null || !code.matches("^[A-Z]{3}$")) return false;
        try {
            Currency.getInstance(code);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    @PostMapping("/api/v1/admin/locations/{locationId}/resources")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Object> create(@PathVariable UUID locationId, @RequestBody(required = false) ResourceBody body) {
        UUID tenantId = CurrentUser.require().tenantIdOrNotFound();
        LocationInfo location = locations.find(tenantId, locationId).orElseThrow(() -> guard.notFound("location", locationId));
        ResourceBody b = body == null ? new ResourceBody(null, null, null, null, null, null) : body;
        FieldErrors errors = new FieldErrors();
        errors.check(Text.lengthBetween(b.name(), 1, 80), "name");
        String kind = b.kind() == null ? null : b.kind().strip();
        errors.check(kind != null && KINDS.contains(kind), "kind");
        errors.check(b.capacity() != null && b.capacity() >= 1 && b.capacity() <= 100, "capacity");
        errors.check(b.hourlyPriceMinor() != null && b.hourlyPriceMinor() >= 0 && b.hourlyPriceMinor() <= MAX_PRICE, "hourlyPriceMinor");
        errors.check(isCurrency(b.currency()), "currency");
        Long credits = Credits.parse(b.creditsPerHour());
        errors.check(credits != null && credits >= 0 && credits <= MAX_CREDITS_PER_HOUR, "creditsPerHour");
        errors.throwIfAny();

        BookingStore.Resource r = new BookingStore.Resource(UUID.randomUUID(), location.id(), Text.trim(b.name()), kind,
            b.capacity(), b.hourlyPriceMinor(), b.currency(), credits);
        tenantTx.run(tenantId, () -> store.insertResource(tenantId, r, clock.instant()));
        return Map.of("id", r.id());
    }
}
