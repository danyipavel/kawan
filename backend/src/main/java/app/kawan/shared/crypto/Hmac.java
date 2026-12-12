package app.kawan.shared.crypto;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * HMAC-SHA-256 keyed with {@code kawan.hmac-secret}. Each use names a purpose, so the same secret yields
 * independent keys (for example {@code "tracking-code"}, {@code "account-token"}, {@code "client-ip:" + hour}).
 * Inputs and outputs are never logged.
 */
@Component
public class Hmac {
    private final byte[] secret;

    public Hmac(@Value("${kawan.hmac-secret}") String secret) {
        if (secret == null || secret.length() < 16) {
            throw new IllegalStateException("kawan.hmac-secret must be set (at least 16 characters)");
        }
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
    }

    /** Raw HMAC-SHA-256 of {@code value} under the purpose-specific key. */
    public byte[] sign(String purpose, byte[] value) {
        try {
            Mac purposeMac = Mac.getInstance("HmacSHA256");
            purposeMac.init(new SecretKeySpec(secret, "HmacSHA256"));
            byte[] key = purposeMac.doFinal(("kawan:" + purpose).getBytes(StandardCharsets.UTF_8));
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(value);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC unavailable", e);
        }
    }

    /** Lower-case hex HMAC of the UTF-8 value (64 characters), suitable for storage and lookups. */
    public String hex(String purpose, String value) {
        return HexFormat.of().formatHex(sign(purpose, value.getBytes(StandardCharsets.UTF_8)));
    }

    /** Constant-time comparison of two hex strings or other secrets. */
    public static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
