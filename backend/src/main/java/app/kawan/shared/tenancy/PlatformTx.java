package app.kawan.shared.tenancy;

import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The privileged, cross-tenant path: a transaction under {@code SET LOCAL ROLE kawan_platform}, which row-level
 * security lets see every tenant. Use it ONLY for operations that are cross-tenant by nature and keep the work
 * minimal: login by email, bootstrap, tenant creation, resolving a public token or slug to its tenant, the
 * incident report, listing tenant IDs for a job, probing whether an ID exists in another tenant (for the
 * {@code ACCESS_DENIED_CROSS_TENANT} audit). Resolve the tenant here, then continue in {@link TenantTx}.
 *
 * <p>Always runs in its own (new) transaction, also when called inside a TenantTx.
 */
@Component
public class PlatformTx {
    private final TransactionTemplate tx;
    private final JdbcClient jdbc;

    public PlatformTx(PlatformTransactionManager transactionManager, JdbcClient jdbc) {
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.jdbc = jdbc;
    }

    public <T> T call(Supplier<T> work) {
        return inRole("kawan_platform", DbScope.Kind.PLATFORM, work);
    }

    public void run(Runnable work) {
        call(() -> { work.run(); return null; });
    }

    /** Audit retention only: a transaction as {@code kawan_retention}, the only role that may delete audit rows. */
    public <T> T asRetention(Supplier<T> work) {
        return inRole("kawan_retention", DbScope.Kind.RETENTION, work);
    }

    private <T> T inRole(String role, DbScope.Kind kind, Supplier<T> work) {
        return tx.execute(status -> {
            jdbc.sql("set local role " + role).update(); // constant role names only
            DbScope.Scope previous = DbScope.swap(new DbScope.Scope(kind, null));
            try {
                return work.get();
            } finally {
                DbScope.swap(previous);
            }
        });
    }
}
