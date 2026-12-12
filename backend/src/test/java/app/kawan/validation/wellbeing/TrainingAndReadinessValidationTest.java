package app.kawan.validation.wellbeing;

import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.RecordingMailer;
import app.kawan.support.World;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** REQ-WB-005 training (with 13.2 self-recording and 13.3 validity arithmetic) and REQ-PLT-008 readiness (13.2). */
class TrainingAndReadinessValidationTest extends WellbeingValidationBase {

    private static Map<String, Object> training(String trainedOn) {
        return Map.of("trainedOn", trainedOn, "trainer", "Dr. Trainer", "quizPassed", true);
    }

    private static String trainingPath(String userId) { return "/api/v1/admin/users/" + userId + "/training"; }

    private static String crisisLines(String locationId) { return "/api/v1/admin/locations/" + locationId + "/crisis-lines"; }

    private static String enable(String locationId) { return "/api/v1/admin/locations/" + locationId + "/wellbeing/enable"; }

    private static void assertCode(Api.Res res, int status, String code) {
        assertThat(res.status()).as(res.toString()).isEqualTo(status);
        assertThat(res.code()).as(res.toString()).isEqualTo(code);
    }

    private void addCrisisLine(World.Tenant t, boolean active) {
        t.admin.post(crisisLines(t.locationId), Map.of("name", "Into The Light Indonesia", "contact", "https://www.intothelightid.org",
            "languages", List.of("id", "en"), "hours", "24/7", "verifiedOn", "2026-12-01", "active", active)).expect(201);
    }

    // ---------- REQ-WB-005 training ----------

    @Test
    @DisplayName("REQ-WB-005: an admin records training for a staff member (201) and the staff member can then open the queue")
    void recordTraining() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        assertCode(s.api.get(QUEUE), 403, "TRAINING_REQUIRED");
        assertThat(t.admin.post(trainingPath(s.userId), training(world.today())).status()).isEqualTo(201);
        assertThat(s.api.get(QUEUE).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("REQ-WB-005: an admin recording their own training gets 403 SELF_TRAINING_NOT_ALLOWED and stays untrained")
    void selfTrainingRefused() {
        World.Tenant t = world.tenant();
        World.Staff admin2 = world.staff(t, "ADMIN", List.of(t.locationId));
        assertCode(admin2.api.post(trainingPath(admin2.userId), training(world.today())), 403, "SELF_TRAINING_NOT_ALLOWED");
        assertCode(t.admin.post(trainingPath(t.adminUserId), training(world.today())), 403, "SELF_TRAINING_NOT_ALLOWED");
        assertCode(admin2.api.get(QUEUE), 403, "TRAINING_REQUIRED");
    }

    @Test
    @DisplayName("REQ-WB-005: STAFF recording training for someone gets 403 FORBIDDEN")
    void staffCannotRecordTraining() {
        World.Tenant t = world.tenant();
        World.Staff s1 = world.staff(t);
        World.Staff s2 = world.staff(t);
        assertCode(s1.api.post(trainingPath(s2.userId), training(world.today())), 403, "FORBIDDEN");
        assertCode(s2.api.get(QUEUE), 403, "TRAINING_REQUIRED");
    }

    @Test
    @DisplayName("REQ-WB-005: when training is recorded every other admin of the tenant gets an email, the recorder does not")
    void trainingRecordedNotifiesOtherAdmins() {
        World.Tenant t = world.tenant();
        World.Staff admin2 = world.staff(t, "ADMIN", List.of(t.locationId));
        World.Staff admin3 = world.staff(t, "ADMIN", List.of(t.locationId));
        World.Staff s = world.staff(t);
        int r = mail.to(t.adminEmail).size(), a2 = mail.to(admin2.email).size(), a3 = mail.to(admin3.email).size();
        t.admin.post(trainingPath(s.userId), training(world.today())).expect(201);
        assertThat(mail.to(admin2.email)).hasSize(a2 + 1);
        assertThat(mail.to(admin3.email)).hasSize(a3 + 1);
        assertThat(mail.to(t.adminEmail)).as("the recorder is not notified").hasSize(r);
    }

    @Test
    @DisplayName("REQ-WB-005: training recorded on 2026-03-15 is valid through 2027-03-14 and answers 403 TRAINING_REQUIRED from 2027-03-15")
    void trainingLastValidDay() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        t.admin.post(trainingPath(s.userId), training("2026-03-15")).expect(201);

        clock.set(makassar("2027-03-14T23:58:00"));
        Api api = relogin(s);
        clock.set(makassar("2027-03-14T23:59:59"));
        assertThat(api.get(QUEUE).status()).as("last valid day").isEqualTo(200);

        clock.set(makassar("2027-03-15T00:00:00"));
        assertCode(api.get(QUEUE), 403, "TRAINING_REQUIRED");
    }

    @Test
    @DisplayName("REQ-WB-005: month clamp: training recorded on 2028-02-29 is valid through 2029-02-27 and expired on 2029-02-28")
    void trainingClamp() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        clock.set(makassar("2028-02-29T10:00:00"));
        reloginAdmin(t).post(trainingPath(s.userId), training("2028-02-29")).expect(201);

        clock.set(makassar("2029-02-27T23:58:00"));
        Api api = relogin(s);
        clock.set(makassar("2029-02-27T23:59:59"));
        assertThat(api.get(QUEUE).status()).isEqualTo(200);
        clock.set(makassar("2029-02-28T00:00:00"));
        assertCode(api.get(QUEUE), 403, "TRAINING_REQUIRED");
    }

    // ---------- REQ-PLT-008 readiness (13.2) ----------

    @Test
    @DisplayName("REQ-PLT-008: enabling without an active crisis line answers 409 CHANNEL_NOT_READY")
    void notReadyWithoutActiveCrisisLine() {
        World.Tenant t = world.tenant();
        addCrisisLine(t, false);
        World.Staff admin2 = world.staff(t, "ADMIN", List.of(t.locationId));
        world.train(t.admin, admin2.userId);
        world.train(admin2.api, t.adminUserId);
        World.Staff s = world.staff(t);
        world.train(t.admin, s.userId);
        assertCode(t.admin.post(enable(t.locationId)), 409, "CHANNEL_NOT_READY");
    }

    @Test
    @DisplayName("REQ-PLT-008: enabling with only one trained admin and nobody else trained answers 409 CHANNEL_NOT_READY")
    void notReadyWithSingleTrainedAdmin() {
        World.Tenant t = world.tenant();
        addCrisisLine(t, true);
        World.Staff admin2 = world.staff(t, "ADMIN", List.of(t.locationId));
        world.train(t.admin, admin2.userId);
        world.staff(t); // untrained staff
        assertCode(t.admin.post(enable(t.locationId)), 409, "CHANNEL_NOT_READY");
    }

    @Test
    @DisplayName("REQ-PLT-008: enabling with trained staff but no trained admin answers 409 CHANNEL_NOT_READY")
    void notReadyWithoutTrainedAdmin() {
        World.Tenant t = world.tenant();
        addCrisisLine(t, true);
        World.Staff s1 = world.staff(t);
        World.Staff s2 = world.staff(t);
        world.train(t.admin, s1.userId);
        world.train(t.admin, s2.userId);
        assertCode(t.admin.post(enable(t.locationId)), 409, "CHANNEL_NOT_READY");
    }

    @Test
    @DisplayName("REQ-PLT-008: two trained admins and an active crisis line are enough to enable the channel (204)")
    void readyWithTwoTrainedAdmins() {
        World.Tenant t = world.tenant();
        addCrisisLine(t, true);
        World.Staff admin2 = world.staff(t, "ADMIN", List.of(t.locationId));
        world.train(t.admin, admin2.userId);
        world.train(admin2.api, t.adminUserId);
        assertThat(t.admin.post(enable(t.locationId)).status()).isEqualTo(204);
        assertThat(formIndex(visitor().get("/r/" + t.discreetToken).expect(200).body())).isGreaterThan(0);
    }

    @Test
    @DisplayName("REQ-PLT-008: a disabled channel's QR page shows the crisis lines first, says the channel is not available and has no form")
    void disabledChannelPage() {
        var w = world.wellbeing();
        w.tenant.admin.post("/api/v1/admin/locations/" + w.tenant.locationId + "/wellbeing/disable").expect(204);
        var res = visitor().language("en").get("/r/" + w.tenant.discreetToken);
        assertThat(res.status()).isEqualTo(200);
        String html = res.body();
        assertCrisisFirst(html, "112", w.tenant.slug);
        assertThat(html).contains(CRISIS_LINE_NAME);
        assertThat(indexOfIgnoreCase(html, "not available")).isGreaterThanOrEqualTo(0);
        assertThat(html.toLowerCase()).doesNotContain("<textarea");
    }

    @Test
    @DisplayName("REQ-PLT-008: a submission to a disabled channel answers 409 CHANNEL_NOT_READY and stores nothing")
    void submissionToDisabledChannel() {
        var w = world.wellbeing();
        int before = queueIds(w.trainedStaff.api).size();
        w.tenant.admin.post("/api/v1/admin/locations/" + w.tenant.locationId + "/wellbeing/disable").expect(204);
        assertCode(submit(visitor(), w.tenant, "channel is off"), 409, "CHANNEL_NOT_READY");
        assertThat(queueIds(w.trainedStaff.api)).hasSize(before);
    }

    @Test
    @DisplayName("REQ-PLT-008: when all trainings expire the channel switches to disabled automatically and the admins get an email")
    void readinessLapsesWhenTrainingExpires() {
        var w = world.wellbeing(); // everybody trained on 2026-12-14, last valid day 2027-12-13
        clock.set(makassar("2027-12-13T23:59:00"));
        runJobs();
        assertThat(visitor().get("/r/" + w.tenant.discreetToken).expect(200).body().toLowerCase()).contains("<textarea");

        int a1 = mail.to(w.tenant.adminEmail).size(), a2 = mail.to(w.trainedAdmin.email).size();
        clock.set(makassar("2027-12-14T00:01:00"));
        runJobs();
        String html = visitor().language("en").get("/r/" + w.tenant.discreetToken).expect(200).body();
        assertThat(html.toLowerCase()).doesNotContain("<textarea");
        assertCrisisFirst(html, "112", w.tenant.slug);
        List<RecordingMailer.Mail> m1 = mail.to(w.tenant.adminEmail);
        assertThat(m1.size()).isGreaterThan(a1);
        assertThat(mail.to(w.trainedAdmin.email).size()).isGreaterThan(a2);
    }
}
