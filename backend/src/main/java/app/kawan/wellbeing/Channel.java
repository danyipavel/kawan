package app.kawan.wellbeing;

import app.kawan.platform.api.LocationInfo;
import app.kawan.platform.api.LocationQuery;
import app.kawan.platform.api.StaffDirectory;
import app.kawan.platform.api.TrainingQuery;
import app.kawan.shared.audit.AuditAction;
import app.kawan.shared.audit.AuditService;
import app.kawan.shared.tenancy.TenantTx;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Discreet channel state and readiness (REQ-PLT-008 with 13.2): enabling needs an emergency number, at least one
 * active crisis line, at least one trained ADMIN and one trained STAFF of the location or a second trained ADMIN.
 * When readiness lapses the channel switches to disabled automatically and every admin gets an email.
 */
@Component
class Channel {
    private final TenantTx tenantTx;
    private final JdbcClient jdbc;
    private final CrisisLines crisisLines;
    private final StaffDirectory directory;
    private final TrainingQuery training;
    private final LocationQuery locations;
    private final AuditService audit;
    private final WellbeingMails mails;
    private final WbSupport support;

    Channel(TenantTx tenantTx, JdbcClient jdbc, CrisisLines crisisLines, StaffDirectory directory, TrainingQuery training,
            LocationQuery locations, AuditService audit, WellbeingMails mails, WbSupport support) {
        this.tenantTx = tenantTx;
        this.jdbc = jdbc;
        this.crisisLines = crisisLines;
        this.directory = directory;
        this.training = training;
        this.locations = locations;
        this.audit = audit;
        this.mails = mails;
        this.support = support;
    }

    boolean isEnabled(UUID tenantId, UUID locationId) {
        return tenantTx.call(tenantId, () -> jdbc.sql("select enabled from wb_channel where location_id = :l")
            .param("l", locationId).query(Boolean.class).optional().orElse(false));
    }

    boolean isReady(LocationInfo location) {
        UUID tenantId = location.tenantId();
        if (location.emergencyNumber() == null || location.emergencyNumber().isBlank()) return false;
        if (crisisLines.active(tenantId, location.id()).isEmpty()) return false;
        LocalDate today = support.today(location.timeZone());
        Set<UUID> trained = training.trainedUsers(tenantId, today);
        long trainedAdmins = 0, trainedStaff = 0;
        for (StaffDirectory.StaffMember m : directory.staffAndAdmins(tenantId)) {
            if (!trained.contains(m.userId())) continue;
            if ("ADMIN".equals(m.role())) trainedAdmins++;
            else if ("STAFF".equals(m.role()) && m.locationIds().contains(location.id())) trainedStaff++;
        }
        return trainedAdmins >= 1 && (trainedAdmins >= 2 || trainedStaff >= 1);
    }

    void setEnabled(UUID tenantId, UUID locationId, boolean enabled) {
        tenantTx.run(tenantId, () -> jdbc.sql("""
                insert into wb_channel (location_id, tenant_id, enabled, changed_at) values (:l, :t, :e, :at)
                on conflict (location_id) do update set enabled = excluded.enabled, changed_at = excluded.changed_at""")
            .param("l", locationId).param("t", tenantId).param("e", enabled).param("at", WbSupport.utc(support.now()))
            .update());
    }

    /**
     * Disables the channel of the location if it is enabled but no longer ready (training expired, crisis lines
     * deactivated); audits {@code CHANNEL_DISABLED} without actor and emails every admin. Returns whether it lapsed.
     */
    boolean lapseIfNotReady(LocationInfo location) {
        UUID tenantId = location.tenantId();
        return tenantTx.call(tenantId, () -> {
            if (!isEnabled(tenantId, location.id()) || isReady(location)) return false;
            setEnabled(tenantId, location.id(), false);
            audit.record(AuditAction.CHANNEL_DISABLED, tenantId, null, location.id());
            mails.toStaff(mails.allAdmins(tenantId), "lapse", location.name());
            return true;
        });
    }

    /** Readiness lapse for every enabled channel of the tenant (job). */
    void lapseCheck(UUID tenantId) {
        List<UUID> enabled = tenantTx.call(tenantId, () -> jdbc.sql("select location_id from wb_channel where enabled")
            .query(UUID.class).list());
        for (UUID locationId : enabled) locations.find(tenantId, locationId).ifPresent(this::lapseIfNotReady);
    }
}
