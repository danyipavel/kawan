package app.kawan.validation.members;

import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.World;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** REQ-PL-001 plan definition and REQ-PL-003 periods, renewal and credits. */
class PlanValidationTest extends MembersValidationBase {

    private static Api.Res createPlanRes(Api api, Map<String, Object> body) { return api.post("/api/v1/admin/plans", body); }

    private static Map<String, Object> flex(String name) { return planBody(name, 2_500_000, "MONTH", "10.00", "FLEX_DESK"); }

    // ======================= REQ-PL-001 Define plans =======================

    @Test
    @DisplayName("REQ-PL-001: an admin creates a plan with all fields and contract terms, and it can be assigned")
    void adminCreatesAssignablePlan() {
        World.Tenant t = tenant();
        Map<String, Object> body = flex("Flex Desk Monthly");
        body.put("minimumTermPeriods", 3);
        body.put("noticeDays", 30);

        Api.Res res = createPlanRes(t.admin, body);

        assertStatus(res, 201);
        assertThat(res.str("$.id")).isNotBlank();
        String memberId = createMember(t.admin, "Plan Taker", email("taker"));
        Api.Res ms = assign(t.admin, memberId, res.str("$.id"), world.today());
        assertStatus(ms, 201);
        assertThat(ms.str("$.status")).isEqualTo("ACTIVE");
    }

    @ParameterizedTest
    @ValueSource(strings = {"FLEX_DESK", "FIXED_DESK", "PRIVATE_OFFICE"})
    @DisplayName("REQ-PL-001: plans with access type FLEX_DESK, FIXED_DESK and PRIVATE_OFFICE are accepted")
    void accessTypesAccepted(String accessType) {
        World.Tenant t = tenant();
        assertStatus(createPlanRes(t.admin, planBody(World.unique("Plan"), 1_000_000, "MONTH", "5.00", accessType)), 201);
    }

    @ParameterizedTest
    @ValueSource(strings = {"MONTH", "WEEK", "DAY"})
    @DisplayName("REQ-PL-001: plans with period MONTH, WEEK and DAY are accepted")
    void periodsAccepted(String period) {
        World.Tenant t = tenant();
        assertStatus(createPlanRes(t.admin, planBody(World.unique("Plan"), 1_000_000, period, "5.00", "FLEX_DESK")), 201);
    }

    @Test
    @DisplayName("REQ-PL-001: a DAY_PASS plan with period DAY is accepted")
    void dayPassPlanAccepted() {
        World.Tenant t = tenant();
        assertStatus(createPlanRes(t.admin, planBody("Day pass", 150_000, "DAY", "0.00", "DAY_PASS")), 201);
    }

    @Test
    @DisplayName("REQ-PL-001: a DAY_PASS plan with a period other than DAY answers 422 VALIDATION_FAILED period")
    void dayPassMustHaveDayPeriod() {
        World.Tenant t = tenant();
        assertValidation(createPlanRes(t.admin, planBody("Day pass monthly", 150_000, "MONTH", "0.00", "DAY_PASS")), "period");
        assertValidation(createPlanRes(t.admin, planBody("Day pass weekly", 150_000, "WEEK", "0.00", "DAY_PASS")), "period");
    }

    @Test
    @DisplayName("REQ-PL-001: an unknown period or access type answers 422 VALIDATION_FAILED with that field")
    void unknownEnumsRejected() {
        World.Tenant t = tenant();
        assertValidation(createPlanRes(t.admin, planBody("Yearly", 1_000, "YEAR", "1.00", "FLEX_DESK")), "period");
        assertValidation(createPlanRes(t.admin, planBody("Hot desk", 1_000, "MONTH", "1.00", "HOT_DESK")), "accessType");
    }

    @Test
    @DisplayName("REQ-PL-001: plan name of 1 and 80 characters is accepted; empty, blank or 81 characters answers 422 VALIDATION_FAILED name")
    void nameLengthBoundaries() {
        World.Tenant t = tenant();
        assertStatus(createPlanRes(t.admin, flex("A")), 201);
        assertStatus(createPlanRes(t.admin, flex("n".repeat(80))), 201);
        assertStatus(createPlanRes(t.admin, flex("  " + "m".repeat(80) + " ")), 201);
        assertValidation(createPlanRes(t.admin, flex("n".repeat(81))), "name");
        assertValidation(createPlanRes(t.admin, flex("")), "name");
        assertValidation(createPlanRes(t.admin, flex("   ")), "name");
    }

    @Test
    @DisplayName("REQ-PL-001: price 0 and 1,000,000,000 minor units are accepted; -1 and 1,000,000,001 answer 422 VALIDATION_FAILED priceMinor")
    void priceBoundaries() {
        World.Tenant t = tenant();
        assertStatus(createPlanRes(t.admin, planBody("Free", 0, "MONTH", "1.00", "FLEX_DESK")), 201);
        assertStatus(createPlanRes(t.admin, planBody("Max", 1_000_000_000L, "MONTH", "1.00", "FLEX_DESK")), 201);
        assertValidation(createPlanRes(t.admin, planBody("Too much", 1_000_000_001L, "MONTH", "1.00", "FLEX_DESK")), "priceMinor");
        assertValidation(createPlanRes(t.admin, planBody("Negative", -1, "MONTH", "1.00", "FLEX_DESK")), "priceMinor");
    }

    @Test
    @DisplayName("REQ-PL-001: credits per period 0.00 and 1000.00 are accepted; -0.01 and 1000.01 answer 422 VALIDATION_FAILED creditsPerPeriod")
    void creditBoundaries() {
        World.Tenant t = tenant();
        assertStatus(createPlanRes(t.admin, planBody("No credits", 1_000, "MONTH", "0.00", "FLEX_DESK")), 201);
        assertStatus(createPlanRes(t.admin, planBody("Max credits", 1_000, "MONTH", "1000.00", "FLEX_DESK")), 201);
        assertValidation(createPlanRes(t.admin, planBody("Over credits", 1_000, "MONTH", "1000.01", "FLEX_DESK")), "creditsPerPeriod");
        assertValidation(createPlanRes(t.admin, planBody("Negative credits", 1_000, "MONTH", "-0.01", "FLEX_DESK")), "creditsPerPeriod");
    }

    @Test
    @DisplayName("REQ-PL-001: a currency that is not an ISO 4217 code answers 422 VALIDATION_FAILED currency")
    void invalidCurrencyRejected() {
        World.Tenant t = tenant();
        Map<String, Object> body = flex("Rupiah plan");
        body.put("currency", "RUPIAH");
        assertValidation(createPlanRes(t.admin, body), "currency");
    }

    @Test
    @DisplayName("REQ-PL-001: STAFF cannot create or change plans (403 FORBIDDEN); plans are ADMIN-only")
    void staffCannotManagePlans() {
        World.Tenant t = tenant();
        World.Staff staff = staff(t);
        String plan = world.flexMonthly(t, "10.00");

        assertError(createPlanRes(staff.api, flex("Staff plan")), 403, "FORBIDDEN");
        assertError(staff.api.put("/api/v1/admin/plans/" + plan, flex("Staff edit")), 403, "FORBIDDEN");
    }

    @Test
    @DisplayName("REQ-PL-001: a MEMBER cannot create plans (403 FORBIDDEN) and without a session the answer is 401 UNAUTHENTICATED")
    void memberAndAnonymousCannotCreatePlans() {
        World.Tenant t = tenant();
        World.Member m = member(t);
        assertError(createPlanRes(m.api, flex("Member plan")), 403, "FORBIDDEN");
        assertError(createPlanRes(anonymous(), flex("Anon plan")), 401, "UNAUTHENTICATED");
    }

    @Test
    @DisplayName("REQ-PL-001: changing or assigning a plan of another tenant answers 404 NOT_FOUND")
    void otherTenantPlanNotFound() {
        World.Tenant t1 = tenant();
        World.Tenant t2 = tenant();
        String foreignPlan = world.flexMonthly(t2, "10.00");
        String memberId = createMember(t1.admin, "Plan Thief", email("thief"));

        assertError(t1.admin.put("/api/v1/admin/plans/" + foreignPlan, flex("Hijacked")), 404, "NOT_FOUND");
        assertError(assign(t1.admin, memberId, foreignPlan, world.today()), 404, "NOT_FOUND");
    }

    @Test
    @DisplayName("REQ-PL-001: editing a plan applies the same field rules (81-character name answers 422 VALIDATION_FAILED name)")
    void editValidates() {
        World.Tenant t = tenant();
        String plan = world.flexMonthly(t, "10.00");
        assertValidation(t.admin.put("/api/v1/admin/plans/" + plan, flex("n".repeat(81))), "name");
        assertStatus(t.admin.put("/api/v1/admin/plans/" + plan, flex("Renamed plan")), 200);
    }

    @Test
    @DisplayName("REQ-PL-001: after a price change existing memberships keep their price and new memberships use the new price")
    void priceChangeKeepsExistingPrice() {
        World.Tenant t = tenant();
        String plan = createPlan(t.admin, flex("Changing price"));
        String m1 = createMember(t.admin, "Early Bird", email("early"));
        String ms1 = world.membership(t, m1, plan, world.today());
        assertThat(membershipField(t.admin, m1, ms1, "priceMinor")).isEqualTo("2500000");

        Map<String, Object> changed = flex("Changing price");
        changed.put("priceMinor", 3_000_000);
        assertStatus(t.admin.put("/api/v1/admin/plans/" + plan, changed), 200);

        assertThat(membershipField(t.admin, m1, ms1, "priceMinor")).isEqualTo("2500000");
        String m2 = createMember(t.admin, "Late Comer", email("late"));
        String ms2 = world.membership(t, m2, plan, world.today());
        assertThat(membershipField(t.admin, m2, ms2, "priceMinor")).isEqualTo("3000000");
    }

    // ======================= REQ-PL-003 Periods, renewal, credits =======================

    @Test
    @DisplayName("REQ-PL-003: at renewal the current plan price applies to an existing membership")
    void renewalAppliesCurrentPrice() {
        World.Tenant t = tenant();
        String plan = createPlan(t.admin, flex("Renewal price"));
        String m1 = createMember(t.admin, "Renewing Member", email("renew"));
        String ms1 = world.membership(t, m1, plan, world.today()); // 2026-12-14, next period 2027-01-14
        Map<String, Object> changed = flex("Renewal price");
        changed.put("priceMinor", 3_000_000);
        t.admin.put("/api/v1/admin/plans/" + plan, changed).expect(200);

        travelTo("2027-01-13T23:59:59");
        assertThat(membershipField(t.admin, m1, ms1, "priceMinor")).isEqualTo("2500000");
        travelTo("2027-01-14T00:00:00");
        assertThat(membershipField(t.admin, m1, ms1, "priceMinor")).isEqualTo("3000000");
        assertThat(membershipField(t.admin, m1, ms1, "status")).isEqualTo("ACTIVE");
    }

    @Test
    @DisplayName("REQ-PL-003: a monthly membership renews at 00:00 location time on the start day; credits reset and unused credits expire")
    void monthlyRenewalResetsCredits() {
        World.Tenant t = tenant();
        World.Member m = member(t);
        String ms = world.membership(t, m.id, world.flexMonthly(t, "10.00"), world.today());
        String room = world.room(t, 100_000, "2.00");
        book(m.api, room, "2026-12-15T10:00", "2026-12-15T11:00").expect(201);
        assertThat(membershipField(t.admin, m.id, ms, "creditBalance")).isEqualTo("8.00");

        travelTo("2027-01-13T23:59:59");
        assertThat(membershipField(t.admin, m.id, ms, "creditBalance")).isEqualTo("8.00");
        travelTo("2027-01-14T00:00:00");
        assertThat(membershipField(t.admin, m.id, ms, "creditBalance")).isEqualTo("10.00");
        assertThat(membershipField(t.admin, m.id, ms, "status")).isEqualTo("ACTIVE");
    }

    @Test
    @DisplayName("REQ-PL-003: a membership starting 31 Jan renews on 28 Feb (clamped) and then on 31 Mar (not 28 Mar)")
    void monthlyPeriodClampRule() {
        World.Tenant t = tenant();
        World.Member m = member(t);
        String room = world.room(t, 100_000, "2.00");
        String plan = world.flexMonthly(t, "10.00");
        travelTo("2027-01-31T10:00");
        String ms = world.membership(t, m.id, plan, "2027-01-31");
        book(m.api, room, "2027-02-01T10:00", "2027-02-01T11:00").expect(201);
        assertThat(membershipField(t.admin, m.id, ms, "creditBalance")).isEqualTo("8.00");

        travelTo("2027-02-27T23:59:59");
        assertThat(membershipField(t.admin, m.id, ms, "creditBalance")).isEqualTo("8.00");
        travelTo("2027-02-28T00:00:00");
        assertThat(membershipField(t.admin, m.id, ms, "creditBalance")).isEqualTo("10.00");

        book(m.api, room, "2027-03-01T10:00", "2027-03-01T11:00").expect(201);
        assertThat(membershipField(t.admin, m.id, ms, "creditBalance")).isEqualTo("8.00");
        travelTo("2027-03-28T10:00");
        assertThat(membershipField(t.admin, m.id, ms, "creditBalance")).as("no renewal on 28 Mar").isEqualTo("8.00");
        travelTo("2027-03-30T23:59:59");
        assertThat(membershipField(t.admin, m.id, ms, "creditBalance")).isEqualTo("8.00");
        travelTo("2027-03-31T00:00:00");
        assertThat(membershipField(t.admin, m.id, ms, "creditBalance")).isEqualTo("10.00");
    }

    @Test
    @DisplayName("REQ-PL-003: a weekly membership starting Monday renews the next Monday 00:00 with credits reset")
    void weeklyRenewal() {
        World.Tenant t = tenant();
        World.Member m = member(t);
        String plan = world.plan(t, "FLEX_DESK", "WEEK", 700_000, "5.00");
        String ms = world.membership(t, m.id, plan, world.today()); // Monday 2026-12-14
        String room = world.room(t, 100_000, "2.00");
        book(m.api, room, "2026-12-15T10:00", "2026-12-15T11:00").expect(201);
        assertThat(membershipField(t.admin, m.id, ms, "creditBalance")).isEqualTo("3.00");

        travelTo("2026-12-20T23:59:59");
        assertThat(membershipField(t.admin, m.id, ms, "creditBalance")).isEqualTo("3.00");
        travelTo("2026-12-21T00:00:00");
        assertThat(membershipField(t.admin, m.id, ms, "creditBalance")).isEqualTo("5.00");
    }

    @Test
    @DisplayName("REQ-PL-003: a daily membership renews at 00:00 location time the next day with credits reset")
    void dailyRenewal() {
        World.Tenant t = tenant();
        World.Member m = member(t);
        String plan = world.plan(t, "FLEX_DESK", "DAY", 150_000, "2.00");
        String ms = world.membership(t, m.id, plan, world.today());
        String room = world.room(t, 100_000, "2.00");
        book(m.api, room, "2026-12-14T15:00", "2026-12-14T16:00").expect(201);
        assertThat(membershipField(t.admin, m.id, ms, "creditBalance")).isEqualTo("0.00");

        travelTo("2026-12-14T23:59:59");
        assertThat(membershipField(t.admin, m.id, ms, "creditBalance")).isEqualTo("0.00");
        travelTo("2026-12-15T00:00:00");
        assertThat(membershipField(t.admin, m.id, ms, "creditBalance")).isEqualTo("2.00");
        assertThat(membershipField(t.admin, m.id, ms, "status")).isEqualTo("ACTIVE");
    }

    @Test
    @DisplayName("REQ-PL-003: a cancelled membership does not renew; after its end date it is ENDED")
    void cancelledMembershipDoesNotRenew() {
        World.Tenant t = tenant();
        String memberId = createMember(t.admin, "Not Renewing", email("norenew"));
        String ms = world.membership(t, memberId, world.flexMonthly(t, "10.00"), world.today());
        cancel(t.admin, ms, "2027-01-13").expect(200);

        travelTo("2027-01-14T00:00:01");
        assertThat(membershipField(t.admin, memberId, ms, "status")).isEqualTo("ENDED");
    }
}
