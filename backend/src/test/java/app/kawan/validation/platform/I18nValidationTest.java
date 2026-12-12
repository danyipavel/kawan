package app.kawan.validation.platform;

import static app.kawan.validation.platform.PlatformChecks.htmlLang;
import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.IntegrationTest;
import app.kawan.support.World;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * REQ-I18N-001 Languages (with the 13.3 locale rules).
 *
 * <p>Assumptions: a public page states its language in {@code <html lang="..">}; the language switcher is a
 * {@code lang} query parameter that overrides {@code Accept-Language}; message bundles use the Spring Boot basename
 * {@code spring.messages.basename} (default {@code messages}) at the classpath root, with {@code en} in
 * {@code <basename>.properties} or {@code <basename>_en.properties}; the public referral page shows the verified-on
 * date as {@code d MMM yyyy} in the page language.
 *
 * <p>Not testable black-box in increment 1a: the IDR formats ({@code Rp 150.000}, {@code IDR 150,000},
 * {@code 150 000 IDR}). The API returns money as {@code amountMinor} and no 1a page in the contract renders an
 * amount; the referral cost range is free text. Covered once invoices (1b) render amounts.
 */
class I18nValidationTest extends IntegrationTest {

    @Autowired Environment env;

    private String langOf(World.Tenant t, String acceptLanguage) {
        Api api = anonymous();
        if (acceptLanguage != null) api.language(acceptLanguage);
        Api.Res res = api.get("/l/" + t.slug + "/crisis");
        assertThat(res.status()).isEqualTo(200);
        return htmlLang(res.body());
    }

    @Test
    @DisplayName("REQ-I18N-001: without Accept-Language a public page is in en (default)")
    void defaultIsEnglish() {
        World.Tenant t = world.tenant();

        assertThat(langOf(t, null)).isEqualTo("en");
    }

    @Test
    @DisplayName("REQ-I18N-001: the first supported primary subtag is used (id-ID gives id, cs-CZ gives cs, en-GB gives en)")
    void primarySubtag() {
        World.Tenant t = world.tenant();

        assertThat(langOf(t, "id-ID")).isEqualTo("id");
        assertThat(langOf(t, "cs-CZ")).isEqualTo("cs");
        assertThat(langOf(t, "en-GB")).isEqualTo("en");
        assertThat(langOf(t, "id")).isEqualTo("id");
    }

    @Test
    @DisplayName("REQ-I18N-001: an unsupported Accept-Language gives en")
    void unsupportedGivesEnglish() {
        World.Tenant t = world.tenant();

        assertThat(langOf(t, "fr-FR")).isEqualTo("en");
        assertThat(langOf(t, "de, ja;q=0.5")).isEqualTo("en");
    }

    @Test
    @DisplayName("REQ-I18N-001: unsupported tags are skipped and the first supported tag wins (fr, id-ID gives id)")
    void skipsUnsupported() {
        World.Tenant t = world.tenant();

        assertThat(langOf(t, "fr, id-ID")).isEqualTo("id");
        assertThat(langOf(t, "de-DE, de;q=0.9, cs;q=0.8, en;q=0.7")).isEqualTo("cs");
    }

    @Test
    @DisplayName("REQ-I18N-001: Accept-Language is evaluated by q-value; the highest-q supported tag wins regardless of order")
    void highestQWins() {
        World.Tenant t = world.tenant();

        assertThat(langOf(t, "en;q=0.5, id;q=0.9")).isEqualTo("id");
        assertThat(langOf(t, "id;q=0.3, cs-CZ;q=0.7, en;q=0.6")).isEqualTo("cs");
        assertThat(langOf(t, "cs;q=0.2, en")).isEqualTo("en");
    }

    @Test
    @DisplayName("REQ-I18N-001: on equal q-values the header order decides")
    void tiesKeepHeaderOrder() {
        World.Tenant t = world.tenant();

        assertThat(langOf(t, "cs;q=0.8, id;q=0.8")).isEqualTo("cs");
        assertThat(langOf(t, "id;q=0.8, cs;q=0.8")).isEqualTo("id");
        assertThat(langOf(t, "fr;q=1.0, id, cs")).isEqualTo("id");
    }

    @Test
    @DisplayName("REQ-I18N-001: the language switcher overrides Accept-Language and links to all three languages")
    void languageSwitcher() {
        World.Tenant t = world.tenant();

        Api.Res res = anonymous().language("id-ID").get("/l/" + t.slug + "/crisis?lang=cs");

        assertThat(res.status()).isEqualTo(200);
        assertThat(htmlLang(res.body())).isEqualTo("cs");
        assertThat(res.body()).contains("lang=en").contains("lang=id");
    }

    @Test
    @DisplayName("REQ-I18N-001: public pages are translated (the crisis page text differs between en, id and cs)")
    void pagesAreTranslated() {
        World.Tenant t = world.tenant();
        String path = "/l/" + t.slug + "/crisis";

        String en = textOnly(anonymous().language("en").get(path).body());
        String id = textOnly(anonymous().language("id").get(path).body());
        String cs = textOnly(anonymous().language("cs").get(path).body());

        assertThat(id).isNotEqualTo(en);
        assertThat(cs).isNotEqualTo(en).isNotEqualTo(id);
    }

    @Test
    @DisplayName("REQ-I18N-001: staff pages use the user's chosen language, not the browser's Accept-Language")
    void staffLanguageIsUserSetting() {
        // The contract exposes the chosen language only on GET /auth/me; there is no endpoint to change it in 1a.
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);

        String withId = s.api.language("id-ID").get("/api/v1/auth/me").expect(200).str("$.language");
        String withCs = s.api.language("cs-CZ").get("/api/v1/auth/me").expect(200).str("$.language");

        assertThat(withId).isIn("en", "id", "cs");
        assertThat(withCs).isEqualTo(withId);
    }

    @Test
    @DisplayName("REQ-I18N-001: member pages use the member's chosen language, not the browser's Accept-Language")
    void memberLanguageIsUserSetting() {
        World.Tenant t = world.tenant();
        World.Member m = world.member(t);

        String withId = m.api.language("id").get("/api/v1/auth/me").expect(200).str("$.language");
        String withCs = m.api.language("cs").get("/api/v1/auth/me").expect(200).str("$.language");

        assertThat(withId).isIn("en", "id", "cs");
        assertThat(withCs).isEqualTo(withId);
    }

    @Test
    @DisplayName("REQ-I18N-001: every key of the en message bundle exists in the id and cs bundles")
    void bundlesComplete() throws IOException {
        String basenames = env.getProperty("spring.messages.basename", "messages");
        int checked = 0;
        for (String raw : basenames.split(",")) {
            String base = raw.trim().replace('.', '/');
            if (base.startsWith("classpath:")) base = base.substring("classpath:".length());
            Properties en = load(base + "_en.properties");
            if (en.isEmpty()) en = load(base + ".properties");
            if (en.isEmpty()) continue;
            Properties id = load(base + "_id.properties");
            Properties cs = load(base + "_cs.properties");
            Set<String> missingId = new TreeSet<>(en.stringPropertyNames());
            missingId.removeAll(id.stringPropertyNames());
            Set<String> missingCs = new TreeSet<>(en.stringPropertyNames());
            missingCs.removeAll(cs.stringPropertyNames());
            assertThat(missingId).as("keys of %s missing in id", base).isEmpty();
            assertThat(missingCs).as("keys of %s missing in cs", base).isEmpty();
            checked++;
        }
        assertThat(checked).as("at least one en message bundle found for basename(s) %s", basenames).isPositive();
    }

    @Test
    @DisplayName("REQ-I18N-001: dates on public pages follow the language as d MMM yyyy (en, id, cs)")
    void datesFollowLanguage() {
        World.Tenant t = world.tenant();
        t.admin.post("/api/v1/admin/locations/" + t.locationId + "/referrals", Map.of("name", "Klinik Jiwa Sehat",
            "type", "PSYCHOLOGIST", "languages", List.of("id", "en"), "costRange", "Rp 300.000 - 500.000",
            "contact", "https://klinik.example.org", "licenceType", "SIPP", "verifiedOn", "2026-12-01",
            "providerAgreed", true)).expect(201);
        LocalDate verified = LocalDate.parse("2026-12-01");

        for (String lang : List.of("en", "id", "cs")) {
            Api.Res page = anonymous().language(lang).get("/l/" + t.slug + "/referrals");
            assertThat(page.status()).isEqualTo(200);
            String expected = verified.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.forLanguageTag(lang)));
            assertThat(unescape(page.body())).as("verified-on date in %s", lang).contains(expected);
        }
        assertThat(unescape(anonymous().language("en").get("/l/" + t.slug + "/referrals").body())).contains("1 Dec 2026");
    }

    private static Properties load(String path) throws IOException {
        Properties p = new Properties();
        Resource[] found = new PathMatchingResourcePatternResolver().getResources("classpath*:" + path);
        for (Resource r : found) {
            if (r.getURL().toString().contains("/org/springframework/")) continue;
            try (InputStream in = r.getInputStream()) {
                p.load(new InputStreamReader(in, StandardCharsets.UTF_8));
            }
        }
        return p;
    }

    private static String textOnly(String html) {
        return html.replaceAll("(?s)<[^>]+>", " ").replaceAll("\\s+", " ").trim();
    }

    private static String unescape(String html) {
        return html.replace("&nbsp;", " ").replace("&#160;", " ").replace("&amp;", "&");
    }
}
