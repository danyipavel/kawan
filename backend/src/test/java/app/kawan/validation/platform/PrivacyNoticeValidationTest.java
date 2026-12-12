package app.kawan.validation.platform;

import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.IntegrationTest;
import app.kawan.support.World;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * REQ-PLT-009 Privacy notice and source offer.
 *
 * <p>Assumptions: the privacy notice is linked by an {@code <a>} whose {@code href} contains "privacy" and that
 * link can be opened without login; the source offer is an {@code <a>} inside {@code <footer>} whose link text or
 * href mentions "source" (in {@code en}). The member login page and member pages are not part of the API
 * contract, so the link is checked on every public wellbeing page (crisis, referrals, discreet QR page).
 */
class PrivacyNoticeValidationTest extends IntegrationTest {

    private static final Pattern PRIVACY_HREF = Pattern.compile("<a\\b[^>]*\\bhref=\"([^\"]*privacy[^\"]*)\"", Pattern.CASE_INSENSITIVE);
    private static final Pattern FOOTER = Pattern.compile("<footer\\b.*?</footer>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern SOURCE_LINK = Pattern.compile("<a\\b[^>]*\\bhref=\"[^\"]+\"[^>]*>(?:(?!</a>).)*source(?:(?!</a>).)*</a>"
        + "|<a\\b[^>]*\\bhref=\"[^\"]*source[^\"]*\"", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private static List<String> publicPages(World.Tenant t) {
        return List.of("/l/" + t.slug + "/crisis", "/l/" + t.slug + "/referrals", "/r/" + t.discreetToken);
    }

    private static String privacyHref(String html) {
        Matcher m = PRIVACY_HREF.matcher(html);
        assertThat(m.find()).as("page links to the privacy notice").isTrue();
        String href = m.group(1).replace("&amp;", "&");
        return href.startsWith("https://kawan.test") ? href.substring("https://kawan.test".length()) : href;
    }

    @Test
    @DisplayName("REQ-PLT-009: after the admin saves the notice in en and id, every public wellbeing page links to it in the page language")
    void savedNoticeLinkedFromPublicPages() {
        World.Tenant t = world.tenant();
        String en = "Our privacy notice " + World.unique("en");
        String id = "Pemberitahuan privasi kami " + World.unique("id");

        assertThat(t.admin.put("/api/v1/admin/privacy-notice", Map.of("en", en, "id", id)).status()).isEqualTo(200);

        for (String path : publicPages(t)) {
            Api.Res pageEn = anonymous().language("en").get(path);
            assertThat(pageEn.status()).as(path).isEqualTo(200);
            Api.Res noticeEn = anonymous().language("en").get(privacyHref(pageEn.body()));
            assertThat(noticeEn.status()).as("notice linked from %s", path).isEqualTo(200);
            assertThat(noticeEn.body()).contains(en);

            Api.Res pageId = anonymous().language("id").get(path);
            Api.Res noticeId = anonymous().language("id").get(privacyHref(pageId.body()));
            assertThat(noticeId.status()).isEqualTo(200);
            assertThat(noticeId.body()).contains(id);
        }
    }

    @Test
    @DisplayName("REQ-PLT-009: before the admin saves a notice, the linked privacy page shows the default template (non-empty)")
    void defaultTemplateProvided() {
        World.Tenant t = world.tenant();

        Api.Res page = anonymous().language("en").get("/l/" + t.slug + "/crisis");
        Api.Res notice = anonymous().language("en").get(privacyHref(page.body()));

        assertThat(notice.status()).isEqualTo(200);
        assertThat(notice.body().replaceAll("<[^>]+>", "").trim()).isNotEmpty();
    }

    @Test
    @DisplayName("REQ-PLT-009: a privacy notice missing the id text answers 422 VALIDATION_FAILED naming id")
    void noticeNeedsBothLanguages() {
        World.Tenant t = world.tenant();

        Api.Res res = t.admin.put("/api/v1/admin/privacy-notice", Map.of("en", "Only English"));

        PlatformChecks.assertError(res, 422, "VALIDATION_FAILED");
        assertThat(res.<List<String>>json("$.fields")).contains("id");
    }

    @Test
    @DisplayName("REQ-PLT-009: every public page has a footer link to the Kawan source code (AGPL-3.0 section 13)")
    void footerLinksToSource() {
        World.Tenant t = world.tenant();
        List<String> pages = new java.util.ArrayList<>(publicPages(t));
        Api.Res crisis = anonymous().language("en").get("/l/" + t.slug + "/crisis");
        pages.add(privacyHref(crisis.body()));

        for (String path : pages) {
            Api.Res page = anonymous().language("en").get(path);
            assertThat(page.status()).as(path).isEqualTo(200);
            Matcher footer = FOOTER.matcher(page.body());
            assertThat(footer.find()).as("%s has a footer", path).isTrue();
            assertThat(SOURCE_LINK.matcher(footer.group()).find()).as("%s footer links to the source code", path).isTrue();
        }
    }

    @Test
    @DisplayName("REQ-PLT-009: the 404 page of an unknown public location also has the source-code footer link")
    void errorPageLinksToSource() {
        Api.Res page = anonymous().language("en").get("/l/" + World.unique("nope").toLowerCase() + "/crisis");

        assertThat(page.status()).isEqualTo(404);
        Matcher footer = FOOTER.matcher(page.body());
        assertThat(footer.find()).isTrue();
        assertThat(SOURCE_LINK.matcher(footer.group()).find()).isTrue();
    }
}
