package app.kawan.wellbeing;

import app.kawan.shared.crypto.Hmac;
import app.kawan.shared.crypto.Tokens;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * Tracking codes (REQ-WB-004) and client keys (REQ-WB-001).
 *
 * <p>A code is 30 characters of Crockford Base32 (150 random bits from a secure source), shown in groups of five
 * separated by hyphens for readability. Input is normalised (case, hyphens, spaces, I/L/O look-alikes) before
 * hashing. Only the HMAC-SHA-256 of the normalised code is stored. Codes are never logged.
 *
 * <p>A client key is an HMAC of the client IP with a key derived per clock hour (a secret rotated hourly); it lives
 * only in the in-memory rate limiters, never in the database or the logs.
 */
@Component
class TrackingCodes {
    private static final char[] ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ".toCharArray();
    private static final int LENGTH = 30;
    private static final String PURPOSE = "wb-tracking-code";

    private final Hmac hmac;
    private final Clock clock;

    TrackingCodes(Hmac hmac, Clock clock) {
        this.hmac = hmac;
        this.clock = clock;
    }

    /** A fresh random code, for example {@code 7K2QX-...}. */
    String generate() {
        SecureRandom random = Tokens.secureRandom();
        StringBuilder sb = new StringBuilder(LENGTH + LENGTH / 5);
        for (int i = 0; i < LENGTH; i++) {
            if (i > 0 && i % 5 == 0) sb.append('-');
            sb.append(ALPHABET[random.nextInt(ALPHABET.length)]);
        }
        return sb.toString();
    }

    /** HMAC of the normalised code, or null for input that cannot be a code. */
    String hash(String code) {
        if (code == null || code.length() > 100) return null;
        String n = code.toUpperCase(Locale.ROOT).replaceAll("[\\s-]", "")
            .replace('O', '0').replace('I', '1').replace('L', '1');
        if (n.isEmpty()) return null;
        return hmac.hex(PURPOSE, n);
    }

    /** Hourly-rotated HMAC of the client address, for the in-memory limiters only. */
    String clientKey(String remoteAddress) {
        long hour = clock.instant().getEpochSecond() / 3600;
        return hmac.hex("client-ip:" + hour, remoteAddress == null ? "" : remoteAddress);
    }
}
