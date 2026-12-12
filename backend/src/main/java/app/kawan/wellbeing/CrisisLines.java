package app.kawan.wellbeing;

import app.kawan.shared.tenancy.TenantTx;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Crisis lines of a location (REQ-WB-009): queries used by the admin API, the public pages and readiness. */
@Component
class CrisisLines {
    /** Indonesia's national emergency number, shown when a location has no active crisis line (REQ-WB-009). */
    static final String NATIONAL_FALLBACK = "112";

    record Line(UUID id, UUID locationId, String name, String contact, List<String> languages, String hours,
                LocalDate verifiedOn, boolean active) {}

    private static final RowMapper<Line> MAPPER = (rs, n) -> new Line(rs.getObject("id", UUID.class),
        rs.getObject("location_id", UUID.class), rs.getString("name"), rs.getString("contact"),
        Arrays.asList((String[]) rs.getArray("languages").getArray()), rs.getString("hours"),
        rs.getObject("verified_on", LocalDate.class), rs.getBoolean("active"));

    private static final String COLUMNS = "id, location_id, name, contact, languages, hours, verified_on, active";

    private final TenantTx tenantTx;
    private final JdbcClient jdbc;

    CrisisLines(TenantTx tenantTx, JdbcClient jdbc) {
        this.tenantTx = tenantTx;
        this.jdbc = jdbc;
    }

    List<Line> all(UUID tenantId, UUID locationId) {
        return tenantTx.call(tenantId, () -> jdbc.sql("select " + COLUMNS
                + " from wb_crisis_line where location_id = :l order by name, id")
            .param("l", locationId).query(MAPPER).list());
    }

    List<Line> active(UUID tenantId, UUID locationId) {
        return tenantTx.call(tenantId, () -> jdbc.sql("select " + COLUMNS
                + " from wb_crisis_line where location_id = :l and active order by name, id")
            .param("l", locationId).query(MAPPER).list());
    }

    /** 13.3: stale when {@code today >= verifiedOn + 6 months + 1 day} (month clamp of plusMonths). */
    static boolean stale(LocalDate verifiedOn, LocalDate today) {
        return today.isAfter(verifiedOn.plusMonths(6));
    }
}
