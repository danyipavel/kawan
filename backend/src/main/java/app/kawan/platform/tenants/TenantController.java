package app.kawan.platform.tenants;

import app.kawan.platform.auth.AccountMails;
import app.kawan.platform.auth.AccountTokens;
import app.kawan.platform.users.UserStore;
import app.kawan.shared.crypto.FieldCrypto;
import app.kawan.shared.error.FieldErrors;
import app.kawan.shared.security.Role;
import app.kawan.shared.tenancy.PlatformTx;
import app.kawan.shared.validation.Text;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** REQ-PLT-007: PLATFORM_ADMIN creates a tenant with its first ADMIN, who receives an invitation. */
@RestController
class TenantController {
    record CreateTenant(String name, String country, String adminEmail, String adminName) {}
    record Created(UUID tenantId, UUID adminUserId) {}

    private static final Set<String> COUNTRIES = Set.of(Locale.getISOCountries());

    private final PlatformTx platformTx;
    private final JdbcClient jdbc;
    private final UserStore users;
    private final AccountTokens tokens;
    private final AccountMails mails;
    private final FieldCrypto crypto;
    private final Clock clock;

    TenantController(PlatformTx platformTx, JdbcClient jdbc, UserStore users, AccountTokens tokens, AccountMails mails,
                     FieldCrypto crypto, Clock clock) {
        this.platformTx = platformTx;
        this.jdbc = jdbc;
        this.users = users;
        this.tokens = tokens;
        this.mails = mails;
        this.crypto = crypto;
        this.clock = clock;
    }

    @PostMapping("/api/v1/platform/tenants")
    @ResponseStatus(HttpStatus.CREATED)
    Created create(@RequestBody(required = false) CreateTenant body) {
        CreateTenant b = body == null ? new CreateTenant(null, null, null, null) : body;
        new FieldErrors()
            .check(Text.lengthBetween(b.name(), 1, 120), "name")
            .check(b.country() != null && COUNTRIES.contains(b.country().strip().toUpperCase(Locale.ROOT)), "country")
            .check(Text.isEmail(b.adminEmail()), "adminEmail")
            .check(b.adminName() == null || Text.lengthBetween(b.adminName(), 0, 120), "adminName")
            .throwIfAny();
        UUID tenantId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        String email = Text.normalizeEmail(b.adminEmail());
        platformTx.run(() -> {
            jdbc.sql("insert into tenant (id, name, country, created_at) values (:id, :name, :country, :at)")
                .param("id", tenantId).param("name", Text.trim(b.name()))
                .param("country", b.country().strip().toUpperCase(Locale.ROOT))
                .param("at", OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC)).update();
            users.insert(adminId, tenantId, Role.ADMIN, email, Text.trim(b.adminName()), "en", "INVITED", null);
            String token = tokens.issue(adminId, tenantId, AccountTokens.INVITATION);
            mails.invitation(email, "en", token);
        });
        crypto.ensureDataKey(tenantId);
        return new Created(tenantId, adminId);
    }
}
