package app.kawan.support;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Builds test data through the public API only, so fixtures exercise the same paths as users.
 * Each test gets its own tenant; names and emails are unique per call.
 */
public class World {
    public static final String PLATFORM_ADMIN_EMAIL = "platform@kawan.test";
    public static final String PASSWORD = "correct horse battery staple 42";
    private static final AtomicInteger SEQ = new AtomicInteger();
    private static String platformTotpSecret;

    private final MockMvc mvc;
    private final MutableClock clock;
    private final RecordingMailer mail;

    public World(MockMvc mvc, MutableClock clock, RecordingMailer mail) {
        this.mvc = mvc; this.clock = clock; this.mail = mail;
    }

    public static String unique(String prefix) { return prefix + "-" + SEQ.incrementAndGet() + "-" + UUID.randomUUID().toString().substring(0, 6); }

    public Api api() { return new Api(mvc); }

    // ---------- users ----------

    /** Logs a staff/admin/platform user in, enrolling TOTP on first login. Returns the authenticated api and the TOTP secret. */
    public record Login(Api api, String totpSecret) {}

    public Login loginWith2fa(String email, String password, String knownSecret) {
        Api api = api();
        if (knownSecret == null) {
            api.post("/api/v1/auth/login", Map.of("email", email, "password", password)).expect(200);
            String secret = api.post("/api/v1/auth/totp/enrol").expect(200).str("$.secret");
            api.post("/api/v1/auth/totp/confirm", Map.of("code", Totp.code(secret, clock.instant()))).expect(200);
            return new Login(api, secret);
        }
        clock.advance(Duration.ofSeconds(31)); // never reuse a TOTP code
        api.post("/api/v1/auth/login", Map.of("email", email, "password", password,
            "totp", Totp.code(knownSecret, clock.instant()))).expect(200);
        return new Login(api, knownSecret);
    }

    public synchronized Api platformAdmin() {
        Login l = loginWith2fa(PLATFORM_ADMIN_EMAIL, PASSWORD, platformTotpSecret);
        platformTotpSecret = l.totpSecret();
        return l.api();
    }

    /** Accepts the latest invitation mailed to the address and sets the standard password. */
    public void acceptInvitation(String email) {
        api().post("/api/v1/auth/invitations/accept", Map.of("token", mail.latestToken(email), "password", PASSWORD)).expect(204);
    }

    // ---------- tenants and locations ----------

    public static final class Tenant {
        public String tenantId, adminEmail, adminUserId, adminTotpSecret;
        public Api admin;
        public String locationId, slug, checkinToken, discreetToken;
    }

    /** Creates a tenant with a logged-in admin (2FA enrolled) and one location in Asia/Makassar, open 08:00–20:00 Mon–Sat. */
    public Tenant tenant() {
        Tenant t = new Tenant();
        t.adminEmail = unique("admin") + "@coworking.test";
        var res = platformAdmin().post("/api/v1/platform/tenants", Map.of(
            "name", unique("Coworking"), "country", "ID", "adminEmail", t.adminEmail, "adminName", "Ayu Admin")).expect(201);
        t.tenantId = res.str("$.tenantId");
        t.adminUserId = res.str("$.adminUserId");
        acceptInvitation(t.adminEmail);
        Login l = loginWith2fa(t.adminEmail, PASSWORD, null);
        t.admin = l.api();
        t.adminTotpSecret = l.totpSecret();
        var loc = location(t, unique("loc"));
        t.locationId = loc.str("$.id");
        t.slug = loc.str("$.slug");
        t.checkinToken = loc.str("$.checkinToken");
        t.discreetToken = loc.str("$.discreetToken");
        return t;
    }

    public Api.Res location(Tenant t, String slug) {
        return t.admin.post("/api/v1/admin/locations", locationBody(slug)).expect(201);
    }

    public static Map<String, Object> locationBody(String slug) {
        Map<String, Object> day = Map.of("open", "08:00", "close", "20:00");
        return Map.of("name", "Canggu", "slug", slug, "address", "Jl. Batu Mejan 1, Canggu", "timeZone", "Asia/Makassar",
            "emergencyNumber", "112", "responseWindowHours", 24,
            "openingHours", Map.of("MONDAY", day, "TUESDAY", day, "WEDNESDAY", day, "THURSDAY", day, "FRIDAY", day, "SATURDAY", day));
    }

    /** Creates a staff or admin user at the tenant's location, logged in with 2FA. */
    public static final class Staff {
        public String userId, email, totpSecret;
        public Api api;
    }

    public Staff staff(Tenant t, String role, List<String> locationIds) {
        Staff s = new Staff();
        s.email = unique(role.toLowerCase()) + "@coworking.test";
        s.userId = t.admin.post("/api/v1/admin/users", Map.of("email", s.email, "fullName", "Made Staff",
            "role", role, "locationIds", locationIds)).expect(201).str("$.userId");
        acceptInvitation(s.email);
        Login l = loginWith2fa(s.email, PASSWORD, null);
        s.api = l.api();
        s.totpSecret = l.totpSecret();
        return s;
    }

    public Staff staff(Tenant t) { return staff(t, "STAFF", List.of(t.locationId)); }

    /** Records protocol training for a user. The recorder must be a different admin. */
    public void train(Api recorder, String userId) {
        recorder.post("/api/v1/admin/users/" + userId + "/training", Map.of(
            "trainedOn", clock.instant().atZone(java.time.ZoneId.of("Asia/Makassar")).toLocalDate().toString(),
            "trainer", "Dr. Trainer", "quizPassed", true)).expect(201);
    }

    /** Fully ready wellbeing channel: crisis line, trained second admin, trained staff, channel enabled. */
    public static final class Wellbeing {
        public Tenant tenant;
        public Staff trainedStaff, trainedAdmin;
    }

    public Wellbeing wellbeing() {
        Tenant t = tenant();
        Wellbeing w = new Wellbeing();
        w.tenant = t;
        t.admin.post("/api/v1/admin/locations/" + t.locationId + "/crisis-lines", Map.of(
            "name", "Into The Light Indonesia", "contact", "https://www.intothelightid.org", "languages", List.of("id", "en"),
            "hours", "24/7", "verifiedOn", "2026-12-01", "active", true)).expect(201);
        w.trainedAdmin = staff(t, "ADMIN", List.of(t.locationId));
        train(t.admin, w.trainedAdmin.userId);
        train(w.trainedAdmin.api, t.adminUserId);
        w.trainedStaff = staff(t);
        train(t.admin, w.trainedStaff.userId);
        t.admin.post("/api/v1/admin/locations/" + t.locationId + "/wellbeing/enable").expect(204);
        return w;
    }

    /** Submits a discreet request as an anonymous visitor and returns the tracking code. */
    public String submitRequest(Tenant t, String message) {
        long renderedAt = clock.millis() - 10_000;
        return api().from("203.0.113." + (SEQ.incrementAndGet() % 250 + 1)).post("/api/v1/requests", Map.of(
            "discreetToken", t.discreetToken, "message", message, "consent", false, "website", "", "renderedAt", renderedAt))
            .expect(201).str("$.trackingCode");
    }

    // ---------- members, plans, resources ----------

    public static final class Member {
        public String id, email;
        public Api api;
    }

    public Member member(Tenant t) {
        Member m = new Member();
        m.email = unique("member") + "@nomad.test";
        m.id = t.admin.post("/api/v1/staff/members", Map.of("fullName", "Nomad " + m.email.substring(7, 12), "email", m.email,
            "adultConfirmed", true)).expect(201).str("$.id");
        acceptInvitation(m.email);
        m.api = api();
        m.api.post("/api/v1/auth/login", Map.of("email", m.email, "password", PASSWORD)).expect(200);
        return m;
    }

    public String plan(Tenant t, String accessType, String period, long priceMinor, String credits) {
        return t.admin.post("/api/v1/admin/plans", Map.of("name", unique("Plan"), "priceMinor", priceMinor, "currency", "IDR",
            "period", period, "creditsPerPeriod", credits, "accessType", accessType)).expect(201).str("$.id");
    }

    public String flexMonthly(Tenant t, String credits) { return plan(t, "FLEX_DESK", "MONTH", 2_500_000, credits); }

    public String membership(Tenant t, String memberId, String planId, String startDate) {
        return t.admin.post("/api/v1/staff/members/" + memberId + "/memberships", Map.of("planId", planId, "startDate", startDate))
            .expect(201).str("$.id");
    }

    public String room(Tenant t, long hourlyPriceMinor, String creditsPerHour) {
        return t.admin.post("/api/v1/admin/locations/" + t.locationId + "/resources", Map.of("name", unique("Room"),
            "kind", "MEETING_ROOM", "capacity", 6, "hourlyPriceMinor", hourlyPriceMinor, "currency", "IDR",
            "creditsPerHour", creditsPerHour)).expect(201).str("$.id");
    }

    /** Today's date in the location zone (Asia/Makassar) by the test clock. */
    public String today() { return clock.instant().atZone(java.time.ZoneId.of("Asia/Makassar")).toLocalDate().toString(); }
    public String inDays(int days) { return clock.instant().atZone(java.time.ZoneId.of("Asia/Makassar")).toLocalDate().plusDays(days).toString(); }
}
