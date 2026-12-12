package app.kawan.shared.audit;

import app.kawan.shared.security.AuthUser;
import app.kawan.shared.security.CurrentUser;
import app.kawan.shared.tenancy.PlatformTx;
import app.kawan.shared.tenancy.TenantTx;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Writes audit entries: action, actor ID, record ID, tenant ID and time (UTC, from the injected clock). Never pass
 * content, contact details or other personal data: the log stores IDs only.
 *
 * <p>Inside a {@link TenantTx} of the same tenant the entry joins that transaction (it is rolled back with the
 * change it describes). Otherwise, and always for {@link #recordIndependently}, it is written in its own
 * transaction, so it survives a following exception (use that for refusals such as
 * {@code ACCESS_DENIED_CROSS_TENANT}).
 */
@Component
public class AuditService {
    private final JdbcClient jdbc;
    private final PlatformTx platformTx;
    private final Clock clock;

    public AuditService(JdbcClient jdbc, PlatformTx platformTx, Clock clock) {
        this.jdbc = jdbc;
        this.platformTx = platformTx;
        this.clock = clock;
    }

    /** Records an action of the logged-in user (actor and tenant from {@link CurrentUser}). */
    public void record(AuditAction action, UUID recordId) {
        AuthUser user = CurrentUser.require();
        record(action, user.tenantId(), user.userId(), recordId);
    }

    /** Records an action with explicit tenant and actor (login, jobs). Either may be null. */
    public void record(AuditAction action, UUID tenantId, UUID actorId, UUID recordId) {
        if (tenantId != null && TenantTx.activeTenant().filter(tenantId::equals).isPresent()) {
            insert(action, tenantId, actorId, recordId);
        } else {
            recordIndependently(action, tenantId, actorId, recordId);
        }
    }

    /** Records in a separate transaction that commits even if the caller's transaction rolls back. */
    public void recordIndependently(AuditAction action, UUID tenantId, UUID actorId, UUID recordId) {
        platformTx.run(() -> insert(action, tenantId, actorId, recordId));
    }

    /** {@link #recordIndependently} for the logged-in user. */
    public void recordIndependently(AuditAction action, UUID recordId) {
        AuthUser user = CurrentUser.require();
        recordIndependently(action, user.tenantId(), user.userId(), recordId);
    }

    private void insert(AuditAction action, UUID tenantId, UUID actorId, UUID recordId) {
        jdbc.sql("""
                insert into audit_log (id, tenant_id, actor_id, action, record_id, occurred_at)
                values (:id, :tenant, :actor, :action, :record, :at)""")
            .param("id", UUID.randomUUID())
            .param("tenant", tenantId)
            .param("actor", actorId)
            .param("action", action.name())
            .param("record", recordId)
            .param("at", LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC))
            .update();
    }
}
