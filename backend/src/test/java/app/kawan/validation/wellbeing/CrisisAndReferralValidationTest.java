package app.kawan.validation.wellbeing;

import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.World;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** REQ-WB-009 crisis lines and crisis page, REQ-WB-010 referral map (with the 13.3 staleness month arithmetic). */
class CrisisAndReferralValidationTest extends WellbeingValidationBase {

    private static Map<String, Object> crisisLine(String name, String verifiedOn, boolean active) {
        return Map.of("name", name, "contact", "tel:+62215551234", "languages", List.of("id", "en"),
            "hours", "24/7", "verifiedOn", verifiedOn, "active", active);
    }

    private static Map<String, Object> referral(String name, String verifiedOn) {
        Map<String, Object> m = new HashMap<>();
        m.put("name", name);
        m.put("type", "PSYCHOLOGIST");
        m.put("languages", List.of("en", "id"));
        m.put("costRange", "IDR 350,000-500,000");
        m.put("contact", "https://example.org/" + name.toLowerCase().replaceAll("[^a-z0-9]", ""));
        m.put("licenceType", "SIPP");
        m.put("verifiedOn", verifiedOn);
        m.put("providerAgreed", true);
        return m;
    }

    private static String crisisLines(String locationId) { return "/api/v1/admin/locations/" + locationId + "/crisis-lines"; }

    private static String referrals(String locationId) { return "/api/v1/admin/locations/" + locationId + "/referrals"; }

    private List<String> flagsOf(Api.Res list, String id) {
        List<List<String>> flags = list.json("$[?(@.id=='" + id + "')].flags");
        assertThat(flags).hasSize(1);
        return flags.get(0) == null ? List.of() : flags.get(0);
    }

    // ---------- crisis page ----------

    @Test
    @DisplayName("REQ-WB-009: the public crisis page shows, without login, the emergency number before every active crisis line")
    void crisisPagePublic() {
        var w = world.wellbeing();
        String name = World.unique("Line");
        w.tenant.admin.post(crisisLines(w.tenant.locationId), crisisLine(name, world.today(), true)).expect(201);
        var res = visitor().language("en").get("/l/" + w.tenant.slug + "/crisis");
        assertThat(res.status()).isEqualTo(200);
        String html = res.body();
        int emergency = bodyOf(html).indexOf("112");
        assertThat(emergency).as("emergency number shown").isGreaterThanOrEqualTo(0);
        assertThat(bodyOf(html).indexOf(CRISIS_LINE_NAME)).as("emergency number before the crisis lines").isGreaterThan(emergency);
        assertThat(bodyOf(html).indexOf(name)).isGreaterThan(emergency);
    }

    @Test
    @DisplayName("REQ-WB-009: an inactive crisis line does not appear on the crisis page")
    void inactiveLineHidden() {
        var w = world.wellbeing();
        String name = World.unique("Inactive");
        w.tenant.admin.post(crisisLines(w.tenant.locationId), crisisLine(name, world.today(), false)).expect(201);
        String html = visitor().get("/l/" + w.tenant.slug + "/crisis").expect(200).body();
        assertThat(html).doesNotContain(name).contains(CRISIS_LINE_NAME);
    }

    @Test
    @DisplayName("REQ-WB-009: a location without active crisis lines shows the national fallback 112 on its crisis page")
    void nationalFallback() {
        World.Tenant t = world.tenant();
        Map<String, Object> body = new HashMap<>(World.locationBody(t.slug));
        body.put("emergencyNumber", "110");
        t.admin.put("/api/v1/admin/locations/" + t.locationId, body).expect(200);
        t.admin.post(crisisLines(t.locationId), crisisLine("Inactive only", world.today(), false)).expect(201);
        var res = visitor().get("/l/" + t.slug + "/crisis");
        assertThat(res.status()).isEqualTo(200);
        assertThat(res.body()).contains("112").contains("110").doesNotContain("Inactive only");
    }

    @Test
    @DisplayName("REQ-WB-009: the crisis page in id and cs shows the emergency number before the active crisis lines")
    void crisisPageLanguages() {
        var w = world.wellbeing();
        for (String lang : new String[] {"id", "cs"}) {
            String html = visitor().language(lang).get("/l/" + w.tenant.slug + "/crisis").expect(200).body();
            int emergency = bodyOf(html).indexOf("112");
            assertThat(emergency).as(lang).isGreaterThanOrEqualTo(0);
            assertThat(bodyOf(html).indexOf(CRISIS_LINE_NAME)).as(lang).isGreaterThan(emergency);
        }
    }

    @Test
    @DisplayName("REQ-WB-009: STAFF adding a crisis line gets 403 FORBIDDEN")
    void staffCannotAddCrisisLine() {
        var w = world.wellbeing();
        var res = w.trainedStaff.api.post(crisisLines(w.tenant.locationId), crisisLine("Nope", world.today(), true));
        assertThat(res.status()).isEqualTo(403);
        assertThat(res.code()).isEqualTo("FORBIDDEN");
    }

    @Test
    @DisplayName("REQ-WB-009: a crisis line verified on 2026-06-13 is flagged NEEDS_REVERIFICATION on 2026-12-14, one verified on 2026-06-14 is not")
    void crisisLineStaleBoundary() {
        var w = world.wellbeing(); // today is 2026-12-14
        assertThat(world.today()).isEqualTo("2026-12-14");
        String stale = w.tenant.admin.post(crisisLines(w.tenant.locationId), crisisLine("Stale line", "2026-06-13", true)).expect(201).str("$.id");
        String fresh = w.tenant.admin.post(crisisLines(w.tenant.locationId), crisisLine("Fresh line", "2026-06-14", true)).expect(201).str("$.id");
        var list = w.tenant.admin.get(crisisLines(w.tenant.locationId)).expect(200);
        assertThat(flagsOf(list, stale)).contains("NEEDS_REVERIFICATION");
        assertThat(flagsOf(list, fresh)).doesNotContain("NEEDS_REVERIFICATION");
    }

    @Test
    @DisplayName("REQ-WB-009: month clamp: a line verified on 2026-08-31 is not stale on 2027-02-28 and is stale on 2027-03-01")
    void crisisLineStaleClamp() {
        var w = world.wellbeing();
        String id = w.tenant.admin.post(crisisLines(w.tenant.locationId), crisisLine("Clamp line", "2026-08-31", true)).expect(201).str("$.id");
        clock.set(makassar("2027-02-28T09:00:00"));
        Api admin = reloginAdmin(w.tenant);
        assertThat(flagsOf(admin.get(crisisLines(w.tenant.locationId)).expect(200), id)).doesNotContain("NEEDS_REVERIFICATION");
        clock.set(makassar("2027-03-01T09:00:00"));
        admin = reloginAdmin(w.tenant);
        assertThat(flagsOf(admin.get(crisisLines(w.tenant.locationId)).expect(200), id)).contains("NEEDS_REVERIFICATION");
    }

    // ---------- referral map ----------

    @Test
    @DisplayName("REQ-WB-010: a complete referral entry is shown on the public page with type, licence type, cost range and verified-on date")
    void referralShown() {
        var w = world.wellbeing();
        String name = World.unique("Psy");
        w.tenant.admin.post(referrals(w.tenant.locationId), referral(name, "2026-12-01")).expect(201);
        var res = visitor().language("en").get("/l/" + w.tenant.slug + "/referrals");
        assertThat(res.status()).isEqualTo(200);
        String html = res.body();
        int at = html.indexOf(name);
        assertThat(at).isGreaterThanOrEqualTo(0);
        String entry = html.substring(at);
        assertThat(entry.toLowerCase()).contains("psychologist");
        assertThat(entry).contains("SIPP").contains("IDR 350,000-500,000").contains("1 Dec 2026");
    }

    @Test
    @DisplayName("REQ-WB-010: each mandatory referral field missing answers 422 VALIDATION_FAILED naming that field")
    void referralMandatoryFields() {
        var w = world.wellbeing();
        for (String field : List.of("name", "type", "languages", "costRange", "contact", "licenceType", "verifiedOn", "providerAgreed")) {
            Map<String, Object> body = referral(World.unique("Missing"), "2026-12-01");
            body.remove(field);
            var res = w.tenant.admin.post(referrals(w.tenant.locationId), body);
            assertThat(res.status()).as(field).isEqualTo(422);
            assertThat(res.code()).as(field).isEqualTo("VALIDATION_FAILED");
            List<String> fields = res.json("$.fields");
            assertThat(fields).as(field).contains(field);
        }
    }

    @Test
    @DisplayName("REQ-WB-010: a referral without the provider's agreement to be listed answers 422 VALIDATION_FAILED")
    void referralNeedsAgreement() {
        var w = world.wellbeing();
        Map<String, Object> body = referral(World.unique("NoAgree"), "2026-12-01");
        body.put("providerAgreed", false);
        var res = w.tenant.admin.post(referrals(w.tenant.locationId), body);
        assertThat(res.status()).isEqualTo(422);
        assertThat(res.code()).isEqualTo("VALIDATION_FAILED");
        List<String> fields = res.json("$.fields");
        assertThat(fields).contains("providerAgreed");
    }

    @Test
    @DisplayName("REQ-WB-010: a referral type outside the allowed list answers 422 VALIDATION_FAILED")
    void referralUnknownType() {
        var w = world.wellbeing();
        Map<String, Object> body = referral(World.unique("Bad"), "2026-12-01");
        body.put("type", "HEALER");
        var res = w.tenant.admin.post(referrals(w.tenant.locationId), body);
        assertThat(res.status()).isEqualTo(422);
        assertThat(res.code()).isEqualTo("VALIDATION_FAILED");
        List<String> fields = res.json("$.fields");
        assertThat(fields).contains("type");
    }

    @Test
    @DisplayName("REQ-WB-010: an entry verified 6 months + 1 day ago carries the 'details last checked' note and is sorted after fresh entries")
    void staleReferralNoteAndOrder() {
        var w = world.wellbeing(); // today 2026-12-14
        String staleName = World.unique("StalePsy");
        String freshName = World.unique("FreshPsy");
        String staleId = w.tenant.admin.post(referrals(w.tenant.locationId), referral(staleName, "2026-06-13")).expect(201).str("$.id");
        String freshId = w.tenant.admin.post(referrals(w.tenant.locationId), referral(freshName, "2026-06-14")).expect(201).str("$.id");
        String html = visitor().language("en").get("/l/" + w.tenant.slug + "/referrals").expect(200).body();
        int stale = html.indexOf(staleName), fresh = html.indexOf(freshName);
        assertThat(fresh).isGreaterThanOrEqualTo(0);
        assertThat(stale).as("stale entries are sorted last").isGreaterThan(fresh);
        String note = "details last checked on 13 Jun 2026, please confirm before visiting";
        assertThat(html.substring(stale)).contains(note);
        assertThat(html.substring(fresh, stale)).doesNotContain("details last checked");

        var list = w.tenant.admin.get(referrals(w.tenant.locationId)).expect(200);
        assertThat(flagsOf(list, staleId)).contains("NEEDS_REVERIFICATION");
        assertThat(flagsOf(list, freshId)).doesNotContain("NEEDS_REVERIFICATION");
    }

    @Test
    @DisplayName("REQ-WB-010: an edited referral entry is visible at once and a deleted one disappears at once")
    void referralEditDelete() {
        var w = world.wellbeing();
        String name = World.unique("EditPsy");
        String id = w.tenant.admin.post(referrals(w.tenant.locationId), referral(name, "2026-12-01")).expect(201).str("$.id");
        String renamed = World.unique("RenamedPsy");
        w.tenant.admin.put("/api/v1/admin/referrals/" + id, referral(renamed, "2026-12-01")).expect(200);
        String html = visitor().get("/l/" + w.tenant.slug + "/referrals").expect(200).body();
        assertThat(html).contains(renamed).doesNotContain(name);
        assertThat(w.tenant.admin.delete("/api/v1/admin/referrals/" + id).status()).isEqualTo(204);
        assertThat(visitor().get("/l/" + w.tenant.slug + "/referrals").expect(200).body()).doesNotContain(renamed);
    }
}
