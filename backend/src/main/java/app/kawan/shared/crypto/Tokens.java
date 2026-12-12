package app.kawan.shared.crypto;

import java.security.SecureRandom;
import java.util.Base64;

/** Random tokens from a secure source, URL-safe Base64 without padding ({@code [A-Za-z0-9_-]+}). */
public final class Tokens {
    private static final SecureRandom RANDOM = new SecureRandom();

    private Tokens() {}

    /** A token with {@code bytes} random bytes (32 bytes = 256 bits). */
    public static String random(int bytes) {
        byte[] b = new byte[bytes];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    public static byte[] randomBytes(int bytes) {
        byte[] b = new byte[bytes];
        RANDOM.nextBytes(b);
        return b;
    }

    public static SecureRandom secureRandom() { return RANDOM; }
}
