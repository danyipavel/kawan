package app.kawan.validation.platform;

import static app.kawan.validation.platform.PlatformChecks.assertError;
import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.IntegrationTest;
import app.kawan.support.World;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * REQ-PLT-007 Tenants and locations (with 13.3: slug {@code ^[a-z0-9-]{3,40}$}, duplicate 409 SLUG_TAKEN).
 *
 * <p>Assumption: the default response window (24 h) is observable on the enabled discreet-channel page in
 * {@code en}, which states it ("a reply within 24 hours"); the contract has no GET for a location.
 */
class TenantsAndLocationsValidationTest extends IntegrationTest {

    private static Map<String, Object> body(String slug) { return new HashMap<>(World.locationBody(slug)); }

    private static String slugOfLength(int n) {
        String base = World.unique("s").toLowerCase().replaceAll("[^a-z0-9-]", "");
        StringBuilder sb = new StringBuilder(base);
        while (sb.length() < n) sb.append('x');
        return sb.substring(sb.length() - n);
    }

    // ---------- tenants ----------

    @Test
    @DisplayName("REQ-PLT-007: PLATFORM_ADMIN creates a tenant (201) and the first admin receives an invitation that works")
    void platformAdminCreatesTenant() {
        String adminEmail = World.unique("admin") + "@coworking.test";

        Api.Res res = world.platformAdmin().post("/api/v1/platform/tenants", Map.of("name", World.unique("Coworking"),
            "country", "ID", "adminEmail", adminEmail, "adminName", "Ayu Admin"));

        assertThat(res.status()).isEqualTo(201);
        assertThat(res.str("$.tenantId")).isNotBlank();
        assertThat(res.str("$.adminUserId")).isNotBlank();
        assertThat(mail.to(adminEmail)).hasSize(1);
        world.acceptInvitation(adminEmail);
        World.Login login = world.loginWith2fa(adminEmail, World.PASSWORD, null);
        Api.Res me = login.api().get("/api/v1/auth/me").expect(200);
        assertThat(me.str("$.role")).isEqualTo("ADMIN");
        assertThat(me.str("$.tenantId")).isEqualTo(res.str("$.tenantId"));
        assertThat(me.str("$.userId")).isEqualTo(res.str("$.adminUserId"));
    }

    @Test
    @DisplayName("REQ-PLT-007: creating a tenant without name, country or admin email answers 422 VALIDATION_FAILED with the field names")
    void tenantRequiresFields() {
        Api.Res res = world.platformAdmin().post("/api/v1/platform/tenants", Map.of("adminName", "Ayu Admin"));

        assertError(res, 422, "VALIDATION_FAILED");
        List<String> fields = res.json("$.fields");
        assertThat(fields).contains("name", "country", "adminEmail");
    }

    @Test
    @DisplayName("REQ-PLT-007: a coworking ADMIN cannot create tenants (403 FORBIDDEN)")
    void adminCannotCreateTenant() {
        World.Tenant t = world.tenant();

        assertError(t.admin.post("/api/v1/platform/tenants", Map.of("name", "Other", "country", "ID",
            "adminEmail", World.unique("a") + "@coworking.test", "adminName", "X")), 403, "FORBIDDEN");
    }

    // ---------- locations ----------

    @Test
    @DisplayName("REQ-PLT-007: an admin creates a location with all fields (201) and receives two distinct random QR tokens")
    void createLocation() {
        World.Tenant t = world.tenant();
        String slug = World.unique("canggu").toLowerCase();

        Api.Res res = t.admin.post("/api/v1/admin/locations", body(slug));

        assertThat(res.status()).isEqualTo(201);
        assertThat(res.str("$.id")).isNotBlank();
        assertThat(res.str("$.slug")).isEqualTo(slug);
        String checkin = res.str("$.checkinToken");
        String discreet = res.str("$.discreetToken");
        assertThat(checkin).isNotBlank().isNotEqualTo(discreet).doesNotContain(slug);
        assertThat(discreet).isNotBlank().doesNotContain(slug);
        assertThat(checkin).isNotEqualTo(t.checkinToken);
        assertThat(discreet).isNotEqualTo(t.discreetToken);
    }

    @Test
    @DisplayName("REQ-PLT-007: an admin edits a location (200)")
    void editLocation() {
        World.Tenant t = world.tenant();
        Map<String, Object> b = body(t.slug);
        b.put("name", "Canggu Renamed");
        b.put("responseWindowHours", 12);

        assertThat(t.admin.put("/api/v1/admin/locations/" + t.locationId, b).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("REQ-PLT-007: response window 1 and 48 hours are accepted (201)")
    void responseWindowBoundsAccepted() {
        World.Tenant t = world.tenant();
        for (int hours : new int[] {1, 48}) {
            Map<String, Object> b = body(World.unique("rw").toLowerCase());
            b.put("responseWindowHours", hours);
            assertThat(t.admin.post("/api/v1/admin/locations", b).status()).as("window %d h", hours).isEqualTo(201);
        }
    }

    @Test
    @DisplayName("REQ-PLT-007: response window 0 and 49 hours answer 422 VALIDATION_FAILED naming responseWindowHours")
    void responseWindowOutOfRange() {
        World.Tenant t = world.tenant();
        for (int hours : new int[] {0, 49}) {
            Map<String, Object> b = body(World.unique("rw").toLowerCase());
            b.put("responseWindowHours", hours);
            Api.Res res = t.admin.post("/api/v1/admin/locations", b);
            assertError(res, 422, "VALIDATION_FAILED");
            assertThat(res.<List<String>>json("$.fields")).contains("responseWindowHours");
        }
    }

    @Test
    @DisplayName("REQ-PLT-007: without responseWindowHours the location defaults to 24 hours")
    void responseWindowDefaults24() {
        World.Wellbeing w = world.wellbeing(); // two trained admins make any location of the tenant ready
        Map<String, Object> b = body(World.unique("dflt").toLowerCase());
        b.remove("responseWindowHours");
        Api.Res loc = w.tenant.admin.post("/api/v1/admin/locations", b);
        assertThat(loc.status()).isEqualTo(201);
        String locId = loc.str("$.id");
        w.tenant.admin.post("/api/v1/admin/locations/" + locId + "/crisis-lines", Map.of("name", "Into The Light Indonesia",
            "contact", "https://www.intothelightid.org", "languages", List.of("id", "en"), "hours", "24/7",
            "verifiedOn", "2026-12-01", "active", true)).expect(201);
        w.tenant.admin.post("/api/v1/admin/locations/" + locId + "/wellbeing/enable").expect(204);

        Api.Res page = anonymous().language("en").get("/r/" + loc.str("$.discreetToken"));

        assertThat(page.status()).isEqualTo(200);
        assertThat(page.body()).contains("24 hours");
    }

    @Test
    @DisplayName("REQ-PLT-007: slugs of 3 and 40 characters from [a-z0-9-] are accepted (201)")
    void slugBoundsAccepted() {
        World.Tenant t = world.tenant();
        for (int n : new int[] {3, 40}) {
            String slug = slugOfLength(n);
            assertThat(slug).matches("^[a-z0-9-]{" + n + "}$");
            assertThat(t.admin.post("/api/v1/admin/locations", body(slug)).status()).as("slug %s", slug).isEqualTo(201);
        }
    }

    @Test
    @DisplayName("REQ-PLT-007: slugs of 2 or 41 characters, upper case, spaces or other characters answer 422 VALIDATION_FAILED naming slug")
    void invalidSlugs() {
        World.Tenant t = world.tenant();
        for (String slug : List.of(slugOfLength(2), slugOfLength(41), "Canggu-" + World.unique("x").toLowerCase().replace("-", ""),
            "can ggu", "canggu_1", "cänggu", "../etc", "")) {
            Api.Res res = t.admin.post("/api/v1/admin/locations", body(slug));
            assertError(res, 422, "VALIDATION_FAILED");
            assertThat(res.<List<String>>json("$.fields")).as("fields for slug '%s'", slug).contains("slug");
        }
    }

    @Test
    @DisplayName("REQ-PLT-007: a slug already used by another tenant answers 409 SLUG_TAKEN (unique per platform)")
    void slugUniquePerPlatform() {
        World.Tenant t1 = world.tenant();
        World.Tenant t2 = world.tenant();

        assertError(t2.admin.post("/api/v1/admin/locations", body(t1.slug)), 409, "SLUG_TAKEN");
        assertError(t1.admin.post("/api/v1/admin/locations", body(t1.slug)), 409, "SLUG_TAKEN");
    }

    @Test
    @DisplayName("REQ-PLT-007: editing a location to another location's slug answers 409 SLUG_TAKEN")
    void editToTakenSlug() {
        World.Tenant t1 = world.tenant();
        World.Tenant t2 = world.tenant();

        assertError(t2.admin.put("/api/v1/admin/locations/" + t2.locationId, body(t1.slug)), 409, "SLUG_TAKEN");
    }

    @Test
    @DisplayName("REQ-PLT-007: an unknown time zone answers 422 VALIDATION_FAILED naming timeZone")
    void invalidTimeZone() {
        World.Tenant t = world.tenant();
        Map<String, Object> b = body(World.unique("tz").toLowerCase());
        b.put("timeZone", "Mars/Olympus_Mons");

        Api.Res res = t.admin.post("/api/v1/admin/locations", b);

        assertError(res, 422, "VALIDATION_FAILED");
        assertThat(res.<List<String>>json("$.fields")).contains("timeZone");
    }

    @Test
    @DisplayName("REQ-PLT-007: rotating the discreet token returns a new token; the old QR URL answers 404, the new one 200")
    void rotateDiscreetToken() {
        World.Tenant t = world.tenant();
        String old = t.discreetToken;
        assertThat(anonymous().get("/r/" + old).status()).isEqualTo(200);

        Api.Res res = t.admin.post("/api/v1/admin/locations/" + t.locationId + "/rotate-token", Map.of("kind", "DISCREET"));

        assertThat(res.status()).isEqualTo(200);
        String fresh = res.str("$.token");
        assertThat(fresh).isNotBlank().isNotEqualTo(old);
        assertThat(anonymous().get("/r/" + old).status()).isEqualTo(404);
        assertThat(anonymous().get("/r/" + fresh).status()).isEqualTo(200);
        assertError(anonymous().post("/api/v1/requests", Map.of("discreetToken", old, "message", "hello",
            "consent", false, "website", "", "renderedAt", clock.millis() - 10_000)), 404, "NOT_FOUND");
    }

    @Test
    @DisplayName("REQ-PLT-007: rotating the check-in token returns a new token; check-in with the old token answers 404 NOT_FOUND")
    void rotateCheckinToken() {
        World.Tenant t = world.tenant();
        World.Member m = world.member(t);
        world.membership(t, m.id, world.flexMonthly(t, "10.00"), world.today());
        String old = t.checkinToken;

        Api.Res res = t.admin.post("/api/v1/admin/locations/" + t.locationId + "/rotate-token", Map.of("kind", "CHECKIN"));

        assertThat(res.status()).isEqualTo(200);
        String fresh = res.str("$.token");
        assertThat(fresh).isNotBlank().isNotEqualTo(old);
        assertError(m.api.post("/api/v1/checkin/" + old), 404, "NOT_FOUND");
        assertThat(m.api.post("/api/v1/checkin/" + fresh).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("REQ-PLT-007: rotating one token kind leaves the other kind working")
    void rotationIsPerKind() {
        World.Tenant t = world.tenant();

        t.admin.post("/api/v1/admin/locations/" + t.locationId + "/rotate-token", Map.of("kind", "CHECKIN")).expect(200);

        assertThat(anonymous().get("/r/" + t.discreetToken).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("REQ-PLT-007: rotate-token with an unknown kind answers 422 VALIDATION_FAILED naming kind")
    void rotateUnknownKind() {
        World.Tenant t = world.tenant();

        Api.Res res = t.admin.post("/api/v1/admin/locations/" + t.locationId + "/rotate-token", Map.of("kind", "EVERYTHING"));

        assertError(res, 422, "VALIDATION_FAILED");
        assertThat(res.<List<String>>json("$.fields")).contains("kind");
    }
}
