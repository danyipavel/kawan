package app.kawan.platform.locations;

import app.kawan.shared.crypto.Tokens;
import app.kawan.shared.error.ApiException;
import app.kawan.shared.error.ErrorCode;
import app.kawan.shared.error.FieldErrors;
import app.kawan.shared.security.CurrentUser;
import app.kawan.shared.tenancy.CrossTenantGuard;
import app.kawan.shared.tenancy.TenantTx;
import app.kawan.shared.validation.Text;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** REQ-PLT-007 locations: create, edit, rotate the check-in or discreet-channel token. ADMIN only. */
@RestController
class LocationController {
    record LocationBody(String name, String slug, String address, String timeZone, String emergencyNumber,
                        Integer responseWindowHours, Map<String, Map<String, String>> openingHours) {}
    record Created(UUID id, String slug, String checkinToken, String discreetToken) {}
    record Updated(UUID id, String slug) {}
    record RotateBody(String kind) {}
    record Rotated(String token) {}

    private static final Pattern SLUG = Pattern.compile("^[a-z0-9-]{3,40}$");
    private static final Pattern EMERGENCY = Pattern.compile("^\\+?[0-9]{2,15}$");
    private static final Pattern HHMM = Pattern.compile("^([01][0-9]|2[0-3]):[0-5][0-9]$");

    private final TenantTx tenantTx;
    private final JdbcClient jdbc;
    private final CrossTenantGuard guard;
    private final Clock clock;

    LocationController(TenantTx tenantTx, JdbcClient jdbc, CrossTenantGuard guard, Clock clock) {
        this.tenantTx = tenantTx;
        this.jdbc = jdbc;
        this.guard = guard;
        this.clock = clock;
    }

    @PostMapping("/api/v1/admin/locations")
    @ResponseStatus(HttpStatus.CREATED)
    Created create(@RequestBody(required = false) LocationBody body) {
        Valid v = validate(body);
        UUID tenantId = CurrentUser.require().tenantIdOrNotFound();
        UUID id = UUID.randomUUID();
        String checkin = Tokens.random(24);
        String discreet = Tokens.random(24);
        try {
            tenantTx.run(tenantId, () -> jdbc.sql("""
                    insert into location (id, tenant_id, name, slug, address, time_zone, emergency_number,
                                          response_window_hours, opening_hours, checkin_token, discreet_token, created_at, updated_at)
                    values (:id, :tenant, :name, :slug, :address, :tz, :emergency, :window, cast(:hours as jsonb),
                            :checkin, :discreet, :now, :now)""")
                .param("id", id).param("tenant", tenantId).param("name", v.name).param("slug", v.slug)
                .param("address", v.address).param("tz", v.timeZone).param("emergency", v.emergencyNumber)
                .param("window", v.responseWindowHours).param("hours", v.openingHoursJson)
                .param("checkin", checkin).param("discreet", discreet).param("now", now()).update());
        } catch (DuplicateKeyException e) {
            throw new ApiException(ErrorCode.SLUG_TAKEN);
        }
        return new Created(id, v.slug, checkin, discreet);
    }

    @PutMapping("/api/v1/admin/locations/{id}")
    Updated update(@PathVariable UUID id, @RequestBody(required = false) LocationBody body) {
        UUID tenantId = CurrentUser.require().tenantIdOrNotFound();
        if (!exists(tenantId, id)) throw guard.notFound("location", id);
        Valid v = validate(body);
        try {
            tenantTx.run(tenantId, () -> jdbc.sql("""
                    update location set name = :name, slug = :slug, address = :address, time_zone = :tz,
                           emergency_number = :emergency, response_window_hours = :window,
                           opening_hours = cast(:hours as jsonb), updated_at = :now
                     where id = :id""")
                .param("id", id).param("name", v.name).param("slug", v.slug).param("address", v.address)
                .param("tz", v.timeZone).param("emergency", v.emergencyNumber).param("window", v.responseWindowHours)
                .param("hours", v.openingHoursJson).param("now", now()).update());
        } catch (DuplicateKeyException e) {
            throw new ApiException(ErrorCode.SLUG_TAKEN);
        }
        return new Updated(id, v.slug);
    }

    @PostMapping("/api/v1/admin/locations/{id}/rotate-token")
    Rotated rotate(@PathVariable UUID id, @RequestBody(required = false) RotateBody body) {
        UUID tenantId = CurrentUser.require().tenantIdOrNotFound();
        if (!exists(tenantId, id)) throw guard.notFound("location", id);
        String kind = body == null ? null : body.kind();
        String column = "CHECKIN".equals(kind) ? "checkin_token" : "DISCREET".equals(kind) ? "discreet_token" : null;
        if (column == null) throw ApiException.validation("kind");
        String token = Tokens.random(24);
        tenantTx.run(tenantId, () -> jdbc.sql("update location set " + column + " = :token, updated_at = :now where id = :id")
            .param("token", token).param("now", now()).param("id", id).update());
        return new Rotated(token);
    }

    private boolean exists(UUID tenantId, UUID id) {
        return tenantTx.call(tenantId, () -> jdbc.sql("select count(*) from location where id = :id")
            .param("id", id).query(Long.class).single() > 0);
    }

    private record Valid(String name, String slug, String address, String timeZone, String emergencyNumber,
                         int responseWindowHours, String openingHoursJson) {}

    private static Valid validate(LocationBody b) {
        if (b == null) b = new LocationBody(null, null, null, null, null, null, null);
        FieldErrors errors = new FieldErrors();
        errors.check(Text.lengthBetween(b.name(), 1, 120), "name");
        errors.check(b.slug() != null && SLUG.matcher(b.slug()).matches(), "slug");
        errors.check(Text.lengthBetween(b.address(), 1, 300), "address");
        errors.check(validZone(b.timeZone()), "timeZone");
        errors.check(b.emergencyNumber() != null && EMERGENCY.matcher(b.emergencyNumber().strip()).matches(), "emergencyNumber");
        int window = b.responseWindowHours() == null ? 24 : b.responseWindowHours();
        errors.check(window >= 1 && window <= 48, "responseWindowHours");
        String hours = openingHours(b.openingHours());
        errors.check(hours != null, "openingHours");
        errors.throwIfAny();
        return new Valid(Text.trim(b.name()), b.slug(), Text.trim(b.address()), b.timeZone().strip(),
            b.emergencyNumber().strip(), window, hours);
    }

    private static boolean validZone(String tz) {
        if (tz == null || !tz.contains("/")) return false;
        try {
            return ZoneId.getAvailableZoneIds().contains(tz.strip()) && ZoneId.of(tz.strip()) != null;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Canonical JSON of the opening hours, or null when invalid. Missing weekdays are closed. */
    private static String openingHours(Map<String, Map<String, String>> raw) {
        if (raw == null) return "{}";
        Map<String, Map<String, String>> canonical = new LinkedHashMap<>();
        for (DayOfWeek day : DayOfWeek.values()) {
            Map<String, String> h = raw.get(day.name());
            if (h == null) continue;
            String open = h.get("open");
            String close = h.get("close");
            if (open == null || close == null || !HHMM.matcher(open).matches() || !HHMM.matcher(close).matches()) return null;
            try {
                if (!LocalTime.parse(open).isBefore(LocalTime.parse(close))) return null;
            } catch (DateTimeParseException e) {
                return null;
            }
            canonical.put(day.name(), Map.of("open", open, "close", close));
        }
        for (String key : raw.keySet()) {
            try {
                DayOfWeek.valueOf(key);
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
        return LocationStore.JSON.writeValueAsString(canonical);
    }

    private OffsetDateTime now() {
        return OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC);
    }
}
