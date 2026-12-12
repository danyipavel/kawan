package app.kawan.platform.auth;

import app.kawan.shared.crypto.Hmac;
import app.kawan.shared.crypto.Tokens;
import app.kawan.shared.error.ApiException;
import app.kawan.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Single-use account links (REQ-PLT-006): invitations valid 72 hours, password resets valid 1 hour. A link
 * works while {@code now < issued + validity}. Only an HMAC of the token is stored. Runs in the caller's scope.
 */
@Component
public class AccountTokens {
    public static final Duration INVITATION_VALIDITY = Duration.ofHours(72);
    public static final Duration RESET_VALIDITY = Duration.ofHours(1);
    public static final String INVITATION = "INVITATION";
    public static final String PASSWORD_RESET = "PASSWORD_RESET";

    public record Consumed(UUID userId, UUID tenantId) {}

    private final JdbcClient jdbc;
    private final Hmac hmac;
    private final Clock clock;

    public AccountTokens(JdbcClient jdbc, Hmac hmac, Clock clock) {
        this.jdbc = jdbc;
        this.hmac = hmac;
        this.clock = clock;
    }

    /** Issues a token for the user and returns it (to be mailed, never logged or stored in clear). */
    public String issue(UUID userId, UUID tenantId, String kind) {
        String token = Tokens.random(32);
        Duration validity = INVITATION.equals(kind) ? INVITATION_VALIDITY : RESET_VALIDITY;
        jdbc.sql("""
                insert into account_token (id, tenant_id, user_id, kind, token_hash, expires_at)
                values (:id, :tenant, :user, :kind, :hash, :expires)""")
            .param("id", UUID.randomUUID()).param("tenant", tenantId).param("user", userId).param("kind", kind)
            .param("hash", hash(token)).param("expires", now().plus(validity)).update();
        return token;
    }

    /** Marks the token used and returns its account; {@code 410 LINK_INVALID} when unknown, used or expired. */
    public Consumed consume(String token, String kind) {
        if (token == null || token.isBlank() || token.length() > 200) throw new ApiException(ErrorCode.LINK_INVALID);
        OffsetDateTime now = now();
        return jdbc.sql("""
                update account_token set used_at = :now
                 where token_hash = :hash and kind = :kind and used_at is null and expires_at > :now
                returning user_id, tenant_id""")
            .param("now", now).param("hash", hash(token)).param("kind", kind)
            .query((rs, n) -> new Consumed(rs.getObject("user_id", UUID.class), rs.getObject("tenant_id", UUID.class)))
            .optional().orElseThrow(() -> new ApiException(ErrorCode.LINK_INVALID));
    }

    /** Invalidates every open link of the kind for the user (after a successful use). */
    public void invalidateAll(UUID userId, String kind) {
        jdbc.sql("update account_token set used_at = :now where user_id = :u and kind = :k and used_at is null")
            .param("now", now()).param("u", userId).param("k", kind).update();
    }

    private String hash(String token) {
        return hmac.hex("account-token", token);
    }

    private OffsetDateTime now() {
        return OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC);
    }
}
