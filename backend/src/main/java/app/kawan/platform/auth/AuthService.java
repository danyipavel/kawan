package app.kawan.platform.auth;

import app.kawan.platform.users.AccountScope;
import app.kawan.platform.users.UserRow;
import app.kawan.platform.users.UserStore;
import app.kawan.shared.audit.AuditAction;
import app.kawan.shared.audit.AuditService;
import app.kawan.shared.crypto.Hmac;
import app.kawan.shared.crypto.Tokens;
import app.kawan.shared.error.ApiException;
import app.kawan.shared.error.ErrorCode;
import app.kawan.shared.error.FieldErrors;
import app.kawan.shared.ratelimit.RateLimiters;
import app.kawan.shared.ratelimit.SlidingWindowLimiter;
import app.kawan.shared.security.AuthUser;
import app.kawan.shared.security.CurrentUser;
import app.kawan.shared.security.Sessions;
import app.kawan.shared.tenancy.PlatformTx;
import app.kawan.shared.validation.Text;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/** Login, TOTP enrolment, invitation and password-reset flows (REQ-PLT-002, REQ-PLT-006). */
@Service
class AuthService {
    record LoginResult(UUID userId, String role, boolean totpEnrolled) {}

    private final UserStore users;
    private final PlatformTx platformTx;
    private final AccountScope scope;
    private final PasswordEncoder encoder;
    private final PasswordPolicy policy;
    private final TotpService totp;
    private final LoginProtection protection;
    private final AccountTokens tokens;
    private final AccountMails accountMails;
    private final AuditService audit;
    private final Hmac hmac;
    private final Clock clock;
    private final SlidingWindowLimiter resetRequests;
    private final String dummyHash;

    AuthService(UserStore users, PlatformTx platformTx, AccountScope scope, PasswordEncoder encoder, PasswordPolicy policy,
                TotpService totp, LoginProtection protection, AccountTokens tokens, AccountMails accountMails,
                AuditService audit, Hmac hmac, Clock clock, RateLimiters rateLimiters) {
        this.users = users;
        this.platformTx = platformTx;
        this.scope = scope;
        this.encoder = encoder;
        this.policy = policy;
        this.totp = totp;
        this.protection = protection;
        this.tokens = tokens;
        this.accountMails = accountMails;
        this.audit = audit;
        this.hmac = hmac;
        this.clock = clock;
        this.resetRequests = rateLimiters.create(5, Duration.ofHours(1));
        this.dummyHash = encoder.encode(Tokens.random(24));
    }

    // ---------- login ----------

    LoginResult login(String rawEmail, String password, String secondFactor, HttpServletRequest request) {
        new FieldErrors().check(rawEmail != null && !rawEmail.isBlank(), "email")
            .check(password != null && !password.isEmpty(), "password").throwIfAny();
        if (!protection.allowAttempt(hmac.hex("login-client", String.valueOf(request.getRemoteAddr())))) {
            throw new ApiException(ErrorCode.RATE_LIMITED);
        }
        String email = Text.normalizeEmail(rawEmail);
        if (protection.isLocked(email)) throw new ApiException(ErrorCode.ACCOUNT_LOCKED);

        List<UserRow> candidates = email.length() > 254 ? List.of() : platformTx.call(() ->
            users.findByEmailAnyTenant(email).stream().filter(u -> u.active() && u.passwordHash() != null).toList());
        UserRow match = null;
        boolean tooLong = password.getBytes(StandardCharsets.UTF_8).length > PasswordPolicy.MAX_UTF8_BYTES;
        for (UserRow c : candidates) {
            if (!tooLong && encoder.matches(password, c.passwordHash())) {
                match = c;
                break;
            }
        }
        if (candidates.isEmpty() || tooLong) encoder.matches("x", dummyHash); // same work for unknown emails
        if (match != null && match.totpEnrolled()) {
            UserRow m = match;
            boolean ok = platformTx.call(() -> totp.verifySecondFactor(m, secondFactor));
            if (!ok) match = null;
        }
        if (match == null) {
            boolean locked = protection.recordFailure(email);
            UserRow known = candidates.isEmpty() ? null : candidates.get(0);
            UUID tenant = known == null ? null : known.tenantId();
            UUID actor = known == null ? null : known.id();
            audit.recordIndependently(AuditAction.LOGIN_FAILURE, tenant, actor, null);
            if (locked) audit.recordIndependently(AuditAction.ACCOUNT_LOCKED, tenant, actor, actor);
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS);
        }
        protection.recordSuccess(email);
        Sessions.start(request, match.id(), match.tenantId(), match.sessionEpoch(), clock.instant());
        audit.recordIndependently(AuditAction.LOGIN_SUCCESS, match.tenantId(), match.id(), null);
        return new LoginResult(match.id(), match.role().name(), match.totpEnrolled());
    }

    // ---------- TOTP enrolment ----------

    String enrol() {
        AuthUser me = CurrentUser.require();
        return scope.call(me.tenantId(), () -> {
            UserRow row = users.find(me.userId()).orElseThrow(ApiException::notFound);
            if (row.totpEnrolled()) throw ApiException.forbidden();
            String secret = totp.newSecret();
            users.setPendingTotp(row.id(), totp.seal(row.id(), secret));
            return secret;
        });
    }

    List<String> confirm(String code) {
        AuthUser me = CurrentUser.require();
        return scope.call(me.tenantId(), () -> {
            UserRow row = users.find(me.userId()).orElseThrow(ApiException::notFound);
            if (row.totpEnrolled()) throw ApiException.forbidden();
            if (row.totpPendingSecret() == null || !totp.verifyCode(row.id(), row.totpPendingSecret(), code)) {
                throw ApiException.validation("code");
            }
            List<String> codes = totp.newRecoveryCodes();
            users.confirmTotp(row.id(), row.totpPendingSecret(), codes.stream().map(totp::recoveryHash).toList());
            audit.record(AuditAction.TOTP_ENROLLED, row.tenantId(), row.id(), row.id());
            return codes;
        });
    }

    // ---------- invitation and password reset ----------

    void acceptInvitation(String token, String password) {
        policy.check(password, "password");
        String hash = encoder.encode(password);
        platformTx.run(() -> {
            AccountTokens.Consumed c = tokens.consume(token, AccountTokens.INVITATION);
            users.setPassword(c.userId(), hash);
            tokens.invalidateAll(c.userId(), AccountTokens.INVITATION);
        });
    }

    void requestPasswordReset(String rawEmail) {
        if (!Text.isEmail(rawEmail)) return; // same 202 as for any other email
        String email = Text.normalizeEmail(rawEmail);
        if (!resetRequests.tryAcquire(hmac.hex("reset-email", email))) return;
        platformTx.run(() -> {
            for (UserRow u : users.findByEmailAnyTenant(email)) {
                if (!u.active()) continue;
                String token = tokens.issue(u.id(), u.tenantId(), AccountTokens.PASSWORD_RESET);
                accountMails.passwordReset(u.email(), u.language(), token);
            }
        });
    }

    void confirmPasswordReset(String token, String password) {
        policy.check(password, "password");
        String hash = encoder.encode(password);
        platformTx.run(() -> {
            AccountTokens.Consumed c = tokens.consume(token, AccountTokens.PASSWORD_RESET);
            users.setPassword(c.userId(), hash);
            tokens.invalidateAll(c.userId(), AccountTokens.PASSWORD_RESET);
        });
    }
}
