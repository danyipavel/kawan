package app.kawan.validation.wellbeing;

import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.RecordingMailer;
import app.kawan.support.World;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** REQ-WB-007 escalation, and the 13.2 / 13.3 IN_PROGRESS → ESCALATED transition when a claimer loses access. */
class EscalationValidationTest extends WellbeingValidationBase {

    private List<RecordingMailer.Mail> mailsSince(String address, int before) {
        List<RecordingMailer.Mail> all = mail.to(address);
        return all.subList(before, all.size());
    }

    private static void assertNoContent(RecordingMailer.Mail m, String message, String code) {
        assertThat(m.subject() + "\n" + m.body()).doesNotContain(message).doesNotContain(code);
    }

    @Test
    @DisplayName("REQ-WB-007: when the job runs exactly at the deadline (now == deadline) nothing changes and nobody is emailed")
    void exactlyAtDeadline() {
        var w = world.wellbeing();
        Req r = submitAndLocate(w, "deadline boundary");
        int a1 = mail.to(w.tenant.adminEmail).size(), a2 = mail.to(w.trainedAdmin.email).size();
        clock.set(r.submittedAt().plus(Duration.ofHours(24)));
        runJobs();
        assertThat(statusOf(r.code())).isEqualTo("OPEN");
        assertThat(mailsSince(w.tenant.adminEmail, a1)).isEmpty();
        assertThat(mailsSince(w.trainedAdmin.email, a2)).isEmpty();
    }

    @Test
    @DisplayName("REQ-WB-007: one second after the deadline the job sets ESCALATED and each trained admin gets exactly one email with location name and queue link, without content")
    void escalatesAfterDeadline() {
        var w = world.wellbeing();
        String message = "escalate me " + World.unique("x");
        World.Staff untrainedAdmin = world.staff(w.tenant, "ADMIN", List.of(w.tenant.locationId));
        Req r = submitAndLocate(w, message);
        int a1 = mail.to(w.tenant.adminEmail).size(), a2 = mail.to(w.trainedAdmin.email).size();
        int s = mail.to(w.trainedStaff.email).size(), u = mail.to(untrainedAdmin.email).size();

        clock.set(r.submittedAt().plus(Duration.ofHours(24)).plusSeconds(1));
        runJobs();
        runJobs(); // idempotent: a second run must not send again

        assertThat(statusOf(r.code())).isEqualTo("ESCALATED");
        for (var mails : List.of(mailsSince(w.tenant.adminEmail, a1), mailsSince(w.trainedAdmin.email, a2))) {
            assertThat(mails).hasSize(1);
            var m = mails.get(0);
            assertThat(m.body()).contains("Canggu").contains("https://kawan.test/");
            assertNoContent(m, message, r.code());
        }
        assertThat(mailsSince(w.trainedStaff.email, s)).as("staff are not escalation recipients").isEmpty();
        assertThat(mailsSince(untrainedAdmin.email, u)).as("untrained admins are not escalation recipients").isEmpty();
    }

    @Test
    @DisplayName("REQ-WB-007: an escalated request shows up as ESCALATED in the queue of trained admins")
    void escalatedInQueue() {
        var w = world.wellbeing();
        Req r = submitAndLocate(w, "escalated in queue");
        clock.set(r.submittedAt().plus(Duration.ofHours(24)).plusSeconds(1));
        runJobs();
        var admin = relogin(w.trainedAdmin);
        List<String> statuses = admin.get(QUEUE).expect(200).json("$[?(@.id=='" + r.id() + "')].status");
        assertThat(statuses).containsExactly("ESCALATED");
    }

    @Test
    @DisplayName("REQ-WB-007: while still ESCALATED, admins get a reminder 24 h after escalation and again every 24 h, without content")
    void remindersEvery24Hours() {
        var w = world.wellbeing();
        String message = "remind about me " + World.unique("r");
        Req r = submitAndLocate(w, message);
        Instant escalatedAt = r.submittedAt().plus(Duration.ofHours(24)).plusSeconds(1);
        clock.set(escalatedAt);
        runJobs();
        int a = mail.to(w.tenant.adminEmail).size(), b = mail.to(w.trainedAdmin.email).size();

        clock.set(escalatedAt.plus(Duration.ofHours(24)).minus(Duration.ofMinutes(1)));
        runJobs();
        assertThat(mailsSince(w.tenant.adminEmail, a)).as("no reminder before 24 h").isEmpty();

        clock.set(escalatedAt.plus(Duration.ofHours(24)).plus(Duration.ofMinutes(1)));
        runJobs();
        runJobs();
        assertThat(mailsSince(w.tenant.adminEmail, a)).as("first reminder").hasSize(1);
        assertThat(mailsSince(w.trainedAdmin.email, b)).as("first reminder").hasSize(1);

        clock.set(escalatedAt.plus(Duration.ofHours(48)).plus(Duration.ofMinutes(1)));
        runJobs();
        assertThat(mailsSince(w.tenant.adminEmail, a)).as("second reminder").hasSize(2);
        assertThat(mailsSince(w.trainedAdmin.email, b)).as("second reminder").hasSize(2);
        for (var m : mailsSince(w.tenant.adminEmail, a)) assertNoContent(m, message, r.code());
        assertThat(statusOf(r.code())).isEqualTo("ESCALATED");
    }

    @Test
    @DisplayName("REQ-WB-007: once claimed, no further escalation reminders are sent")
    void noReminderAfterClaim() {
        var w = world.wellbeing();
        Req r = submitAndLocate(w, "claimed after escalation");
        Instant escalatedAt = r.submittedAt().plus(Duration.ofHours(24)).plusSeconds(1);
        clock.set(escalatedAt);
        runJobs();
        claim(relogin(w.trainedAdmin), r.id()).expect(200);
        int a = mail.to(w.tenant.adminEmail).size();
        clock.set(escalatedAt.plus(Duration.ofHours(24)).plus(Duration.ofMinutes(1)));
        runJobs();
        assertThat(mailsSince(w.tenant.adminEmail, a)).isEmpty();
        assertThat(statusOf(r.code())).isEqualTo("IN_PROGRESS");
    }

    // ---------- 13.2: claimer loses access ----------

    @Test
    @DisplayName("REQ-WB-011: when the claimer loses the location, the claimed request returns to ESCALATED and the admins are notified")
    void claimerLosesLocation() {
        var w = world.wellbeing();
        Req r = submitAndLocate(w, "claimer moves away");
        claim(w.trainedStaff.api, r.id()).expect(200);
        String loc2 = world.location(w.tenant, World.unique("loc2")).str("$.id");
        int a = mail.to(w.tenant.adminEmail).size(), b = mail.to(w.trainedAdmin.email).size();
        w.tenant.admin.put("/api/v1/admin/users/" + w.trainedStaff.userId, Map.of("role", "STAFF", "locationIds", List.of(loc2))).expect(200);
        runJobs();
        assertThat(statusOf(r.code())).isEqualTo("ESCALATED");
        assertThat(mailsSince(w.tenant.adminEmail, a)).isNotEmpty();
        assertThat(mailsSince(w.trainedAdmin.email, b)).isNotEmpty();
        var res = w.trainedAdmin.api.get(QUEUE).expect(200);
        List<String> statuses = res.json("$[?(@.id=='" + r.id() + "')].status");
        assertThat(statuses).containsExactly("ESCALATED");
    }

    @Test
    @DisplayName("REQ-WB-011: when the claimer's training expires, the claimed request returns to ESCALATED and the admins are notified")
    void claimerTrainingExpires() {
        var w = world.wellbeing();
        World.Staff soonExpired = world.staff(w.tenant);
        // trained 20 Dec 2025: last valid day 19 Dec 2026
        w.tenant.admin.post("/api/v1/admin/users/" + soonExpired.userId + "/training",
            Map.of("trainedOn", "2025-12-20", "trainer", "Dr. Trainer", "quizPassed", true)).expect(201);
        Req r = submitAndLocate(w, "claimer training lapses");
        claim(soonExpired.api, r.id()).expect(200);

        clock.set(makassar("2026-12-19T23:59:00"));
        runJobs();
        assertThat(statusOf(r.code())).as("still valid on the last valid day").isEqualTo("IN_PROGRESS");

        int a = mail.to(w.tenant.adminEmail).size();
        clock.set(makassar("2026-12-20T00:01:00"));
        runJobs();
        assertThat(statusOf(r.code())).isEqualTo("ESCALATED");
        assertThat(mailsSince(w.tenant.adminEmail, a)).isNotEmpty();
    }
}
