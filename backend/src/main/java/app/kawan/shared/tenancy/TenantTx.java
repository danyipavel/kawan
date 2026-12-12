package app.kawan.shared.tenancy;

import app.kawan.shared.security.CurrentUser;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs work in a database transaction scoped to one tenant: the transaction executes
 * {@code SET LOCAL ROLE kawan_app} and {@code set_config('app.tenant_id', tenant, true)}, so row-level security
 * applies even though the connection user may be a superuser or the table owner.
 *
 * <p>All tenant data access (request handling and every per-tenant job iteration) goes through this class.
 * Inside the work use {@link JdbcClient} with parameterised SQL; do not start other transactions. Nested calls
 * for the same tenant join the running transaction; nesting a different tenant fails fast.
 * The work's exceptions roll the transaction back and propagate unchanged.
 */
@Component
public class TenantTx {
    private final TransactionTemplate tx;
    private final JdbcClient jdbc;

    public TenantTx(PlatformTransactionManager transactionManager, JdbcClient jdbc) {
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.jdbc = jdbc;
    }

    /** Runs {@code work} in a transaction of {@code tenantId} and returns its result. */
    public <T> T call(UUID tenantId, Supplier<T> work) {
        Objects.requireNonNull(tenantId, "tenantId");
        DbScope.Scope current = DbScope.current();
        if (current != null) {
            if (current.kind() == DbScope.Kind.TENANT && current.tenantId().equals(tenantId)) return work.get();
            throw new IllegalStateException("TenantTx cannot be nested in another database scope");
        }
        return tx.execute(status -> {
            jdbc.sql("select set_config('app.tenant_id', :tenant, true)").param("tenant", tenantId.toString()).query(String.class).single();
            jdbc.sql("set local role kawan_app").update();
            DbScope.Scope previous = DbScope.swap(new DbScope.Scope(DbScope.Kind.TENANT, tenantId));
            try {
                return work.get();
            } finally {
                DbScope.swap(previous);
            }
        });
    }

    public void run(UUID tenantId, Runnable work) {
        call(tenantId, () -> { work.run(); return null; });
    }

    /**
     * Runs {@code work} in the tenant of the logged-in user. A user without a tenant (PLATFORM_ADMIN) gets
     * {@code 404 NOT_FOUND}, which is what REQ-PLT-001 asks for on member, booking and wellbeing data.
     */
    public <T> T inCurrentTenant(Supplier<T> work) {
        return call(CurrentUser.require().tenantIdOrNotFound(), work);
    }

    public void inCurrentTenant(Runnable work) {
        inCurrentTenant(() -> { work.run(); return null; });
    }

    /** The tenant of the running TenantTx, if any. */
    public static Optional<UUID> activeTenant() {
        DbScope.Scope s = DbScope.current();
        return s != null && s.kind() == DbScope.Kind.TENANT ? Optional.of(s.tenantId()) : Optional.empty();
    }

    /** The tenant of the running TenantTx; fails when called outside one. */
    public static UUID requireActiveTenant() {
        return activeTenant().orElseThrow(() -> new IllegalStateException("no TenantTx is active"));
    }
}
