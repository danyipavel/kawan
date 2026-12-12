package app.kawan.wellbeing;

import app.kawan.platform.api.LocationInfo;
import app.kawan.platform.api.LocationQuery;
import app.kawan.shared.security.CurrentUser;
import app.kawan.shared.tenancy.CrossTenantGuard;
import app.kawan.shared.tenancy.TenantTx;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REQ-WB-012 statistics per calendar month of submission (location time zone), computed only from the anonymous
 * statistics rows (one per request, kept after the request is deleted, removed on withdrawal), so live and deleted
 * requests are counted exactly once. Suppression (13.1): every count from 1 to 4 is shown as "fewer than 5"; a month
 * with fewer than 5 requests shows every figure (including 0) as "fewer than 5"; when exactly one hand-off cell is
 * hidden, the smallest other non-zero hand-off cell is hidden too. The median is shown only when at least 5 requests
 * of the month were claimed. Never per staff member.
 */
@RestController
class StatisticsController {
    static final String HIDDEN = "fewer than 5";
    private static final List<String> HAND_OFF_TYPES = List.of("NONE", "PEER_SUPPORT", "PROFESSIONAL", "TELEHEALTH",
        "CRISIS_LINE", "EMERGENCY");

    private record Row(String month, Integer secondsToClaim, String handOffType) {}

    private final TenantTx tenantTx;
    private final JdbcClient jdbc;
    private final LocationQuery locations;
    private final CrossTenantGuard guard;

    StatisticsController(TenantTx tenantTx, JdbcClient jdbc, LocationQuery locations, CrossTenantGuard guard) {
        this.tenantTx = tenantTx;
        this.jdbc = jdbc;
        this.locations = locations;
        this.guard = guard;
    }

    @GetMapping("/api/v1/admin/wellbeing/stats")
    Map<String, Object> stats(@RequestParam UUID locationId) {
        UUID tenantId = CurrentUser.require().tenantIdOrNotFound();
        LocationInfo location = locations.find(tenantId, locationId).orElseThrow(() -> guard.notFound("location", locationId));
        List<Row> rows = tenantTx.call(tenantId, () -> jdbc.sql(
                "select month, seconds_to_claim, hand_off_type from wb_statistic where location_id = :l")
            .param("l", location.id())
            .query((rs, n) -> new Row(rs.getString("month"), (Integer) rs.getObject("seconds_to_claim"), rs.getString("hand_off_type")))
            .list());
        Map<String, List<Row>> byMonth = new TreeMap<>();
        for (Row r : rows) byMonth.computeIfAbsent(r.month(), k -> new ArrayList<>()).add(r);
        List<Map<String, Object>> months = new ArrayList<>();
        byMonth.forEach((month, list) -> months.add(month(month, list)));
        return Map.of("months", months);
    }

    private static Map<String, Object> month(String month, List<Row> rows) {
        int total = rows.size();
        List<Integer> claimed = rows.stream().map(Row::secondsToClaim).filter(s -> s != null).sorted().toList();
        int notClaimed = total - claimed.size();
        Map<String, Integer> handOff = new LinkedHashMap<>();
        for (String t : HAND_OFF_TYPES) handOff.put(t, 0);
        for (Row r : rows) if (r.handOffType() != null) handOff.merge(r.handOffType(), 1, Integer::sum);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("month", month);
        if (total < 5) {
            out.put("requests", HIDDEN);
            out.put("medianMinutesToClaim", HIDDEN);
            out.put("notClaimed", HIDDEN);
            Map<String, Object> hidden = new LinkedHashMap<>();
            for (String t : HAND_OFF_TYPES) hidden.put(t, HIDDEN);
            out.put("handOff", hidden);
            return out;
        }
        out.put("requests", total);
        out.put("medianMinutesToClaim", claimed.isEmpty() ? null : claimed.size() < 5 ? HIDDEN : medianMinutes(claimed));
        out.put("notClaimed", cell(notClaimed));

        Map<String, Object> cells = new LinkedHashMap<>();
        List<String> hiddenTypes = new ArrayList<>();
        for (String t : HAND_OFF_TYPES) {
            Object c = cell(handOff.get(t));
            if (HIDDEN.equals(c)) hiddenTypes.add(t);
            cells.put(t, c);
        }
        if (hiddenTypes.size() == 1) {
            String smallest = null;
            for (String t : HAND_OFF_TYPES) {
                int v = handOff.get(t);
                if (hiddenTypes.contains(t) || v == 0) continue;
                if (smallest == null || v < handOff.get(smallest)) smallest = t;
            }
            if (smallest != null) cells.put(smallest, HIDDEN);
        }
        out.put("handOff", cells);
        return out;
    }

    private static Object cell(int value) { return value >= 1 && value <= 4 ? HIDDEN : value; }

    /** 13.3: median over claimed requests; even count: mean of the two middle values; rounded half up to minutes. */
    static int medianMinutes(List<Integer> sortedSeconds) {
        int n = sortedSeconds.size();
        BigDecimal seconds = n % 2 == 1 ? BigDecimal.valueOf(sortedSeconds.get(n / 2))
            : BigDecimal.valueOf((long) sortedSeconds.get(n / 2 - 1) + sortedSeconds.get(n / 2)).divide(BigDecimal.valueOf(2));
        return seconds.divide(BigDecimal.valueOf(60), 0, RoundingMode.HALF_UP).intValue();
    }
}
