package app.kawan.validation.wellbeing;

import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.RecordingMailer;
import app.kawan.support.World;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** REQ-WB-011 status transitions, auto-close and retention, as overridden by 13.1 and 13.3. */
class RetentionValidationTest extends WellbeingValidationBase {

    private static final String NOBODY_REPLIED_EN =
        "We are sorry nobody replied. Please use the crisis lines or the referral page, and you are welcome to write again";

    private static void assertCode(Api.Res res, int status, String code) {
        assertThat(res.status()).as(res.toString()).isEqualTo(status);
        assertThat(res.code()).as(res.toString()).isEqualTo(code);
    }

    /** Submits and claims; returns the request and the claim instant. */
    private record Claimed(Req req, Instant claimedAt) {}

    private Claimed submitAndClaim(World.Wellbeing w, String message) {
        Req r = submitAndLocate(w, message);
        Instant at = clock.instant();
        claim(w.trainedStaff.api, r.id()).expect(200);
        return new Claimed(r, at);
    }

    private Req closedRequest(World.Wellbeing w, String message) {
        Req r = submitAndLocate(w, message);
        claim(w.trainedStaff.api, r.id()).expect(200);
        w.trainedStaff.api.post(req(r.id()) + "/replies", Map.of("text", "Glad you wrote")).expect(201);
        w.trainedStaff.api.post(req(r.id()) + "/close").expect(200);
        return r;
    }

    // ---------- transitions ----------

    @Test
    @DisplayName("REQ-WB-011: the claimer closes an IN_PROGRESS request: 200 and status CLOSED")
    void claimerCloses() {
        var w = world.wellbeing();
        Req r = closedRequest(w, "close me");
        assertThat(statusOf(r.code())).isEqualTo("CLOSED");
    }

    @Test
    @DisplayName("REQ-WB-011: claiming a CLOSED request answers 409 INVALID_TRANSITION")
    void claimClosed() {
        var w = world.wellbeing();
        Req r = closedRequest(w, "closed claim");
        assertCode(claim(w.trainedAdmin.api, r.id()), 409, "INVALID_TRANSITION");
    }

    @Test
    @DisplayName("REQ-WB-011: closing an already CLOSED request answers 409 INVALID_TRANSITION")
    void closeClosed() {
        var w = world.wellbeing();
        Req r = closedRequest(w, "close twice");
        assertCode(w.trainedStaff.api.post(req(r.id()) + "/close"), 409, "INVALID_TRANSITION");
    }

    @Test
    @DisplayName("REQ-WB-011: a staff reply on a CLOSED request answers 409 INVALID_TRANSITION")
    void replyOnClosed() {
        var w = world.wellbeing();
        Req r = closedRequest(w, "reply after close");
        assertCode(w.trainedStaff.api.post(req(r.id()) + "/replies", Map.of("text", "one more")), 409, "INVALID_TRANSITION");
    }

    @Test
    @DisplayName("REQ-WB-011: a submitter follow-up on a CLOSED request answers 409 INVALID_TRANSITION")
    void followUpOnClosed() {
        var w = world.wellbeing();
        Req r = closedRequest(w, "follow-up after close");
        assertCode(followUp(r.code(), "are you there?"), 409, "INVALID_TRANSITION");
    }

    @Test
    @DisplayName("REQ-WB-011: a protocol step on a CLOSED request answers 409 INVALID_TRANSITION")
    void stepOnClosed() {
        var w = world.wellbeing();
        Req r = closedRequest(w, "step after close");
        assertCode(step(w.trainedStaff.api, r.id(), Map.of("step", "LISTEN")), 409, "INVALID_TRANSITION");
    }

    @Test
    @DisplayName("REQ-WB-011: withdrawal deletes the request in every status (OPEN, ESCALATED, IN_PROGRESS, CLOSED)")
    void withdrawAnyStatus() {
        var w = world.wellbeing();
        Req open = submitAndLocate(w, "withdraw open");
        Req escalated = submitAndLocate(w, "withdraw escalated");
        Req inProgress = submitAndLocate(w, "withdraw in progress");
        claim(w.trainedStaff.api, inProgress.id()).expect(200);
        Req closed = closedRequest(w, "withdraw closed");

        clock.set(escalated.submittedAt().plus(Duration.ofHours(24)).plusSeconds(1));
        runJobs();
        assertThat(statusOf(escalated.code())).isEqualTo("ESCALATED");
        assertThat(statusOf(open.code())).isIn("OPEN", "ESCALATED");

        for (Req r : List.of(open, escalated, inProgress, closed)) {
            assertThat(withdraw(r.code()).status()).isEqualTo(204);
            assertCode(status(r.code()), 404, "NOT_FOUND");
        }
        Api staff = relogin(w.trainedStaff);
        assertCode(staff.get(req(inProgress.id())), 404, "NOT_FOUND");
        assertThat(queueIds(staff)).doesNotContain(open.id(), escalated.id());
    }

    // ---------- 13.1: no silent auto-close of unanswered requests ----------

    @Test
    @DisplayName("REQ-WB-011: OPEN/ESCALATED requests are never auto-closed: after 15 and 45 days without activity they are still ESCALATED")
    void unansweredNotAutoClosed() {
        var w = world.wellbeing();
        Req r = submitAndLocate(w, "nobody answers");
        clock.set(r.submittedAt().plus(Duration.ofDays(15)));
        runJobs();
        assertThat(statusOf(r.code())).isEqualTo("ESCALATED");
        clock.set(r.submittedAt().plus(Duration.ofDays(45)));
        runJobs();
        assertThat(statusOf(r.code())).isEqualTo("ESCALATED");
    }

    @Test
    @DisplayName("REQ-WB-011: an unanswered request is deleted 60 days after submission: 59 d 23 h 59 m still there, 60 d + 1 min 404 NOT_FOUND")
    void unansweredDeletedAfter60Days() {
        var w = world.wellbeing();
        Req r = submitAndLocate(w, "deleted after sixty days");
        clock.set(r.submittedAt().plus(Duration.ofDays(60)).minus(Duration.ofMinutes(1)));
        runJobs();
        assertThat(statusOf(r.code())).isEqualTo("ESCALATED");
        clock.set(r.submittedAt().plus(Duration.ofDays(60)).plus(Duration.ofMinutes(1)));
        runJobs();
        assertCode(status(r.code()), 404, "NOT_FOUND");
        assertThat(queueIds(relogin(w.trainedAdmin))).doesNotContain(r.id());
    }

    // ---------- 13.1 / 13.3: auto-close of IN_PROGRESS after 14 days ----------

    @Test
    @DisplayName("REQ-WB-011: an IN_PROGRESS request without activity is still open 1 minute before 14 days after the claim and CLOSED 1 minute after")
    void inProgressAutoClose() {
        var w = world.wellbeing();
        Claimed c = submitAndClaim(w, "claimed and forgotten");
        clock.set(c.claimedAt().plus(Duration.ofDays(14)).minus(Duration.ofMinutes(1)));
        runJobs();
        assertThat(statusOf(c.req().code())).isEqualTo("IN_PROGRESS");
        clock.set(c.claimedAt().plus(Duration.ofDays(14)).plus(Duration.ofMinutes(1)));
        runJobs();
        assertThat(statusOf(c.req().code())).isEqualTo("CLOSED");
    }

    @Test
    @DisplayName("REQ-WB-011: the claimer is warned by email (without content) 3 days before the auto-close, and only once")
    void autoCloseWarning() {
        var w = world.wellbeing();
        String message = "warn the claimer " + World.unique("wc");
        Claimed c = submitAndClaim(w, message);
        int before = mail.to(w.trainedStaff.email).size();
        clock.set(c.claimedAt().plus(Duration.ofDays(11)).minus(Duration.ofMinutes(1)));
        runJobs();
        assertThat(mail.to(w.trainedStaff.email)).hasSize(before);
        clock.set(c.claimedAt().plus(Duration.ofDays(11)).plus(Duration.ofMinutes(1)));
        runJobs();
        runJobs();
        List<RecordingMailer.Mail> mails = mail.to(w.trainedStaff.email);
        assertThat(mails).hasSize(before + 1);
        RecordingMailer.Mail m = mails.get(mails.size() - 1);
        assertThat(m.subject() + m.body()).doesNotContain(message).doesNotContain(c.req().code());
    }

    @Test
    @DisplayName("REQ-WB-011: a submitter follow-up is activity and restarts the 14-day timer")
    void followUpRestartsTimer() {
        var w = world.wellbeing();
        Claimed c = submitAndClaim(w, "follow-up keeps it open");
        Instant activity = c.claimedAt().plus(Duration.ofDays(10));
        clock.set(activity);
        followUp(c.req().code(), "still here").expect(201);
        clock.set(c.claimedAt().plus(Duration.ofDays(14)).plus(Duration.ofMinutes(1)));
        runJobs();
        assertThat(statusOf(c.req().code())).isEqualTo("IN_PROGRESS");
        clock.set(activity.plus(Duration.ofDays(14)).plus(Duration.ofMinutes(1)));
        runJobs();
        assertThat(statusOf(c.req().code())).isEqualTo("CLOSED");
    }

    @Test
    @DisplayName("REQ-WB-011: a staff reply is activity and restarts the 14-day timer")
    void replyRestartsTimer() {
        var w = world.wellbeing();
        Claimed c = submitAndClaim(w, "reply keeps it open");
        clock.set(c.claimedAt().plus(Duration.ofDays(10)));
        Api staff = relogin(w.trainedStaff);
        Instant activity = clock.instant();
        staff.post(req(c.req().id()) + "/replies", Map.of("text", "Thinking of you")).expect(201);
        clock.set(c.claimedAt().plus(Duration.ofDays(14)).plus(Duration.ofMinutes(1)));
        runJobs();
        assertThat(statusOf(c.req().code())).isEqualTo("IN_PROGRESS");
        clock.set(activity.plus(Duration.ofDays(14)).plus(Duration.ofMinutes(1)));
        runJobs();
        assertThat(statusOf(c.req().code())).isEqualTo("CLOSED");
    }

    @Test
    @DisplayName("REQ-WB-011: a protocol step is activity and restarts the 14-day timer")
    void stepRestartsTimer() {
        var w = world.wellbeing();
        Claimed c = submitAndClaim(w, "step keeps it open");
        clock.set(c.claimedAt().plus(Duration.ofDays(10)));
        Api staff = relogin(w.trainedStaff);
        Instant activity = clock.instant();
        step(staff, c.req().id(), Map.of("step", "CHECK_IN")).expect(200);
        clock.set(c.claimedAt().plus(Duration.ofDays(14)).plus(Duration.ofMinutes(1)));
        runJobs();
        assertThat(statusOf(c.req().code())).isEqualTo("IN_PROGRESS");
        clock.set(activity.plus(Duration.ofDays(14)).plus(Duration.ofMinutes(1)));
        runJobs();
        assertThat(statusOf(c.req().code())).isEqualTo("CLOSED");
    }

    @Test
    @DisplayName("REQ-WB-011: a request auto-closed without any staff reply shows the 'We are sorry nobody replied' text with crisis lines and referral link")
    void autoClosedWithoutReplyText() {
        var w = world.wellbeing();
        Claimed c = submitAndClaim(w, "never replied to");
        clock.set(c.claimedAt().plus(Duration.ofDays(14)).plus(Duration.ofMinutes(1)));
        runJobs();
        var res = visitor().language("en").post(STATUS, Map.of("trackingCode", c.req().code()));
        assertThat(res.status()).isEqualTo(200);
        assertThat(res.str("$.status")).isEqualTo("CLOSED");
        assertThat(res.str("$.statusText")).startsWith(NOBODY_REPLIED_EN);
        assertThat(res.str("$.crisis")).contains("112").contains(CRISIS_LINE_NAME);
        assertThat(res.body()).contains("/l/" + w.tenant.slug + "/referrals");
    }

    @Test
    @DisplayName("REQ-WB-011: a request closed by the claimer without any reply shows the 'We are sorry nobody replied' text")
    void manuallyClosedWithoutReplyText() {
        var w = world.wellbeing();
        Claimed c = submitAndClaim(w, "closed silently");
        w.trainedStaff.api.post(req(c.req().id()) + "/close").expect(200);
        var res = visitor().language("en").post(STATUS, Map.of("trackingCode", c.req().code()));
        assertThat(res.status()).isEqualTo(200);
        assertThat(res.str("$.statusText")).startsWith(NOBODY_REPLIED_EN);
        assertThat(res.body()).contains("/l/" + w.tenant.slug + "/referrals");
    }

    // ---------- retention after close ----------

    @Test
    @DisplayName("REQ-WB-011: a closed request is kept until 30 days after closing and deleted 1 minute later (status 404 NOT_FOUND)")
    void deletedThirtyDaysAfterClose() {
        var w = world.wellbeing();
        Req r = closedRequest(w, "retained thirty days");
        Instant closedAt = clock.instant();
        clock.set(closedAt.plus(Duration.ofDays(30)).minus(Duration.ofMinutes(1)));
        runJobs();
        assertThat(statusOf(r.code())).isEqualTo("CLOSED");
        clock.set(closedAt.plus(Duration.ofDays(30)).plus(Duration.ofMinutes(1)));
        runJobs();
        assertCode(status(r.code()), 404, "NOT_FOUND");
        assertCode(relogin(w.trainedStaff).get(req(r.id())), 404, "NOT_FOUND");
    }
}
