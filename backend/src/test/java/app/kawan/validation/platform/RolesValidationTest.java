package app.kawan.validation.platform;

import static app.kawan.validation.platform.PlatformChecks.assertError;
import static app.kawan.validation.platform.PlatformChecks.freshIp;
import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.IntegrationTest;
import app.kawan.support.World;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * REQ-PLT-003 Roles and the capability matrix of section 9 (one test per matrix row).
 *
 * <p>Expected refusals: no session = {@code 401 UNAUTHENTICATED}; a role marked "–" = {@code 403 FORBIDDEN};
 * except that PLATFORM_ADMIN on member, booking and wellbeing endpoints gets {@code 404 NOT_FOUND}
 * (REQ-PLT-001, 7.1). Crisis lines, referral map and privacy notice are treated as admin configuration, so
 * PLATFORM_ADMIN gets {@code 403 FORBIDDEN} there.
 */
class RolesValidationTest extends IntegrationTest {

    /** Every kind of caller for one tenant. */
    private final class Cast {
        final World.Tenant t;
        final World.Staff staff;
        final World.Member member;
        final Api platform;
        final Api anon;

        Cast(World.Tenant t, World.Staff staff) {
            this.t = t;
            this.staff = staff;
            this.member = world.member(t);
            this.platform = world.platformAdmin();
            this.anon = anonymous();
        }
    }

    private Cast cast() {
        World.Tenant t = world.tenant();
        return new Cast(t, world.staff(t));
    }

    private String newMember(Api api) {
        String email = World.unique("member") + "@nomad.test";
        return api.post("/api/v1/staff/members", Map.of("fullName", "Nomad Matrix", "email", email, "adultConfirmed", true))
            .expect(201).str("$.id");
    }

    private Map<String, Object> planBody() {
        return Map.of("name", World.unique("Plan"), "priceMinor", 1_000_000, "currency", "IDR", "period", "MONTH",
            "creditsPerPeriod", "5.00", "accessType", "FLEX_DESK");
    }

    private Map<String, Object> crisisLineBody() {
        return Map.of("name", "Into The Light Indonesia", "contact", "https://www.intothelightid.org", "languages", List.of("id", "en"),
            "hours", "24/7", "verifiedOn", "2026-12-01", "active", true);
    }

    private Map<String, Object> referralBody() {
        return Map.of("name", "Klinik Jiwa Sehat", "type", "PSYCHOLOGIST", "languages", List.of("id", "en"),
            "costRange", "Rp 300.000 - 500.000", "contact", "https://klinik.example.org", "licenceType", "SIPP",
            "verifiedOn", "2026-12-01", "providerAgreed", true);
    }

    private Map<String, Object> resourceBody() {
        return Map.of("name", World.unique("Room"), "kind", "MEETING_ROOM", "capacity", 6, "hourlyPriceMinor", 100_000,
            "currency", "IDR", "creditsPerHour", "2.00");
    }

    private Map<String, Object> trainingBody() {
        return Map.of("trainedOn", world.today(), "trainer", "Dr. Trainer", "quizPassed", true);
    }

    private static final byte[] CSV = ("external_id,full_name,email,phone,company,adult_confirmed\n"
        + "EXT-1,Import Person,import-person@nomad.test,,,yes\n").getBytes(StandardCharsets.UTF_8);

    // ---------- general rules ----------

    @Test
    @DisplayName("REQ-PLT-003: STAFF calling /admin/** endpoints gets 403 FORBIDDEN")
    void staffOnAdminIsForbidden() {
        Cast c = cast();
        Api s = c.staff.api;

        assertError(s.post("/api/v1/admin/plans", planBody()), 403, "FORBIDDEN");
        assertError(s.post("/api/v1/admin/locations", World.locationBody(World.unique("loc"))), 403, "FORBIDDEN");
        assertError(s.post("/api/v1/admin/users", Map.of("email", World.unique("x") + "@coworking.test", "fullName", "X",
            "role", "STAFF", "locationIds", List.of(c.t.locationId))), 403, "FORBIDDEN");
        assertError(s.get("/api/v1/admin/members/" + c.member.id + "/export"), 403, "FORBIDDEN");
        assertError(s.post("/api/v1/admin/locations/" + c.t.locationId + "/wellbeing/enable"), 403, "FORBIDDEN");
        assertError(s.get("/api/v1/admin/wellbeing/stats?locationId=" + c.t.locationId), 403, "FORBIDDEN");
    }

    @Test
    @DisplayName("REQ-PLT-003: MEMBER calling /staff/** or /admin/** endpoints gets 403 FORBIDDEN")
    void memberOnStaffAndAdminIsForbidden() {
        Cast c = cast();
        Api m = c.member.api;

        assertError(m.get("/api/v1/staff/members?q="), 403, "FORBIDDEN");
        assertError(m.get("/api/v1/staff/members/" + c.member.id), 403, "FORBIDDEN");
        assertError(m.get("/api/v1/staff/locations/" + c.t.locationId + "/presence"), 403, "FORBIDDEN");
        assertError(m.get("/api/v1/staff/wellbeing/queue"), 403, "FORBIDDEN");
        assertError(m.post("/api/v1/admin/plans", planBody()), 403, "FORBIDDEN");
        assertError(m.get("/api/v1/admin/members/" + c.member.id + "/export"), 403, "FORBIDDEN");
        assertError(m.post("/api/v1/admin/users", Map.of("email", World.unique("x") + "@coworking.test", "fullName", "X",
            "role", "ADMIN", "locationIds", List.of(c.t.locationId))), 403, "FORBIDDEN");
    }

    @Test
    @DisplayName("REQ-PLT-003: without a session every protected endpoint answers 401 UNAUTHENTICATED")
    void noSessionIsUnauthenticated() {
        World.Tenant t = world.tenant();
        Api a = anonymous();

        assertError(a.get("/api/v1/auth/me"), 401, "UNAUTHENTICATED");
        assertError(a.post("/api/v1/auth/logout"), 401, "UNAUTHENTICATED");
        assertError(a.post("/api/v1/auth/totp/enrol"), 401, "UNAUTHENTICATED");
        assertError(a.get("/api/v1/staff/members?q="), 401, "UNAUTHENTICATED");
        assertError(a.post("/api/v1/admin/plans", planBody()), 401, "UNAUTHENTICATED");
        assertError(a.post("/api/v1/platform/tenants", Map.of("name", "X", "country", "ID", "adminEmail", "x@x.test", "adminName", "X")),
            401, "UNAUTHENTICATED");
        assertError(a.get("/api/v1/staff/wellbeing/queue"), 401, "UNAUTHENTICATED");
        assertError(a.post("/api/v1/bookings", Map.of("resourceId", t.locationId, "start", world.inDays(1) + "T10:00",
            "end", world.inDays(1) + "T11:00")), 401, "UNAUTHENTICATED");
        assertError(a.get("/api/v1/admin/locations/" + t.locationId + "/crisis-lines"), 401, "UNAUTHENTICATED");
    }

    @Test
    @DisplayName("REQ-PLT-003: deny by default - an API path no endpoint declares answers 403 FORBIDDEN to a logged-in admin")
    void denyByDefault() {
        World.Tenant t = world.tenant();

        assertError(t.admin.get("/api/v1/internal/debug"), 403, "FORBIDDEN");
        assertError(t.admin.get("/api/v1/admin/undeclared-endpoint"), 403, "FORBIDDEN");
    }

    // ---------- capability matrix rows ----------

    @Test
    @DisplayName("REQ-PLT-003: matrix row 'Public pages (crisis, referral, discreet form, status by code)' - every role may use them")
    void rowPublicPages() {
        World.Wellbeing w = world.wellbeing();
        World.Tenant t = w.tenant;
        String code = world.submitRequest(t, "Matrix public pages " + World.unique("m"));
        World.Member member = world.member(t);
        List<Api> everyone = List.of(anonymous(), member.api, w.trainedStaff.api, t.admin, world.platformAdmin());

        for (Api api : everyone) {
            api.from(freshIp());
            assertThat(api.get("/l/" + t.slug + "/crisis").status()).isEqualTo(200);
            assertThat(api.get("/l/" + t.slug + "/referrals").status()).isEqualTo(200);
            assertThat(api.get("/r/" + t.discreetToken).status()).isEqualTo(200);
            Api.Res status = api.post("/api/v1/requests/status", Map.of("trackingCode", code));
            assertThat(status.status()).isEqualTo(200);
            assertThat(status.str("$.status")).isEqualTo("OPEN");
            assertThat(api.post("/api/v1/requests", Map.of("discreetToken", t.discreetToken, "message", "Public form " + World.unique("m"),
                "consent", false, "website", "", "renderedAt", clock.millis() - 10_000)).status()).isEqualTo(201);
        }
    }

    @Test
    @DisplayName("REQ-PLT-003: matrix row 'Own profile, own bookings, check-in' - MEMBER only")
    void rowOwnProfileBookingsCheckin() {
        Cast c = cast();
        String plan = world.flexMonthly(c.t, "10.00");
        world.membership(c.t, c.member.id, plan, world.today());
        String room = world.room(c.t, 100_000, "2.00");

        assertThat(c.member.api.get("/api/v1/auth/me").status()).isEqualTo(200);
        Api.Res booking = c.member.api.post("/api/v1/bookings", Map.of("resourceId", room,
            "start", world.inDays(1) + "T10:00", "end", world.inDays(1) + "T11:00"));
        assertThat(booking.status()).isEqualTo(201);
        assertThat(c.member.api.get("/api/v1/bookings/" + booking.str("$.id")).status()).isEqualTo(200);
        assertThat(c.member.api.post("/api/v1/checkin/" + c.t.checkinToken).status()).isEqualTo(200);

        assertError(c.staff.api.post("/api/v1/checkin/" + c.t.checkinToken), 403, "FORBIDDEN");
        assertError(c.t.admin.post("/api/v1/checkin/" + c.t.checkinToken), 403, "FORBIDDEN");
        assertError(c.platform.post("/api/v1/checkin/" + c.t.checkinToken), 403, "FORBIDDEN");
        assertError(c.anon.post("/api/v1/bookings", Map.of("resourceId", room,
            "start", world.inDays(1) + "T12:00", "end", world.inDays(1) + "T13:00")), 401, "UNAUTHENTICATED");
    }

    @Test
    @DisplayName("REQ-PLT-003: matrix row 'Members: create, search, edit, deactivate' - STAFF and ADMIN only")
    void rowMembersBasic() {
        Cast c = cast();
        for (Api api : List.of(c.staff.api, c.t.admin)) {
            String id = newMember(api);
            assertThat(api.get("/api/v1/staff/members?q=Nomad").status()).isEqualTo(200);
            assertThat(api.get("/api/v1/staff/members/" + id).status()).isEqualTo(200);
            assertThat(api.put("/api/v1/staff/members/" + id, Map.of("fullName", "Nomad Edited", "email", World.unique("e") + "@nomad.test",
                "phone", "+6281234567890", "company", "Kawan")).status()).isEqualTo(200);
            assertThat(api.post("/api/v1/staff/members/" + id + "/deactivate", Map.of("date", world.today())).status()).isEqualTo(200);
        }

        String target = c.member.id;
        Map<String, Object> create = Map.of("fullName", "Nomad X", "email", World.unique("x") + "@nomad.test", "adultConfirmed", true);
        Map<String, Object> edit = Map.of("fullName", "Nomad X", "email", World.unique("x") + "@nomad.test", "phone", "+6281234567890", "company", "X");

        assertError(c.member.api.post("/api/v1/staff/members", create), 403, "FORBIDDEN");
        assertError(c.member.api.put("/api/v1/staff/members/" + target, edit), 403, "FORBIDDEN");
        assertError(c.member.api.post("/api/v1/staff/members/" + target + "/deactivate", Map.of("date", world.today())), 403, "FORBIDDEN");

        assertError(c.anon.post("/api/v1/staff/members", create), 401, "UNAUTHENTICATED");
        assertError(c.anon.get("/api/v1/staff/members?q="), 401, "UNAUTHENTICATED");

        assertError(c.platform.post("/api/v1/staff/members", create), 404, "NOT_FOUND");
        assertError(c.platform.get("/api/v1/staff/members?q="), 404, "NOT_FOUND");
        assertError(c.platform.put("/api/v1/staff/members/" + target, edit), 404, "NOT_FOUND");
        assertError(c.platform.post("/api/v1/staff/members/" + target + "/deactivate", Map.of("date", world.today())), 404, "NOT_FOUND");
    }

    @Test
    @DisplayName("REQ-PLT-003: matrix row 'Members: import, export, erase' - ADMIN only")
    void rowMembersImportExportErase() {
        Cast c = cast();
        String victim = newMember(c.t.admin);

        for (Api api : List.of(c.staff.api, c.member.api)) {
            assertError(api.multipart("/api/v1/admin/imports", "members.csv", CSV, Map.of("format", "GENERIC")), 403, "FORBIDDEN");
            assertError(api.get("/api/v1/admin/members/" + victim + "/export"), 403, "FORBIDDEN");
            assertError(api.post("/api/v1/admin/members/" + victim + "/erase"), 403, "FORBIDDEN");
        }
        assertError(c.anon.get("/api/v1/admin/members/" + victim + "/export"), 401, "UNAUTHENTICATED");
        assertError(c.anon.post("/api/v1/admin/members/" + victim + "/erase"), 401, "UNAUTHENTICATED");
        assertError(c.platform.get("/api/v1/admin/members/" + victim + "/export"), 404, "NOT_FOUND");
        assertError(c.platform.post("/api/v1/admin/members/" + victim + "/erase"), 404, "NOT_FOUND");
        assertError(c.platform.multipart("/api/v1/admin/imports", "members.csv", CSV, Map.of("format", "GENERIC")), 404, "NOT_FOUND");

        Api.Res dryRun = c.t.admin.multipart("/api/v1/admin/imports", "members.csv", CSV, Map.of("format", "GENERIC"));
        assertThat(dryRun.status()).isEqualTo(200);
        assertThat(c.t.admin.post("/api/v1/admin/imports/" + dryRun.str("$.dryRunId") + "/confirm").status()).isEqualTo(200);
        assertThat(c.t.admin.get("/api/v1/admin/members/" + victim + "/export").status()).isEqualTo(200);
        assertThat(c.t.admin.post("/api/v1/admin/members/" + victim + "/erase").status()).isEqualTo(204);
    }

    @Test
    @DisplayName("REQ-PLT-003: matrix row 'Plans, resources, locations, crisis lines, referral map, privacy notice' - ADMIN only")
    void rowAdminConfiguration() {
        Cast c = cast();
        String loc = c.t.locationId;
        List<Api> refused = List.of(c.staff.api, c.member.api, c.platform);

        for (Api api : refused) {
            assertError(api.post("/api/v1/admin/plans", planBody()), 403, "FORBIDDEN");
            assertError(api.post("/api/v1/admin/locations/" + loc + "/resources", resourceBody()), 403, "FORBIDDEN");
            assertError(api.post("/api/v1/admin/locations", World.locationBody(World.unique("loc"))), 403, "FORBIDDEN");
            assertError(api.put("/api/v1/admin/locations/" + loc, World.locationBody(World.unique("loc"))), 403, "FORBIDDEN");
            assertError(api.post("/api/v1/admin/locations/" + loc + "/rotate-token", Map.of("kind", "CHECKIN")), 403, "FORBIDDEN");
            assertError(api.post("/api/v1/admin/locations/" + loc + "/crisis-lines", crisisLineBody()), 403, "FORBIDDEN");
            assertError(api.get("/api/v1/admin/locations/" + loc + "/crisis-lines"), 403, "FORBIDDEN");
            assertError(api.post("/api/v1/admin/locations/" + loc + "/referrals", referralBody()), 403, "FORBIDDEN");
            assertError(api.get("/api/v1/admin/locations/" + loc + "/referrals"), 403, "FORBIDDEN");
            assertError(api.put("/api/v1/admin/privacy-notice", Map.of("en", "Notice", "id", "Pemberitahuan")), 403, "FORBIDDEN");
        }
        assertError(c.anon.post("/api/v1/admin/plans", planBody()), 401, "UNAUTHENTICATED");
        assertError(c.anon.post("/api/v1/admin/locations", World.locationBody(World.unique("loc"))), 401, "UNAUTHENTICATED");
        assertError(c.anon.put("/api/v1/admin/privacy-notice", Map.of("en", "Notice", "id", "Pemberitahuan")), 401, "UNAUTHENTICATED");

        Api a = c.t.admin;
        String planId = a.post("/api/v1/admin/plans", planBody()).expect(201).str("$.id");
        assertThat(a.put("/api/v1/admin/plans/" + planId, planBody()).status()).isEqualTo(200);
        assertThat(a.post("/api/v1/admin/locations/" + loc + "/resources", resourceBody()).status()).isEqualTo(201);
        assertThat(a.post("/api/v1/admin/locations", World.locationBody(World.unique("loc"))).status()).isEqualTo(201);
        assertThat(a.put("/api/v1/admin/locations/" + loc, World.locationBody(c.t.slug)).status()).isEqualTo(200);
        assertThat(a.post("/api/v1/admin/locations/" + loc + "/rotate-token", Map.of("kind", "CHECKIN")).status()).isEqualTo(200);
        assertThat(a.post("/api/v1/admin/locations/" + loc + "/crisis-lines", crisisLineBody()).status()).isEqualTo(201);
        assertThat(a.get("/api/v1/admin/locations/" + loc + "/crisis-lines").status()).isEqualTo(200);
        String refId = a.post("/api/v1/admin/locations/" + loc + "/referrals", referralBody()).expect(201).str("$.id");
        assertThat(a.put("/api/v1/admin/referrals/" + refId, referralBody()).status()).isEqualTo(200);
        assertError(c.staff.api.delete("/api/v1/admin/referrals/" + refId), 403, "FORBIDDEN");
        assertThat(a.delete("/api/v1/admin/referrals/" + refId).status()).isEqualTo(204);
        assertThat(a.put("/api/v1/admin/privacy-notice", Map.of("en", "Notice", "id", "Pemberitahuan")).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("REQ-PLT-003: matrix row 'Memberships: assign, cancel; bookings for members' - STAFF and ADMIN only")
    void rowMembershipsAndBookingsForMembers() {
        Cast c = cast();
        String plan = world.flexMonthly(c.t, "10.00");
        String room = world.room(c.t, 100_000, "2.00");

        int hour = 9;
        for (Api api : List.of(c.staff.api, c.t.admin)) {
            String memberId = newMember(c.t.admin);
            Api.Res ms = api.post("/api/v1/staff/members/" + memberId + "/memberships", Map.of("planId", plan, "startDate", world.today()));
            assertThat(ms.status()).isEqualTo(201);
            Api.Res booking = api.post("/api/v1/bookings", Map.of("resourceId", room, "memberId", memberId,
                "start", world.inDays(2) + String.format("T%02d:00", hour), "end", world.inDays(2) + String.format("T%02d:00", hour + 1)));
            assertThat(booking.status()).isEqualTo(201);
            hour += 2;
            assertThat(api.get("/api/v1/staff/members/" + memberId + "/memberships").status()).isEqualTo(200);
            assertThat(api.post("/api/v1/staff/memberships/" + ms.str("$.id") + "/cancel", Map.of("endDate", world.inDays(40))).status())
                .isEqualTo(200);
        }

        String other = newMember(c.t.admin);
        String otherMs = world.membership(c.t, other, plan, world.today());
        assertError(c.member.api.post("/api/v1/staff/members/" + c.member.id + "/memberships",
            Map.of("planId", plan, "startDate", world.today())), 403, "FORBIDDEN");
        assertError(c.member.api.post("/api/v1/staff/memberships/" + otherMs + "/cancel", Map.of("endDate", world.inDays(40))), 403, "FORBIDDEN");
        assertError(c.anon.post("/api/v1/staff/memberships/" + otherMs + "/cancel", Map.of("endDate", world.inDays(40))), 401, "UNAUTHENTICATED");
        assertError(c.platform.post("/api/v1/staff/members/" + other + "/memberships",
            Map.of("planId", plan, "startDate", world.inDays(60))), 404, "NOT_FOUND");
        assertError(c.platform.post("/api/v1/staff/memberships/" + otherMs + "/cancel", Map.of("endDate", world.inDays(40))), 404, "NOT_FOUND");
        assertError(c.platform.post("/api/v1/bookings", Map.of("resourceId", room, "memberId", other,
            "start", world.inDays(3) + "T10:00", "end", world.inDays(3) + "T11:00")), 404, "NOT_FOUND");
    }

    @Test
    @DisplayName("REQ-PLT-003: matrix row 'Training records' - ADMIN only")
    void rowTraining() {
        Cast c = cast();
        World.Staff target = world.staff(c.t);

        assertError(c.staff.api.post("/api/v1/admin/users/" + target.userId + "/training", trainingBody()), 403, "FORBIDDEN");
        assertError(c.member.api.post("/api/v1/admin/users/" + target.userId + "/training", trainingBody()), 403, "FORBIDDEN");
        assertError(c.platform.post("/api/v1/admin/users/" + target.userId + "/training", trainingBody()), 403, "FORBIDDEN");
        assertError(c.anon.post("/api/v1/admin/users/" + target.userId + "/training", trainingBody()), 401, "UNAUTHENTICATED");

        assertThat(c.t.admin.post("/api/v1/admin/users/" + target.userId + "/training", trainingBody()).status()).isEqualTo(201);
    }

    @Test
    @DisplayName("REQ-PLT-003: matrix row 'Wellbeing operations' - MEMBER 403, PLATFORM_ADMIN 404, anonymous 401, trained STAFF/ADMIN per 7.1")
    void rowWellbeingOperations() {
        World.Wellbeing w = world.wellbeing();
        world.submitRequest(w.tenant, "Matrix wellbeing " + World.unique("m"));
        World.Member member = world.member(w.tenant);
        World.Staff untrained = world.staff(w.tenant);

        assertError(member.api.get("/api/v1/staff/wellbeing/queue"), 403, "FORBIDDEN");
        assertError(world.platformAdmin().get("/api/v1/staff/wellbeing/queue"), 404, "NOT_FOUND");
        assertError(anonymous().get("/api/v1/staff/wellbeing/queue"), 401, "UNAUTHENTICATED");
        assertError(untrained.api.get("/api/v1/staff/wellbeing/queue"), 403, "TRAINING_REQUIRED");
        assertThat(w.trainedStaff.api.get("/api/v1/staff/wellbeing/queue").status()).isEqualTo(200);
        Api.Res adminQueue = w.trainedAdmin.api.get("/api/v1/staff/wellbeing/queue");
        assertThat(adminQueue.status()).isEqualTo(200);
        String id = adminQueue.str("$[0].id");
        assertError(member.api.post("/api/v1/staff/wellbeing/requests/" + id + "/claim"), 403, "FORBIDDEN");
        assertThat(w.trainedStaff.api.post("/api/v1/staff/wellbeing/requests/" + id + "/claim").status()).isEqualTo(200);
    }

    @Test
    @DisplayName("REQ-PLT-003: matrix row 'Wellbeing statistics' - ADMIN only")
    void rowWellbeingStatistics() {
        Cast c = cast();
        String path = "/api/v1/admin/wellbeing/stats?locationId=" + c.t.locationId;

        assertError(c.staff.api.get(path), 403, "FORBIDDEN");
        assertError(c.member.api.get(path), 403, "FORBIDDEN");
        assertError(c.anon.get(path), 401, "UNAUTHENTICATED");
        assertError(c.platform.get(path), 404, "NOT_FOUND");
        assertThat(c.t.admin.get(path).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("REQ-PLT-003: matrix row 'Tenants' - PLATFORM_ADMIN only")
    void rowTenants() {
        Cast c = cast();
        Map<String, Object> body = Map.of("name", World.unique("Coworking"), "country", "ID",
            "adminEmail", World.unique("admin") + "@coworking.test", "adminName", "Ayu Admin");
        String incidents = "/api/v1/platform/incidents?from=2026-12-01T00:00:00Z&to=2026-12-31T00:00:00Z";

        for (Api api : List.of(c.t.admin, c.staff.api, c.member.api)) {
            assertError(api.post("/api/v1/platform/tenants", body), 403, "FORBIDDEN");
            assertError(api.get(incidents), 403, "FORBIDDEN");
        }
        assertError(c.anon.post("/api/v1/platform/tenants", body), 401, "UNAUTHENTICATED");
        assertError(c.anon.get(incidents), 401, "UNAUTHENTICATED");

        assertThat(c.platform.post("/api/v1/platform/tenants", body).status()).isEqualTo(201);
        assertThat(c.platform.get(incidents).status()).isEqualTo(200);
    }
}
