package app.kawan.validation.bookings;

import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.World;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * REQ-CI-001 Check-in by QR, REQ-CI-002 Who is here today, REQ-CI-003 Length of stay (with the 13.3 month
 * clamp rule and the restricted-member rule).
 */
class CheckinValidationTest extends BookingValidationBase {

    private Api.Res checkin(Api api, String token) {
        return api.post("/api/v1/checkin/" + token);
    }

    private Api.Res presence(Api staff, String locationId) {
        return staff.get("/api/v1/staff/locations/" + locationId + "/presence");
    }

    private Api reloginStaff(World.Staff s) {
        s.api = world.loginWith2fa(s.email, World.PASSWORD, s.totpSecret).api();
        return s.api;
    }

    // =====================================================================================================
    // REQ-CI-001 Check-in by QR
    // =====================================================================================================

    @Test
    @DisplayName("REQ-CI-001: a member with an active membership checks in and gets 200 with checkinId and time")
    void activeMemberChecksIn() {
        World.Tenant t = world.tenant();
        Booker b = memberWithCredits(t, "0.00");
        Api.Res r = checkin(b.api(), t.checkinToken);
        expectStatus(r, 200);
        assertThat(r.str("$.checkinId")).isNotBlank();
        assertThat(r.str("$.at")).isNotBlank();
    }

    @Test
    @DisplayName("REQ-CI-001: a second check-in on the same day returns the existing check-in (same checkinId and time)")
    void secondCheckinSameDayReturnsExisting() {
        World.Tenant t = world.tenant();
        Booker b = memberWithCredits(t, "0.00");
        Api.Res first = checkin(b.api(), t.checkinToken);
        expectStatus(first, 200);
        setLocalNow(MON + "T17:00");
        relogin(b.member());
        Api.Res second = checkin(b.api(), t.checkinToken);
        expectStatus(second, 200);
        assertThat(second.str("$.checkinId")).isEqualTo(first.str("$.checkinId"));
        assertThat(second.str("$.at")).isEqualTo(first.str("$.at"));
        reloginAdmin(t);
        Api.Res list = presence(t.admin, t.locationId);
        expectStatus(list, 200);
        List<String> ids = list.json("$[*].memberId");
        assertThat(ids).containsExactly(b.id());
    }

    @Test
    @DisplayName("REQ-CI-001: a check-in on the next day creates a new check-in")
    void nextDayNewCheckin() {
        World.Tenant t = world.tenant();
        Booker b = memberWithCredits(t, "0.00");
        Api.Res first = checkin(b.api(), t.checkinToken);
        expectStatus(first, 200);
        setLocalNow(TUE + "T09:00");
        relogin(b.member());
        Api.Res second = checkin(b.api(), t.checkinToken);
        expectStatus(second, 200);
        assertThat(second.str("$.checkinId")).isNotEqualTo(first.str("$.checkinId"));
    }

    @Test
    @DisplayName("REQ-CI-001: a member with a day pass for today checks in (200)")
    void dayPassTodayChecksIn() {
        World.Tenant t = world.tenant();
        Booker b = memberWithDayPass(t, MON);
        expectStatus(checkin(b.api(), t.checkinToken), 200);
    }

    @Test
    @DisplayName("REQ-CI-001: a member without any membership gets 403 NO_ACCESS_TODAY and no notification is sent")
    void noMembershipNoAccess() {
        World.Tenant t = world.tenant();
        World.Member m = world.member(t);
        mail.clear();
        expectError(checkin(m.api, t.checkinToken), 403, "NO_ACCESS_TODAY");
        assertThat(mail.all()).isEmpty();
    }

    @Test
    @DisplayName("REQ-CI-001: a member whose membership starts tomorrow gets 403 NO_ACCESS_TODAY today and no notification is sent")
    void scheduledMembershipNoAccessToday() {
        World.Tenant t = world.tenant();
        World.Member m = world.member(t);
        world.membership(t, m.id, world.flexMonthly(t, "0.00"), TUE);
        mail.clear();
        expectError(checkin(m.api, t.checkinToken), 403, "NO_ACCESS_TODAY");
        assertThat(mail.all()).isEmpty();
    }

    @Test
    @DisplayName("REQ-CI-001: a member whose day pass is for tomorrow gets 403 NO_ACCESS_TODAY today")
    void dayPassTomorrowNoAccessToday() {
        World.Tenant t = world.tenant();
        Booker b = memberWithDayPass(t, TUE);
        mail.clear();
        expectError(checkin(b.api(), t.checkinToken), 403, "NO_ACCESS_TODAY");
        assertThat(mail.all()).isEmpty();
    }

    @Test
    @DisplayName("REQ-CI-001: a member whose day pass was yesterday gets 403 NO_ACCESS_TODAY")
    void dayPassYesterdayNoAccessToday() {
        World.Tenant t = world.tenant();
        Booker b = memberWithDayPass(t, MON);
        expectStatus(checkin(b.api(), t.checkinToken), 200);
        setLocalNow(TUE + "T09:00");
        relogin(b.member());
        mail.clear();
        expectError(checkin(b.api(), t.checkinToken), 403, "NO_ACCESS_TODAY");
        assertThat(mail.all()).isEmpty();
    }

    @Test
    @DisplayName("REQ-CI-001: a member whose membership ended yesterday gets 403 NO_ACCESS_TODAY")
    void endedMembershipNoAccess() {
        World.Tenant t = world.tenant();
        Booker b = memberWithCredits(t, "0.00");
        expectStatus(t.admin.post("/api/v1/staff/memberships/" + b.membershipId() + "/cancel", Map.of("endDate", MON)), 200);
        expectStatus(checkin(b.api(), t.checkinToken), 200);
        setLocalNow(TUE + "T09:00");
        relogin(b.member());
        expectError(checkin(b.api(), t.checkinToken), 403, "NO_ACCESS_TODAY");
    }

    @Test
    @DisplayName("REQ-CI-001: a restricted member gets 403 MEMBER_RESTRICTED on check-in")
    void restrictedMemberCannotCheckIn() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        World.Member m = restrictedMember(t, room); // has a day pass for today
        expectError(checkin(m.api, t.checkinToken), 403, "MEMBER_RESTRICTED");
    }

    @Test
    @DisplayName("REQ-CI-001: check-in without a session answers 401 UNAUTHENTICATED and records nothing")
    void anonymousCheckin() {
        World.Tenant t = world.tenant();
        expectError(checkin(anonymous(), t.checkinToken), 401, "UNAUTHENTICATED");
        Api.Res list = presence(t.admin, t.locationId);
        expectStatus(list, 200);
        assertThat(list.<List<Object>>json("$")).isEmpty();
    }

    @Test
    @DisplayName("REQ-CI-001: an unknown check-in token answers 404 NOT_FOUND")
    void unknownToken() {
        World.Tenant t = world.tenant();
        Booker b = memberWithCredits(t, "0.00");
        expectError(checkin(b.api(), "unknown-token-" + World.unique("x")), 404, "NOT_FOUND");
    }

    @Test
    @DisplayName("REQ-CI-001: a member scanning the check-in QR of another tenant's location answers 404 NOT_FOUND")
    void otherTenantToken() {
        World.Tenant t = world.tenant();
        World.Tenant other = world.tenant();
        Booker b = memberWithCredits(t, "0.00");
        expectError(checkin(b.api(), other.checkinToken), 404, "NOT_FOUND");
        Api.Res list = presence(other.admin, other.locationId);
        expectStatus(list, 200);
        assertThat(list.<List<Object>>json("$")).isEmpty();
    }

    @Test
    @DisplayName("REQ-CI-001: STAFF calling the check-in endpoint answers 403 FORBIDDEN")
    void staffCannotCheckIn() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        expectError(checkin(s.api, t.checkinToken), 403, "FORBIDDEN");
    }

    // =====================================================================================================
    // REQ-CI-002 Who is here today
    // =====================================================================================================

    @Test
    @DisplayName("REQ-CI-002: staff see today's checked-in members newest first with memberId, fullName and time")
    void presenceNewestFirst() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        Booker first = memberWithCredits(t, "0.00");
        Booker second = memberWithCredits(t, "0.00");
        Booker absent = memberWithCredits(t, "0.00");
        setLocalNow(MON + "T10:05");
        expectStatus(checkin(first.api(), t.checkinToken), 200);
        setLocalNow(MON + "T10:20");
        expectStatus(checkin(second.api(), t.checkinToken), 200);
        Api.Res r = presence(s.api, t.locationId);
        expectStatus(r, 200);
        List<String> ids = r.json("$[*].memberId");
        assertThat(ids).containsExactly(second.id(), first.id());
        assertThat(ids).doesNotContain(absent.id());
        List<String> names = r.json("$[*].fullName");
        assertThat(names).allSatisfy(n -> assertThat(n).startsWith("Nomad "));
        List<String> times = r.json("$[*].at");
        assertThat(times).hasSize(2).doesNotContainNull();
    }

    @Test
    @DisplayName("REQ-CI-002: yesterday's check-ins are not listed today")
    void presenceOnlyToday() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        Booker yesterday = memberWithCredits(t, "0.00");
        Booker today = memberWithCredits(t, "0.00");
        expectStatus(checkin(yesterday.api(), t.checkinToken), 200);
        setLocalNow(TUE + "T09:00");
        relogin(today.member());
        reloginStaff(s);
        expectStatus(checkin(today.api(), t.checkinToken), 200);
        Api.Res r = presence(s.api, t.locationId);
        expectStatus(r, 200);
        List<String> ids = r.json("$[*].memberId");
        assertThat(ids).containsExactly(today.id());
    }

    @Test
    @DisplayName("REQ-CI-002: 'today' is the location's day – a check-in at 19:30 is listed at 23:30 but not at 00:30 the next local day")
    void presenceUsesLocationTimeZone() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        Booker b = memberWithCredits(t, "0.00");
        setLocalNow(MON + "T19:30");
        relogin(b.member());
        expectStatus(checkin(b.api(), t.checkinToken), 200);
        setLocalNow(MON + "T23:30"); // 15:30 UTC
        reloginStaff(s);
        Api.Res late = presence(s.api, t.locationId);
        expectStatus(late, 200);
        assertThat(late.<List<String>>json("$[*].memberId")).containsExactly(b.id());
        setLocalNow(TUE + "T00:30"); // still Monday 16:30 in UTC
        reloginStaff(s);
        Api.Res nextDay = presence(s.api, t.locationId);
        expectStatus(nextDay, 200);
        assertThat(nextDay.<List<Object>>json("$")).isEmpty();
    }

    @Test
    @DisplayName("REQ-CI-002: a MEMBER requesting the presence list answers 403 FORBIDDEN")
    void memberCannotSeePresence() {
        World.Tenant t = world.tenant();
        Booker b = memberWithCredits(t, "0.00");
        expectError(presence(b.api(), t.locationId), 403, "FORBIDDEN");
    }

    @Test
    @DisplayName("REQ-CI-002: staff of another tenant requesting this location's presence list answers 404 NOT_FOUND")
    void otherTenantCannotSeePresence() {
        World.Tenant t = world.tenant();
        World.Tenant other = world.tenant();
        Booker b = memberWithCredits(t, "0.00");
        expectStatus(checkin(b.api(), t.checkinToken), 200);
        expectError(presence(other.admin, t.locationId), 404, "NOT_FOUND");
    }

    // =====================================================================================================
    // REQ-CI-003 Length of stay
    // =====================================================================================================

    private Integer monthsOfStay(World.Tenant t, String memberId) {
        Api.Res r = t.admin.get("/api/v1/staff/members/" + memberId);
        expectStatus(r, 200);
        assertThat(r.body()).as("profile must contain monthsOfStay").contains("\"monthsOfStay\"");
        Object v = r.json("$.monthsOfStay");
        return v == null ? null : ((Number) v).intValue();
    }

    /** Moves the clock to a local date-time and refreshes both sessions (sessions expire after 30 min idle). */
    private void jumpTo(World.Tenant t, Booker b, String localDateTime) {
        setLocalNow(localDateTime);
        relogin(b.member());
        reloginAdmin(t);
    }

    @Test
    @DisplayName("REQ-CI-003: a member without check-ins shows monthsOfStay null (no check-ins yet)")
    void noCheckinsYet() {
        World.Tenant t = world.tenant();
        Booker b = memberWithCredits(t, "0.00");
        assertThat(monthsOfStay(t, b.id())).isNull();
    }

    @Test
    @DisplayName("REQ-CI-003: on the day of the first check-in the length of stay is 0")
    void sameDayIsZero() {
        World.Tenant t = world.tenant();
        Booker b = memberWithCredits(t, "0.00");
        expectStatus(checkin(b.api(), t.checkinToken), 200);
        assertThat(monthsOfStay(t, b.id())).isZero();
    }

    @Test
    @DisplayName("REQ-CI-003: first check-in 15 March, today 14 May gives 1; today 15 May gives 2")
    void specExampleMarchToMay() {
        World.Tenant t = world.tenant();
        Booker b = memberWithCredits(t, "0.00");
        jumpTo(t, b, "2027-03-15T10:00");
        expectStatus(checkin(b.api(), t.checkinToken), 200);
        jumpTo(t, b, "2027-04-14T10:00");
        assertThat(monthsOfStay(t, b.id())).isZero();
        jumpTo(t, b, "2027-04-15T10:00");
        assertThat(monthsOfStay(t, b.id())).isEqualTo(1);
        jumpTo(t, b, "2027-05-14T10:00");
        assertThat(monthsOfStay(t, b.id())).isEqualTo(1);
        jumpTo(t, b, "2027-05-15T10:00");
        assertThat(monthsOfStay(t, b.id())).isEqualTo(2);
    }

    @Test
    @DisplayName("REQ-CI-003: clamp rule – first check-in 31 March, today 29 April gives 0 and 30 April gives 1")
    void clampRuleEndOfMonth() {
        World.Tenant t = world.tenant();
        Booker b = memberWithCredits(t, "0.00");
        jumpTo(t, b, "2027-03-31T10:00"); // Wednesday
        expectStatus(checkin(b.api(), t.checkinToken), 200);
        jumpTo(t, b, "2027-04-29T10:00");
        assertThat(monthsOfStay(t, b.id())).isZero();
        jumpTo(t, b, "2027-04-30T10:00"); // 31 Mar + 1 month clamps to 30 Apr
        assertThat(monthsOfStay(t, b.id())).isEqualTo(1);
        jumpTo(t, b, "2027-05-30T10:00"); // 31 Mar + 2 months = 31 May, not yet
        assertThat(monthsOfStay(t, b.id())).isEqualTo(1);
        jumpTo(t, b, "2027-05-31T10:00");
        assertThat(monthsOfStay(t, b.id())).isEqualTo(2);
    }

    @Test
    @DisplayName("REQ-CI-003: only the first check-in counts – later check-ins do not reset the length of stay")
    void laterCheckinsDoNotReset() {
        World.Tenant t = world.tenant();
        Booker b = memberWithCredits(t, "0.00");
        jumpTo(t, b, "2027-03-15T10:00");
        expectStatus(checkin(b.api(), t.checkinToken), 200);
        jumpTo(t, b, "2027-04-20T10:00");
        expectStatus(checkin(b.api(), t.checkinToken), 200);
        jumpTo(t, b, "2027-05-15T10:00");
        assertThat(monthsOfStay(t, b.id())).isEqualTo(2);
    }

    @Test
    @DisplayName("REQ-CI-003: across a year boundary – first check-in 14 Dec 2026, today 13 Dec 2027 gives 11 and 14 Dec 2027 gives 12")
    void acrossYearBoundary() {
        World.Tenant t = world.tenant();
        Booker b = memberWithCredits(t, "0.00");
        expectStatus(checkin(b.api(), t.checkinToken), 200);
        jumpTo(t, b, "2027-12-13T10:00");
        assertThat(monthsOfStay(t, b.id())).isEqualTo(11);
        jumpTo(t, b, "2027-12-14T10:00");
        assertThat(monthsOfStay(t, b.id())).isEqualTo(12);
    }

    @Test
    @DisplayName("REQ-CI-003: 'today' is the location's date – at 15 May 07:00 Makassar (14 May in UTC) the stay since 15 March is 2")
    void todayInLocationTimeZone() {
        World.Tenant t = world.tenant();
        Booker b = memberWithCredits(t, "0.00");
        jumpTo(t, b, "2027-03-15T10:00");
        expectStatus(checkin(b.api(), t.checkinToken), 200);
        jumpTo(t, b, "2027-05-15T07:00"); // 2027-05-14T23:00Z
        assertThat(monthsOfStay(t, b.id())).isEqualTo(2);
    }

    @Test
    @DisplayName("REQ-CI-003: staff of another tenant viewing the member profile answers 404 NOT_FOUND")
    void otherTenantCannotViewProfile() {
        World.Tenant t = world.tenant();
        World.Tenant other = world.tenant();
        Booker b = memberWithCredits(t, "0.00");
        expectError(other.admin.get("/api/v1/staff/members/" + b.id()), 404, "NOT_FOUND");
    }
}
