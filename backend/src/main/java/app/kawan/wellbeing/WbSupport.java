package app.kawan.wellbeing;

import app.kawan.platform.api.LocationInfo;
import app.kawan.platform.api.LocationQuery;
import app.kawan.platform.api.TrainingQuery;
import app.kawan.shared.error.ApiException;
import app.kawan.shared.error.ErrorCode;
import app.kawan.shared.security.AuthUser;
import app.kawan.shared.security.CurrentUser;
import app.kawan.shared.security.Role;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Time, zone and access helpers shared by the wellbeing classes. */
@Component
class WbSupport {
    static final ZoneId DEFAULT_ZONE = ZoneId.of("Asia/Makassar");

    private final Clock clock;
    private final LocationQuery locations;
    private final TrainingQuery training;

    WbSupport(Clock clock, LocationQuery locations, TrainingQuery training) {
        this.clock = clock;
        this.locations = locations;
        this.training = training;
    }

    Instant now() { return clock.instant(); }

    static OffsetDateTime utc(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime t = rs.getObject(column, OffsetDateTime.class);
        return t == null ? null : t.toInstant();
    }

    static String iso(Instant instant) { return instant == null ? null : instant.toString(); }

    LocalDate today(ZoneId zone) { return LocalDate.ofInstant(clock.instant(), zone); }

    /** "Today" in the easternmost zone: a verification or training date cannot lie after it. */
    LocalDate latestToday() { return LocalDate.ofInstant(clock.instant(), ZoneOffset.ofHours(14)); }

    static LocalDate parseDate(String s) {
        try {
            return s == null ? null : LocalDate.parse(s.strip());
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** The zone used to decide a user's training validity: their first location, else the tenant's first location. */
    ZoneId zoneOf(AuthUser user) {
        UUID tenantId = user.tenantIdOrNotFound();
        for (UUID loc : user.locationIds()) {
            var info = locations.find(tenantId, loc);
            if (info.isPresent()) return info.get().timeZone();
        }
        List<LocationInfo> all = locations.list(tenantId);
        return all.isEmpty() ? DEFAULT_ZONE : all.get(0).timeZone();
    }

    /**
     * The logged-in STAFF or ADMIN with valid protocol training, else {@code 403 TRAINING_REQUIRED} (REQ-WB-005,
     * access matrix 7.1). PLATFORM_ADMIN never gets here (404 at the security layer and in tenantIdOrNotFound).
     */
    AuthUser requireTrained() {
        AuthUser user = CurrentUser.require();
        UUID tenantId = user.tenantIdOrNotFound();
        if (user.role() != Role.STAFF && user.role() != Role.ADMIN) throw ApiException.forbidden();
        if (!training.isTrained(tenantId, user.userId(), today(zoneOf(user)))) {
            throw new ApiException(ErrorCode.TRAINING_REQUIRED);
        }
        return user;
    }

    /** Whether the user's role and locations give access to requests of the location (7.1). */
    static boolean canSee(AuthUser user, UUID locationId) {
        return user.role() == Role.ADMIN || (user.role() == Role.STAFF && user.hasLocation(locationId));
    }
}
