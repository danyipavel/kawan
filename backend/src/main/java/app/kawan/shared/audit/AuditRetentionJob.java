package app.kawan.shared.audit;

import app.kawan.shared.jobs.TenantJobs;
import app.kawan.shared.tenancy.PlatformTx;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes audit entries older than 1 year ({@code now > occurred_at + 1 year}), tenant by tenant, as the database
 * role {@code kawan_retention} (REQ-PLT-004, 13.3). Idempotent.
 */
@Component
class AuditRetentionJob {
    private final JdbcClient jdbc;
    private final PlatformTx platformTx;
    private final TenantJobs tenantJobs;
    private final Clock clock;

    AuditRetentionJob(JdbcClient jdbc, PlatformTx platformTx, TenantJobs tenantJobs, Clock clock) {
        this.jdbc = jdbc;
        this.platformTx = platformTx;
        this.tenantJobs = tenantJobs;
        this.clock = clock;
    }

    @Scheduled(cron = "${kawan.jobs.audit-retention.cron:0 17 3 * * *}")
    void deleteExpiredEntries() {
        LocalDateTime cutoff = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC).minusYears(1);
        for (var tenantId : tenantJobs.tenantIds()) {
            platformTx.asRetention(() -> jdbc.sql("delete from audit_log where tenant_id = :t and occurred_at < :cutoff")
                .param("t", tenantId).param("cutoff", cutoff).update());
        }
        platformTx.asRetention(() -> jdbc.sql("delete from audit_log where tenant_id is null and occurred_at < :cutoff")
            .param("cutoff", cutoff).update());
    }
}
