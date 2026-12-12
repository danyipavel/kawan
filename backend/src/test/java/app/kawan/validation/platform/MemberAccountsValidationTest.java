package app.kawan.validation.platform;

import static app.kawan.validation.platform.PlatformChecks.assertError;
import static app.kawan.validation.platform.PlatformChecks.freshIp;
import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.IntegrationTest;
import app.kawan.support.World;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * REQ-PLT-006 Member accounts (with 13.3: PLT-002 password policy applies to members; expired or used links
 * answer 410 LINK_INVALID).
 *
 * <p>Assumption: "valid 72 hours" / "valid 1 hour" follow the "within" rule of section 1: the link works while
 * {@code now < issued + N}; at exactly {@code issued + N} it is expired.
 */
class MemberAccountsValidationTest extends IntegrationTest {

    private static final String NEW_PASSWORD = "another fine horse 77";

    private String createMember(World.Tenant t) {
        String email = World.unique("member") + "@nomad.test";
        t.admin.post("/api/v1/staff/members", Map.of("fullName", "Nomad Test", "email", email, "adultConfirmed", true)).expect(201);
        return email;
    }

    private Api.Res accept(String token, String password) {
        return anonymous().post("/api/v1/auth/invitations/accept", Map.of("token", token, "password", password));
    }

    private Api.Res login(String email, String password) {
        return world.api().from(freshIp()).post("/api/v1/auth/login", Map.of("email", email, "password", password));
    }

    // ---------- invitation ----------

    @Test
    @DisplayName("REQ-PLT-006: creating a member emails an invitation whose link sets the password (204) and allows login")
    void invitationSetsPassword() {
        World.Tenant t = world.tenant();
        String email = createMember(t);

        assertThat(mail.to(email)).hasSize(1);
        assertThat(accept(mail.latestToken(email), World.PASSWORD).status()).isEqualTo(204);
        assertThat(login(email, World.PASSWORD).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("REQ-PLT-006: the invitation link still works 72 hours minus 1 second after it was sent")
    void invitationValidJustBefore72Hours() {
        World.Tenant t = world.tenant();
        Instant sent = clock.instant();
        String email = createMember(t);
        String token = mail.latestToken(email);

        clock.set(sent.plus(Duration.ofHours(72)).minusSeconds(1));

        assertThat(accept(token, World.PASSWORD).status()).isEqualTo(204);
    }

    @Test
    @DisplayName("REQ-PLT-006: the invitation link answers 410 LINK_INVALID exactly 72 hours after it was sent")
    void invitationExpiresAt72Hours() {
        World.Tenant t = world.tenant();
        Instant sent = clock.instant();
        String email = createMember(t);
        String token = mail.latestToken(email);

        clock.set(sent.plus(Duration.ofHours(72)));

        assertError(accept(token, World.PASSWORD), 410, "LINK_INVALID");
        assertError(login(email, World.PASSWORD), 401, "INVALID_CREDENTIALS");
    }

    @Test
    @DisplayName("REQ-PLT-006: the invitation link is single-use; a second use answers 410 LINK_INVALID")
    void invitationSingleUse() {
        World.Tenant t = world.tenant();
        String email = createMember(t);
        String token = mail.latestToken(email);
        accept(token, World.PASSWORD).expect(204);

        assertError(accept(token, NEW_PASSWORD), 410, "LINK_INVALID");
        assertError(login(email, NEW_PASSWORD), 401, "INVALID_CREDENTIALS");
    }

    @Test
    @DisplayName("REQ-PLT-006: a member password shorter than 12 characters is refused with 422 VALIDATION_FAILED")
    void memberPasswordPolicyLength() {
        World.Tenant t = world.tenant();
        String email = createMember(t);

        Api.Res res = accept(mail.latestToken(email), "short pass1");

        assertError(res, 422, "VALIDATION_FAILED");
        List<String> fields = res.json("$.fields");
        assertThat(fields).contains("password");
    }

    @Test
    @DisplayName("REQ-PLT-006: a breached member password is refused with 422 VALIDATION_FAILED")
    void memberPasswordPolicyBreached() {
        // ASSUMPTION: "password1234" is on the breached-password list shipped with the app.
        World.Tenant t = world.tenant();
        String email = createMember(t);

        assertError(accept(mail.latestToken(email), "password1234"), 422, "VALIDATION_FAILED");
    }

    // ---------- login ----------

    @Test
    @DisplayName("REQ-PLT-006: a member logs in with email and password only (2FA optional) and gets a MEMBER session")
    void memberLoginWithout2fa() {
        World.Tenant t = world.tenant();
        World.Member m = world.member(t);
        Api api = world.api().from(freshIp());

        Api.Res res = api.post("/api/v1/auth/login", Map.of("email", m.email, "password", World.PASSWORD));

        assertThat(res.status()).isEqualTo(200);
        assertThat(res.str("$.role")).isEqualTo("MEMBER");
        assertThat(res.<Boolean>json("$.totpEnrolled")).isFalse();
        Api.Res me = api.get("/api/v1/auth/me");
        assertThat(me.status()).isEqualTo(200);
        assertThat(me.str("$.userId")).isEqualTo(res.str("$.userId"));
        assertThat(me.str("$.role")).isEqualTo("MEMBER");
        assertThat(me.str("$.tenantId")).isEqualTo(t.tenantId);
    }

    @Test
    @DisplayName("REQ-PLT-006: member login with a wrong password answers 401 INVALID_CREDENTIALS")
    void memberWrongPassword() {
        World.Tenant t = world.tenant();
        World.Member m = world.member(t);

        assertError(login(m.email, "not the right password"), 401, "INVALID_CREDENTIALS");
    }

    @Test
    @DisplayName("REQ-PLT-006: PLT-002 lockout applies to members (after 5 failures a correct login answers 423 ACCOUNT_LOCKED)")
    void memberLockout() {
        World.Tenant t = world.tenant();
        World.Member m = world.member(t);
        Api api = world.api().from(freshIp());
        for (int i = 0; i < 5; i++) {
            assertError(api.post("/api/v1/auth/login", Map.of("email", m.email, "password", "wrong member password " + i)),
                401, "INVALID_CREDENTIALS");
        }

        assertError(api.post("/api/v1/auth/login", Map.of("email", m.email, "password", World.PASSWORD)), 423, "ACCOUNT_LOCKED");
    }

    @Test
    @DisplayName("REQ-PLT-006: PLT-002 throttling applies to member logins (21st attempt within 1 minute is 429 RATE_LIMITED)")
    void memberThrottling() {
        World.Tenant t = world.tenant();
        World.Member m = world.member(t);
        Api api = world.api().from(freshIp());
        for (int i = 0; i < 20; i++) {
            api.post("/api/v1/auth/login", Map.of("email", World.unique("x") + "@nomad.test", "password", "wrong member password"));
        }

        assertError(api.post("/api/v1/auth/login", Map.of("email", m.email, "password", World.PASSWORD)), 429, "RATE_LIMITED");
    }

    @Test
    @DisplayName("REQ-PLT-006: PLT-002 idle timeout applies to members (30 min idle valid, 30 min 1 s answers 401 SESSION_EXPIRED)")
    void memberIdleTimeout() {
        World.Tenant t = world.tenant();
        World.Member m = world.member(t);

        clock.advance(Duration.ofMinutes(30));
        m.api.get("/api/v1/auth/me").expect(200);
        clock.advance(Duration.ofMinutes(30).plusSeconds(1));

        assertError(m.api.get("/api/v1/auth/me"), 401, "SESSION_EXPIRED");
    }

    // ---------- password reset ----------

    @Test
    @DisplayName("REQ-PLT-006: a password-reset request answers 202 identically for a known and an unknown email; only the known one gets mail")
    void resetResponseIdentical() {
        World.Tenant t = world.tenant();
        World.Member m = world.member(t);
        String unknown = World.unique("nobody") + "@nomad.test";
        mail.clear();

        Api.Res known = anonymous().post("/api/v1/auth/password-reset", Map.of("email", m.email));
        Api.Res ghost = anonymous().post("/api/v1/auth/password-reset", Map.of("email", unknown));

        assertThat(known.status()).isEqualTo(202);
        assertThat(ghost.status()).isEqualTo(202);
        assertThat(ghost.body()).isEqualTo(known.body());
        assertThat(ghost.contentType()).isEqualTo(known.contentType());
        assertThat(mail.to(m.email)).hasSize(1);
        assertThat(mail.to(unknown)).isEmpty();
    }

    @Test
    @DisplayName("REQ-PLT-006: the reset link works 1 hour minus 1 second after the request; the new password logs in, the old does not")
    void resetValidJustBeforeOneHour() {
        World.Tenant t = world.tenant();
        World.Member m = world.member(t);
        Instant requested = clock.instant();
        anonymous().post("/api/v1/auth/password-reset", Map.of("email", m.email)).expect(202);
        String token = mail.latestToken(m.email);

        clock.set(requested.plus(Duration.ofHours(1)).minusSeconds(1));
        Api.Res res = anonymous().post("/api/v1/auth/password-reset/confirm", Map.of("token", token, "password", NEW_PASSWORD));

        assertThat(res.status()).isEqualTo(204);
        assertThat(login(m.email, NEW_PASSWORD).status()).isEqualTo(200);
        assertError(login(m.email, World.PASSWORD), 401, "INVALID_CREDENTIALS");
    }

    @Test
    @DisplayName("REQ-PLT-006: the reset link answers 410 LINK_INVALID exactly 1 hour after the request")
    void resetExpiresAtOneHour() {
        World.Tenant t = world.tenant();
        World.Member m = world.member(t);
        Instant requested = clock.instant();
        anonymous().post("/api/v1/auth/password-reset", Map.of("email", m.email)).expect(202);
        String token = mail.latestToken(m.email);

        clock.set(requested.plus(Duration.ofHours(1)));

        assertError(anonymous().post("/api/v1/auth/password-reset/confirm", Map.of("token", token, "password", NEW_PASSWORD)),
            410, "LINK_INVALID");
        assertThat(login(m.email, World.PASSWORD).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("REQ-PLT-006: the reset link is single-use; a second use answers 410 LINK_INVALID")
    void resetSingleUse() {
        World.Tenant t = world.tenant();
        World.Member m = world.member(t);
        anonymous().post("/api/v1/auth/password-reset", Map.of("email", m.email)).expect(202);
        String token = mail.latestToken(m.email);
        anonymous().post("/api/v1/auth/password-reset/confirm", Map.of("token", token, "password", NEW_PASSWORD)).expect(204);

        assertError(anonymous().post("/api/v1/auth/password-reset/confirm", Map.of("token", token, "password", "yet another horse 88")),
            410, "LINK_INVALID");
    }

    @Test
    @DisplayName("REQ-PLT-006: a reset to a password shorter than 12 characters answers 422 VALIDATION_FAILED and keeps the link usable")
    void resetPasswordPolicy() {
        World.Tenant t = world.tenant();
        World.Member m = world.member(t);
        anonymous().post("/api/v1/auth/password-reset", Map.of("email", m.email)).expect(202);
        String token = mail.latestToken(m.email);

        assertError(anonymous().post("/api/v1/auth/password-reset/confirm", Map.of("token", token, "password", "tooshort1")),
            422, "VALIDATION_FAILED");
        assertThat(anonymous().post("/api/v1/auth/password-reset/confirm", Map.of("token", token, "password", NEW_PASSWORD)).status())
            .isEqualTo(204);
    }
}
