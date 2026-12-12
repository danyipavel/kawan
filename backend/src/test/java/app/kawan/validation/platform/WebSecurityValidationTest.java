package app.kawan.validation.platform;

import static app.kawan.validation.platform.PlatformChecks.assertError;
import static app.kawan.validation.platform.PlatformChecks.freshIp;
import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.IntegrationTest;
import app.kawan.support.World;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * REQ-NFR-004 Web security baseline (exact header values from 13.3).
 *
 * <p>HSTS is only meaningful on HTTPS; the {@link Api} client sends plain requests, so the HSTS test calls MockMvc
 * directly with a secure request (production runs behind TLS at {@code https://kawan.test}). CSRF failures answer
 * {@code 403 FORBIDDEN} (deny by default; the catalogue has no dedicated code).
 */
class WebSecurityValidationTest extends IntegrationTest {

    static final String CSP = "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; "
        + "frame-ancestors 'none'; form-action 'self'; base-uri 'none'";
    static final String HSTS = "max-age=31536000; includeSubDomains";

    private static List<String> publicPages(World.Tenant t) {
        return List.of("/l/" + t.slug + "/crisis", "/l/" + t.slug + "/referrals", "/r/" + t.discreetToken);
    }

    private Map<String, Object> crisisLine(String name, String contact) {
        return Map.of("name", name, "contact", contact, "languages", List.of("id", "en"), "hours", "24/7",
            "verifiedOn", "2026-12-01", "active", true);
    }

    // ---------- headers ----------

    @Test
    @DisplayName("REQ-NFR-004: public HTML pages carry the exact Content-Security-Policy")
    void cspOnPublicPages() {
        World.Tenant t = world.tenant();
        for (String path : publicPages(t)) {
            Api.Res res = anonymous().get(path);
            assertThat(res.status()).as(path).isEqualTo(200);
            assertThat(res.header("Content-Security-Policy")).as("CSP of %s", path).isEqualTo(CSP);
        }
    }

    @Test
    @DisplayName("REQ-NFR-004: API responses and error responses also carry the exact Content-Security-Policy and nosniff")
    void cspOnApiAndErrors() {
        World.Tenant t = world.tenant();
        List<Api.Res> responses = List.of(
            t.admin.get("/api/v1/auth/me"),
            anonymous().get("/api/v1/auth/me"),
            anonymous().get("/l/" + World.unique("nope").toLowerCase() + "/crisis"),
            t.admin.post("/api/v1/staff/members", Map.of("fullName", "", "adultConfirmed", true)));

        for (Api.Res res : responses) {
            assertThat(res.header("Content-Security-Policy")).as("CSP of %s", res).isEqualTo(CSP);
            assertThat(res.header("X-Content-Type-Options")).as("nosniff of %s", res).isEqualTo("nosniff");
        }
    }

    @Test
    @DisplayName("REQ-NFR-004: responses carry X-Content-Type-Options: nosniff")
    void nosniff() {
        World.Tenant t = world.tenant();
        for (String path : publicPages(t)) {
            assertThat(anonymous().get(path).header("X-Content-Type-Options")).as(path).isEqualTo("nosniff");
        }
    }

    @Test
    @DisplayName("REQ-NFR-004: HTTPS responses carry Strict-Transport-Security: max-age=31536000; includeSubDomains")
    void hsts() throws Exception {
        World.Tenant t = world.tenant();
        for (String path : List.of("/l/" + t.slug + "/crisis", "/api/v1/auth/me", "/actuator/health/readiness")) {
            MockHttpServletResponse res = mvc.perform(MockMvcRequestBuilders.get(path).secure(true)).andReturn().getResponse();
            assertThat(res.getHeader("Strict-Transport-Security")).as("HSTS of %s", path).isEqualTo(HSTS);
        }
    }

    @Test
    @DisplayName("REQ-NFR-004: frame-ancestors 'none' is part of the policy on every public page (no framing)")
    void noFraming() {
        World.Tenant t = world.tenant();
        for (String path : publicPages(t)) {
            String csp = anonymous().get(path).header("Content-Security-Policy");
            assertThat(csp).as(path).isNotNull();
            assertThat(csp.split(";\\s*")).as(path).contains("frame-ancestors 'none'");
        }
    }

    // ---------- CSRF ----------

    @Test
    @DisplayName("REQ-NFR-004: a state-changing cookie request without CSRF token is refused with 403 FORBIDDEN and changes nothing")
    void csrfRequired() {
        World.Tenant t = world.tenant();
        String marker = World.unique("Csrfprobe");

        Api.Res res = t.admin.withoutCsrf().post("/api/v1/staff/members", Map.of("fullName", marker,
            "email", marker.toLowerCase() + "@nomad.test", "adultConfirmed", true));
        t.admin.withCsrf();

        assertError(res, 403, "FORBIDDEN");
        assertThat(t.admin.get("/api/v1/staff/members?q=" + marker).expect(200).<Integer>json("$.total")).isZero();
    }

    @Test
    @DisplayName("REQ-NFR-004: PUT and DELETE cookie requests without CSRF token are refused with 403 FORBIDDEN")
    void csrfOnPutAndDelete() {
        World.Tenant t = world.tenant();
        String ref = t.admin.post("/api/v1/admin/locations/" + t.locationId + "/referrals", Map.of("name", "Klinik",
            "type", "PSYCHOLOGIST", "languages", List.of("id"), "costRange", "Rp 300.000", "contact", "https://klinik.example.org",
            "licenceType", "SIPP", "verifiedOn", "2026-12-01", "providerAgreed", true)).expect(201).str("$.id");

        assertError(t.admin.withoutCsrf().delete("/api/v1/admin/referrals/" + ref), 403, "FORBIDDEN");
        assertError(t.admin.put("/api/v1/admin/locations/" + t.locationId, World.locationBody(t.slug)), 403, "FORBIDDEN");
        t.admin.withCsrf();
        assertThat(t.admin.delete("/api/v1/admin/referrals/" + ref).status()).isEqualTo(204);
    }

    @Test
    @DisplayName("REQ-NFR-004: the anonymous discreet-channel endpoints work without a CSRF token (exempt, no session)")
    void discreetEndpointsExemptFromCsrf() {
        World.Wellbeing w = world.wellbeing();
        Api visitor = world.api().from(freshIp()).withoutCsrf();

        Api.Res res = visitor.post("/api/v1/requests", Map.of("discreetToken", w.tenant.discreetToken,
            "message", "No CSRF needed " + World.unique("m"), "consent", false, "website", "", "renderedAt", clock.millis() - 10_000));

        assertThat(res.status()).isEqualTo(201);
        assertThat(visitor.post("/api/v1/requests/status", Map.of("trackingCode", res.str("$.trackingCode"))).status()).isEqualTo(200);
    }

    // ---------- scripts and third parties ----------

    private static final Pattern INLINE_SCRIPT = Pattern.compile("<script\\b(?![^>]*\\bsrc\\s*=)[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern EVENT_HANDLER = Pattern.compile("<[^>]+\\son[a-z]+\\s*=", Pattern.CASE_INSENSITIVE);
    private static final Pattern RESOURCE = Pattern.compile("<(script|link|img|iframe|source|audio|video|object|embed)\\b[^>]*\\b(src|href|data)\\s*=\\s*\"([^\"]*)\"",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern CSS_IMPORT = Pattern.compile("@import|url\\(\\s*['\"]?(https?:)?//", Pattern.CASE_INSENSITIVE);

    @Test
    @DisplayName("REQ-NFR-004: public pages have no inline scripts, inline event handlers or javascript: URLs")
    void noInlineScripts() {
        World.Wellbeing w = world.wellbeing();
        for (String lang : List.of("en", "id", "cs")) {
            for (String path : publicPages(w.tenant)) {
                String html = anonymous().language(lang).get(path).body();
                assertThat(INLINE_SCRIPT.matcher(html).find()).as("inline <script> in %s (%s)", path, lang).isFalse();
                assertThat(EVENT_HANDLER.matcher(html).find()).as("inline event handler in %s (%s)", path, lang).isFalse();
                assertThat(html).as(path).doesNotContainIgnoringCase("javascript:");
                assertThat(html).as(path).doesNotContainIgnoringCase(" style=\"");
            }
        }
    }

    @Test
    @DisplayName("REQ-NFR-004: public pages load no third-party scripts, styles, fonts or images (all resources same-origin)")
    void noThirdPartyResources() {
        World.Wellbeing w = world.wellbeing();
        for (String path : publicPages(w.tenant)) {
            String html = anonymous().get(path).body();
            Matcher m = RESOURCE.matcher(html);
            List<String> external = new ArrayList<>();
            while (m.find()) {
                String url = m.group(3);
                boolean sameOrigin = url.startsWith("/") && !url.startsWith("//") || url.startsWith("https://kawan.test/")
                    || url.startsWith("data:") || !url.matches("(?i)^[a-z][a-z0-9+.-]*:.*|^//.*");
                if (!sameOrigin) external.add(m.group(1) + " " + url);
            }
            assertThat(external).as("third-party resources in %s", path).isEmpty();
            assertThat(CSS_IMPORT.matcher(html).find()).as("remote CSS import in %s", path).isFalse();
            assertThat(html).doesNotContainIgnoringCase("googletagmanager").doesNotContainIgnoringCase("google-analytics")
                .doesNotContainIgnoringCase("fonts.googleapis");
        }
    }

    // ---------- contact links ----------

    @Test
    @DisplayName("REQ-NFR-004: crisis-line contacts with https:, tel: and mailto: are accepted (201)")
    void allowedContactSchemes() {
        World.Tenant t = world.tenant();
        for (String contact : List.of("https://www.intothelightid.org", "tel:+62215000454", "mailto:help@example.org")) {
            assertThat(t.admin.post("/api/v1/admin/locations/" + t.locationId + "/crisis-lines", crisisLine("Line", contact)).status())
                .as(contact).isEqualTo(201);
        }
    }

    @Test
    @DisplayName("REQ-NFR-004: crisis-line contacts with javascript:, data:, http: or other schemes answer 422 VALIDATION_FAILED naming contact")
    void forbiddenContactSchemes() {
        World.Tenant t = world.tenant();
        for (String contact : List.of("javascript:alert(1)", "JavaScript:alert(1)", " javascript:alert(1)", "data:text/html,<b>x</b>",
            "http://insecure.example.org", "ftp://files.example.org", "vbscript:msgbox(1)", "//evil.example.org")) {
            Api.Res res = t.admin.post("/api/v1/admin/locations/" + t.locationId + "/crisis-lines", crisisLine("Line", contact));
            assertError(res, 422, "VALIDATION_FAILED");
            assertThat(res.<List<String>>json("$.fields")).as(contact).contains("contact");
        }
    }

    @Test
    @DisplayName("REQ-NFR-004: referral contacts are limited to https:, tel: and mailto: (javascript: answers 422 VALIDATION_FAILED)")
    void referralContactSchemes() {
        World.Tenant t = world.tenant();
        Map<String, Object> body = new HashMap<>(Map.of("name", "Klinik", "type", "PSYCHOLOGIST", "languages", List.of("id"),
            "costRange", "Rp 300.000", "contact", "javascript:alert(1)", "licenceType", "SIPP", "verifiedOn", "2026-12-01",
            "providerAgreed", true));

        Api.Res res = t.admin.post("/api/v1/admin/locations/" + t.locationId + "/referrals", body);

        assertError(res, 422, "VALIDATION_FAILED");
        assertThat(res.<List<String>>json("$.fields")).contains("contact");
    }

    @Test
    @DisplayName("REQ-NFR-004: every link on the public crisis page uses https:, tel:, mailto: or a same-origin path")
    void renderedLinkSchemes() {
        World.Tenant t = world.tenant();
        t.admin.post("/api/v1/admin/locations/" + t.locationId + "/crisis-lines", crisisLine("Line A", "tel:+62215000454")).expect(201);
        t.admin.post("/api/v1/admin/locations/" + t.locationId + "/crisis-lines", crisisLine("Line B", "https://www.intothelightid.org")).expect(201);

        String html = anonymous().get("/l/" + t.slug + "/crisis").body();
        Matcher m = Pattern.compile("<a\\b[^>]*\\bhref\\s*=\\s*\"([^\"]*)\"", Pattern.CASE_INSENSITIVE).matcher(html);
        List<String> hrefs = new ArrayList<>();
        while (m.find()) hrefs.add(m.group(1));

        assertThat(hrefs).contains("tel:+62215000454", "https://www.intothelightid.org");
        assertThat(hrefs).allSatisfy(h -> assertThat(h).matches("(?i)^(https:|tel:|mailto:|/(?!/)|#|\\?|[a-z0-9._-]+(/|$|\\?)).*"));
    }

    // ---------- output encoding ----------

    @Test
    @DisplayName("REQ-NFR-004: user-supplied text is HTML-encoded on public pages (no markup injection)")
    void outputEncoding() {
        World.Tenant t = world.tenant();
        String evil = "<script>alert('x')</script><img src=x onerror=alert(1)>";
        t.admin.post("/api/v1/admin/locations/" + t.locationId + "/crisis-lines", crisisLine("Line " + evil, "https://www.intothelightid.org"))
            .expect(201);
        Map<String, Object> loc = new HashMap<>(World.locationBody(t.slug));
        loc.put("name", "Canggu \"><svg onload=alert(1)>");
        t.admin.put("/api/v1/admin/locations/" + t.locationId, loc).expect(200);

        String html = anonymous().get("/l/" + t.slug + "/crisis").body();

        assertThat(html).doesNotContain("<script>alert").doesNotContain("<img src=x").doesNotContain("<svg onload");
        assertThat(html).contains("&lt;script&gt;");
    }

    // ---------- SQL ----------

    @Test
    @DisplayName("REQ-NFR-004: SQL metacharacters in search input are treated as data (no injection, 200 with no matches)")
    void sqlIsParameterised() throws Exception {
        World.Tenant t = world.tenant();
        world.member(t);
        world.member(t);

        for (String q : List.of("x' OR '1'='1", "x' OR 1=1 --", "x\" OR \"1\"=\"1", "x'; SELECT pg_sleep(0); --", "x') OR ('a'='a")) {
            // MockMvc directly with the admin's session, so the query value is passed verbatim as a parameter
            MockHttpServletResponse res = mvc.perform(MockMvcRequestBuilders.get("/api/v1/staff/members").param("q", q)
                .session(t.admin.session()).accept(MediaType.APPLICATION_JSON)).andReturn().getResponse();
            assertThat(res.getStatus()).as("search %s", q).isEqualTo(200);
            Integer total = JsonPath.read(res.getContentAsString(StandardCharsets.UTF_8), "$.total");
            assertThat(total).as("search %s", q).isZero();
        }
        assertThat(t.admin.get("/api/v1/staff/members?q=").expect(200).<Integer>json("$.total")).isEqualTo(2);
    }
}
