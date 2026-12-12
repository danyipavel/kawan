package app.kawan.validation.platform;

import static app.kawan.validation.platform.PlatformChecks.assertError;
import static app.kawan.validation.platform.PlatformChecks.runScheduledJobs;
import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.IntegrationTest;
import app.kawan.support.World;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

/**
 * REQ-PLT-010 Staff accounts and locations (section 13.2).
 *
 * <p>Assumptions: a role or location change takes effect for the user's next login at the latest; a location ID
 * of another tenant in {@code locationIds} answers 404 NOT_FOUND (section 1, not found vs forbidden); whether a
 * claimer's loss of access is handled at once or by a job is open, so the tests also run the scheduled jobs.
 * "Loses the role" is tested as an ADMIN without location assignments demoted to STAFF.
 */
class StaffAccountsValidationTest extends IntegrationTest {

    @Autowired ApplicationContext ctx;

    private static Map<String, Object> user(String role, List<String> locations) {
        return Map.of("email", World.unique(role.toLowerCase()) + "@coworking.test", "fullName", "Made Staff", "role", role,
            "locationIds", locations);
    }

    private Api relogin(World.Staff s) {
        return world.loginWith2fa(s.email, World.PASSWORD, s.totpSecret).api();
    }

    // ---------- who may manage accounts ----------

    @Test
    @DisplayName("REQ-PLT-010: ADMIN creates a STAFF account with several locations (201) and the staff sees both locations")
    void adminCreatesStaffWithSeveralLocations() {
        World.Tenant t = world.tenant();
        String loc2 = world.location(t, World.unique("loc")).str("$.id");

        World.Staff s = world.staff(t, "STAFF", List.of(t.locationId, loc2));

        Api.Res me = s.api.get("/api/v1/auth/me").expect(200);
        assertThat(me.str("$.role")).isEqualTo("STAFF");
        assertThat(me.<List<String>>json("$.locationIds")).containsExactlyInAnyOrder(t.locationId, loc2);
    }

    @Test
    @DisplayName("REQ-PLT-010: ADMIN creates another ADMIN account (201) and an invitation is emailed")
    void adminCreatesAdmin() {
        World.Tenant t = world.tenant();
        Map<String, Object> body = user("ADMIN", List.of(t.locationId));

        Api.Res res = t.admin.post("/api/v1/admin/users", body);

        assertThat(res.status()).isEqualTo(201);
        assertThat(mail.to((String) body.get("email"))).hasSize(1);
    }

    @Test
    @DisplayName("REQ-PLT-010: STAFF cannot create accounts, change roles or assign locations (403 FORBIDDEN)")
    void staffCannotManageAccounts() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        World.Staff other = world.staff(t);

        assertError(s.api.post("/api/v1/admin/users", user("STAFF", List.of(t.locationId))), 403, "FORBIDDEN");
        assertError(s.api.put("/api/v1/admin/users/" + other.userId, Map.of("role", "ADMIN", "locationIds", List.of(t.locationId))),
            403, "FORBIDDEN");
        assertError(s.api.put("/api/v1/admin/users/" + s.userId, Map.of("role", "ADMIN", "locationIds", List.of(t.locationId))),
            403, "FORBIDDEN");
        assertThat(relogin(s).get("/api/v1/auth/me").expect(200).str("$.role")).isEqualTo("STAFF");
    }

    @Test
    @DisplayName("REQ-PLT-010: MEMBER and PLATFORM_ADMIN cannot create staff accounts (403 FORBIDDEN)")
    void memberAndPlatformCannotCreateStaff() {
        World.Tenant t = world.tenant();
        World.Member m = world.member(t);

        assertError(m.api.post("/api/v1/admin/users", user("STAFF", List.of(t.locationId))), 403, "FORBIDDEN");
        assertError(world.platformAdmin().post("/api/v1/admin/users", user("ADMIN", List.of(t.locationId))), 403, "FORBIDDEN");
    }

    @Test
    @DisplayName("REQ-PLT-010: creating a user with a role other than STAFF or ADMIN answers 422 VALIDATION_FAILED naming role")
    void onlyStaffOrAdminRoles() {
        World.Tenant t = world.tenant();
        for (String role : List.of("PLATFORM_ADMIN", "MEMBER", "BUDDY", "JANITOR")) {
            Api.Res res = t.admin.post("/api/v1/admin/users", user(role, List.of(t.locationId)));
            assertError(res, 422, "VALIDATION_FAILED");
            assertThat(res.<List<String>>json("$.fields")).as("fields for role %s", role).contains("role");
        }
        World.Staff s = world.staff(t);
        Api.Res res = t.admin.put("/api/v1/admin/users/" + s.userId, Map.of("role", "PLATFORM_ADMIN", "locationIds", List.of(t.locationId)));
        assertError(res, 422, "VALIDATION_FAILED");
        assertThat(res.<List<String>>json("$.fields")).contains("role");
    }

    @Test
    @DisplayName("REQ-PLT-010: assigning a location of another tenant answers 404 NOT_FOUND")
    void foreignLocationIsNotFound() {
        World.Tenant t1 = world.tenant();
        World.Tenant t2 = world.tenant();
        World.Staff s = world.staff(t1);

        assertError(t1.admin.post("/api/v1/admin/users", user("STAFF", List.of(t2.locationId))), 404, "NOT_FOUND");
        assertError(t1.admin.put("/api/v1/admin/users/" + s.userId, Map.of("role", "STAFF", "locationIds", List.of(t2.locationId))),
            404, "NOT_FOUND");
    }

    // ---------- changes and audit ----------

    @Test
    @DisplayName("REQ-PLT-010: ADMIN changes a user's role (200), the change applies and ROLE_CHANGED is audited")
    void roleChange() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);

        assertThat(t.admin.put("/api/v1/admin/users/" + s.userId, Map.of("role", "ADMIN", "locationIds", List.of(t.locationId))).status())
            .isEqualTo(200);

        assertThat(relogin(s).get("/api/v1/auth/me").expect(200).str("$.role")).isEqualTo("ADMIN");
        new AuditRows(jdbc).assertEntry("ROLE_CHANGED", t.tenantId, t.adminUserId, s.userId, clock.instant(), s.email);
    }

    @Test
    @DisplayName("REQ-PLT-010: ADMIN changes a user's locations (200), the change applies and LOCATIONS_CHANGED is audited")
    void locationChange() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        String loc2 = world.location(t, World.unique("loc")).str("$.id");

        assertThat(t.admin.put("/api/v1/admin/users/" + s.userId, Map.of("role", "STAFF", "locationIds", List.of(loc2))).status())
            .isEqualTo(200);

        assertThat(relogin(s).get("/api/v1/auth/me").expect(200).<List<String>>json("$.locationIds")).containsExactly(loc2);
        new AuditRows(jdbc).assertEntry("LOCATIONS_CHANGED", t.tenantId, t.adminUserId, s.userId, clock.instant(), s.email);
    }

    @Test
    @DisplayName("REQ-PLT-010: staff removed from a location no longer sees its presence list (404 NOT_FOUND)")
    void removedLocationNoLongerAccessible() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        String loc2 = world.location(t, World.unique("loc")).str("$.id");
        assertThat(s.api.get("/api/v1/staff/locations/" + t.locationId + "/presence").status()).isEqualTo(200);

        t.admin.put("/api/v1/admin/users/" + s.userId, Map.of("role", "STAFF", "locationIds", List.of(loc2))).expect(200);

        assertError(relogin(s).get("/api/v1/staff/locations/" + t.locationId + "/presence"), 404, "NOT_FOUND");
    }

    // ---------- claimer loses access ----------

    private String claimedBy(World.Wellbeing w, Api claimer, String message) {
        world.submitRequest(w.tenant, message);
        String id = w.tenant.admin.get("/api/v1/staff/wellbeing/queue").expect(200).str("$[0].id");
        claimer.post("/api/v1/staff/wellbeing/requests/" + id + "/claim").expect(200);
        return id;
    }

    private void assertBackToEscalated(World.Wellbeing w, String id, String message) {
        Api admin = world.loginWith2fa(w.trainedAdmin.email, World.PASSWORD, w.trainedAdmin.totpSecret).api();
        Api.Res queue = admin.get("/api/v1/staff/wellbeing/queue").expect(200);
        List<String> status = queue.json("$[?(@.id == '" + id + "')].status");
        List<Object> claimedBy = queue.json("$[?(@.id == '" + id + "')].claimedBy");
        assertThat(status).containsExactly("ESCALATED");
        assertThat(claimedBy).containsOnlyNulls();
        assertThat(mail.to(w.tenant.adminEmail)).as("tenant admin notified").isNotEmpty();
        assertThat(mail.to(w.trainedAdmin.email)).as("second admin notified").isNotEmpty();
        assertThat(PlatformChecks.allMailText(mail)).doesNotContain(message);
    }

    @Test
    @DisplayName("REQ-PLT-010: when a claimer loses the location, the claimed request returns to ESCALATED and the admins are notified")
    void claimerLosesLocation() {
        World.Wellbeing w = world.wellbeing();
        String message = "Claimer loses location " + World.unique("m");
        String id = claimedBy(w, w.trainedStaff.api, message);
        String loc2 = world.location(w.tenant, World.unique("loc")).str("$.id");
        mail.clear();

        w.tenant.admin.put("/api/v1/admin/users/" + w.trainedStaff.userId, Map.of("role", "STAFF", "locationIds", List.of(loc2))).expect(200);
        runScheduledJobs(ctx);

        assertBackToEscalated(w, id, message);
        assertError(relogin(w.trainedStaff).get("/api/v1/staff/wellbeing/requests/" + id), 404, "NOT_FOUND");
    }

    @Test
    @DisplayName("REQ-PLT-010: when a claimer's training expires, the claimed request returns to ESCALATED and the admins are notified")
    void claimerLosesTraining() {
        World.Wellbeing w = world.wellbeing();
        World.Staff s = world.staff(w.tenant);
        String lastValidToday = LocalDate.parse(world.today()).minusMonths(12).plusDays(1).toString();
        w.tenant.admin.post("/api/v1/admin/users/" + s.userId + "/training", Map.of("trainedOn", lastValidToday,
            "trainer", "Dr. Trainer", "quizPassed", true)).expect(201);
        String message = "Claimer loses training " + World.unique("m");
        String id = claimedBy(w, s.api, message);
        mail.clear();

        clock.advance(Duration.ofHours(14)); // 00:00 next day in Asia/Makassar: training no longer valid
        runScheduledJobs(ctx);

        assertBackToEscalated(w, id, message);
    }

    @Test
    @DisplayName("REQ-PLT-010: when a claiming ADMIN is demoted to STAFF without the location, the request returns to ESCALATED and admins are notified")
    void claimerLosesRole() {
        World.Wellbeing w = world.wellbeing();
        World.Staff admin3 = world.staff(w.tenant, "ADMIN", List.of());
        world.train(w.tenant.admin, admin3.userId);
        String message = "Claimer loses role " + World.unique("m");
        String id = claimedBy(w, admin3.api, message);
        String loc2 = world.location(w.tenant, World.unique("loc")).str("$.id");
        mail.clear();

        w.tenant.admin.put("/api/v1/admin/users/" + admin3.userId, Map.of("role", "STAFF", "locationIds", List.of(loc2))).expect(200);
        runScheduledJobs(ctx);

        assertBackToEscalated(w, id, message);
    }
}
