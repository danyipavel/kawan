package app.kawan.wellbeing;

import app.kawan.platform.api.LocationInfo;
import app.kawan.platform.api.LocationQuery;
import app.kawan.shared.error.ApiException;
import app.kawan.shared.error.ErrorCode;
import app.kawan.shared.error.SafeThrowables;
import app.kawan.shared.i18n.KawanLocaleResolver;
import app.kawan.shared.tenancy.TenantTx;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.ModelAndView;

/**
 * Public wellbeing pages, served without session and without JavaScript (plain form posts): the crisis page
 * ({@code /l/{slug}/crisis}), the referral page ({@code /l/{slug}/referrals}), the discreet-channel page and form
 * ({@code /r/{token}}), the confirmation, the status page ({@code /r/status}, code only in POST bodies) and every error
 * page of these flows.
 *
 * <p>13.1: every one of these pages, errors included, starts with the emergency number and the crisis-lines link as
 * its first interactive element ({@code crisisBar} in the shared layout), and has the footer with the source link
 * and, when the location is known, the privacy-notice link ({@code privacySlug}).
 */
@Controller
class WellbeingPagesController {
    private static final Logger log = LoggerFactory.getLogger(WellbeingPagesController.class);

    /** The crisis-first bar of the layout. Getters for the template. */
    public static final class CrisisBar {
        private final String emergencyNumber;
        private final String crisisHref;

        CrisisBar(String emergencyNumber, String crisisHref) {
            this.emergencyNumber = emergencyNumber;
            this.crisisHref = crisisHref;
        }

        public String getEmergencyNumber() { return emergencyNumber; }
        public String getTelHref() { return "tel:" + emergencyNumber.replaceAll("[^0-9+]", ""); }
        public String getCrisisHref() { return crisisHref; }
    }

    /** A referral entry as the public page shows it. */
    public record ReferralEntry(String name, String type, String languages, String costRange, String contact,
                                String licenceType, LocalDate verifiedOn, boolean stale) {}

    private final PublicRequests requests;
    private final LocationQuery locations;
    private final TenantTx tenantTx;
    private final JdbcClient jdbc;
    private final WbSupport support;

    WellbeingPagesController(PublicRequests requests, LocationQuery locations, TenantTx tenantTx, JdbcClient jdbc,
                             WbSupport support) {
        this.requests = requests;
        this.locations = locations;
        this.tenantTx = tenantTx;
        this.jdbc = jdbc;
        this.support = support;
    }

    // ---------- shared model ----------

    private ModelAndView page(String view, LocationInfo location, HttpStatus status) {
        ModelAndView mav = new ModelAndView(view);
        mav.setStatus(status);
        if (location != null) {
            mav.addObject("crisisBar", new CrisisBar(location.emergencyNumber(), PublicRequests.crisisPath(location)));
            mav.addObject("privacySlug", location.slug());
            mav.addObject("location", location);
            mav.addObject("crisis", requests.crisis(location));
            mav.addObject("crisisPath", PublicRequests.crisisPath(location));
            mav.addObject("referralsPath", PublicRequests.referralsPath(location));
        } else {
            // location unknown (unknown token or code): national emergency number and the help section of this page
            mav.addObject("crisisBar", new CrisisBar(CrisisLines.NATIONAL_FALLBACK, "#crisis-help"));
        }
        mav.addObject("nationalEmergencyNumber", CrisisLines.NATIONAL_FALLBACK);
        return mav;
    }

    private ModelAndView error(ErrorCode code, LocationInfo location, String discreetToken) {
        ModelAndView mav = page("wellbeing/error", location, code.status());
        mav.addObject("errorCode", code.name());
        mav.addObject("formPath", discreetToken == null || location == null ? null : "/r/" + discreetToken);
        return mav;
    }

    /** Runs a page action; expected refusals and unexpected failures both render the crisis-first error page. */
    private ModelAndView guarded(Supplier<LocationInfo> locationForErrors, String discreetToken, Supplier<ModelAndView> action) {
        try {
            return action.get();
        } catch (ApiException e) {
            return error(e.code(), safeLocation(locationForErrors), e.code() == ErrorCode.NOT_FOUND ? null : discreetToken);
        } catch (RuntimeException e) {
            log.error("Wellbeing page failure {}", SafeThrowables.describe(e));
            return error(ErrorCode.INTERNAL_ERROR, safeLocation(locationForErrors), null);
        }
    }

    private static LocationInfo safeLocation(Supplier<LocationInfo> s) {
        try {
            return s.get();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static void noStore(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    // ---------- crisis and referrals ----------

    @GetMapping("/l/{slug}/crisis")
    ModelAndView crisis(@PathVariable String slug, HttpServletResponse response) {
        return guarded(() -> null, null, () -> {
            LocationInfo location = locations.publicBySlug(slug).orElseThrow(ApiException::notFound);
            // public, non-personal page: let browsers keep it for offline use after one visit (REQ-WB-009)
            response.setHeader("Cache-Control", "public, max-age=3600, stale-if-error=2592000");
            return page("wellbeing/crisis", location, HttpStatus.OK);
        });
    }

    @GetMapping("/l/{slug}/referrals")
    ModelAndView referrals(@PathVariable String slug) {
        return guarded(() -> null, null, () -> {
            LocationInfo location = locations.publicBySlug(slug).orElseThrow(ApiException::notFound);
            LocalDate today = support.today(location.timeZone());
            List<ReferralEntry> entries = new ArrayList<>();
            for (var r : WellbeingAdminController.referralRows(location.tenantId(), location.id(), jdbc, tenantTx)) {
                entries.add(new ReferralEntry(r.name(), r.type(), String.join(", ", r.languages()), r.costRange(), r.contact(),
                    r.licenceType(), r.verifiedOn(), CrisisLines.stale(r.verifiedOn(), today)));
            }
            entries.sort(Comparator.comparing(ReferralEntry::stale).thenComparing(e -> e.name().toLowerCase()));
            ModelAndView mav = page("wellbeing/referrals", location, HttpStatus.OK);
            mav.addObject("entries", entries);
            return mav;
        });
    }

    // ---------- discreet channel ----------

    @GetMapping("/r/{token}")
    ModelAndView discreet(@PathVariable String token, HttpServletResponse response) {
        noStore(response);
        return guarded(() -> null, null, () -> {
            LocationInfo location = requests.locationByToken(token);
            ModelAndView mav = page("wellbeing/discreet", location, HttpStatus.OK);
            mav.addObject("enabled", requests.enabled(location));
            mav.addObject("formPath", "/r/" + token);
            mav.addObject("renderedAt", support.now().toEpochMilli());
            mav.addObject("responseWindowHours", location.responseWindowHours());
            return mav;
        });
    }

    @PostMapping("/r/{token}")
    ModelAndView submit(@PathVariable String token, @RequestParam(required = false) String message,
                        @RequestParam(required = false) String email, @RequestParam(required = false) String whatsapp,
                        @RequestParam(required = false) String consent, @RequestParam(required = false) String website,
                        @RequestParam(required = false) String renderedAt, HttpServletRequest request,
                        HttpServletResponse response) {
        noStore(response);
        return guarded(() -> requests.locationByToken(token), token, () -> {
            Long rendered;
            try {
                rendered = renderedAt == null ? null : Long.valueOf(renderedAt.strip());
            } catch (NumberFormatException e) {
                rendered = null;
            }
            var submitted = requests.submit(new PublicRequests.Submission(token, message, email, whatsapp,
                consent != null && !consent.isBlank(), website, rendered), request.getRemoteAddr(),
                KawanLocaleResolver.resolveLanguage(request));
            ModelAndView mav = page("wellbeing/confirmation", submitted.location(), HttpStatus.CREATED);
            mav.addObject("trackingCode", submitted.trackingCode());
            mav.addObject("responseWindowHours", submitted.location().responseWindowHours());
            return mav;
        });
    }

    // ---------- status by code (POST only) ----------

    @GetMapping("/r/status")
    ModelAndView statusForm(HttpServletResponse response) {
        noStore(response);
        return page("wellbeing/status-lookup", null, HttpStatus.OK);
    }

    @PostMapping("/r/status")
    ModelAndView status(@RequestParam(required = false) String trackingCode, HttpServletRequest request,
                        HttpServletResponse response) {
        noStore(response);
        return guarded(() -> null, null, () -> statusPage(trackingCode, request, null));
    }

    private ModelAndView statusPage(String trackingCode, HttpServletRequest request, String notice) {
        var status = requests.status(trackingCode, request.getRemoteAddr(), LocaleContextHolder.getLocale());
        ModelAndView mav = page("wellbeing/status", status.location(), HttpStatus.OK);
        mav.addObject("status", status.view());
        mav.addObject("canWrite", status.canWrite());
        mav.addObject("trackingCode", trackingCode.strip());
        mav.addObject("notice", notice);
        return mav;
    }

    @PostMapping("/r/follow-up")
    ModelAndView followUp(@RequestParam(required = false) String trackingCode, @RequestParam(required = false) String message,
                          HttpServletRequest request, HttpServletResponse response) {
        noStore(response);
        return guarded(() -> null, null, () -> {
            try {
                requests.followUp(trackingCode, message, request.getRemoteAddr());
            } catch (ApiException e) {
                if (e.code() != ErrorCode.INVALID_MESSAGE && e.code() != ErrorCode.INVALID_TRANSITION) throw e;
                // the code is valid: show the person's own status page (with its crisis lines) and what went wrong
                ModelAndView mav = statusPage(trackingCode, request, "wb.error." + e.code().name() + ".text");
                mav.setStatus(e.code().status());
                return mav;
            }
            return statusPage(trackingCode, request, "wb.status.followUpSent");
        });
    }

    @PostMapping("/r/withdraw")
    ModelAndView withdraw(@RequestParam(required = false) String trackingCode, HttpServletRequest request,
                          HttpServletResponse response) {
        noStore(response);
        return guarded(() -> null, null, () -> {
            LocationInfo location = requests.withdraw(trackingCode, request.getRemoteAddr());
            return page("wellbeing/withdrawn", location, HttpStatus.OK);
        });
    }
}
