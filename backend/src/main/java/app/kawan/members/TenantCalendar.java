package app.kawan.members;

import app.kawan.shared.tenancy.TenantTx;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Dates of memberships are dates in the tenant's zone: the zone of its first location (default Asia/Makassar,
 * wave1.md section 1), read with the injected clock.
 */
@Component
class TenantCalendar {
    static final ZoneId DEFAULT_ZONE = ZoneId.of("Asia/Makassar");

    private final TenantTx tenantTx;
    private final JdbcClient jdbc;
    private final Clock clock;

    TenantCalendar(TenantTx tenantTx, JdbcClient jdbc, Clock clock) {
        this.tenantTx = tenantTx;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    ZoneId zone(UUID tenantId) {
        String zone = tenantTx.call(tenantId, () -> jdbc.sql("select time_zone from location order by created_at, id limit 1")
            .query(String.class).optional().orElse(null));
        if (zone == null) return DEFAULT_ZONE;
        try {
            return ZoneId.of(zone);
        } catch (DateTimeException e) {
            return DEFAULT_ZONE;
        }
    }

    LocalDate today(UUID tenantId) {
        return LocalDate.ofInstant(clock.instant(), zone(tenantId));
    }

    Clock clock() { return clock; }
}
