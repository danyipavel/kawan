package app.kawan.validation.platform;

import static app.kawan.validation.platform.PlatformChecks.assertError;
import static app.kawan.validation.platform.PlatformChecks.freshIp;
import static app.kawan.validation.platform.PlatformChecks.problemWithoutCorrelationId;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import app.kawan.support.Api;
import app.kawan.support.IntegrationTest;
import app.kawan.support.Totp;
import app.kawan.support.World;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * REQ-PLT-002 Staff and admin login with mandatory 2FA.
 *
 * <p>Assumptions: a recovery code is accepted in the {@code totp} field of {@code POST /auth/login}
 * (the contract has no separate field). The lock lasts while {@code now < 5th failure + 15 min}, and the
 * failure window counts failures with {@code now < failure + 15 min} (wave1.md section 1 "within" rule).
 * Session idle/absolute limits are measured with the injectable clock.
 */
class AuthValidationTest extends IntegrationTest {

    @Autowired Environment env;

    private static final String LOGIN = "/api/v1/auth/login";

    private Api.Res login(Api api, String email, String password, String totp) {
        return api.post(LOGIN, totp == null ? Map.of("email", email, "password", password)
            : Map.of("email", email, "password", password, "totp", totp));
    }

    /** A fresh TOTP code for the secret that was never used before (moves the clock to the next 30 s step). */
    private String freshCode(String secret) {
        clock.advance(Duration.ofSeconds(31));
        return Totp.code(secret, clock.instant());
    }

    private static String wrongCode(String code) {
        StringBuilder sb = new StringBuilder();
        for (char c : code.toCharArray()) sb.append((char) ('0' + (c - '0' + 5) % 10));
        return sb.toString();
    }

    /** Creates a STAFF user and accepts the invitation, without logging in (so TOTP is not enrolled). */
    private String invitedStaff(World.Tenant t) {
        String email = World.unique("staff") + "@coworking.test";
        t.admin.post("/api/v1/admin/users", Map.of("email", email, "fullName", "Made Staff", "role", "STAFF",
            "locationIds", List.of(t.locationId))).expect(201);
        world.acceptInvitation(email);
        return email;
    }

    // ---------- password policy ----------

    @Test
    @DisplayName("REQ-PLT-002: a password of 11 characters is refused with 422 VALIDATION_FAILED naming the password field")
    void passwordShorterThan12IsRefused() {
        World.Tenant t = world.tenant();
        String email = World.unique("staff") + "@coworking.test";
        t.admin.post("/api/v1/admin/users", Map.of("email", email, "fullName", "Made Staff", "role", "STAFF",
            "locationIds", List.of(t.locationId))).expect(201);
        String token = mail.latestToken(email);

        Api.Res res = anonymous().post("/api/v1/auth/invitations/accept", Map.of("token", token, "password", "Qx7#vRm2!xZ"));

        assertError(res, 422, "VALIDATION_FAILED");
        List<String> fields = res.json("$.fields");
        assertThat(fields).contains("password");
    }

    @Test
    @DisplayName("REQ-PLT-002: a password of exactly 12 characters not on the breached list is accepted")
    void passwordOf12IsAccepted() {
        World.Tenant t = world.tenant();
        String email = World.unique("staff") + "@coworking.test";
        t.admin.post("/api/v1/admin/users", Map.of("email", email, "fullName", "Made Staff", "role", "STAFF",
            "locationIds", List.of(t.locationId))).expect(201);
        String token = mail.latestToken(email);

        Api.Res res = anonymous().post("/api/v1/auth/invitations/accept", Map.of("token", token, "password", "Qx7#vRm2!xZp"));

        assertThat(res.status()).isEqualTo(204);
        assertThat(login(world.api().from(freshIp()), email, "Qx7#vRm2!xZp", null).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("REQ-PLT-002: a password on the shipped breached-password list is refused with 422 VALIDATION_FAILED")
    void breachedPasswordIsRefused() {
        // ASSUMPTION: "password1234" (12 characters, among the most common breached passwords) is on the list.
        World.Tenant t = world.tenant();
        String email = World.unique("staff") + "@coworking.test";
        t.admin.post("/api/v1/admin/users", Map.of("email", email, "fullName", "Made Staff", "role", "STAFF",
            "locationIds", List.of(t.locationId))).expect(201);
        String token = mail.latestToken(email);

        Api.Res res = anonymous().post("/api/v1/auth/invitations/accept", Map.of("token", token, "password", "password1234"));

        assertError(res, 422, "VALIDATION_FAILED");
        List<String> fields = res.json("$.fields");
        assertThat(fields).contains("password");
    }

    // ---------- TOTP enrolment ----------

    @Test
    @DisplayName("REQ-PLT-002: staff without enrolled TOTP gets 403 TOTP_ENROLMENT_REQUIRED on every endpoint except enrolment")
    void enrolmentRequiredBeforeAnythingElse() {
        World.Tenant t = world.tenant();
        String email = invitedStaff(t);
        Api api = world.api().from(freshIp());

        Api.Res res = login(api, email, World.PASSWORD, null);
        assertThat(res.status()).isEqualTo(200);
        assertThat(res.<Boolean>json("$.totpEnrolled")).isFalse();

        assertError(api.get("/api/v1/auth/me"), 403, "TOTP_ENROLMENT_REQUIRED");
        assertError(api.get("/api/v1/staff/members?q="), 403, "TOTP_ENROLMENT_REQUIRED");
        assertError(api.get("/api/v1/staff/locations/" + t.locationId + "/presence"), 403, "TOTP_ENROLMENT_REQUIRED");
        assertError(api.get("/api/v1/staff/wellbeing/queue"), 403, "TOTP_ENROLMENT_REQUIRED");

        String secret = api.post("/api/v1/auth/totp/enrol").expect(200).str("$.secret");
        assertThat(secret).matches("[A-Z2-7]+=*");
        api.post("/api/v1/auth/totp/confirm", Map.of("code", Totp.code(secret, clock.instant()))).expect(200);
        assertThat(api.get("/api/v1/auth/me").status()).isEqualTo(200);
    }

    @Test
    @DisplayName("REQ-PLT-002: an admin without enrolled TOTP gets 403 TOTP_ENROLMENT_REQUIRED on admin endpoints")
    void adminEnrolmentRequired() {
        World.Tenant t = world.tenant();
        String email = World.unique("admin") + "@coworking.test";
        t.admin.post("/api/v1/admin/users", Map.of("email", email, "fullName", "Ayu Admin", "role", "ADMIN",
            "locationIds", List.of(t.locationId))).expect(201);
        world.acceptInvitation(email);
        Api api = world.api().from(freshIp());
        login(api, email, World.PASSWORD, null).expect(200);

        assertError(api.post("/api/v1/admin/plans", Map.of("name", "Flex", "priceMinor", 100, "currency", "IDR",
            "period", "MONTH", "creditsPerPeriod", "1.00", "accessType", "FLEX_DESK")), 403, "TOTP_ENROLMENT_REQUIRED");
    }

    @Test
    @DisplayName("REQ-PLT-002: TOTP confirmation shows exactly 10 distinct recovery codes")
    void tenRecoveryCodes() {
        World.Tenant t = world.tenant();
        String email = invitedStaff(t);
        Api api = world.api().from(freshIp());
        login(api, email, World.PASSWORD, null).expect(200);
        String secret = api.post("/api/v1/auth/totp/enrol").expect(200).str("$.secret");

        Api.Res res = api.post("/api/v1/auth/totp/confirm", Map.of("code", Totp.code(secret, clock.instant())));

        assertThat(res.status()).isEqualTo(200);
        List<String> codes = res.json("$.recoveryCodes");
        assertThat(codes).hasSize(10).doesNotHaveDuplicates().allSatisfy(c -> assertThat(c).isNotBlank());
    }

    @Test
    @DisplayName("REQ-PLT-002: recovery codes are shown once only (never returned again after confirmation)")
    void recoveryCodesShownOnce() {
        World.Tenant t = world.tenant();
        String email = invitedStaff(t);
        Api api = world.api().from(freshIp());
        login(api, email, World.PASSWORD, null).expect(200);
        String secret = api.post("/api/v1/auth/totp/enrol").expect(200).str("$.secret");
        List<String> codes = api.post("/api/v1/auth/totp/confirm", Map.of("code", Totp.code(secret, clock.instant())))
            .expect(200).json("$.recoveryCodes");

        // The exact refusal status is not specified; what matters is that no earlier code is ever shown again.
        Api.Res again = api.post("/api/v1/auth/totp/confirm", Map.of("code", freshCode(secret)));
        Api.Res reEnrol = api.post("/api/v1/auth/totp/enrol");
        for (String c : codes) {
            assertThat(again.body()).doesNotContain(c);
            assertThat(reEnrol.body()).doesNotContain(c);
        }
        assertThat(again.status()).isBetween(400, 499);
    }

    @Test
    @DisplayName("REQ-PLT-002: a recovery code logs in once; reusing it answers 401 INVALID_CREDENTIALS")
    void recoveryCodesAreSingleUse() {
        World.Tenant t = world.tenant();
        String email = invitedStaff(t);
        Api api = world.api().from(freshIp());
        login(api, email, World.PASSWORD, null).expect(200);
        String secret = api.post("/api/v1/auth/totp/enrol").expect(200).str("$.secret");
        List<String> codes = api.post("/api/v1/auth/totp/confirm", Map.of("code", Totp.code(secret, clock.instant())))
            .expect(200).json("$.recoveryCodes");

        assertThat(login(world.api().from(freshIp()), email, World.PASSWORD, codes.get(0)).status()).isEqualTo(200);

        Api second = world.api().from(freshIp());
        assertError(login(second, email, World.PASSWORD, codes.get(0)), 401, "INVALID_CREDENTIALS");
        assertError(second.get("/api/v1/auth/me"), 401, "UNAUTHENTICATED");
    }

    // ---------- second factor at login ----------

    @Test
    @DisplayName("REQ-PLT-002: enrolled staff with correct password and wrong TOTP gets 401 INVALID_CREDENTIALS and no session")
    void wrongTotpIsRefused() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        Api api = world.api().from(freshIp());

        Api.Res res = login(api, s.email, World.PASSWORD, wrongCode(freshCode(s.totpSecret)));

        assertError(res, 401, "INVALID_CREDENTIALS");
        assertError(api.get("/api/v1/auth/me"), 401, "UNAUTHENTICATED");
    }

    @Test
    @DisplayName("REQ-PLT-002: an already used TOTP code is refused with 401 INVALID_CREDENTIALS and no session")
    void reusedTotpIsRefused() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        String code = freshCode(s.totpSecret);
        assertThat(login(world.api().from(freshIp()), s.email, World.PASSWORD, code).status()).isEqualTo(200);

        Api api = world.api().from(freshIp());
        Api.Res res = login(api, s.email, World.PASSWORD, code); // same instant, same code

        assertError(res, 401, "INVALID_CREDENTIALS");
        assertError(api.get("/api/v1/auth/me"), 401, "UNAUTHENTICATED");
    }

    @Test
    @DisplayName("REQ-PLT-002: enrolled staff with correct password and correct fresh TOTP logs in with 200")
    void correctTotpLogsIn() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        Api api = world.api().from(freshIp());

        Api.Res res = login(api, s.email, World.PASSWORD, freshCode(s.totpSecret));

        assertThat(res.status()).isEqualTo(200);
        assertThat(res.str("$.userId")).isEqualTo(s.userId);
        assertThat(res.str("$.role")).isEqualTo("STAFF");
        assertThat(res.<Boolean>json("$.totpEnrolled")).isTrue();
        assertThat(api.get("/api/v1/auth/me").status()).isEqualTo(200);
    }

    @Test
    @DisplayName("REQ-PLT-002: login with an unknown email answers exactly like a wrong password (401 INVALID_CREDENTIALS)")
    void unknownEmailIdenticalToWrongPassword() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);

        Api.Res wrongPassword = login(world.api().from(freshIp()), s.email, "wrong password but long enough", null);
        Api.Res unknown = login(world.api().from(freshIp()), World.unique("nobody") + "@coworking.test",
            "wrong password but long enough", null);

        assertError(wrongPassword, 401, "INVALID_CREDENTIALS");
        assertError(unknown, 401, "INVALID_CREDENTIALS");
        assertThat(unknown.contentType()).isEqualTo(wrongPassword.contentType());
        assertThat(problemWithoutCorrelationId(unknown)).isEqualTo(problemWithoutCorrelationId(wrongPassword));
    }

    // ---------- lockout ----------

    @Test
    @DisplayName("REQ-PLT-002: after 4 failed logins within 15 minutes a correct login still succeeds")
    void fourFailuresDoNotLock() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        Api api = world.api().from(freshIp());
        for (int i = 0; i < 4; i++) assertError(login(api, s.email, "wrong password number " + i, null), 401, "INVALID_CREDENTIALS");

        assertThat(login(api, s.email, World.PASSWORD, freshCode(s.totpSecret)).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("REQ-PLT-002: after the 5th failed login within 15 minutes even a correct login answers 423 ACCOUNT_LOCKED")
    void fiveFailuresLock() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        Api api = world.api().from(freshIp());
        for (int i = 0; i < 4; i++) assertError(login(api, s.email, "wrong password number " + i, null), 401, "INVALID_CREDENTIALS");
        assertError(login(api, s.email, "wrong password number 5", null), 401, "INVALID_CREDENTIALS");

        Api.Res res = login(api, s.email, World.PASSWORD, freshCode(s.totpSecret));

        assertError(res, 423, "ACCOUNT_LOCKED");
        assertError(api.get("/api/v1/auth/me"), 401, "UNAUTHENTICATED");
    }

    @Test
    @DisplayName("REQ-PLT-002: a locked account still answers 423 ACCOUNT_LOCKED 15 minutes minus 1 second after the 5th failure")
    void lockHoldsUntilJustBefore15Minutes() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        Api api = world.api().from(freshIp());
        for (int i = 0; i < 5; i++) login(api, s.email, "wrong password number " + i, null);
        Instant fifth = clock.instant();

        clock.set(fifth.plus(Duration.ofMinutes(15)).minusSeconds(1));
        assertError(login(world.api().from(freshIp()), s.email, World.PASSWORD, Totp.code(s.totpSecret, clock.instant())),
            423, "ACCOUNT_LOCKED");
    }

    @Test
    @DisplayName("REQ-PLT-002: a locked account can log in again exactly 15 minutes after the 5th failure")
    void lockEndsAfter15Minutes() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        Api api = world.api().from(freshIp());
        for (int i = 0; i < 5; i++) login(api, s.email, "wrong password number " + i, null);
        Instant fifth = clock.instant();

        clock.set(fifth.plus(Duration.ofMinutes(15)));
        assertThat(login(world.api().from(freshIp()), s.email, World.PASSWORD, Totp.code(s.totpSecret, clock.instant())).status())
            .isEqualTo(200);
    }

    @Test
    @DisplayName("REQ-PLT-002: 5 failures spread over 15 minutes minus 1 second lock the account (423 ACCOUNT_LOCKED)")
    void fiveFailuresJustInsideWindowLock() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        Api api = world.api().from(freshIp());
        Instant first = clock.instant();
        login(api, s.email, "wrong password number 0", null);
        clock.set(first.plus(Duration.ofMinutes(15)).minusSeconds(1));
        for (int i = 1; i < 5; i++) login(api, s.email, "wrong password number " + i, null);

        assertError(login(api, s.email, World.PASSWORD, Totp.code(s.totpSecret, clock.instant())), 423, "ACCOUNT_LOCKED");
    }

    @Test
    @DisplayName("REQ-PLT-002: 5 failures spread over exactly 15 minutes do not lock (the first is outside the window)")
    void fiveFailuresOutsideWindowDoNotLock() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        Api api = world.api().from(freshIp());
        Instant first = clock.instant();
        login(api, s.email, "wrong password number 0", null);
        clock.set(first.plus(Duration.ofMinutes(15)));
        for (int i = 1; i < 5; i++) login(api, s.email, "wrong password number " + i, null);

        assertThat(login(api, s.email, World.PASSWORD, Totp.code(s.totpSecret, clock.instant())).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("REQ-PLT-002: an unknown email is locked after 5 failures exactly like a real account (423 ACCOUNT_LOCKED, identical body)")
    void unknownEmailIsLockedLikeRealAccount() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        String unknown = World.unique("ghost") + "@coworking.test";
        Api a = world.api().from(freshIp());
        Api b = world.api().from(freshIp());
        for (int i = 0; i < 5; i++) {
            Api.Res real = login(a, s.email, "wrong password number " + i, null);
            Api.Res ghost = login(b, unknown, "wrong password number " + i, null);
            assertThat(problemWithoutCorrelationId(ghost)).isEqualTo(problemWithoutCorrelationId(real));
            assertThat(ghost.status()).isEqualTo(real.status());
        }

        Api.Res realLocked = login(a, s.email, "wrong password number 6", null);
        Api.Res ghostLocked = login(b, unknown, "wrong password number 6", null);

        assertError(ghostLocked, 423, "ACCOUNT_LOCKED");
        assertError(realLocked, 423, "ACCOUNT_LOCKED");
        assertThat(problemWithoutCorrelationId(ghostLocked)).isEqualTo(problemWithoutCorrelationId(realLocked));
    }

    // ---------- throttling ----------

    @Test
    @DisplayName("REQ-PLT-002: 20 login attempts from one client within 1 minute pass; the 21st answers 429 RATE_LIMITED")
    void twentyFirstAttemptIsRateLimited() {
        Api api = world.api().from(freshIp());
        for (int i = 0; i < 20; i++) {
            assertError(login(api, World.unique("probe") + "@coworking.test", "wrong password but long", null), 401, "INVALID_CREDENTIALS");
        }
        clock.advance(Duration.ofSeconds(59));

        assertError(login(api, World.unique("probe") + "@coworking.test", "wrong password but long", null), 429, "RATE_LIMITED");
    }

    @Test
    @DisplayName("REQ-PLT-002: login throttling is per client; another client is not limited at the same time")
    void rateLimitIsPerClient() {
        Api api = world.api().from(freshIp());
        for (int i = 0; i < 21; i++) login(api, World.unique("probe") + "@coworking.test", "wrong password but long", null);

        assertError(login(world.api().from(freshIp()), World.unique("probe") + "@coworking.test", "wrong password but long", null),
            401, "INVALID_CREDENTIALS");
    }

    @Test
    @DisplayName("REQ-PLT-002: 1 minute after 20 attempts the client may try again (401, not 429)")
    void rateLimitWindowIsOneMinute() {
        Api api = world.api().from(freshIp());
        for (int i = 0; i < 20; i++) login(api, World.unique("probe") + "@coworking.test", "wrong password but long", null);
        clock.advance(Duration.ofMinutes(1));

        assertError(login(api, World.unique("probe") + "@coworking.test", "wrong password but long", null), 401, "INVALID_CREDENTIALS");
    }

    // ---------- session ----------

    @Test
    @DisplayName("REQ-PLT-002: a successful login issues a new session ID")
    void loginRenewsSessionId() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        Api api = world.api().from(freshIp());
        api.get("/api/v1/auth/me"); // anonymous request on the pre-login session
        String before = api.session().getId();

        login(api, s.email, World.PASSWORD, freshCode(s.totpSecret)).expect(200);

        assertThat(api.session().getId()).isNotEqualTo(before);
    }

    @Test
    @DisplayName("REQ-PLT-002: the session cookie KAWAN_SESSION is Secure, HttpOnly and SameSite=Lax")
    void sessionCookieFlags() throws Exception {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        String body = "{\"email\":\"" + s.email + "\",\"password\":\"" + World.PASSWORD + "\",\"totp\":\"" + freshCode(s.totpSecret) + "\"}";
        String ip = freshIp();
        MockHttpServletResponse response = mvc.perform(MockMvcRequestBuilders.post(LOGIN).secure(true).with(csrf())
            .with(r -> { r.setRemoteAddr(ip); return r; })
            .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);

        Cookie cookie = response.getCookie("KAWAN_SESSION");
        if (cookie != null) {
            assertThat(cookie.getSecure()).isTrue();
            assertThat(cookie.isHttpOnly()).isTrue();
            assertThat(cookie.getAttribute("SameSite")).isEqualToIgnoringCase("Lax");
        } else {
            // MockMvc has no servlet container: a container-managed session cookie is not written to the mock
            // response. Closest black-box check: the cookie configuration the container will apply.
            assertThat(env.getProperty("server.servlet.session.cookie.name")).isEqualTo("KAWAN_SESSION");
            assertThat(env.getProperty("server.servlet.session.cookie.secure")).isEqualTo("true");
            assertThat(env.getProperty("server.servlet.session.cookie.http-only", "true")).isEqualTo("true");
            assertThat(env.getProperty("server.servlet.session.cookie.same-site")).isEqualToIgnoringCase("lax");
        }
    }

    @Test
    @DisplayName("REQ-PLT-002: a session idle for exactly 30 minutes is still valid")
    void idleExactly30MinutesIsValid() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);

        clock.advance(Duration.ofMinutes(30));

        assertThat(s.api.get("/api/v1/auth/me").status()).isEqualTo(200);
    }

    @Test
    @DisplayName("REQ-PLT-002: a session idle for 30 minutes and 1 second answers 401 SESSION_EXPIRED")
    void idleOver30MinutesExpires() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        clock.advance(Duration.ofMinutes(10));
        s.api.get("/api/v1/auth/me").expect(200); // activity resets the idle timer

        clock.advance(Duration.ofMinutes(30).plusSeconds(1));

        assertError(s.api.get("/api/v1/auth/me"), 401, "SESSION_EXPIRED");
    }

    @Test
    @DisplayName("REQ-PLT-002: an active session is valid at exactly 12 hours and answers 401 SESSION_EXPIRED 1 second later")
    void absoluteLifetime12Hours() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        Instant start = clock.instant();
        for (int i = 0; i < 29; i++) {
            clock.advance(Duration.ofMinutes(24));
            s.api.get("/api/v1/auth/me").expect(200);
        }
        clock.set(start.plus(Duration.ofHours(12)));
        assertThat(s.api.get("/api/v1/auth/me").status()).isEqualTo(200);

        clock.set(start.plus(Duration.ofHours(12)).plusSeconds(1));
        assertError(s.api.get("/api/v1/auth/me"), 401, "SESSION_EXPIRED");
    }

    // ---------- 2FA reset ----------

    @Test
    @DisplayName("REQ-PLT-002: an admin resetting another user's 2FA writes an audit entry TOTP_RESET")
    void totpResetIsAudited() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);

        assertThat(t.admin.post("/api/v1/admin/users/" + s.userId + "/totp-reset").status()).isEqualTo(204);

        new AuditRows(jdbc).assertEntry("TOTP_RESET", t.tenantId, t.adminUserId, s.userId, clock.instant(), s.email);
    }

    @Test
    @DisplayName("REQ-PLT-002: after a 2FA reset the user must enrol again (403 TOTP_ENROLMENT_REQUIRED)")
    void totpResetForcesReEnrolment() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        t.admin.post("/api/v1/admin/users/" + s.userId + "/totp-reset").expect(204);
        Api api = world.api().from(freshIp());

        Api.Res res = login(api, s.email, World.PASSWORD, null);

        assertThat(res.status()).isEqualTo(200);
        assertThat(res.<Boolean>json("$.totpEnrolled")).isFalse();
        assertError(api.get("/api/v1/auth/me"), 403, "TOTP_ENROLMENT_REQUIRED");
    }

    @Test
    @DisplayName("REQ-PLT-002: the platform admin also has mandatory 2FA (correct password with wrong TOTP is 401 INVALID_CREDENTIALS)")
    void platformAdminNeeds2fa() {
        world.platformAdmin(); // makes sure the platform admin is enrolled
        Api api = world.api().from(freshIp());

        Api.Res res = login(api, World.PLATFORM_ADMIN_EMAIL, World.PASSWORD, "000000" /* wrong with probability 1e-6 */);

        assertError(res, 401, "INVALID_CREDENTIALS");
        assertError(api.get("/api/v1/auth/me"), 401, "UNAUTHENTICATED");
    }
}
