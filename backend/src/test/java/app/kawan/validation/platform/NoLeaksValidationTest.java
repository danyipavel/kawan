package app.kawan.validation.platform;

import static app.kawan.validation.platform.PlatformChecks.assertError;
import static app.kawan.validation.platform.PlatformChecks.freshIp;
import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.IntegrationTest;
import app.kawan.support.RecordingMailer;
import app.kawan.support.World;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;

/**
 * REQ-NFR-003 No leaks, scoped by 13.3 to logs, URLs, error responses and notifications.
 *
 * <p>Logs are checked with {@link OutputCaptureExtension} (console output of this JVM during the test). Closest
 * black-box test for things that cannot be observed here: MockMvc has no servlet container, so there is no
 * container access log; the "no IP / user agent in access logs for /r/** and /api/v1/requests/**" criterion is
 * checked as "the client IP never appears in any log line written while those endpoints run". Log lines written
 * during context start-up (before capture begins) are not visible to these tests.
 */
@ExtendWith(OutputCaptureExtension.class)
class NoLeaksValidationTest extends IntegrationTest {

    @Autowired ApplicationContext applicationContext;

    private static final String KEK = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";
    private static final String HMAC_SECRET = "test-hmac-secret-0123456789abcdef";

    private static String logs(CapturedOutput output) { return output.getAll(); }

    // ---------- logs ----------

    @Test
    @DisplayName("REQ-NFR-003: the wellbeing flow writes no message, reply, contact, tracking code, client IP or key material to the logs")
    void wellbeingFlowLeavesNoTraceInLogs(CapturedOutput output) {
        World.Wellbeing w = world.wellbeing();
        String message = "Secret wellbeing message " + World.unique("msg");
        String reply = "Secret staff reply " + World.unique("rep");
        String contactEmail = World.unique("contact") + "@private.test";
        String ip = freshIp();
        Api visitor = world.api().from(ip);
        visitor.get("/r/" + w.tenant.discreetToken).expect(200);
        String code = visitor.post("/api/v1/requests", Map.of("discreetToken", w.tenant.discreetToken, "message", message,
            "contact", Map.of("email", contactEmail), "consent", true, "website", "", "renderedAt", clock.millis() - 10_000))
            .expect(201).str("$.trackingCode");
        String follow = "Secret follow-up " + World.unique("fu");
        visitor.post("/api/v1/requests/follow-up", Map.of("trackingCode", code, "message", follow)).expect(201);
        visitor.post("/api/v1/requests/status", Map.of("trackingCode", code)).expect(200);
        String id = w.trainedStaff.api.get("/api/v1/staff/wellbeing/queue").expect(200).str("$[0].id");
        w.trainedStaff.api.post("/api/v1/staff/wellbeing/requests/" + id + "/claim").expect(200);
        w.trainedStaff.api.get("/api/v1/staff/wellbeing/requests/" + id).expect(200);
        w.trainedStaff.api.post("/api/v1/staff/wellbeing/requests/" + id + "/replies", Map.of("text", reply)).expect(201);
        visitor.post("/api/v1/requests/withdraw", Map.of("trackingCode", code)).expect(204);

        String log = logs(output);
        assertThat(log).doesNotContain(message).doesNotContain(reply).doesNotContain(follow)
            .doesNotContain(contactEmail).doesNotContain(code).doesNotContain(ip)
            .doesNotContain(KEK).doesNotContain(HMAC_SECRET).doesNotContain(w.tenant.discreetToken);
    }

    @Test
    @DisplayName("REQ-NFR-003: failed and successful logins write no password, email or TOTP code to the logs")
    void loginLeavesNoTraceInLogs(CapturedOutput output) {
        World.Tenant t = world.tenant();
        World.Member m = world.member(t);
        String wrong = "Wrong-" + World.unique("password");
        String ghost = World.unique("ghost") + "@private.test";
        Api api = world.api().from(freshIp());

        api.post("/api/v1/auth/login", Map.of("email", m.email, "password", wrong));
        api.post("/api/v1/auth/login", Map.of("email", ghost, "password", wrong));
        api.post("/api/v1/auth/login", Map.of("email", m.email, "password", World.PASSWORD)).expect(200);

        assertThat(logs(output)).doesNotContain(wrong).doesNotContain(World.PASSWORD).doesNotContain(ghost).doesNotContain(m.email);
    }

    @Test
    @DisplayName("REQ-NFR-003: invitation and password-reset tokens never appear in the logs")
    void tokensNotLogged(CapturedOutput output) {
        World.Tenant t = world.tenant();
        World.Member m = world.member(t);
        String invitationToken = mail.latestToken(m.email); // already used by World.member
        anonymous().post("/api/v1/auth/password-reset", Map.of("email", m.email)).expect(202);
        String reset = mail.latestToken(m.email);
        anonymous().post("/api/v1/auth/password-reset/confirm", Map.of("token", reset, "password", "another fine horse 77")).expect(204);

        String log = logs(output);
        assertThat(log).doesNotContain(reset);
        assertThat(log).doesNotContain(invitationToken);
        assertThat(log).doesNotContain(t.checkinToken).doesNotContain(t.discreetToken);
    }

    @Test
    @DisplayName("REQ-NFR-003: creating and editing a member writes no name, email or phone to the logs")
    void memberDataNotLogged(CapturedOutput output) {
        World.Tenant t = world.tenant();
        String name = "Uniquename " + World.unique("n");
        String email = World.unique("person") + "@private.test";
        String id = t.admin.post("/api/v1/staff/members", Map.of("fullName", name, "email", email, "phone", "+6281377665544",
            "adultConfirmed", true)).expect(201).str("$.id");
        t.admin.put("/api/v1/staff/members/" + id, Map.of("fullName", name + " Edited", "email", email, "phone", "+6281377665544",
            "company", "Secret Company " + World.unique("c"))).expect(200);
        t.admin.post("/api/v1/staff/members", Map.of("fullName", name, "email", email, "adultConfirmed", true)); // 409 EMAIL_TAKEN

        assertThat(logs(output)).doesNotContain(name).doesNotContain(email).doesNotContain("6281377665544");
    }

    // ---------- URLs ----------

    @Test
    @DisplayName("REQ-NFR-003: the tracking code never travels in a URL (no redirect/Location with it; status by GET is refused with 405)")
    void trackingCodeNeverInUrl() {
        World.Wellbeing w = world.wellbeing();
        Api visitor = world.api().from(freshIp());
        Api.Res submitted = visitor.post("/api/v1/requests", Map.of("discreetToken", w.tenant.discreetToken,
            "message", "URL probe " + World.unique("m"), "consent", false, "website", "", "renderedAt", clock.millis() - 10_000));
        submitted.expect(201);
        String code = submitted.str("$.trackingCode");

        if (submitted.header("Location") != null) assertThat(submitted.header("Location")).doesNotContain(code);
        Api.Res status = visitor.post("/api/v1/requests/status", Map.of("trackingCode", code));
        assertThat(status.header("Location")).isNull();
        assertThat(status.body()).doesNotContain("trackingCode=" + code).doesNotContain("/" + code);
        assertThat(visitor.get("/api/v1/requests/status?trackingCode=" + code).status()).isEqualTo(405);
        assertThat(PlatformChecks.allMailText(mail)).doesNotContain(code);
    }

    // ---------- error responses ----------

    @Test
    @DisplayName("REQ-NFR-003: a validation error is problem+json with code, title, correlationId and field names, but no submitted values")
    void validationErrorHasNoValues() {
        World.Tenant t = world.tenant();
        String badEmail = "not-an-email-" + World.unique("v");
        String longCompany = "C".repeat(121);
        String name = "Uniquename " + World.unique("n");

        Api.Res res = t.admin.post("/api/v1/staff/members", Map.of("fullName", name, "email", badEmail, "phone", "12345",
            "company", longCompany, "adultConfirmed", true));

        assertError(res, 422, "VALIDATION_FAILED");
        assertThat(res.contentType()).startsWith("application/problem+json");
        assertThat(res.str("$.title")).isNotBlank();
        assertThat(res.str("$.correlationId")).isNotBlank();
        assertThat(res.<List<String>>json("$.fields")).contains("email", "phone", "company");
        assertThat(res.body()).doesNotContain(badEmail).doesNotContain(longCompany).doesNotContain(name).doesNotContain("12345");
    }

    @Test
    @DisplayName("REQ-NFR-003: a too-long wellbeing message error (422 INVALID_MESSAGE) does not echo the message")
    void invalidMessageNotEchoed() {
        World.Wellbeing w = world.wellbeing();
        String message = "Echo probe " + World.unique("m") + " " + "x".repeat(2001);

        Api.Res res = world.api().from(freshIp()).post("/api/v1/requests", Map.of("discreetToken", w.tenant.discreetToken,
            "message", message, "consent", false, "website", "", "renderedAt", clock.millis() - 10_000));

        assertError(res, 422, "INVALID_MESSAGE");
        assertThat(res.body()).doesNotContain(message.substring(0, 30));
    }

    @Test
    @DisplayName("REQ-NFR-003: error responses contain no stack trace, exception class, SQL or personal data")
    void errorsHaveNoInternals() {
        World.Tenant t = world.tenant();
        World.Member m = world.member(t);
        List<Api.Res> errors = List.of(
            world.api().from(freshIp()).post("/api/v1/auth/login", Map.of("email", m.email, "password", "wrong password here")),
            t.admin.post("/api/v1/staff/members", Map.of("fullName", "Dup", "email", m.email, "adultConfirmed", true)),
            t.admin.get("/api/v1/staff/members/00000000-0000-0000-0000-000000000000"),
            t.admin.get("/api/v1/staff/members/not-a-uuid"),
            t.admin.post("/api/v1/staff/members", "{ this is not json"),
            t.admin.get("/api/v1/staff/members?q=&size=101"));

        assertError(errors.get(0), 401, "INVALID_CREDENTIALS");
        assertError(errors.get(1), 409, "EMAIL_TAKEN");
        assertError(errors.get(2), 404, "NOT_FOUND");
        assertError(errors.get(5), 422, "VALIDATION_FAILED");
        for (Api.Res e : errors) {
            assertThat(e.contentType()).as("%s", e).startsWith("application/problem+json");
            assertThat(e.str("$.correlationId")).isNotBlank();
            assertThat(e.body()).doesNotContain(m.email).doesNotContain("Exception").doesNotContain("\tat ")
                .doesNotContain("org.springframework").doesNotContain("app.kawan")
                .doesNotContainPattern("(?i)\\bselect\\b.+\\bfrom\\b").doesNotContain("SQLState");
        }
    }

    // ---------- notifications ----------

    @Test
    @DisplayName("REQ-NFR-003: the reply notification to the submitter's contact contains no message, reply or tracking code")
    void replyNotificationWithoutContent() {
        World.Wellbeing w = world.wellbeing();
        String message = "Notification probe " + World.unique("m");
        String reply = "Reply probe " + World.unique("r");
        String contactEmail = World.unique("contact") + "@private.test";
        String code = world.api().from(freshIp()).post("/api/v1/requests", Map.of("discreetToken", w.tenant.discreetToken,
            "message", message, "contact", Map.of("email", contactEmail), "consent", true, "website", "",
            "renderedAt", clock.millis() - 10_000)).expect(201).str("$.trackingCode");
        String id = w.trainedStaff.api.get("/api/v1/staff/wellbeing/queue").expect(200).str("$[0].id");
        w.trainedStaff.api.post("/api/v1/staff/wellbeing/requests/" + id + "/claim").expect(200);
        mail.clear();

        w.trainedStaff.api.post("/api/v1/staff/wellbeing/requests/" + id + "/replies", Map.of("text", reply)).expect(201);

        List<String> toContact = PlatformChecks.mailTextTo(mail, contactEmail);
        assertThat(toContact).hasSize(1);
        assertThat(toContact.get(0)).doesNotContain(message).doesNotContain(reply).doesNotContain(code);
        assertThat(PlatformChecks.allMailText(mail)).doesNotContain(message).doesNotContain(reply).doesNotContain(code);
    }

    @Test
    @DisplayName("REQ-NFR-003: staff notifications about wellbeing requests (escalation) contain no message, contact or tracking code")
    void staffNotificationsWithoutContent() {
        World.Wellbeing w = world.wellbeing();
        String message = "Escalation probe " + World.unique("m");
        String contactEmail = World.unique("contact") + "@private.test";
        String code = world.api().from(freshIp()).post("/api/v1/requests", Map.of("discreetToken", w.tenant.discreetToken,
            "message", message, "contact", Map.of("email", contactEmail), "consent", true, "website", "",
            "renderedAt", clock.millis() - 10_000)).expect(201).str("$.trackingCode");
        mail.clear();

        clock.advance(Duration.ofHours(24).plusSeconds(1));
        PlatformChecks.runScheduledJobs(applicationContext);

        assertThat(mail.to(w.tenant.adminEmail)).isNotEmpty();
        assertThat(PlatformChecks.allMailText(mail)).doesNotContain(message).doesNotContain(contactEmail).doesNotContain(code);
    }

    @Test
    @DisplayName("REQ-NFR-003: invitation and training emails contain no password and no other member's personal data")
    void accountMailsWithoutSecrets() {
        World.Wellbeing w = world.wellbeing(); // records trainings (emails to the other admins) and invitations
        World.Member m = world.member(w.tenant);

        String all = PlatformChecks.allMailText(mail);
        assertThat(all).doesNotContain(World.PASSWORD);
        for (RecordingMailer.Mail mm : mail.all()) {
            if (!mm.to().equalsIgnoreCase(m.email)) assertThat(mm.body()).doesNotContain(m.email);
        }
    }
}
