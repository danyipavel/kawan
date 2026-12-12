package app.kawan.wellbeing;

import app.kawan.shared.i18n.KawanLocaleResolver;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Anonymous discreet-channel JSON API (contract "Wellbeing - public"). No session, no CSRF, no IP stored or logged.
 * The tracking code travels only in POST bodies; responses carry {@code Cache-Control: no-store}.
 */
@RestController
class RequestsApiController {
    record ContactBody(String email, String whatsapp) {}

    record SubmitBody(String discreetToken, String message, ContactBody contact, Boolean consent, String website, Long renderedAt) {}

    record CodeBody(String trackingCode) {}

    record FollowUpBody(String trackingCode, String message) {}

    private final PublicRequests requests;

    RequestsApiController(PublicRequests requests) {
        this.requests = requests;
    }

    private static void noStore(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    @PostMapping("/api/v1/requests")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, String> submit(@RequestBody(required = false) SubmitBody body, HttpServletRequest request,
                               HttpServletResponse response) {
        noStore(response);
        SubmitBody b = body == null ? new SubmitBody(null, null, null, null, null, null) : body;
        ContactBody c = b.contact() == null ? new ContactBody(null, null) : b.contact();
        var submitted = requests.submit(new PublicRequests.Submission(b.discreetToken(), b.message(), c.email(), c.whatsapp(),
            Boolean.TRUE.equals(b.consent()), b.website(), b.renderedAt()), request.getRemoteAddr(),
            KawanLocaleResolver.resolveLanguage(request));
        return Map.of("trackingCode", submitted.trackingCode());
    }

    @PostMapping("/api/v1/requests/status")
    PublicRequests.StatusView status(@RequestBody(required = false) CodeBody body, HttpServletRequest request,
                                     HttpServletResponse response) {
        noStore(response);
        return requests.status(body == null ? null : body.trackingCode(), request.getRemoteAddr(),
            LocaleContextHolder.getLocale()).view();
    }

    @PostMapping("/api/v1/requests/follow-up")
    @ResponseStatus(HttpStatus.CREATED)
    void followUp(@RequestBody(required = false) FollowUpBody body, HttpServletRequest request, HttpServletResponse response) {
        noStore(response);
        FollowUpBody b = body == null ? new FollowUpBody(null, null) : body;
        requests.followUp(b.trackingCode(), b.message(), request.getRemoteAddr());
    }

    @PostMapping("/api/v1/requests/withdraw")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void withdraw(@RequestBody(required = false) CodeBody body, HttpServletRequest request, HttpServletResponse response) {
        noStore(response);
        requests.withdraw(body == null ? null : body.trackingCode(), request.getRemoteAddr());
    }
}
