package app.kawan.platform.users;

import app.kawan.platform.api.UserAccessChanged;
import app.kawan.platform.auth.AccountMails;
import app.kawan.platform.auth.AccountTokens;
import app.kawan.shared.audit.AuditAction;
import app.kawan.shared.audit.AuditService;
import app.kawan.shared.error.ApiException;
import app.kawan.shared.error.ErrorCode;
import app.kawan.shared.error.FieldErrors;
import app.kawan.shared.security.AuthUser;
import app.kawan.shared.security.CurrentUser;
import app.kawan.shared.security.Role;
import app.kawan.shared.tenancy.CrossTenantGuard;
import app.kawan.shared.tenancy.TenantTx;
import app.kawan.shared.validation.Text;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** REQ-PLT-010: ADMIN creates STAFF/ADMIN accounts, changes roles and locations, resets 2FA (REQ-PLT-002). */
@RestController
class StaffAdminController {
    record CreateUser(String email, String fullName, String role, List<String> locationIds) {}
    record UpdateUser(String role, List<String> locationIds) {}

    private final TenantTx tenantTx;
    private final JdbcClient jdbc;
    private final UserStore users;
    private final AccountTokens tokens;
    private final AccountMails mails;
    private final AuditService audit;
    private final CrossTenantGuard guard;
    private final ApplicationEventPublisher events;

    StaffAdminController(TenantTx tenantTx, JdbcClient jdbc, UserStore users, AccountTokens tokens, AccountMails mails,
                         AuditService audit, CrossTenantGuard guard, ApplicationEventPublisher events) {
        this.tenantTx = tenantTx;
        this.jdbc = jdbc;
        this.users = users;
        this.tokens = tokens;
        this.mails = mails;
        this.audit = audit;
        this.guard = guard;
        this.events = events;
    }

    @PostMapping("/api/v1/admin/users")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, UUID> create(@RequestBody(required = false) CreateUser body) {
        CreateUser b = body == null ? new CreateUser(null, null, null, null) : body;
        FieldErrors errors = new FieldErrors();
        errors.check(Text.isEmail(b.email()), "email");
        errors.check(Text.lengthBetween(b.fullName(), 1, 120), "fullName");
        Role role = staffRole(b.role());
        errors.check(role != null, "role");
        List<UUID> locations = uuids(b.locationIds());
        errors.check(locations != null, "locationIds");
        errors.throwIfAny();
        AuthUser admin = CurrentUser.require();
        UUID tenantId = admin.tenantIdOrNotFound();
        requireOwnLocations(tenantId, locations);
        UUID userId = UUID.randomUUID();
        String email = Text.normalizeEmail(b.email());
        try {
            tenantTx.run(tenantId, () -> {
                if (users.emailTakenInTenant(tenantId, email)) throw new ApiException(ErrorCode.EMAIL_TAKEN);
                users.insert(userId, tenantId, role, email, Text.trim(b.fullName()), "en", "INVITED", null);
                users.replaceLocations(tenantId, userId, locations);
                mails.invitation(email, "en", tokens.issue(userId, tenantId, AccountTokens.INVITATION));
            });
        } catch (DuplicateKeyException e) {
            throw new ApiException(ErrorCode.EMAIL_TAKEN);
        }
        return Map.of("userId", userId);
    }

    @PutMapping("/api/v1/admin/users/{id}")
    Map<String, UUID> update(@PathVariable UUID id, @RequestBody(required = false) UpdateUser body) {
        UpdateUser b = body == null ? new UpdateUser(null, null) : body;
        AuthUser admin = CurrentUser.require();
        UUID tenantId = admin.tenantIdOrNotFound();
        UserRow target = staffAccount(tenantId, id);
        Role role = staffRole(b.role());
        List<UUID> locations = uuids(b.locationIds());
        new FieldErrors().check(role != null, "role").check(locations != null, "locationIds").throwIfAny();
        requireOwnLocations(tenantId, locations);
        boolean changed = tenantTx.call(tenantId, () -> {
            boolean any = false;
            if (target.role() != role) {
                users.setRole(id, role);
                audit.record(AuditAction.ROLE_CHANGED, id);
                any = true;
            }
            if (!new HashSet<>(users.locationIds(id)).equals(new HashSet<>(locations))) {
                users.replaceLocations(tenantId, id, locations);
                audit.record(AuditAction.LOCATIONS_CHANGED, id);
                any = true;
            }
            return any;
        });
        if (changed) events.publishEvent(new UserAccessChanged(tenantId, id));
        return Map.of("userId", id);
    }

    @PostMapping("/api/v1/admin/users/{id}/totp-reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void resetTotp(@PathVariable UUID id) {
        UUID tenantId = CurrentUser.require().tenantIdOrNotFound();
        UserRow target = tenantTx.call(tenantId, () -> users.find(id)).orElseThrow(() -> guard.notFound("app_user", id));
        tenantTx.run(tenantId, () -> {
            users.resetTotp(target.id());
            audit.record(AuditAction.TOTP_RESET, target.id());
        });
    }

    /** The STAFF or ADMIN account of the tenant, else 404 (members are managed by the members module). */
    UserRow staffAccount(UUID tenantId, UUID id) {
        UserRow row = tenantTx.call(tenantId, () -> users.find(id)).orElseThrow(() -> guard.notFound("app_user", id));
        if (row.role() != Role.STAFF && row.role() != Role.ADMIN) throw ApiException.notFound();
        return row;
    }

    private void requireOwnLocations(UUID tenantId, List<UUID> locations) {
        if (locations.isEmpty()) return;
        List<UUID> found = tenantTx.call(tenantId, () -> jdbc.sql("select id from location where id in (:ids)")
            .param("ids", locations).query(UUID.class).list());
        for (UUID l : locations) {
            if (!found.contains(l)) throw guard.notFound("location", l);
        }
    }

    private static Role staffRole(String role) {
        return "STAFF".equals(role) ? Role.STAFF : "ADMIN".equals(role) ? Role.ADMIN : null;
    }

    /** Parsed location IDs (deduplicated), or null when missing or malformed. */
    private static List<UUID> uuids(List<String> raw) {
        if (raw == null || raw.size() > 100) return null;
        List<UUID> out = new ArrayList<>();
        for (String s : raw) {
            try {
                UUID u = UUID.fromString(s);
                if (!out.contains(u)) out.add(u);
            } catch (IllegalArgumentException | NullPointerException e) {
                return null;
            }
        }
        return out;
    }
}
