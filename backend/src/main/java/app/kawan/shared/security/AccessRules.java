package app.kawan.shared.security;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * Every path the application serves, with who may call it (capability matrix, wave1.md section 9). Anything not
 * listed here answers {@code 403 FORBIDDEN} (deny by default). A module adding an endpoint adds its rule here.
 *
 * <p>Refusals: no session on a non-public path gives {@code 401 UNAUTHENTICATED}; a role not listed gives
 * {@code 403 FORBIDDEN}; a STAFF/ADMIN/PLATFORM_ADMIN session without TOTP gives {@code 403 TOTP_ENROLMENT_REQUIRED};
 * PLATFORM_ADMIN on a rule marked {@code tenantData} (member, booking, wellbeing data) gives {@code 404 NOT_FOUND},
 * because tenant data of any tenant does not exist for it (REQ-PLT-001). Modules therefore never see a
 * PLATFORM_ADMIN on those paths; {@link AuthUser#tenantIdOrNotFound()} is the second line of defence.
 */
public final class AccessRules {

    public enum Access {
        /** Anyone, session or not. */
        PUBLIC,
        /** Any session, including one that still has to enrol TOTP (enrolment, logout). */
        ANY_SESSION,
        /** Any fully logged-in user. */
        ANY_ROLE,
        MEMBER,
        MEMBER_STAFF_ADMIN,
        STAFF_ADMIN,
        ADMIN,
        PLATFORM_ADMIN
    }

    public record Rule(HttpMethod method, String pattern, Access access, boolean tenantData, RequestMatcher matcher) {}

    private static final List<Rule> RULES = new ArrayList<>();

    private static void rule(HttpMethod method, String pattern, Access access) { add(method, pattern, access, false); }

    private static void tenantData(HttpMethod method, String pattern, Access access) { add(method, pattern, access, true); }

    private static void add(HttpMethod method, String pattern, Access access, boolean tenantData) {
        RequestMatcher m = method == null ? PathPatternRequestMatcher.withDefaults().matcher(pattern)
            : PathPatternRequestMatcher.withDefaults().matcher(method, pattern);
        RULES.add(new Rule(method, pattern, access, tenantData, m));
    }

    static {
        HttpMethod GET = HttpMethod.GET, POST = HttpMethod.POST, PUT = HttpMethod.PUT, DELETE = HttpMethod.DELETE;
        String api = "/api/v1";

        // ---------- public: pages, static resources, health, anonymous discreet channel ----------
        rule(GET, "/l/**", Access.PUBLIC);                    // crisis, referrals, privacy notice of a location
        rule(null, "/r/**", Access.PUBLIC);                   // discreet-channel QR page and HTML form posts
        rule(null, api + "/requests/**", Access.PUBLIC);      // discreet channel API (no session, no CSRF)
        rule(null, api + "/requests", Access.PUBLIC);
        rule(GET, "/css/**", Access.PUBLIC);
        rule(GET, "/js/**", Access.PUBLIC);
        rule(GET, "/img/**", Access.PUBLIC);
        rule(GET, "/favicon.ico", Access.PUBLIC);
        rule(GET, "/actuator/health", Access.PUBLIC);
        rule(GET, "/actuator/health/**", Access.PUBLIC);
        rule(null, "/error", Access.PUBLIC);

        // ---------- auth ----------
        rule(POST, api + "/auth/login", Access.PUBLIC);
        rule(POST, api + "/auth/invitations/accept", Access.PUBLIC);
        rule(POST, api + "/auth/password-reset", Access.PUBLIC);
        rule(POST, api + "/auth/password-reset/confirm", Access.PUBLIC);
        rule(POST, api + "/auth/totp/enrol", Access.ANY_SESSION);
        rule(POST, api + "/auth/totp/confirm", Access.ANY_SESSION);
        rule(POST, api + "/auth/logout", Access.ANY_SESSION);
        rule(GET, api + "/auth/me", Access.ANY_ROLE);

        // ---------- platform ----------
        rule(POST, api + "/platform/tenants", Access.PLATFORM_ADMIN);
        rule(GET, api + "/platform/incidents", Access.PLATFORM_ADMIN);

        // ---------- admin configuration (PLATFORM_ADMIN: 403) ----------
        rule(POST, api + "/admin/locations", Access.ADMIN);
        rule(PUT, api + "/admin/locations/*", Access.ADMIN);
        rule(POST, api + "/admin/locations/*/rotate-token", Access.ADMIN);
        rule(POST, api + "/admin/locations/*/crisis-lines", Access.ADMIN);
        rule(GET, api + "/admin/locations/*/crisis-lines", Access.ADMIN);
        rule(PUT, api + "/admin/crisis-lines/*", Access.ADMIN);
        rule(DELETE, api + "/admin/crisis-lines/*", Access.ADMIN);
        rule(POST, api + "/admin/locations/*/referrals", Access.ADMIN);
        rule(GET, api + "/admin/locations/*/referrals", Access.ADMIN);
        rule(PUT, api + "/admin/referrals/*", Access.ADMIN);
        rule(DELETE, api + "/admin/referrals/*", Access.ADMIN);
        rule(POST, api + "/admin/locations/*/resources", Access.ADMIN);
        rule(POST, api + "/admin/locations/*/wellbeing/enable", Access.ADMIN);
        rule(POST, api + "/admin/locations/*/wellbeing/disable", Access.ADMIN);
        rule(POST, api + "/admin/users", Access.ADMIN);
        rule(PUT, api + "/admin/users/*", Access.ADMIN);
        rule(POST, api + "/admin/users/*/training", Access.ADMIN);
        rule(POST, api + "/admin/users/*/totp-reset", Access.ADMIN);
        rule(PUT, api + "/admin/privacy-notice", Access.ADMIN);
        rule(POST, api + "/admin/plans", Access.ADMIN);
        rule(PUT, api + "/admin/plans/*", Access.ADMIN);

        // ---------- admin on tenant data (PLATFORM_ADMIN: 404) ----------
        tenantData(GET, api + "/admin/members/*/export", Access.ADMIN);
        tenantData(POST, api + "/admin/members/*/erase", Access.ADMIN);
        tenantData(POST, api + "/admin/imports", Access.ADMIN);
        tenantData(POST, api + "/admin/imports/*/confirm", Access.ADMIN);
        tenantData(GET, api + "/admin/wellbeing/stats", Access.ADMIN);

        // ---------- staff on tenant data (PLATFORM_ADMIN: 404) ----------
        tenantData(GET, api + "/staff/members", Access.STAFF_ADMIN);
        tenantData(POST, api + "/staff/members", Access.STAFF_ADMIN);
        tenantData(GET, api + "/staff/members/*", Access.STAFF_ADMIN);
        tenantData(PUT, api + "/staff/members/*", Access.STAFF_ADMIN);
        tenantData(POST, api + "/staff/members/*/deactivate", Access.STAFF_ADMIN);
        tenantData(GET, api + "/staff/members/*/memberships", Access.STAFF_ADMIN);
        tenantData(POST, api + "/staff/members/*/memberships", Access.STAFF_ADMIN);
        tenantData(POST, api + "/staff/memberships/*/cancel", Access.STAFF_ADMIN);
        tenantData(GET, api + "/staff/locations/*/presence", Access.STAFF_ADMIN);
        tenantData(GET, api + "/staff/wellbeing/queue", Access.STAFF_ADMIN);
        tenantData(GET, api + "/staff/wellbeing/requests/*", Access.STAFF_ADMIN);
        tenantData(POST, api + "/staff/wellbeing/requests/*/claim", Access.STAFF_ADMIN);
        tenantData(POST, api + "/staff/wellbeing/requests/*/replies", Access.STAFF_ADMIN);
        tenantData(POST, api + "/staff/wellbeing/requests/*/steps", Access.STAFF_ADMIN);
        tenantData(POST, api + "/staff/wellbeing/requests/*/close", Access.STAFF_ADMIN);
        tenantData(POST, api + "/staff/wellbeing/requests/*/acute-danger", Access.STAFF_ADMIN);

        // ---------- bookings and check-in ----------
        tenantData(POST, api + "/bookings", Access.MEMBER_STAFF_ADMIN);
        tenantData(GET, api + "/bookings/*", Access.MEMBER_STAFF_ADMIN);
        tenantData(POST, api + "/bookings/*/cancel", Access.MEMBER_STAFF_ADMIN);
        rule(POST, api + "/checkin/*", Access.MEMBER);
    }

    private AccessRules() {}

    public static List<Rule> rules() { return List.copyOf(RULES); }

    private static Rule match(HttpServletRequest request) {
        for (Rule r : RULES) if (r.matcher().matches(request)) return r;
        return null;
    }

    /** Whether the request is served without a session (public pages, discreet channel, login, health). */
    public static boolean isPublic(HttpServletRequest request) {
        Rule r = match(request);
        return r != null && r.access() == Access.PUBLIC;
    }

    /** Whether any rule declares the request (undeclared requests are always 403). */
    public static boolean isDeclared(HttpServletRequest request) { return match(request) != null; }

    /** Whether the request touches member, booking or wellbeing data (PLATFORM_ADMIN gets 404). */
    public static boolean isTenantData(HttpServletRequest request) {
        Rule r = match(request);
        return r != null && r.tenantData();
    }

    /** Anonymous discreet-channel paths: they ignore any session (REQ-WB-001). */
    public static boolean ignoresSession(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return path.startsWith("/r/") || path.equals("/api/v1/requests") || path.startsWith("/api/v1/requests/");
    }
}
