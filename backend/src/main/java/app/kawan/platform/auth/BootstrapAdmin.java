package app.kawan.platform.auth;

import app.kawan.platform.users.UserStore;
import app.kawan.shared.security.Role;
import app.kawan.shared.tenancy.PlatformTx;
import app.kawan.shared.validation.Text;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Creates the first PLATFORM_ADMIN from {@code kawan.bootstrap.admin-email} / {@code admin-password}
 * ({@code KAWAN_BOOTSTRAP_ADMIN_*}) when no platform admin exists. The account must enrol TOTP at first login.
 */
@Component
class BootstrapAdmin implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(BootstrapAdmin.class);

    private final PlatformTx platformTx;
    private final UserStore users;
    private final PasswordEncoder encoder;
    private final PasswordPolicy policy;
    private final String email;
    private final String password;

    BootstrapAdmin(PlatformTx platformTx, UserStore users, PasswordEncoder encoder, PasswordPolicy policy,
                   @Value("${kawan.bootstrap.admin-email:}") String email,
                   @Value("${kawan.bootstrap.admin-password:}") String password) {
        this.platformTx = platformTx;
        this.users = users;
        this.encoder = encoder;
        this.policy = policy;
        this.email = email;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (email == null || email.isBlank()) return;
        if (!Text.isEmail(email) || !policy.acceptable(password)) {
            throw new IllegalStateException("kawan.bootstrap.admin-email/admin-password are invalid (password policy: "
                + "at least 12 characters, not a common password)");
        }
        String hash = encoder.encode(password);
        boolean created = platformTx.call(() -> {
            if (users.platformAdminExists()) return false;
            users.insert(UUID.randomUUID(), null, Role.PLATFORM_ADMIN, Text.normalizeEmail(email), "Platform admin", "en",
                "ACTIVE", hash);
            return true;
        });
        if (created) log.info("Bootstrap platform admin created");
    }
}
