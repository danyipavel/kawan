package app.kawan.members;

import app.kawan.shared.jobs.TenantJobs;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Background jobs of the members module. Each reads the injected clock (through the services), runs per tenant in
 * its own TenantTx and is idempotent.
 */
@Component
class MembersJobs {
    private final TenantJobs jobs;
    private final MembershipService memberships;
    private final MemberService members;
    private final ImportService imports;

    MembersJobs(TenantJobs jobs, MembershipService memberships, MemberService members, ImportService imports) {
        this.jobs = jobs;
        this.memberships = memberships;
        this.members = members;
        this.imports = imports;
    }

    /**
     * PL-002 SCHEDULED to ACTIVE, PL-003 renewal (current plan price and credits from the new period), PL-004 and
     * PL-005 ENDED after the end date with bookings after it cancelled.
     */
    @Scheduled(cron = "0 */5 * * * *")
    void memberships() {
        jobs.forEachTenant("membership-status", memberships::syncTenant);
    }

    /** MB-006: erase members inactive for more than 24 months without blocking charges. */
    @Scheduled(cron = "0 30 2 * * *")
    void retention() {
        jobs.forEachTenant("member-retention", members::retention);
    }

    /** MB-004: delete the uploaded files of expired dry runs. */
    @Scheduled(cron = "0 */10 * * * *")
    void expireImports() {
        jobs.forEachTenant("member-import-expiry", imports::expire);
    }
}
