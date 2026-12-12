package app.kawan.validation.bookings;

import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.IntegrationTest;
import app.kawan.support.World;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Shared helpers for the booking and check-in validation tests (REQ-BK-*, REQ-CI-*).
 *
 * <p>The clock starts on Monday 2026-12-14 10:00 Asia/Makassar (each {@code world.tenant()} advances it by
 * about 31 s). The fixture location is open 08:00–20:00 Monday to Saturday and closed on Sunday.
 * Sessions expire after 30 minutes idle (PLT-002), so every clock jump of more than a few minutes is
 * followed by {@link #relogin(World.Member)} / {@link #reloginAdmin(World.Tenant)}.
 */
abstract class BookingValidationBase extends IntegrationTest {

    static final ZoneId MAKASSAR = ZoneId.of("Asia/Makassar");

    // Calendar of the test week (2026-12-14 is a Monday).
    static final String SUN_BEFORE = "2026-12-13";
    static final String MON = "2026-12-14"; // today
    static final String TUE = "2026-12-15";
    static final String WED = "2026-12-16";
    static final String THU = "2026-12-17";
    static final String FRI = "2026-12-18";
    static final String SAT = "2026-12-19";
    static final String SUN = "2026-12-20";

    // ---------- clock ----------

    /** Sets the clock to a local date-time in the location zone, e.g. {@code "2026-12-14T10:15"}. */
    void setLocalNow(String localDateTime) {
        clock.set(LocalDateTime.parse(localDateTime).atZone(MAKASSAR).toInstant());
    }

    // ---------- sessions ----------

    void relogin(World.Member m) {
        m.api.newSession();
        m.api.post("/api/v1/auth/login", Map.of("email", m.email, "password", World.PASSWORD)).expect(200);
    }

    void reloginAdmin(World.Tenant t) {
        t.admin = world.loginWith2fa(t.adminEmail, World.PASSWORD, t.adminTotpSecret).api();
    }

    /** A second, independent browser logged in as the same member. */
    Api secondBrowser(World.Member m) {
        Api api = world.api();
        api.post("/api/v1/auth/login", Map.of("email", m.email, "password", World.PASSWORD)).expect(200);
        return api;
    }

    // ---------- fixtures ----------

    /** A member with an active monthly FLEX_DESK membership starting today, with the given credits per period. */
    record Booker(World.Member member, String planId, String membershipId) {
        Api api() { return member.api; }
        String id() { return member.id; }
    }

    Booker memberWithCredits(World.Tenant t, String credits) {
        World.Member m = world.member(t);
        String plan = world.flexMonthly(t, credits);
        String membership = world.membership(t, m.id, plan, world.today());
        return new Booker(m, plan, membership);
    }

    /** A member with a day pass (0 credits) for the given date. */
    Booker memberWithDayPass(World.Tenant t, String date) {
        World.Member m = world.member(t);
        String plan = world.plan(t, "DAY_PASS", "DAY", 150_000, "0.00");
        String membership = world.membership(t, m.id, plan, date);
        return new Booker(m, plan, membership);
    }

    /**
     * A member marked restricted (MB-005): the member has a day pass for today and an uninvoiced booking charge
     * for today, so the admin's erasure is refused with 409 ERASURE_BLOCKED and the member becomes restricted.
     * The member has no membership on any other date.
     */
    World.Member restrictedMember(World.Tenant t, String roomId) {
        Booker b = memberWithDayPass(t, MON);
        Api.Res charged = book(b.api(), roomId, MON + "T18:00", MON + "T19:00");
        expectStatus(charged, 201);
        assertThat(chargeMinor(charged)).isPositive();
        Api.Res erase = t.admin.post("/api/v1/admin/members/" + b.id() + "/erase");
        expectError(erase, 409, "ERASURE_BLOCKED");
        return b.member();
    }

    // ---------- bookings ----------

    Api.Res book(Api api, String resourceId, String start, String end) {
        return api.post("/api/v1/bookings", Map.of("resourceId", resourceId, "start", start, "end", end));
    }

    Api.Res bookFor(Api staff, String memberId, String resourceId, String start, String end) {
        return staff.post("/api/v1/bookings", Map.of("resourceId", resourceId, "start", start, "end", end, "memberId", memberId));
    }

    Api.Res cancel(Api api, String bookingId) {
        return api.post("/api/v1/bookings/" + bookingId + "/cancel", Map.of());
    }

    Api.Res cancel(Api api, String bookingId, boolean refund) {
        Map<String, Object> body = new HashMap<>();
        body.put("refund", refund);
        return api.post("/api/v1/bookings/" + bookingId + "/cancel", body);
    }

    /** Books and asserts 201; returns the booking ID. */
    String booked(Api api, String resourceId, String start, String end) {
        Api.Res r = book(api, resourceId, start, end);
        expectStatus(r, 201);
        return r.str("$.id");
    }

    static long chargeMinor(Api.Res r) {
        Object v = r.json("$.chargeMinor");
        assertThat(v).as("chargeMinor in %s", r.body()).isInstanceOf(Number.class);
        return ((Number) v).longValue();
    }

    /** The credit balance of one membership as the staff API reports it (current period). */
    String creditBalance(World.Tenant t, String memberId, String membershipId) {
        Api.Res r = t.admin.get("/api/v1/staff/members/" + memberId + "/memberships");
        expectStatus(r, 200);
        List<Object> values = r.json("$[?(@.id == '" + membershipId + "')].creditBalance");
        assertThat(values).as("membership %s in %s", membershipId, r.body()).hasSize(1);
        return String.valueOf(values.get(0));
    }

    // ---------- assertions ----------

    static void expectStatus(Api.Res r, int status) {
        assertThat(r.status()).as("HTTP status, body: %s", r.body()).isEqualTo(status);
    }

    static void expectError(Api.Res r, int status, String code) {
        expectStatus(r, status);
        assertThat(r.code()).as("error code, body: %s", r.body()).isEqualTo(code);
    }

    static void expectValidationFailed(Api.Res r, String... fields) {
        expectError(r, 422, "VALIDATION_FAILED");
        List<String> actual = r.json("$.fields");
        assertThat(actual).as("fields, body: %s", r.body()).contains(fields);
    }
}
