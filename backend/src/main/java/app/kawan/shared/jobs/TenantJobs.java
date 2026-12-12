package app.kawan.shared.jobs;

import app.kawan.shared.error.SafeThrowables;
import app.kawan.shared.tenancy.PlatformTx;
import app.kawan.shared.tenancy.TenantTx;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Helper for background jobs ({@code @Scheduled(cron = ...)} methods that read the injected clock and are
 * idempotent): runs the work once per tenant, each in its own {@link TenantTx}, so every query is scoped to one
 * tenant (REQ-PLT-001). A failure in one tenant is logged without data and does not stop the others.
 */
@Component
public class TenantJobs {
    private static final Logger log = LoggerFactory.getLogger(TenantJobs.class);

    private final PlatformTx platformTx;
    private final TenantTx tenantTx;
    private final JdbcClient jdbc;

    public TenantJobs(PlatformTx platformTx, TenantTx tenantTx, JdbcClient jdbc) {
        this.platformTx = platformTx;
        this.tenantTx = tenantTx;
        this.jdbc = jdbc;
    }

    /** IDs of all tenants (the only cross-tenant query a job needs). */
    public List<UUID> tenantIds() {
        return platformTx.call(() -> jdbc.sql("select id from tenant order by created_at, id").query(UUID.class).list());
    }

    /** Runs {@code work} for every tenant inside a TenantTx of that tenant. */
    public void forEachTenant(String jobName, Consumer<UUID> work) {
        for (UUID tenantId : tenantIds()) {
            try {
                tenantTx.run(tenantId, () -> work.accept(tenantId));
            } catch (RuntimeException e) {
                log.error("Job {} failed for a tenant: {}", jobName, SafeThrowables.describe(e));
            }
        }
    }
}
