package app.kawan.platform.privacy;

import app.kawan.platform.api.LocationInfo;
import app.kawan.platform.api.LocationQuery;
import app.kawan.shared.error.ApiException;
import app.kawan.shared.error.FieldErrors;
import app.kawan.shared.security.AuthUser;
import app.kawan.shared.security.CurrentUser;
import app.kawan.shared.tenancy.TenantTx;
import app.kawan.shared.validation.Text;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseBody;

/**
 * REQ-PLT-009: the admin saves the tenant's privacy notice in {@code en} and {@code id}; the public page
 * {@code /l/{slug}/privacy} shows it in the page language ({@code cs} falls back to {@code en}), or the default
 * template from the message bundles until a notice is saved. Every page links here through the layout footer
 * when the model carries {@code privacySlug}.
 */
@Controller
class PrivacyNoticeController {
    record NoticeBody(String en, String id) {}

    private static final int MAX_LENGTH = 50_000;

    private final TenantTx tenantTx;
    private final JdbcClient jdbc;
    private final LocationQuery locations;
    private final MessageSource messages;
    private final Clock clock;

    PrivacyNoticeController(TenantTx tenantTx, JdbcClient jdbc, LocationQuery locations, MessageSource messages, Clock clock) {
        this.tenantTx = tenantTx;
        this.jdbc = jdbc;
        this.locations = locations;
        this.messages = messages;
        this.clock = clock;
    }

    @PutMapping("/api/v1/admin/privacy-notice")
    @ResponseBody
    Map<String, Boolean> save(@RequestBody(required = false) NoticeBody body) {
        NoticeBody b = body == null ? new NoticeBody(null, null) : body;
        new FieldErrors().check(Text.lengthBetween(b.en(), 1, MAX_LENGTH), "en")
            .check(Text.lengthBetween(b.id(), 1, MAX_LENGTH), "id").throwIfAny();
        AuthUser admin = CurrentUser.require();
        UUID tenantId = admin.tenantIdOrNotFound();
        tenantTx.run(tenantId, () -> jdbc.sql("""
                insert into privacy_notice (tenant_id, text_en, text_id, updated_at, updated_by)
                values (:t, :en, :id, :at, :by)
                on conflict (tenant_id) do update set text_en = excluded.text_en, text_id = excluded.text_id,
                       updated_at = excluded.updated_at, updated_by = excluded.updated_by""")
            .param("t", tenantId).param("en", b.en().strip()).param("id", b.id().strip())
            .param("at", OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC)).param("by", admin.userId())
            .update());
        return Map.of("saved", true);
    }

    @GetMapping("/l/{slug}/privacy")
    String page(@PathVariable String slug, Model model) {
        LocationInfo location = locations.publicBySlug(slug).orElseThrow(ApiException::notFound);
        Locale locale = LocaleContextHolder.getLocale();
        Optional<String> saved = tenantTx.call(location.tenantId(), () -> jdbc.sql(
                "select case when :lang = 'id' then text_id else text_en end from privacy_notice where tenant_id = :t")
            .param("lang", locale.getLanguage()).param("t", location.tenantId()).query(String.class).optional());
        String text = saved.orElseGet(() -> messages.getMessage("privacy.default.body", null, locale));
        List<String> paragraphs = Arrays.stream(text.split("\\R\\s*\\R")).map(String::strip).filter(p -> !p.isEmpty()).toList();
        model.addAttribute("paragraphs", paragraphs);
        model.addAttribute("isDefault", saved.isEmpty());
        model.addAttribute("locationName", location.name());
        model.addAttribute("privacySlug", location.slug());
        return "privacy";
    }
}
