package app.kawan.platform.auth;

import app.kawan.shared.error.ApiException;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * REQ-PLT-002 password policy (also for members, 13.3): at least 12 code points, at most 72 UTF-8 bytes (bcrypt),
 * not on the breached-password list shipped in {@code security/breached-passwords.txt}. Violations answer
 * {@code 422 VALIDATION_FAILED} naming the field.
 */
@Component
public class PasswordPolicy {
    static final int MIN_CODE_POINTS = 12;
    static final int MAX_UTF8_BYTES = 72;

    private final Set<String> breached = new HashSet<>();

    public PasswordPolicy() throws IOException {
        var resource = new ClassPathResource("security/breached-passwords.txt");
        try (var reader = new BufferedReader(new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String t = line.strip();
                if (!t.isEmpty() && !t.startsWith("#")) breached.add(t.toLowerCase(Locale.ROOT));
            }
        }
    }

    public boolean acceptable(String password) {
        if (password == null) return false;
        if (password.codePointCount(0, password.length()) < MIN_CODE_POINTS) return false;
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_UTF8_BYTES) return false;
        return !breached.contains(password.toLowerCase(Locale.ROOT));
    }

    public void check(String password, String field) {
        if (!acceptable(password)) throw ApiException.validation(field);
    }
}
