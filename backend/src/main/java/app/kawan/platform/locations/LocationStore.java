package app.kawan.platform.locations;

import app.kawan.platform.api.LocationInfo;
import app.kawan.platform.api.LocationQuery;
import app.kawan.shared.tenancy.PlatformTx;
import app.kawan.shared.tenancy.TenantTx;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** SQL for {@code location}; implements {@link LocationQuery} for other modules. */
@Component
class LocationStore implements LocationQuery {
    static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String COLUMNS =
        "id, tenant_id, name, slug, address, time_zone, emergency_number, response_window_hours, opening_hours::text as opening_hours";

    private final JdbcClient jdbc;
    private final TenantTx tenantTx;
    private final PlatformTx platformTx;

    LocationStore(JdbcClient jdbc, TenantTx tenantTx, PlatformTx platformTx) {
        this.jdbc = jdbc;
        this.tenantTx = tenantTx;
        this.platformTx = platformTx;
    }

    private static final RowMapper<LocationInfo> MAPPER = (rs, n) -> new LocationInfo(
        rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class), rs.getString("name"), rs.getString("slug"),
        rs.getString("address"), ZoneId.of(rs.getString("time_zone")), rs.getString("emergency_number"),
        rs.getInt("response_window_hours"), parseHours(rs.getString("opening_hours")));

    static Map<DayOfWeek, LocationInfo.OpeningHours> parseHours(String json) {
        Map<String, Map<String, String>> raw = JSON.readValue(json, new TypeReference<Map<String, Map<String, String>>>() {});
        Map<DayOfWeek, LocationInfo.OpeningHours> hours = new EnumMap<>(DayOfWeek.class);
        raw.forEach((day, h) -> hours.put(DayOfWeek.valueOf(day),
            new LocationInfo.OpeningHours(LocalTime.parse(h.get("open")), LocalTime.parse(h.get("close")))));
        return hours;
    }

    @Override
    public Optional<LocationInfo> find(UUID tenantId, UUID locationId) {
        return tenantTx.call(tenantId, () -> jdbc.sql("select " + COLUMNS + " from location where id = :id")
            .param("id", locationId).query(MAPPER).optional());
    }

    @Override
    public List<LocationInfo> list(UUID tenantId) {
        return tenantTx.call(tenantId, () -> jdbc.sql("select " + COLUMNS + " from location order by name, id").query(MAPPER).list());
    }

    @Override
    public Optional<LocationInfo> findByCheckinToken(UUID tenantId, String checkinToken) {
        if (checkinToken == null || checkinToken.length() > 100) return Optional.empty();
        return tenantTx.call(tenantId, () -> jdbc.sql("select " + COLUMNS + " from location where checkin_token = :t")
            .param("t", checkinToken).query(MAPPER).optional());
    }

    @Override
    public Optional<LocationInfo> publicByDiscreetToken(String discreetToken) {
        if (discreetToken == null || discreetToken.length() > 100) return Optional.empty();
        return platformTx.call(() -> jdbc.sql("select " + COLUMNS + " from location where discreet_token = :t")
            .param("t", discreetToken).query(MAPPER).optional());
    }

    @Override
    public Optional<LocationInfo> publicBySlug(String slug) {
        if (slug == null || slug.length() > 40) return Optional.empty();
        return platformTx.call(() -> jdbc.sql("select " + COLUMNS + " from location where slug = :s")
            .param("s", slug).query(MAPPER).optional());
    }
}
