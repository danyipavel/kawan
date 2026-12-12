package app.kawan.validation.members;

import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.World;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * REQ-PL-002 assign membership, REQ-PL-004 cancel membership (end-date formulas of 13.3) and REQ-PL-005 day pass.
 * The clock starts on Monday 2026-12-14 10:00 Asia/Makassar.
 */
class MembershipValidationTest extends MembersValidationBase {

    // ======================= REQ-PL-002 Assign membership =======================

    @Test
    @DisplayName("REQ-PL-002: a membership assigned from today is ACTIVE")
    void assignFromTodayIsActive() {
        World.Tenant t = tenant();
        World.Staff staff = staff(t);
        String memberId = createMember(t.admin, "Active Today", email("today"));

        Api.Res res = assign(staff.api, memberId, world.flexMonthly(t, "10.00"), world.today());

        assertStatus(res, 201);
        assertThat(res.str("$.id")).isNotBlank();
        assertThat(res.str("$.status")).isEqualTo("ACTIVE");
    }

    @Test
    @DisplayName("REQ-PL-002: a membership from tomorrow is SCHEDULED until 23:59:59 and ACTIVE from 00:00 location time on the start date")
    void scheduledUntilMidnightLocalTime() {
        World.Tenant t = tenant();
        String memberId = createMember(t.admin, "Starts Tomorrow", email("tomorrow"));

        Api.Res res = assign(t.admin, memberId, world.flexMonthly(t, "10.00"), "2026-12-15");
        assertStatus(res, 201);
        assertThat(res.str("$.status")).isEqualTo("SCHEDULED");
        String ms = res.str("$.id");

        travelTo("2026-12-14T23:59:59"); // 15:59:59 UTC
        assertThat(membershipField(t.admin, memberId, ms, "status")).isEqualTo("SCHEDULED");
        travelTo("2026-12-15T00:00:00"); // 16:00:00 UTC on 14 Dec
        assertThat(membershipField(t.admin, memberId, ms, "status")).isEqualTo("ACTIVE");
    }

    @Test
    @DisplayName("REQ-PL-002: assigning a second membership whose period overlaps an open-ended one answers 409 MEMBERSHIP_OVERLAP")
    void overlappingMembershipRejected() {
        World.Tenant t = tenant();
        String memberId = createMember(t.admin, "Double Booker", email("double"));
        String plan = world.flexMonthly(t, "10.00");
        world.membership(t, memberId, plan, world.today());

        assertError(assign(t.admin, memberId, plan, world.today()), 409, "MEMBERSHIP_OVERLAP");
        assertError(assign(t.admin, memberId, plan, world.inDays(10)), 409, "MEMBERSHIP_OVERLAP");
        assertError(assign(t.admin, memberId, world.plan(t, "PRIVATE_OFFICE", "MONTH", 9_000_000, "20.00"), world.inDays(400)),
            409, "MEMBERSHIP_OVERLAP");
    }

    @Test
    @DisplayName("REQ-PL-002: a membership starting today overlaps a SCHEDULED one starting in 30 days: 409 MEMBERSHIP_OVERLAP")
    void overlapWithScheduledMembership() {
        World.Tenant t = tenant();
        String memberId = createMember(t.admin, "Future Booker", email("future"));
        String plan = world.flexMonthly(t, "10.00");
        world.membership(t, memberId, plan, world.inDays(30));

        assertError(assign(t.admin, memberId, plan, world.today()), 409, "MEMBERSHIP_OVERLAP");
    }

    @Test
    @DisplayName("REQ-PL-002: after a cancelled membership ending 20 Dec, a new one from 21 Dec is accepted but one from 20 Dec overlaps")
    void adjacentMembershipAllowed() {
        World.Tenant t = tenant();
        String memberId = createMember(t.admin, "Plan Switcher", email("switch"));
        String plan = world.flexMonthly(t, "10.00");
        String first = world.membership(t, memberId, plan, world.today());
        cancel(t.admin, first, "2026-12-20").expect(200);

        assertError(assign(t.admin, memberId, plan, "2026-12-20"), 409, "MEMBERSHIP_OVERLAP");
        Api.Res next = assign(t.admin, memberId, plan, "2026-12-21");
        assertStatus(next, 201);
        assertThat(next.str("$.status")).isEqualTo("SCHEDULED");
    }

    @Test
    @DisplayName("REQ-PL-002: a day pass does not count as overlapping an active monthly membership (and vice versa)")
    void dayPassDoesNotOverlap() {
        World.Tenant t = tenant();
        String withMonthly = createMember(t.admin, "Monthly Plus Pass", email("mp"));
        world.membership(t, withMonthly, world.flexMonthly(t, "10.00"), world.today());
        String dayPass = dayPassPlan(t.admin);

        assertStatus(assign(t.admin, withMonthly, dayPass, world.today()), 201);

        String withPass = createMember(t.admin, "Pass Then Monthly", email("pm"));
        world.membership(t, withPass, dayPass, world.inDays(2));
        assertStatus(assign(t.admin, withPass, world.flexMonthly(t, "10.00"), world.today()), 201);
    }

    @Test
    @DisplayName("REQ-PL-002: two day passes for the same member and date answer 409 MEMBERSHIP_OVERLAP; different dates are accepted")
    void twoDayPassesSameDateRejected() {
        World.Tenant t = tenant();
        String memberId = createMember(t.admin, "Pass Collector", email("passes"));
        String dayPass = dayPassPlan(t.admin);
        world.membership(t, memberId, dayPass, "2026-12-15");

        assertError(assign(t.admin, memberId, dayPass, "2026-12-15"), 409, "MEMBERSHIP_OVERLAP");
        assertError(assign(t.admin, memberId, dayPassPlan(t.admin), "2026-12-15"), 409, "MEMBERSHIP_OVERLAP");
        assertStatus(assign(t.admin, memberId, dayPass, "2026-12-16"), 201);
        assertStatus(assign(t.admin, memberId, dayPass, "2026-12-14"), 201);
    }

    @Test
    @DisplayName("REQ-PL-002: assigning any plan (including a day pass) to an inactive member answers 422 MEMBER_INACTIVE")
    void inactiveMemberRejected() {
        World.Tenant t = tenant();
        String memberId = createMember(t.admin, "Inactive Member", email("inactive"));
        deactivate(t.admin, memberId, world.today()).expect(200);

        assertError(assign(t.admin, memberId, world.flexMonthly(t, "10.00"), world.inDays(1)), 422, "MEMBER_INACTIVE");
        assertError(assign(t.admin, memberId, dayPassPlan(t.admin), world.inDays(1)), 422, "MEMBER_INACTIVE");
        assertThat(t.admin.get("/api/v1/staff/members/" + memberId + "/memberships").expect(200).<java.util.List<Object>>json("$"))
            .isEmpty();
    }

    @Test
    @DisplayName("REQ-PL-002: a missing start date or plan answers 422 VALIDATION_FAILED with the field name")
    void missingFieldsRejected() {
        World.Tenant t = tenant();
        String memberId = createMember(t.admin, "Incomplete", email("incomplete"));
        String plan = world.flexMonthly(t, "10.00");

        assertValidation(t.admin.post("/api/v1/staff/members/" + memberId + "/memberships", Map.of("planId", plan)), "startDate");
        assertValidation(t.admin.post("/api/v1/staff/members/" + memberId + "/memberships", Map.of("startDate", world.today())), "planId");
    }

    @Test
    @DisplayName("REQ-PL-002: assigning a membership to a member of another tenant answers 404 NOT_FOUND")
    void otherTenantMemberNotFound() {
        World.Tenant t1 = tenant();
        World.Tenant t2 = tenant();
        String foreignMember = createMember(t2.admin, "Foreign", email("foreign"));

        assertError(assign(t1.admin, foreignMember, world.flexMonthly(t1, "10.00"), world.today()), 404, "NOT_FOUND");
        assertError(t1.admin.get("/api/v1/staff/members/" + foreignMember + "/memberships"), 404, "NOT_FOUND");
    }

    @Test
    @DisplayName("REQ-PL-002: a MEMBER cannot assign memberships (403 FORBIDDEN), without a session 401 UNAUTHENTICATED")
    void memberCannotAssign() {
        World.Tenant t = tenant();
        World.Member m = member(t);
        String plan = world.flexMonthly(t, "10.00");

        assertError(assign(m.api, m.id, plan, world.today()), 403, "FORBIDDEN");
        assertError(assign(anonymous(), m.id, plan, world.today()), 401, "UNAUTHENTICATED");
    }

    // ======================= REQ-PL-004 Cancel membership =======================

    @Test
    @DisplayName("REQ-PL-004: without terms the end date may be today; yesterday answers 422 INVALID_END_DATE")
    void endDateNotBeforeToday() {
        World.Tenant t = tenant();
        World.Staff staff = staff(t);
        String memberId = createMember(t.admin, "Leaving Today", email("lt"));
        String ms = world.membership(t, memberId, world.flexMonthly(t, "10.00"), world.today());

        assertError(cancel(staff.api, ms, world.inDays(-1)), 422, "INVALID_END_DATE");
        assertStatus(cancel(staff.api, ms, world.today()), 200);
    }

    @Test
    @DisplayName("REQ-PL-004: start 1 Jan, 1-month minimum term, 0 notice: earliest end date is 31 Jan (30 Jan answers 422 INVALID_END_DATE)")
    void minimumTermFromFirstOfMonth() {
        World.Tenant t = tenant();
        String memberId = createMember(t.admin, "January Starter", email("jan1"));
        String plan = termPlan(t.admin, "MONTH", 1, 0);
        travelTo("2027-01-01T10:00");
        String ms = world.membership(t, memberId, plan, "2027-01-01");

        assertError(cancel(t.admin, ms, "2027-01-30"), 422, "INVALID_END_DATE");
        assertStatus(cancel(t.admin, ms, "2027-01-31"), 200);
    }

    @Test
    @DisplayName("REQ-PL-004: start 31 Jan, 1-month minimum term: earliest end date is 27 Feb because the next period starts 28 Feb")
    void minimumTermClampedAtMonthEnd() {
        World.Tenant t = tenant();
        String memberId = createMember(t.admin, "Month End Starter", email("jan31"));
        String plan = termPlan(t.admin, "MONTH", 1, 0);
        travelTo("2027-01-31T10:00");
        String ms = world.membership(t, memberId, plan, "2027-01-31");

        assertError(cancel(t.admin, ms, "2027-02-26"), 422, "INVALID_END_DATE");
        assertStatus(cancel(t.admin, ms, "2027-02-27"), 200);
    }

    @Test
    @DisplayName("REQ-PL-004: start 31 Jan, 2-month minimum term: periodStart is 31 Mar (clamp is not cumulative), earliest end 30 Mar")
    void minimumTermTwoMonthsFromMonthEnd() {
        World.Tenant t = tenant();
        String memberId = createMember(t.admin, "Two Months", email("two"));
        String plan = termPlan(t.admin, "MONTH", 2, 0);
        travelTo("2027-01-31T10:00");
        String ms = world.membership(t, memberId, plan, "2027-01-31");

        assertError(cancel(t.admin, ms, "2027-03-29"), 422, "INVALID_END_DATE");
        assertStatus(cancel(t.admin, ms, "2027-03-30"), 200);
    }

    @Test
    @DisplayName("REQ-PL-004: weekly plan from Mon 14 Dec with a 2-week minimum term: earliest end date is Sun 27 Dec")
    void weeklyMinimumTerm() {
        World.Tenant t = tenant();
        String memberId = createMember(t.admin, "Weekly Term", email("week"));
        String ms = world.membership(t, memberId, termPlan(t.admin, "WEEK", 2, 0), world.today());

        assertError(cancel(t.admin, ms, "2026-12-26"), 422, "INVALID_END_DATE");
        assertStatus(cancel(t.admin, ms, "2026-12-27"), 200);
    }

    @Test
    @DisplayName("REQ-PL-004: with a 30-day notice period the end date must be at least today + 30 days (today + 29 answers 422 INVALID_END_DATE)")
    void noticePeriod() {
        World.Tenant t = tenant();
        String memberId = createMember(t.admin, "Notice Giver", email("notice"));
        String ms = world.membership(t, memberId, termPlan(t.admin, "MONTH", 0, 30), world.today());

        assertError(cancel(t.admin, ms, world.inDays(29)), 422, "INVALID_END_DATE");
        assertStatus(cancel(t.admin, ms, world.inDays(30)), 200);
    }

    @Test
    @DisplayName("REQ-PL-004: the notice period is counted from today, not from the start date")
    void noticeCountedFromToday() {
        World.Tenant t = tenant();
        String memberId = createMember(t.admin, "Late Notice", email("latenotice"));
        String ms = world.membership(t, memberId, termPlan(t.admin, "MONTH", 0, 7), world.today()); // start 14 Dec
        travelTo("2026-12-20T10:00");

        assertError(cancel(t.admin, ms, "2026-12-26"), 422, "INVALID_END_DATE");
        assertStatus(cancel(t.admin, ms, "2026-12-27"), 200);
    }

    @Test
    @DisplayName("REQ-PL-004: minimum term and notice both apply; the later bound wins (start 14 Dec, 1 month, 45 days notice: earliest 28 Jan)")
    void minimumTermAndNoticeCombined() {
        World.Tenant t = tenant();
        String memberId = createMember(t.admin, "Both Rules", email("both"));
        String ms = world.membership(t, memberId, termPlan(t.admin, "MONTH", 1, 45), world.today());

        assertError(cancel(t.admin, ms, "2027-01-13"), 422, "INVALID_END_DATE"); // satisfies minimum term only
        assertError(cancel(t.admin, ms, "2027-01-27"), 422, "INVALID_END_DATE");
        assertStatus(cancel(t.admin, ms, "2027-01-28"), 200);
    }

    @Test
    @DisplayName("REQ-PL-004: a cancelled membership stays usable until 23:59:59 on the end date, then it is ENDED and check-in answers 403 NO_ACCESS_TODAY")
    void endedAfterEndDate() {
        World.Tenant t = tenant();
        World.Member m = member(t);
        String ms = world.membership(t, m.id, world.flexMonthly(t, "10.00"), world.today());
        cancel(t.admin, ms, "2026-12-15").expect(200);

        travelTo("2026-12-15T23:59:59");
        assertThat(membershipField(t.admin, m.id, ms, "status")).isNotEqualTo("ENDED");
        assertStatus(checkin(t, m), 200);

        travelTo("2026-12-16T00:00:00");
        assertThat(membershipField(t.admin, m.id, ms, "status")).isEqualTo("ENDED");
        assertError(checkin(t, m), 403, "NO_ACCESS_TODAY");
    }

    @Test
    @DisplayName("REQ-PL-004: bookings after the end date are cancelled with credits returned once the end date has passed")
    void bookingsAfterEndDateCancelled() {
        World.Tenant t = tenant();
        World.Member m = member(t);
        String ms = world.membership(t, m.id, world.flexMonthly(t, "10.00"), world.today());
        String room = world.room(t, 100_000, "2.00");
        String onEndDate = book(m.api, room, "2026-12-15T10:00", "2026-12-15T11:00").expect(201).str("$.id");
        String afterEndDate = book(m.api, room, "2026-12-16T10:00", "2026-12-16T11:00").expect(201).str("$.id");
        assertThat(membershipField(t.admin, m.id, ms, "creditBalance")).isEqualTo("6.00");
        cancel(t.admin, ms, "2026-12-15").expect(200);

        travelTo("2026-12-16T00:00:01");

        assertThat(t.admin.get("/api/v1/bookings/" + afterEndDate).expect(200).str("$.status")).isEqualTo("CANCELLED");
        assertThat(t.admin.get("/api/v1/bookings/" + onEndDate).expect(200).str("$.status")).isNotEqualTo("CANCELLED");
        assertThat(membershipField(t.admin, m.id, ms, "creditBalance")).isEqualTo("8.00");
    }

    @Test
    @DisplayName("REQ-PL-004: cancelling a membership of another tenant answers 404 NOT_FOUND")
    void cancelOtherTenantNotFound() {
        World.Tenant t1 = tenant();
        World.Tenant t2 = tenant();
        String foreignMember = createMember(t2.admin, "Foreign Holder", email("fh"));
        String ms = world.membership(t2, foreignMember, world.flexMonthly(t2, "10.00"), world.today());

        assertError(cancel(t1.admin, ms, world.today()), 404, "NOT_FOUND");
        travelTo("2026-12-15T00:00:01");
        assertThat(membershipField(t2.admin, foreignMember, ms, "status")).isEqualTo("ACTIVE");
    }

    @Test
    @DisplayName("REQ-PL-004: a MEMBER cannot cancel a membership (403 FORBIDDEN), not even their own")
    void memberCannotCancel() {
        World.Tenant t = tenant();
        World.Member m = member(t);
        String ms = world.membership(t, m.id, world.flexMonthly(t, "10.00"), world.today());

        assertError(cancel(m.api, ms, world.today()), 403, "FORBIDDEN");
    }

    // ======================= REQ-PL-005 Day pass =======================

    @Test
    @DisplayName("REQ-PL-005: a day pass for tomorrow allows check-in only on that date (location time); it never renews")
    void dayPassCheckinOnlyOnItsDate() {
        World.Tenant t = tenant();
        World.Member m = member(t);
        String pass = world.membership(t, m.id, dayPassPlan(t.admin), "2026-12-15");

        assertError(checkin(t, m), 403, "NO_ACCESS_TODAY");
        assertThat(membershipField(t.admin, m.id, pass, "status")).isEqualTo("SCHEDULED");

        travelTo("2026-12-15T00:00:00");
        assertThat(membershipField(t.admin, m.id, pass, "status")).isEqualTo("ACTIVE");
        travelTo("2026-12-15T09:00");
        assertStatus(checkin(t, m), 200);
        travelTo("2026-12-15T23:59:59");
        assertStatus(checkin(t, m), 200);

        travelTo("2026-12-16T00:00:00");
        assertError(checkin(t, m), 403, "NO_ACCESS_TODAY");
        assertThat(membershipField(t.admin, m.id, pass, "status")).isEqualTo("ENDED");
    }

    @Test
    @DisplayName("REQ-PL-005: a member with only a day pass may book on that date; other dates answer 422 NO_ACTIVE_MEMBERSHIP")
    void dayPassBookingOnlyOnItsDate() {
        World.Tenant t = tenant();
        World.Member m = member(t);
        world.membership(t, m.id, dayPassPlan(t.admin), "2026-12-15");
        String room = world.room(t, 100_000, "2.00");

        assertStatus(book(m.api, room, "2026-12-15T10:00", "2026-12-15T11:00"), 201);
        assertError(book(m.api, room, "2026-12-14T15:00", "2026-12-14T16:00"), 422, "NO_ACTIVE_MEMBERSHIP");
        assertError(book(m.api, room, "2026-12-16T10:00", "2026-12-16T11:00"), 422, "NO_ACTIVE_MEMBERSHIP");
    }

    @Test
    @DisplayName("REQ-PL-005: STAFF can sell a day pass for a member")
    void staffSellsDayPass() {
        World.Tenant t = tenant();
        World.Staff staff = staff(t);
        String memberId = createMember(t.admin, "Walk In", email("walkin"));

        Api.Res res = assign(staff.api, memberId, dayPassPlan(t.admin), world.today());

        assertStatus(res, 201);
        assertThat(res.str("$.status")).isEqualTo("ACTIVE");
    }
}
