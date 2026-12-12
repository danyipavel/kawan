package app.kawan.platform.auth;

import app.kawan.platform.users.UserRow;
import app.kawan.platform.users.UserStore;
import app.kawan.shared.crypto.FieldCrypto;
import app.kawan.shared.crypto.Hmac;
import app.kawan.shared.crypto.Tokens;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** TOTP secrets (sealed at rest), code verification with replay protection, and recovery codes. */
@Component
class TotpService {
    static final int RECOVERY_CODES = 10;
    private static final String RECOVERY_ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789";

    private final FieldCrypto crypto;
    private final Hmac hmac;
    private final TotpReplayGuard replay;
    private final UserStore users;
    private final Clock clock;

    TotpService(FieldCrypto crypto, Hmac hmac, TotpReplayGuard replay, UserStore users, Clock clock) {
        this.crypto = crypto;
        this.hmac = hmac;
        this.replay = replay;
        this.users = users;
        this.clock = clock;
    }

    /** A new random secret (160 bits) as Base32. */
    String newSecret() {
        return TotpCodes.base32(Tokens.randomBytes(20));
    }

    byte[] seal(UUID userId, String base32Secret) {
        return crypto.sealPlatform(TotpCodes.base32Decode(base32Secret), "totp:" + userId);
    }

    /** Checks a 6-digit code against the sealed secret (current step ±1) and burns its step. */
    boolean verifyCode(UUID userId, byte[] sealedSecret, String code) {
        if (sealedSecret == null || code == null || !code.matches("\\d{6}")) return false;
        byte[] key = crypto.openPlatform(sealedSecret, "totp:" + userId);
        long now = TotpCodes.step(clock.instant());
        for (long step = now - 1; step <= now + 1; step++) {
            if (TotpCodes.same(TotpCodes.code(key, step), code)) return replay.markUsed(userId, step);
        }
        return false;
    }

    /** Second factor at login: a TOTP code, or one of the recovery codes (single use). Runs in the user's scope. */
    boolean verifySecondFactor(UserRow user, String value) {
        if (value == null || value.isBlank()) return false;
        String v = value.strip();
        if (v.matches("\\d{6}")) return verifyCode(user.id(), user.totpSecret(), v);
        String normalised = normaliseRecovery(v);
        if (normalised.length() != 10) return false;
        return users.useRecoveryCode(user.id(), recoveryHash(normalised));
    }

    /** Ten new recovery codes; returns the clear codes (shown once) and stores only their HMACs via the caller. */
    List<String> newRecoveryCodes() {
        List<String> codes = new ArrayList<>();
        var random = Tokens.secureRandom();
        while (codes.size() < RECOVERY_CODES) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 10; i++) {
                if (i == 5) sb.append('-');
                sb.append(RECOVERY_ALPHABET.charAt(random.nextInt(RECOVERY_ALPHABET.length())));
            }
            if (!codes.contains(sb.toString())) codes.add(sb.toString());
        }
        return codes;
    }

    String recoveryHash(String code) {
        return hmac.hex("recovery-code", normaliseRecovery(code));
    }

    private static String normaliseRecovery(String code) {
        return code.toLowerCase(Locale.ROOT).replace("-", "").replace(" ", "");
    }
}
