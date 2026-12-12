package app.kawan.validation.wellbeing;

import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import java.time.Duration;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** REQ-WB-004 tracking code and status page (plus the 13.3 tracking-code rate limit). */
class TrackingCodeValidationTest extends WellbeingValidationBase {

    /** Conservative entropy estimate of a code from its length and character classes. */
    static double estimatedBits(String code) {
        boolean lower = code.matches(".*[a-z].*"), upper = code.matches(".*[A-Z].*");
        if (lower && upper) return code.replaceAll("[^A-Za-z0-9_-]", "").length() * 6.0; // base64url
        String s = code.replaceAll("[^A-Za-z0-9]", "");
        if (s.matches("[0-9]+")) return s.length() * (Math.log(10) / Math.log(2));
        if (s.matches("[0-9a-fA-F]+")) return s.length() * 4.0;
        return s.length() * 5.0; // base32 / Crockford
    }

    private static void assertCode(Api.Res res, int status, String code) {
        assertThat(res.status()).as(res.toString()).isEqualTo(status);
        assertThat(res.code()).as(res.toString()).isEqualTo(code);
    }

    @Test
    @DisplayName("REQ-WB-004: tracking codes carry at least 128 bits and are unique")
    void codeEntropy() {
        var w = world.wellbeing();
        Set<String> codes = new HashSet<>();
        for (int i = 0; i < 20; i++) {
            clock.advance(Duration.ofMinutes(3)); // stay below the hourly per-location cap
            String code = submitCode(w.tenant, "entropy " + i);
            assertThat(estimatedBits(code)).as("bits in " + code.length() + "-char code").isGreaterThanOrEqualTo(128.0);
            codes.add(code);
        }
        assertThat(codes).hasSize(20);
    }

    @Test
    @DisplayName("REQ-WB-004: the status lookup only accepts the code in a POST body; a GET with the code in the URL answers 405")
    void codeNeverInUrl() {
        var w = world.wellbeing();
        String code = submitCode(w.tenant, "url test");
        var res = visitor().get(STATUS + "?trackingCode=" + code);
        assertThat(res.status()).isEqualTo(405);
        assertThat(res.body()).doesNotContain("OPEN").doesNotContain(code);
    }

    @Test
    @DisplayName("REQ-WB-004: OPEN shows 'Waiting for a reply' with emergency number and crisis lines, and the response is Cache-Control: no-store")
    void openStatusPage() {
        var w = world.wellbeing();
        String code = submitCode(w.tenant, "status open");
        var res = visitor().language("en").post(STATUS, Map.of("trackingCode", code));
        assertThat(res.status()).isEqualTo(200);
        assertThat(res.str("$.status")).isEqualTo("OPEN");
        assertThat(res.str("$.statusText")).isEqualTo("Waiting for a reply");
        java.util.List<Object> replies = res.json("$.replies");
        assertThat(replies).isEmpty();
        assertThat(res.str("$.crisis")).contains("112").contains(CRISIS_LINE_NAME);
        assertThat(res.header("Cache-Control")).contains("no-store");
    }

    @Test
    @DisplayName("REQ-WB-004: ESCALATED shows 'Waiting for a reply – we are sorry it is taking longer' plus the crisis lines")
    void escalatedStatusPage() {
        var w = world.wellbeing();
        var r = submitAndLocate(w, "status escalated");
        clock.set(r.submittedAt().plus(Duration.ofHours(24)).plusSeconds(1));
        runJobs();
        var res = visitor().language("en").post(STATUS, Map.of("trackingCode", r.code()));
        assertThat(res.status()).isEqualTo(200);
        assertThat(res.str("$.status")).isEqualTo("ESCALATED");
        assertThat(res.str("$.statusText")).isEqualTo("Waiting for a reply – we are sorry it is taking longer");
        assertThat(res.str("$.crisis")).contains("112").contains(CRISIS_LINE_NAME);
        assertThat(res.header("Cache-Control")).contains("no-store");
    }

    @Test
    @DisplayName("REQ-WB-004: IN_PROGRESS shows 'In progress' and the staff replies")
    void inProgressStatusPage() {
        var w = world.wellbeing();
        var r = submitAndLocate(w, "status in progress");
        claim(w.trainedStaff.api, r.id()).expect(200);
        w.trainedStaff.api.post(req(r.id()) + "/replies", Map.of("text", "I read your message and I am here.")).expect(201);
        var res = visitor().language("en").post(STATUS, Map.of("trackingCode", r.code()));
        assertThat(res.status()).isEqualTo(200);
        assertThat(res.str("$.status")).isEqualTo("IN_PROGRESS");
        assertThat(res.str("$.statusText")).isEqualTo("In progress");
        assertThat(res.str("$.replies[0].text")).isEqualTo("I read your message and I am here.");
        assertThat(res.str("$.crisis")).contains("112");
    }

    @Test
    @DisplayName("REQ-WB-004: a request closed after a staff reply shows 'Closed'")
    void closedStatusPage() {
        var w = world.wellbeing();
        var r = submitAndLocate(w, "status closed");
        claim(w.trainedStaff.api, r.id()).expect(200);
        w.trainedStaff.api.post(req(r.id()) + "/replies", Map.of("text", "Take care.")).expect(201);
        w.trainedStaff.api.post(req(r.id()) + "/close").expect(200);
        var res = visitor().language("en").post(STATUS, Map.of("trackingCode", r.code()));
        assertThat(res.status()).isEqualTo(200);
        assertThat(res.str("$.status")).isEqualTo("CLOSED");
        assertThat(res.str("$.statusText")).isEqualTo("Closed");
        assertThat(res.str("$.crisis")).contains("112");
    }

    @Test
    @DisplayName("REQ-WB-004: status lookups in id and cs still contain the emergency number and crisis lines")
    void statusOtherLanguages() {
        var w = world.wellbeing();
        String code = submitCode(w.tenant, "status languages");
        for (String lang : new String[] {"id", "cs"}) {
            var res = visitor().language(lang).post(STATUS, Map.of("trackingCode", code));
            assertThat(res.status()).isEqualTo(200);
            assertThat(res.str("$.statusText")).isNotBlank();
            assertThat(res.str("$.crisis")).contains("112").contains(CRISIS_LINE_NAME);
        }
    }

    // ---------- follow-up ----------

    @Test
    @DisplayName("REQ-WB-004: follow-ups of 1 and 2000 code points are added to the request and shown to the claimer")
    void followUpBoundariesAccepted() {
        var w = world.wellbeing();
        var r = submitAndLocate(w, "original");
        assertThat(followUp(r.code(), "y").status()).isEqualTo(201);
        assertThat(followUp(r.code(), codePoints(2000)).status()).isEqualTo(201);
        claim(w.trainedStaff.api, r.id()).expect(200);
        var view = w.trainedStaff.api.get(req(r.id())).expect(200);
        assertThat(view.<Integer>json("$.messages.length()")).isEqualTo(3);
        assertThat(view.str("$.messages[1].text")).isEqualTo("y");
        assertThat(view.str("$.messages[2].text")).isEqualTo(codePoints(2000));
    }

    @Test
    @DisplayName("REQ-WB-004: a follow-up of 2001 code points answers 422 INVALID_MESSAGE")
    void followUpTooLong() {
        var w = world.wellbeing();
        String code = submitCode(w.tenant, "original");
        assertCode(followUp(code, codePoints(2001)), 422, "INVALID_MESSAGE");
    }

    @Test
    @DisplayName("REQ-WB-004: an empty or whitespace-only follow-up answers 422 INVALID_MESSAGE")
    void followUpBlank() {
        var w = world.wellbeing();
        String code = submitCode(w.tenant, "original");
        assertCode(followUp(code, ""), 422, "INVALID_MESSAGE");
        assertCode(followUp(code, "  \n\t "), 422, "INVALID_MESSAGE");
    }

    // ---------- withdraw ----------

    @Test
    @DisplayName("REQ-WB-004: withdrawing with a valid code answers 204, deletes the request at once and removes it from the queue")
    void withdraw() {
        var w = world.wellbeing();
        var r = submitAndLocate(w, "withdraw me");
        var other = submitAndLocate(w, "keep me");
        assertThat(withdraw(r.code()).status()).isEqualTo(204);
        assertCode(status(r.code()), 404, "NOT_FOUND");
        assertThat(queueIds(w.trainedStaff.api)).doesNotContain(r.id()).contains(other.id());
        assertThat(statusOf(other.code())).isEqualTo("OPEN");
    }

    // ---------- invalid code ----------

    @Test
    @DisplayName("REQ-WB-004: an invalid code answers 404 NOT_FOUND on status, follow-up and withdraw")
    void invalidCode() {
        world.wellbeing();
        String bogus = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA";
        assertCode(status(bogus), 404, "NOT_FOUND");
        assertCode(followUp(bogus, "hello"), 404, "NOT_FOUND");
        assertCode(withdraw(bogus), 404, "NOT_FOUND");
    }

    // ---------- rate limit ----------

    @Test
    @DisplayName("REQ-WB-004: the 10th lookup from one client within a minute is answered, the 11th answers 429 RATE_LIMITED")
    void lookupRateLimit() {
        var w = world.wellbeing();
        String code = submitCode(w.tenant, "lookup limit");
        Api client = visitor();
        for (int i = 1; i <= 10; i++) {
            clock.advance(Duration.ofSeconds(2));
            int s = client.post(STATUS, Map.of("trackingCode", i % 2 == 0 ? code : "BOGUSCODE" + i)).status();
            assertThat(s).as("lookup " + i).isIn(200, 404);
        }
        clock.advance(Duration.ofSeconds(2));
        assertCode(client.post(STATUS, Map.of("trackingCode", code)), 429, "RATE_LIMITED");
        assertThat(visitor().post(STATUS, Map.of("trackingCode", code)).status()).as("other clients unaffected").isEqualTo(200);
        clock.advance(Duration.ofSeconds(61));
        assertThat(client.post(STATUS, Map.of("trackingCode", code)).status()).as("window expired").isEqualTo(200);
    }

    @Test
    @DisplayName("REQ-WB-004: the lookup limit counts per client across all locations and tenants")
    void lookupRateLimitAcrossLocations() {
        var w1 = world.wellbeing();
        var w2 = world.wellbeing();
        String c1 = submitCode(w1.tenant, "location one");
        String c2 = submitCode(w2.tenant, "location two");
        Api client = visitor();
        for (int i = 0; i < 5; i++) client.post(STATUS, Map.of("trackingCode", c1)).expect(200);
        for (int i = 0; i < 5; i++) client.post(STATUS, Map.of("trackingCode", c2)).expect(200);
        assertCode(client.post(STATUS, Map.of("trackingCode", c1)), 429, "RATE_LIMITED");
    }
}
