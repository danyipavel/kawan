package app.kawan.validation.wellbeing;

import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.World;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** REQ-WB-001, REQ-WB-002 and the 13.1 / 13.2 rules for the discreet channel (pages, limits, bot protection). */
class DiscreetChannelValidationTest extends WellbeingValidationBase {

    private String deadlineOf(Api staff, String id) {
        List<String> d = staff.get(QUEUE).expect(200).json("$[?(@.id=='" + id + "')].deadline");
        assertThat(d).hasSize(1);
        return d.get(0);
    }

    private int queueSize(World.Wellbeing w) { return queueIds(w.trainedStaff.api).size(); }

    // ---------- page content and order ----------

    @Test
    @DisplayName("REQ-WB-001: English discreet page shows emergency number and crisis link first, then the not-monitored sentence, window, readers, privacy and adults notice before the form")
    void englishPageOrder() {
        var w = world.wellbeing();
        String html = visitor().language("en").get("/r/" + w.tenant.discreetToken).expect(200).body();

        assertCrisisFirst(html, "112", w.tenant.slug);
        int crisis = anchorIndex(html, h -> isCrisisLink(h, w.tenant.slug));
        int emergency = bodyOf(html).indexOf("112");
        int notMonitored = indexOfIgnoreCase(html, NOT_MONITORED_EN);
        int notEmergency = indexOfIgnoreCase(html, NOT_EMERGENCY_EN);
        int window = indexOfIgnoreCase(html, "24 hours");
        int readers = indexOfIgnoreCase(html, "trained staff or a trained admin");
        int safety = indexOfIgnoreCase(html, "safety");
        int adults = indexOfIgnoreCase(html, "adults");
        int form = formIndex(html);

        assertThat(notMonitored).as("not-monitored sentence").isGreaterThan(Math.max(crisis, emergency));
        assertThat(notEmergency).as("not-an-emergency-service sentence").isGreaterThan(Math.max(crisis, emergency));
        assertThat(window).as("response window after the not-monitored sentence").isGreaterThan(notMonitored);
        assertThat(readers).as("who can read the message (13.2 disclosure)").isGreaterThan(notMonitored);
        assertThat(safety).as("privacy except when safety is at risk").isGreaterThan(notMonitored);
        assertThat(adults).as("service is for adults").isGreaterThan(notMonitored);
        assertThat(form).as("form comes after all mandatory texts")
            .isGreaterThan(notMonitored).isGreaterThan(notEmergency).isGreaterThan(window)
            .isGreaterThan(readers).isGreaterThan(safety).isGreaterThan(adults);
    }

    @Test
    @DisplayName("REQ-WB-001: Indonesian discreet page (Accept-Language id) has emergency number and crisis link first and the response window before the form")
    void indonesianPage() {
        var w = world.wellbeing();
        String html = visitor().language("id-ID,id;q=0.9").get("/r/" + w.tenant.discreetToken).expect(200).body();
        assertCrisisFirst(html, "112", w.tenant.slug);
        int window = bodyOf(html).indexOf("24");
        assertThat(window).isGreaterThanOrEqualTo(0).isLessThan(formIndex(html));
        assertThat(formIndex(html)).isGreaterThan(0);
    }

    @Test
    @DisplayName("REQ-WB-001: Czech discreet page (Accept-Language cs) has emergency number and crisis link first and the response window before the form")
    void czechPage() {
        var w = world.wellbeing();
        String html = visitor().language("cs-CZ,cs;q=0.9").get("/r/" + w.tenant.discreetToken).expect(200).body();
        assertCrisisFirst(html, "112", w.tenant.slug);
        int window = bodyOf(html).indexOf("24");
        assertThat(window).isGreaterThanOrEqualTo(0).isLessThan(formIndex(html));
        assertThat(formIndex(html)).isGreaterThan(0);
    }

    // ---------- storing a request ----------

    @Test
    @DisplayName("REQ-WB-001: a 1-code-point message is stored OPEN with deadline = submission time + response window (24 h)")
    void storedOpenWithDeadline() {
        var w = world.wellbeing();
        Req r = submitAndLocate(w, "x");
        assertThat(statusOf(r.code())).isEqualTo("OPEN");
        assertThat(parseInstant(deadlineOf(w.trainedStaff.api, r.id()))).isEqualTo(r.submittedAt().plus(Duration.ofHours(24)));
    }

    @Test
    @DisplayName("REQ-WB-001: deadline follows the location's configured response window (2 h) and the page states it")
    void deadlineFollowsConfiguredWindow() {
        var w = world.wellbeing();
        Map<String, Object> body = new HashMap<>(World.locationBody(w.tenant.slug));
        body.put("responseWindowHours", 2);
        w.tenant.admin.put("/api/v1/admin/locations/" + w.tenant.locationId, body).expect(200);

        String html = visitor().language("en").get("/r/" + w.tenant.discreetToken).expect(200).body();
        assertThat(indexOfIgnoreCase(html, "2 hours")).isGreaterThanOrEqualTo(0).isLessThan(formIndex(html));

        Req r = submitAndLocate(w, "window test");
        assertThat(parseInstant(deadlineOf(w.trainedStaff.api, r.id()))).isEqualTo(r.submittedAt().plus(Duration.ofHours(2)));
    }

    @Test
    @DisplayName("REQ-WB-001: a message of exactly 2000 code points (surrogate pairs) is accepted")
    void exactly2000CodePoints() {
        var w = world.wellbeing();
        int before = queueSize(w);
        submit(visitor(), w.tenant, codePoints(2000)).expect(201);
        assertThat(queueSize(w)).isEqualTo(before + 1);
    }

    @Test
    @DisplayName("REQ-WB-001: 2000 code points surrounded by whitespace are accepted because length is counted after trimming")
    void trimmedBeforeCounting() {
        var w = world.wellbeing();
        submit(visitor(), w.tenant, "  \n" + codePoints(2000) + " \t ").expect(201);
    }

    @Test
    @DisplayName("REQ-WB-001: a message of 2001 code points answers 422 INVALID_MESSAGE and nothing is stored")
    void tooLong() {
        var w = world.wellbeing();
        int before = queueSize(w);
        var res = submit(visitor(), w.tenant, codePoints(2001));
        assertThat(res.status()).isEqualTo(422);
        assertThat(res.code()).isEqualTo("INVALID_MESSAGE");
        assertThat(queueSize(w)).isEqualTo(before);
    }

    @Test
    @DisplayName("REQ-WB-001: an empty message answers 422 INVALID_MESSAGE and nothing is stored")
    void emptyMessage() {
        var w = world.wellbeing();
        int before = queueSize(w);
        var res = submit(visitor(), w.tenant, "");
        assertThat(res.status()).isEqualTo(422);
        assertThat(res.code()).isEqualTo("INVALID_MESSAGE");
        assertThat(queueSize(w)).isEqualTo(before);
    }

    @Test
    @DisplayName("REQ-WB-001: a whitespace-only message answers 422 INVALID_MESSAGE and nothing is stored")
    void whitespaceOnly() {
        var w = world.wellbeing();
        int before = queueSize(w);
        var res = submit(visitor(), w.tenant, "   \t\n  ");
        assertThat(res.status()).isEqualTo(422);
        assertThat(res.code()).isEqualTo("INVALID_MESSAGE");
        assertThat(queueSize(w)).isEqualTo(before);
    }

    @Test
    @DisplayName("REQ-WB-001: the 422 error page of the HTML form keeps the emergency number and crisis link first")
    void htmlErrorPageCrisisFirst() {
        var w = world.wellbeing();
        int before = queueSize(w);
        var res = postForm(visitor().language("en"), w.tenant.discreetToken, "    ");
        assertThat(res.status()).isEqualTo(422);
        assertCrisisFirst(res.body(), "112", w.tenant.slug);
        assertThat(queueSize(w)).isEqualTo(before);
    }

    @Test
    @DisplayName("REQ-WB-001: the HTML confirmation page shows crisis link first and repeats the response window and the not-monitored sentence")
    void htmlConfirmationPage() {
        var w = world.wellbeing();
        var res = postForm(visitor().language("en"), w.tenant.discreetToken, "I would like to talk to someone");
        assertThat(res.status()).isEqualTo(201);
        String html = res.body();
        assertCrisisFirst(html, "112", w.tenant.slug);
        assertThat(indexOfIgnoreCase(html, NOT_MONITORED_EN)).isGreaterThanOrEqualTo(0);
        assertThat(indexOfIgnoreCase(html, NOT_EMERGENCY_EN)).isGreaterThanOrEqualTo(0);
        assertThat(indexOfIgnoreCase(html, "24 hours")).isGreaterThanOrEqualTo(0);
        assertThat(res.header("Location")).as("tracking code never travels in a URL").isNull();
    }

    @Test
    @DisplayName("REQ-WB-001: an unknown or rotated discreet token answers 404 with a page that shows the emergency number and a crisis link first")
    void notFoundPageCrisisFirst() {
        var w = world.wellbeing();
        String old = w.tenant.discreetToken;
        w.tenant.admin.post("/api/v1/admin/locations/" + w.tenant.locationId + "/rotate-token", Map.of("kind", "DISCREET")).expect(200);
        var res = visitor().language("en").get("/r/" + old);
        assertThat(res.status()).isEqualTo(404);
        assertCrisisFirst(res.body(), "112", null);
        assertThat(formIndex(res.body())).isLessThan(0);
    }

    // ---------- no identity linked ----------

    @Test
    @DisplayName("REQ-WB-001: a submission made with a logged-in member session links no account ID and sets no session cookie")
    void sessionIgnored() {
        var w = world.wellbeing();
        World.Member m = world.member(w.tenant);
        long before = dbOccurrences(m.id);
        var res = m.api.post(REQUESTS, requestBody(w.tenant.discreetToken, "sent while logged in"));
        assertThat(res.status()).isEqualTo(201);
        assertThat(res.header("Set-Cookie")).isNull();
        assertThat(dbOccurrences(m.id)).as("no new row references the member ID").isEqualTo(before);
    }

    // ---------- per-client rate limit ----------

    @Test
    @DisplayName("REQ-WB-001: the 5th submission from one client within a minute is accepted, the 6th answers 429 RATE_LIMITED and is not stored")
    void sixthSubmissionPerMinuteLimited() {
        var w = world.wellbeing();
        Api client = visitor();
        for (int i = 1; i <= 5; i++) {
            clock.advance(Duration.ofSeconds(5));
            assertThat(submit(client, w.tenant, "msg " + i).status()).as("submission " + i).isEqualTo(201);
        }
        int before = queueSize(w);
        clock.advance(Duration.ofSeconds(5));
        var sixth = submit(client, w.tenant, "msg 6");
        assertThat(sixth.status()).isEqualTo(429);
        assertThat(sixth.code()).isEqualTo("RATE_LIMITED");
        assertThat(queueSize(w)).isEqualTo(before);
        assertThat(submit(visitor(), w.tenant, "another client").status()).as("other clients unaffected").isEqualTo(201);
    }

    @Test
    @DisplayName("REQ-WB-001: after the one-minute window has passed the same client may submit again")
    void limitWindowExpires() {
        var w = world.wellbeing();
        Api client = visitor();
        for (int i = 1; i <= 5; i++) submit(client, w.tenant, "msg " + i).expect(201);
        clock.advance(Duration.ofSeconds(61));
        assertThat(submit(client, w.tenant, "after a minute").status()).isEqualTo(201);
    }

    @Test
    @DisplayName("REQ-WB-001: the per-client limit is per location: a 6th submission from the same client at another location is accepted")
    void limitIsPerLocation() {
        var w1 = world.wellbeing();
        var w2 = world.wellbeing();
        Api client = visitor();
        for (int i = 1; i <= 5; i++) submit(client, w1.tenant, "msg " + i).expect(201);
        assertThat(submit(client, w2.tenant, "other location").status()).isEqualTo(201);
    }

    @Test
    @DisplayName("REQ-WB-001: the 429 page of the HTML form shows the emergency number and crisis link first")
    void htmlRateLimitPageCrisisFirst() {
        var w = world.wellbeing();
        Api client = visitor().language("en");
        for (int i = 1; i <= 5; i++) assertThat(postForm(client, w.tenant.discreetToken, "form " + i).status()).isEqualTo(201);
        var res = postForm(client, w.tenant.discreetToken, "form 6");
        assertThat(res.status()).isEqualTo(429);
        assertCrisisFirst(res.body(), "112", w.tenant.slug);
    }

    // ---------- bot protection (13.2) ----------

    @Test
    @DisplayName("REQ-WB-001: a filled honeypot field answers 201 with a well-formed code but stores nothing and the code is unknown")
    void honeypot() {
        var w = world.wellbeing();
        String real = submitCode(w.tenant, "real one");
        int before = queueSize(w);
        Map<String, Object> body = requestBody(w.tenant.discreetToken, "bot message");
        body.put("website", "http://spam.example");
        var res = visitor().post(REQUESTS, body);
        assertThat(res.status()).isEqualTo(201);
        String fake = res.str("$.trackingCode");
        assertThat(fake).as("same shape as a real code").hasSameSizeAs(real).isNotEqualTo(real);
        assertThat(fake.replaceAll("[A-Za-z0-9]", "x")).isEqualTo(real.replaceAll("[A-Za-z0-9]", "x"));
        assertThat(queueSize(w)).isEqualTo(before);
        var st = status(fake);
        assertThat(st.status()).isEqualTo(404);
        assertThat(st.code()).isEqualTo("NOT_FOUND");
    }

    @Test
    @DisplayName("REQ-WB-001: a submission 2999 ms after rendering answers 201 but stores nothing; 3000 ms is stored")
    void minimumFillTime() {
        var w = world.wellbeing();
        int before = queueSize(w);
        Map<String, Object> tooFast = requestBody(w.tenant.discreetToken, "too fast");
        tooFast.put("renderedAt", clock.millis() - 2_999);
        var fast = visitor().post(REQUESTS, tooFast);
        assertThat(fast.status()).isEqualTo(201);
        assertThat(fast.str("$.trackingCode")).isNotBlank();
        assertThat(queueSize(w)).isEqualTo(before);
        assertThat(status(fast.str("$.trackingCode")).status()).isEqualTo(404);

        Map<String, Object> human = requestBody(w.tenant.discreetToken, "exactly three seconds");
        human.put("renderedAt", clock.millis() - 3_000);
        var ok = visitor().post(REQUESTS, human);
        assertThat(ok.status()).isEqualTo(201);
        assertThat(queueSize(w)).isEqualTo(before + 1);
        assertThat(statusOf(ok.str("$.trackingCode"))).isEqualTo("OPEN");
    }

    @Test
    @DisplayName("REQ-WB-001: per-location cap: 30 submissions per hour are accepted, the 31st answers 429 RATE_LIMITED and admins get exactly one email without content")
    void perLocationHourlyCap() {
        var w = world.wellbeing();
        for (int i = 1; i <= 30; i++) {
            clock.advance(Duration.ofSeconds(30));
            assertThat(submit(visitor(), w.tenant, "cap message " + i).status()).as("submission " + i).isEqualTo(201);
        }
        int adminMailsBefore = mail.to(w.tenant.adminEmail).size();
        int queued = queueSize(w);
        var res31 = submit(visitor(), w.tenant, "cap message 31");
        assertThat(res31.status()).isEqualTo(429);
        assertThat(res31.code()).isEqualTo("RATE_LIMITED");
        var res32 = submit(visitor(), w.tenant, "cap message 32");
        assertThat(res32.status()).isEqualTo(429);
        assertThat(res32.code()).isEqualTo("RATE_LIMITED");
        assertThat(queueSize(w)).isEqualTo(queued);

        var newMails = mail.to(w.tenant.adminEmail).subList(adminMailsBefore, mail.to(w.tenant.adminEmail).size());
        assertThat(newMails).as("one cap email per hour").hasSize(1);
        assertThat(newMails.get(0).body() + newMails.get(0).subject()).doesNotContain("cap message");

        clock.advance(Duration.ofMinutes(61));
        assertThat(submit(visitor(), w.tenant, "next hour").status()).isEqualTo(201);
    }

    // ---------- REQ-WB-002 consent ----------

    @Test
    @DisplayName("REQ-WB-002: a submission without contact details stores only the message (claimer sees no contact)")
    void noContactStored() {
        var w = world.wellbeing();
        Req r = submitAndLocate(w, "no contact please");
        claim(w.trainedStaff.api, r.id()).expect(200);
        var view = w.trainedStaff.api.get(req(r.id())).expect(200);
        Object contact = view.body().contains("\"contact\"") ? view.json("$.contact") : null;
        assertThat(contact).isNull();
    }

    @Test
    @DisplayName("REQ-WB-002: contact details without ticked consent answer 422 CONSENT_REQUIRED and nothing is stored")
    void contactWithoutConsent() {
        var w = world.wellbeing();
        int before = queueSize(w);
        Map<String, Object> body = requestBody(w.tenant.discreetToken, "please reply by mail");
        body.put("contact", Map.of("email", "someone@nomad.test"));
        body.put("consent", false);
        var res = visitor().post(REQUESTS, body);
        assertThat(res.status()).isEqualTo(422);
        assertThat(res.code()).isEqualTo("CONSENT_REQUIRED");
        assertThat(queueSize(w)).isEqualTo(before);
    }

    @Test
    @DisplayName("REQ-WB-002: an invalid contact email answers 422 VALIDATION_FAILED naming the field and nothing is stored")
    void invalidEmail() {
        var w = world.wellbeing();
        int before = queueSize(w);
        Map<String, Object> body = requestBody(w.tenant.discreetToken, "reply please");
        body.put("contact", Map.of("email", "not-an-email"));
        body.put("consent", true);
        var res = visitor().post(REQUESTS, body);
        assertThat(res.status()).isEqualTo(422);
        assertThat(res.code()).isEqualTo("VALIDATION_FAILED");
        List<String> fields = res.json("$.fields");
        assertThat(fields).anySatisfy(f -> assertThat(f).containsIgnoringCase("email"));
        assertThat(res.body()).doesNotContain("not-an-email");
        assertThat(queueSize(w)).isEqualTo(before);
    }

    @Test
    @DisplayName("REQ-WB-002: an invalid WhatsApp number (not E.164) answers 422 VALIDATION_FAILED and nothing is stored")
    void invalidWhatsapp() {
        var w = world.wellbeing();
        int before = queueSize(w);
        Map<String, Object> body = requestBody(w.tenant.discreetToken, "reply please");
        body.put("contact", Map.of("whatsapp", "0812-345"));
        body.put("consent", true);
        var res = visitor().post(REQUESTS, body);
        assertThat(res.status()).isEqualTo(422);
        assertThat(res.code()).isEqualTo("VALIDATION_FAILED");
        List<String> fields = res.json("$.fields");
        assertThat(fields).anySatisfy(f -> assertThat(f).containsIgnoringCase("whatsapp"));
        assertThat(queueSize(w)).isEqualTo(before);
    }

    @Test
    @DisplayName("REQ-WB-002: contact details with ticked consent are stored and visible to the claimer only")
    void contactWithConsent() {
        var w = world.wellbeing();
        String email = World.unique("contact") + "@nomad.test";
        Map<String, Object> body = requestBody(w.tenant.discreetToken, "reply by email please");
        body.put("contact", Map.of("email", email, "whatsapp", "+6281234567890"));
        body.put("consent", true);
        var before = new java.util.HashSet<>(queueIds(w.trainedStaff.api));
        visitor().post(REQUESTS, body).expect(201);
        var ids = new java.util.ArrayList<>(queueIds(w.trainedStaff.api));
        ids.removeAll(before);
        assertThat(ids).hasSize(1);
        assertThat(w.trainedStaff.api.get(QUEUE).body()).doesNotContain(email);
        claim(w.trainedStaff.api, ids.get(0)).expect(200);
        var view = w.trainedStaff.api.get(req(ids.get(0))).expect(200);
        assertThat(view.str("$.contact.email")).isEqualTo(email);
        assertThat(view.str("$.contact.whatsapp")).isEqualTo("+6281234567890");
    }
}
