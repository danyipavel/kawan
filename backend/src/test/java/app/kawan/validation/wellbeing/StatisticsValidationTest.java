package app.kawan.validation.wellbeing;

import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.World;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** REQ-WB-012 wellbeing statistics, with the 13.1 suppression rules and the 13.3 statistics math. */
class StatisticsValidationTest extends WellbeingValidationBase {

    private static final String HIDDEN = "fewer than 5";

    private Api.Res stats(Api admin, String locationId) {
        return admin.get("/api/v1/admin/wellbeing/stats?locationId=" + locationId);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> month(Api.Res res, String month) {
        List<Map<String, Object>> m = res.json("$.months[?(@.month=='" + month + "')]");
        assertThat(m).as("month " + month).hasSize(1);
        return m.get(0);
    }

    private Map<String, Object> currentMonth(World.Wellbeing w) {
        Api.Res res = stats(reloginAdmin(w.tenant), w.tenant.locationId);
        assertThat(res.status()).isEqualTo(200);
        return month(res, "2026-12");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> handOff(Map<String, Object> month) {
        Object h = month.get("handOff");
        return h == null ? Map.of() : (Map<String, Object>) h;
    }

    /** Submits {@code count} requests now; claims the first offsets.length of them at the given minute offsets. */
    private List<String> submitAndClaimAt(World.Wellbeing w, int count, int... claimMinutes) {
        Instant t0 = clock.instant();
        List<String> ids = submitMany(w, count, "stats");
        for (int i = 0; i < claimMinutes.length; i++) {
            clock.set(t0.plus(Duration.ofMinutes(claimMinutes[i])));
            claim(w.trainedStaff.api, ids.get(i)).expect(200);
        }
        return ids;
    }

    /** Submits and claims requests at minute 1 and records the given hand-off types, one per request. */
    private void withHandOffs(World.Wellbeing w, Map<String, Integer> perType) {
        int total = perType.values().stream().mapToInt(Integer::intValue).sum();
        List<String> ids = submitMany(w, total, "handoff");
        clock.advance(Duration.ofMinutes(1));
        int i = 0;
        for (var e : perType.entrySet()) {
            for (int k = 0; k < e.getValue(); k++, i++) {
                claim(w.trainedStaff.api, ids.get(i)).expect(200);
                handOff(w.trainedStaff.api, ids.get(i), e.getKey()).expect(200);
            }
        }
    }

    private World.Wellbeing newWorld() { return world.wellbeing(); }

    // ---------- suppression ----------

    @Test
    @DisplayName("REQ-WB-012: a month with 4 requests shows every figure, including 0, as 'fewer than 5'")
    void fourRequestsAllHidden() {
        World.Wellbeing w = newWorld();
        List<String> ids = submitAndClaimAt(w, 4, 3, 5);
        handOff(w.trainedStaff.api, ids.get(0), "PEER_SUPPORT").expect(200);
        Map<String, Object> m = currentMonth(w);
        assertThat(m.get("requests")).isEqualTo(HIDDEN);
        assertThat(m.get("medianMinutesToClaim")).isEqualTo(HIDDEN);
        assertThat(m.get("notClaimed")).isEqualTo(HIDDEN);
        for (Object v : handOff(m).values()) assertThat(v).isEqualTo(HIDDEN);
    }

    @Test
    @DisplayName("REQ-WB-012: a month with 5 requests shows the number 5 and a hand-off count of 5; zero cells stay 0")
    void fiveRequestsShown() {
        World.Wellbeing w = newWorld();
        withHandOffs(w, Map.of("PEER_SUPPORT", 5));
        Map<String, Object> m = currentMonth(w);
        assertThat(m.get("requests")).isEqualTo(5);
        assertThat(handOff(m).get("PEER_SUPPORT")).isEqualTo(5);
        for (String type : HAND_OFF_TYPES) {
            if (!type.equals("PEER_SUPPORT") && handOff(m).containsKey(type)) assertThat(handOff(m).get(type)).as(type).isEqualTo(0);
        }
    }

    @Test
    @DisplayName("REQ-WB-012: exactly one hidden hand-off cell (2) also hides the smallest other non-zero cell (5) so it cannot be derived from the total")
    void secondarySuppressionSingleOther() {
        World.Wellbeing w = newWorld();
        withHandOffs(w, new java.util.LinkedHashMap<>(Map.of("PEER_SUPPORT", 5, "PROFESSIONAL", 2)));
        Map<String, Object> m = currentMonth(w);
        assertThat(m.get("requests")).isEqualTo(7);
        assertThat(handOff(m).get("PROFESSIONAL")).isEqualTo(HIDDEN);
        assertThat(handOff(m).get("PEER_SUPPORT")).isEqualTo(HIDDEN);
    }

    @Test
    @DisplayName("REQ-WB-012: secondary suppression hides the smallest other non-zero cell (5) and keeps the larger one (6) visible")
    void secondarySuppressionSmallest() {
        World.Wellbeing w = newWorld();
        var perType = new java.util.LinkedHashMap<String, Integer>();
        perType.put("PEER_SUPPORT", 5);
        perType.put("PROFESSIONAL", 6);
        perType.put("TELEHEALTH", 1);
        withHandOffs(w, perType);
        Map<String, Object> m = currentMonth(w);
        assertThat(m.get("requests")).isEqualTo(12);
        assertThat(handOff(m).get("TELEHEALTH")).isEqualTo(HIDDEN);
        assertThat(handOff(m).get("PEER_SUPPORT")).isEqualTo(HIDDEN);
        assertThat(handOff(m).get("PROFESSIONAL")).isEqualTo(6);
    }

    @Test
    @DisplayName("REQ-WB-012: with two hidden hand-off cells no secondary suppression applies")
    void twoHiddenNoSecondary() {
        World.Wellbeing w = newWorld();
        var perType = new java.util.LinkedHashMap<String, Integer>();
        perType.put("PEER_SUPPORT", 5);
        perType.put("PROFESSIONAL", 2);
        perType.put("TELEHEALTH", 3);
        withHandOffs(w, perType);
        Map<String, Object> m = currentMonth(w);
        assertThat(m.get("requests")).isEqualTo(10);
        assertThat(handOff(m).get("PROFESSIONAL")).isEqualTo(HIDDEN);
        assertThat(handOff(m).get("TELEHEALTH")).isEqualTo(HIDDEN);
        assertThat(handOff(m).get("PEER_SUPPORT")).isEqualTo(5);
    }

    // ---------- math ----------

    @Test
    @DisplayName("REQ-WB-012: the median minutes to claim of an odd count (1, 2, 7, 8, 20) is the middle value 7")
    void medianOdd() {
        World.Wellbeing w = newWorld();
        submitAndClaimAt(w, 5, 1, 2, 7, 8, 20);
        Map<String, Object> m = currentMonth(w);
        assertThat(m.get("requests")).isEqualTo(5);
        assertThat(m.get("medianMinutesToClaim")).isEqualTo(7);
    }

    @Test
    @DisplayName("REQ-WB-012: the median of an even count (1, 2, 3, 4, 10, 11) is the mean of the middle values rounded half up (3.5 -> 4); unclaimed requests are excluded")
    void medianEvenHalfUp() {
        World.Wellbeing w = newWorld();
        submitAndClaimAt(w, 7, 1, 2, 3, 4, 10, 11);
        Map<String, Object> m = currentMonth(w);
        assertThat(m.get("requests")).isEqualTo(7);
        assertThat(m.get("medianMinutesToClaim")).isEqualTo(4);
    }

    @Test
    @DisplayName("REQ-WB-012: 'not claimed' is counted separately from the claimed requests")
    void notClaimedCounted() {
        World.Wellbeing w = newWorld();
        submitAndClaimAt(w, 10, 1, 2, 3, 4, 5);
        Map<String, Object> m = currentMonth(w);
        assertThat(m.get("requests")).isEqualTo(10);
        assertThat(m.get("notClaimed")).isEqualTo(5);
        assertThat(m.get("medianMinutesToClaim")).isEqualTo(3);
    }

    @Test
    @DisplayName("REQ-WB-012: requests are grouped by month of submission in the location time zone (23:59 on 31 Dec vs 00:00 on 1 Jan)")
    void monthInLocationZone() {
        World.Wellbeing w = newWorld();
        clock.set(makassar("2026-12-31T23:59:00"));
        for (int i = 0; i < 5; i++) submitCode(w.tenant, "december " + i);
        clock.set(makassar("2027-01-01T00:00:00"));
        for (int i = 0; i < 5; i++) submitCode(w.tenant, "january " + i);
        Api.Res res = stats(reloginAdmin(w.tenant), w.tenant.locationId);
        assertThat(res.status()).isEqualTo(200);
        assertThat(month(res, "2026-12").get("requests")).isEqualTo(5);
        assertThat(month(res, "2027-01").get("requests")).isEqualTo(5);
    }

    @Test
    @DisplayName("REQ-WB-012: withdrawn requests are not counted (6 submitted, 1 withdrawn gives 5)")
    void withdrawnNotCounted() {
        World.Wellbeing w = newWorld();
        List<String> codes = new ArrayList<>();
        for (int i = 0; i < 6; i++) codes.add(submitCode(w.tenant, "withdraw stats " + i));
        withdraw(codes.get(0)).expect(204);
        assertThat(currentMonth(w).get("requests")).isEqualTo(5);
    }

    @Test
    @DisplayName("REQ-WB-012: after the retention job deleted closed requests, figures still count each request exactly once")
    void statisticsSurviveRetention() {
        World.Wellbeing w = newWorld();
        List<String> ids = submitAndClaimAt(w, 5, 2, 2, 2, 2, 2);
        for (String id : ids) {
            handOff(w.trainedStaff.api, id, "PROFESSIONAL").expect(200);
            w.trainedStaff.api.post(req(id) + "/close").expect(200);
        }
        Map<String, Object> before = currentMonth(w);
        assertThat(before.get("requests")).isEqualTo(5);
        assertThat(before.get("medianMinutesToClaim")).isEqualTo(2);
        assertThat(handOff(before).get("PROFESSIONAL")).isEqualTo(5);

        clock.advance(Duration.ofDays(31));
        runJobs();
        runJobs();
        Map<String, Object> after = currentMonth(w);
        assertThat(after.get("requests")).isEqualTo(5);
        assertThat(after.get("medianMinutesToClaim")).isEqualTo(2);
        assertThat(handOff(after).get("PROFESSIONAL")).isEqualTo(5);
    }

    // ---------- identity and access ----------

    @Test
    @DisplayName("REQ-WB-012: statistics are never shown per staff member (no staff ID, email or name in the response)")
    void notPerStaff() {
        World.Wellbeing w = newWorld();
        submitAndClaimAt(w, 5, 1, 2, 3, 4, 5);
        Api.Res res = stats(reloginAdmin(w.tenant), w.tenant.locationId);
        assertThat(res.status()).isEqualTo(200);
        assertThat(res.body()).doesNotContain(w.trainedStaff.userId).doesNotContain(w.trainedStaff.email)
            .doesNotContain("Made Staff").doesNotContain("claimedBy");
    }

    @Test
    @DisplayName("REQ-WB-012: STAFF opening wellbeing statistics gets 403 FORBIDDEN")
    void staffForbidden() {
        World.Wellbeing w = newWorld();
        var res = stats(w.trainedStaff.api, w.tenant.locationId);
        assertThat(res.status()).isEqualTo(403);
        assertThat(res.code()).isEqualTo("FORBIDDEN");
    }

    @Test
    @DisplayName("REQ-WB-012: an admin asking for the statistics of another tenant's location gets 404 NOT_FOUND")
    void otherTenantNotFound() {
        World.Wellbeing w = newWorld();
        World.Wellbeing other = newWorld();
        var res = stats(other.tenant.admin, w.tenant.locationId);
        assertThat(res.status()).isEqualTo(404);
        assertThat(res.code()).isEqualTo("NOT_FOUND");
    }
}
