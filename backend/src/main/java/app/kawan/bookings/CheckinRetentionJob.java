package app.kawan.bookings;

import app.kawan.members.api.MembershipQuery;
import app.kawan.shared.jobs.TenantJobs;
import app.kawan.shared.tenancy.TenantTx;
import java.time.Clock;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.UUID;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * REQ-MB-006: deletes check-ins older than 24 months (measured in the tenant's zone with the PL-003 clamp rule) per
 * tenant. Reads the injected clock; idempotent.
 */
@Component
class CheckinRetentionJob {
    private final TenantJobs jobs;
    private final TenantTx tenantTx;
    private final BookingStore store;
    private final MembershipQuery memberships;
    private final Clock clock;

    CheckinRetentionJob(TenantJobs jobs, TenantTx tenantTx, BookingStore store, MembershipQuery memberships, Clock clock) {
        this.jobs = jobs;
        this.tenantTx = tenantTx;
        this.store = store;
        this.memberships = memberships;
        this.clock = clock;
    }

    @Scheduled(cron = "0 45 2 * * *")
    void deleteOldCheckins() {
        Instant now = clock.instant();
        jobs.forEachTenant("checkin-retention", tenantId -> deleteFor(tenantId, now));
    }

    void deleteFor(UUID tenantId, Instant now) {
        tenantTx.run(tenantId, () -> {
            Instant cutoff = ZonedDateTime.ofInstant(now, memberships.zone(tenantId)).minusMonths(24).toInstant();
            store.deleteCheckinsBefore(cutoff);
        });
    }
}
