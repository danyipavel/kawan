package app.kawan.shared.tenancy;

import app.kawan.shared.audit.AuditAction;
import app.kawan.shared.audit.AuditService;
import app.kawan.shared.error.ApiException;
import app.kawan.shared.security.AuthUser;
import app.kawan.shared.security.CurrentUser;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Produces the {@code 404 NOT_FOUND} for a record ID the caller's tenant does not have, and writes
 * {@code ACCESS_DENIED_CROSS_TENANT} when the ID exists in another tenant (REQ-PLT-001/004). Usage in a module:
 * <pre>
 * Member m = tenantTx.inCurrentTenant(() -> repo.find(id)).orElseThrow(() -> guard.notFound("member", id));
 * </pre>
 */
@Component
public class CrossTenantGuard {
    private static final Pattern IDENTIFIER = Pattern.compile("[a-z_][a-z0-9_]*");

    private final PlatformTx platformTx;
    private final JdbcClient jdbc;
    private final AuditService audit;

    public CrossTenantGuard(PlatformTx platformTx, JdbcClient jdbc, AuditService audit) {
        this.platformTx = platformTx;
        this.jdbc = jdbc;
        this.audit = audit;
    }

    /**
     * Returns (does not throw) the 404 exception. {@code table} must be a constant table name with an {@code id}
     * and a {@code tenant_id} column.
     */
    public ApiException notFound(String table, UUID id) {
        if (!IDENTIFIER.matcher(table).matches()) throw new IllegalArgumentException("invalid table name");
        AuthUser user = CurrentUser.get().orElse(null);
        if (id != null && user != null && user.tenantId() != null) {
            UUID owner = platformTx.call(() -> jdbc.sql("select tenant_id from \"" + table + "\" where id = :id")
                .param("id", id).query(UUID.class).optional().orElse(null));
            if (owner != null && !owner.equals(user.tenantId())) {
                audit.recordIndependently(AuditAction.ACCESS_DENIED_CROSS_TENANT, user.tenantId(), user.userId(), id);
            }
        }
        return ApiException.notFound();
    }
}
