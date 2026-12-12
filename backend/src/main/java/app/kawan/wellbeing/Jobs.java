package app.kawan.wellbeing;

import app.kawan.platform.api.LocationInfo;
import app.kawan.platform.api.LocationQuery;
import app.kawan.platform.api.StaffDirectory;
import app.kawan.platform.api.StaffDirectory.StaffMember;
import app.kawan.platform.api.TrainingQuery;
import app.kawan.platform.api.UserAccessChanged;
import app.kawan.shared.audit.AuditAction;
import app.kawan.shared.audit.AuditService;
import app.kawan.shared.jobs.TenantJobs;
import app.kawan.shared.tenancy.TenantTx;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Background work of the wellbeing module, one tenant at a time (TenantJobs), reading the injected clock and
 * idempotent. Order per tenant:
 * <ol>
 *   <li>claims of users who lost role, location or valid training return to ESCALATED, admins are notified (13.2);</li>
 *   <li>OPEN requests past their deadline become ESCALATED, trained admins get one mail each (WB-007);</li>
 *   <li>reminders every 24 h while ESCALATED (WB-007); OPEN and ESCALATED requests are never auto-closed (13.1);</li>
 *   <li>IN_PROGRESS requests: claimer warned 3 days before, closed after 14 days without activity (13.1, 13.3);</li>
 *   <li>follow-up reminders at 09:00 location time on the chosen date (WB-008);</li>
 *   <li>retention: closed requests 30 days after closing; unanswered ones 60 days after submission (WB-011, 13.1);</li>
 *   <li>readiness lapse disables the channel and mails the admins (13.2).</li>
 * </ol>
 * Mails never contain content or tracking codes.
 */
@Component
class Jobs {
    static final Duration REMINDER_EVERY = Duration.ofHours(24);
    static final Duration AUTO_CLOSE_AFTER = Duration.ofDays(14);
    static final Duration AUTO_CLOSE_WARNING = Duration.ofDays(11);
    static final Duration KEEP_CLOSED = Duration.ofDays(30);
    static final Duration KEEP_UNANSWERED = Duration.ofDays(60);
    static final LocalTime FOLLOW_UP_AT = LocalTime.of(9, 0);

    private final TenantJobs tenantJobs;
    private final TenantTx tenantTx;
    private final JdbcClient jdbc;
    private final RequestStore store;
    private final LocationQuery locations;
    private final StaffDirectory directory;
    private final TrainingQuery training;
    private final AuditService audit;
    private final WellbeingMails mails;
    private final Channel channel;
    private final WbSupport support;

    Jobs(TenantJobs tenantJobs, TenantTx tenantTx, JdbcClient jdbc, RequestStore store, LocationQuery locations,
         StaffDirectory directory, TrainingQuery training, AuditService audit, WellbeingMails mails, Channel channel,
         WbSupport support) {
        this.tenantJobs = tenantJobs;
        this.tenantTx = tenantTx;
        this.jdbc = jdbc;
        this.store = store;
        this.locations = locations;
        this.directory = directory;
        this.training = training;
        this.audit = audit;
        this.mails = mails;
        this.channel = channel;
        this.support = support;
    }

    @Scheduled(cron = "0 */5 * * * *")
    void run() {
        tenantJobs.forEachTenant("wellbeing", this::runTenant);
    }

    void runTenant(UUID tenantId) {
        Instant now = support.now();
        Map<UUID, LocationInfo> locs = locations.list(tenantId).stream()
            .collect(Collectors.toMap(LocationInfo::id, Function.identity()));
        returnLostClaims(tenantId, locs, now);
        escalate(tenantId, locs, now);
        remind(tenantId, locs, now);
        autoClose(tenantId, locs, now);
        followUpReminders(tenantId, locs, now);
        retention(tenantId, now);
        channel.lapseCheck(tenantId);
    }

    /** UserAccessChanged (13.2): a claimer who lost role or location gives the request back at once. */
    @EventListener
    void onAccessChanged(UserAccessChanged event) {
        tenantTx.run(event.tenantId(), () -> {
            Map<UUID, LocationInfo> locs = locations.list(event.tenantId()).stream()
                .collect(Collectors.toMap(LocationInfo::id, Function.identity()));
            returnLostClaims(event.tenantId(), locs, support.now());
        });
    }

    private LocalDate today(Map<UUID, LocationInfo> locs, UUID locationId) {
        LocationInfo l = locs.get(locationId);
        return support.today(l == null ? WbSupport.DEFAULT_ZONE : l.timeZone());
    }

    private String locationName(Map<UUID, LocationInfo> locs, UUID locationId) {
        LocationInfo l = locs.get(locationId);
        return l == null ? "" : l.name();
    }

    void returnLostClaims(UUID tenantId, Map<UUID, LocationInfo> locs, Instant now) {
        List<RequestStore.Request> claimed = store.where("status = 'IN_PROGRESS' and claimed_by is not null", now);
        if (claimed.isEmpty()) return;
        Map<UUID, StaffMember> staff = directory.staffAndAdmins(tenantId).stream()
            .collect(Collectors.toMap(StaffMember::userId, Function.identity()));
        Map<LocalDate, Set<UUID>> trainedOn = new HashMap<>();
        for (RequestStore.Request r : claimed) {
            StaffMember claimer = staff.get(r.claimedBy());
            LocalDate today = today(locs, r.locationId());
            Set<UUID> trained = trainedOn.computeIfAbsent(today, d -> training.trainedUsers(tenantId, d));
            boolean keeps = claimer != null && trained.contains(claimer.userId())
                && ("ADMIN".equals(claimer.role()) || ("STAFF".equals(claimer.role()) && claimer.locationIds().contains(r.locationId())));
            if (keeps) continue;
            store.escalate(r.id(), now);
            audit.record(AuditAction.WB_STATUS_CHANGED, tenantId, null, r.id());
            mails.toStaff(mails.allAdmins(tenantId), "returned", locationName(locs, r.locationId()));
        }
    }

    void escalate(UUID tenantId, Map<UUID, LocationInfo> locs, Instant now) {
        for (RequestStore.Request r : store.where("status = 'OPEN' and deadline < :now", now)) {
            store.escalate(r.id(), now);
            audit.record(AuditAction.WB_STATUS_CHANGED, tenantId, null, r.id());
            mails.toStaff(mails.trainedAdminsOrAll(tenantId, today(locs, r.locationId())), "escalation",
                locationName(locs, r.locationId()));
        }
    }

    void remind(UUID tenantId, Map<UUID, LocationInfo> locs, Instant now) {
        for (RequestStore.Request r : store.where("status = 'ESCALATED' and next_reminder_at <= :now", now)) {
            Instant next = r.nextReminderAt();
            while (!next.isAfter(now)) next = next.plus(REMINDER_EVERY);
            jdbc.sql("update wb_request set next_reminder_at = :next where id = :id")
                .param("id", r.id()).param("next", WbSupport.utc(next)).update();
            mails.toStaff(mails.trainedAdminsOrAll(tenantId, today(locs, r.locationId())), "reminder",
                locationName(locs, r.locationId()));
        }
    }

    void autoClose(UUID tenantId, Map<UUID, LocationInfo> locs, Instant now) {
        List<RequestStore.Request> inProgress = store.where("status = 'IN_PROGRESS' and last_activity_at is not null", now);
        if (inProgress.isEmpty()) return;
        Map<UUID, StaffMember> staff = directory.staffAndAdmins(tenantId).stream()
            .collect(Collectors.toMap(StaffMember::userId, Function.identity()));
        for (RequestStore.Request r : inProgress) {
            Instant activity = r.lastActivityAt();
            if (now.isAfter(activity.plus(AUTO_CLOSE_WARNING)) && !activity.equals(r.closeWarningFor())) {
                jdbc.sql("update wb_request set close_warning_for = :a where id = :id")
                    .param("id", r.id()).param("a", WbSupport.utc(activity)).update();
                StaffMember claimer = r.claimedBy() == null ? null : staff.get(r.claimedBy());
                if (claimer != null) mails.toStaff(claimer.email(), claimer.language(), "closeWarning", locationName(locs, r.locationId()));
            }
            if (now.isAfter(activity.plus(AUTO_CLOSE_AFTER))) {
                jdbc.sql("update wb_request set status = 'CLOSED', closed_at = :now where id = :id")
                    .param("id", r.id()).param("now", WbSupport.utc(now)).update();
                audit.record(AuditAction.WB_STATUS_CHANGED, tenantId, null, r.id());
            }
        }
    }

    void followUpReminders(UUID tenantId, Map<UUID, LocationInfo> locs, Instant now) {
        List<RequestStore.Request> due = store.where(
            "status = 'IN_PROGRESS' and follow_up_date is not null and not follow_up_reminded and claimed_by is not null", now);
        if (due.isEmpty()) return;
        Map<UUID, StaffMember> staff = directory.staffAndAdmins(tenantId).stream()
            .collect(Collectors.toMap(StaffMember::userId, Function.identity()));
        for (RequestStore.Request r : due) {
            LocationInfo l = locs.get(r.locationId());
            Instant at = r.followUpDate().atTime(FOLLOW_UP_AT).atZone(l == null ? WbSupport.DEFAULT_ZONE : l.timeZone()).toInstant();
            if (now.isBefore(at)) continue;
            jdbc.sql("update wb_request set follow_up_reminded = true where id = :id").param("id", r.id()).update();
            StaffMember claimer = staff.get(r.claimedBy());
            if (claimer != null) mails.toStaff(claimer.email(), claimer.language(), "followUp", locationName(locs, r.locationId()));
        }
    }

    void retention(UUID tenantId, Instant now) {
        for (RequestStore.Request r : store.where("status = 'CLOSED' and closed_at < :now", now)) {
            if (now.isAfter(r.closedAt().plus(KEEP_CLOSED))) store.delete(r, false);
        }
        for (RequestStore.Request r : store.where("status in ('OPEN', 'ESCALATED')", now)) {
            Instant from = r.staffReplied() && r.lastActivityAt() != null ? r.lastActivityAt() : r.submittedAt();
            if (now.isAfter(from.plus(KEEP_UNANSWERED))) store.delete(r, false);
        }
    }
}
