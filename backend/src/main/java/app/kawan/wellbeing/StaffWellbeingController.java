package app.kawan.wellbeing;

import app.kawan.platform.api.LocationInfo;
import app.kawan.platform.api.LocationQuery;
import app.kawan.shared.audit.AuditAction;
import app.kawan.shared.audit.AuditService;
import app.kawan.shared.error.ApiException;
import app.kawan.shared.error.ErrorCode;
import app.kawan.shared.error.FieldErrors;
import app.kawan.shared.security.AuthUser;
import app.kawan.shared.tenancy.CrossTenantGuard;
import app.kawan.shared.tenancy.TenantTx;
import app.kawan.shared.validation.Text;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Staff side of the wellbeing core (access matrix 7.1; REQ-WB-006, -008, -009, -011, -013).
 *
 * <p>Every endpoint first requires valid training ({@code 403 TRAINING_REQUIRED}). A request of another tenant or of a
 * location the caller has no right to answers {@code 404}; content endpoints answer {@code 404} to everybody but the
 * claimer. The queue shows metadata only.
 */
@RestController
class StaffWellbeingController {
    static final List<String> STEPS = List.of("NOTICE", "CHECK_IN", "LISTEN", "HAND_OFF", "STAY_OPEN");
    static final Set<String> HAND_OFF_TYPES = Set.of("NONE", "PEER_SUPPORT", "PROFESSIONAL", "TELEHEALTH", "CRISIS_LINE", "EMERGENCY");

    record QueueItem(UUID id, UUID locationId, String status, long ageMinutes, String deadline, UUID claimedBy) {}

    record MessageView(String from, String at, String text) {}

    record ContactView(String email, String whatsapp) {}

    record StepView(String step, String title, String guidance, boolean done, String doneAt, String handOffType,
                    String followUpDate) {}

    record RequestView(UUID id, UUID locationId, String status, String submittedAt, String deadline, List<MessageView> messages,
                       ContactView contact, List<StepView> steps, String guide, String roleBoundaryReminder,
                       String acuteDangerHint) {}

    record StepBody(String step, String handOffType, String followUpDate) {}

    private static final Set<String> STEP_FIELDS = Set.of("step", "handOffType", "followUpDate");

    /** REQ-WB-008: no free text exists; any field not listed in {@link StepBody} is refused with 422 naming it. */
    private static StepBody stepBody(Map<String, Object> raw) {
        if (raw == null) return new StepBody(null, null, null);
        FieldErrors errors = new FieldErrors();
        for (var e : raw.entrySet()) {
            if (!STEP_FIELDS.contains(e.getKey())) errors.add(e.getKey());
            else if (e.getValue() != null && !(e.getValue() instanceof String)) errors.add(e.getKey());
        }
        errors.throwIfAny();
        return new StepBody((String) raw.get("step"), (String) raw.get("handOffType"), (String) raw.get("followUpDate"));
    }

    record TextBody(String text) {}

    record AcuteDanger(String emergencyNumber, String nationalEmergencyNumber, List<PublicRequests.CrisisLineView> crisisLines,
                       String crisisPageUrl, String instruction) {}

    private final TenantTx tenantTx;
    private final JdbcClient jdbc;
    private final RequestStore store;
    private final CrossTenantGuard guard;
    private final AuditService audit;
    private final LocationQuery locations;
    private final PublicRequests publicRequests;
    private final WellbeingMails mails;
    private final MessageSource messages;
    private final WbSupport support;

    StaffWellbeingController(TenantTx tenantTx, JdbcClient jdbc, RequestStore store, CrossTenantGuard guard, AuditService audit,
                             LocationQuery locations, PublicRequests publicRequests, WellbeingMails mails,
                             MessageSource messages, WbSupport support) {
        this.tenantTx = tenantTx;
        this.jdbc = jdbc;
        this.store = store;
        this.guard = guard;
        this.audit = audit;
        this.locations = locations;
        this.publicRequests = publicRequests;
        this.mails = mails;
        this.messages = messages;
        this.support = support;
    }

    // ---------- queue ----------

    @GetMapping("/api/v1/staff/wellbeing/queue")
    List<QueueItem> queue() {
        AuthUser user = support.requireTrained();
        Instant now = support.now();
        List<RequestStore.Request> rows = tenantTx.call(user.tenantIdOrNotFound(), () -> store.where("status <> 'CLOSED'", now));
        return rows.stream()
            .filter(r -> WbSupport.canSee(user, r.locationId()))
            .sorted(Comparator.comparingInt((RequestStore.Request r) -> RequestStore.ESCALATED.equals(r.status()) ? 0
                    : RequestStore.OPEN.equals(r.status()) ? 1 : 2)
                .thenComparing(RequestStore.Request::submittedAt))
            .map(r -> new QueueItem(r.id(), r.locationId(), r.status(), Duration.between(r.submittedAt(), now).toMinutes(),
                WbSupport.iso(r.deadline()), r.claimedBy()))
            .toList();
    }

    // ---------- claim ----------

    /** The request if it exists in the caller's tenant and at a location the caller may see, else 404. */
    private RequestStore.Request visible(AuthUser user, UUID id) {
        RequestStore.Request r = tenantTx.call(user.tenantIdOrNotFound(), () -> store.find(id))
            .orElseThrow(() -> guard.notFound("wb_request", id));
        if (!WbSupport.canSee(user, r.locationId())) throw ApiException.notFound();
        return r;
    }

    @PostMapping("/api/v1/staff/wellbeing/requests/{id}/claim")
    Map<String, String> claim(@PathVariable UUID id) {
        AuthUser user = support.requireTrained();
        UUID tenantId = user.tenantIdOrNotFound();
        visible(user, id);
        Instant now = support.now();
        tenantTx.run(tenantId, () -> {
            int updated = jdbc.sql("""
                    update wb_request set status = 'IN_PROGRESS', claimed_by = :me, claimed_at = :now, last_activity_at = :now,
                           close_warning_for = null, next_reminder_at = null
                     where id = :id and status in ('OPEN', 'ESCALATED')""")
                .param("id", id).param("me", user.userId()).param("now", WbSupport.utc(now)).update();
            if (updated == 0) {
                String status = store.find(id).map(RequestStore.Request::status).orElseThrow(ApiException::notFound);
                throw new ApiException(RequestStore.IN_PROGRESS.equals(status) ? ErrorCode.ALREADY_CLAIMED : ErrorCode.INVALID_TRANSITION);
            }
            RequestStore.Request r = store.find(id).orElseThrow(ApiException::notFound);
            // minutes to claim of the first claim (13.3 statistics)
            jdbc.sql("update wb_statistic set seconds_to_claim = :s where id = :id and seconds_to_claim is null")
                .param("id", r.statisticId())
                .param("s", (int) Math.min(Integer.MAX_VALUE, Duration.between(r.submittedAt(), now).toSeconds())).update();
            audit.record(AuditAction.WB_REQUEST_CLAIMED, id);
            audit.record(AuditAction.WB_STATUS_CHANGED, id);
        });
        return Map.of("status", RequestStore.IN_PROGRESS);
    }

    // ---------- claimer-only content ----------

    /** Content endpoints: trained, visible, and the caller is the claimer; everybody else gets 404 (7.1). */
    private RequestStore.Request claimed(AuthUser user, UUID id) {
        RequestStore.Request r = visible(user, id);
        if (!user.userId().equals(r.claimedBy())) throw ApiException.notFound();
        return r;
    }

    private static void requireOpen(RequestStore.Request r) {
        if (!RequestStore.IN_PROGRESS.equals(r.status())) throw new ApiException(ErrorCode.INVALID_TRANSITION);
    }

    @GetMapping("/api/v1/staff/wellbeing/requests/{id}")
    RequestView view(@PathVariable UUID id) {
        AuthUser user = support.requireTrained();
        UUID tenantId = user.tenantIdOrNotFound();
        RequestStore.Request r = claimed(user, id);
        Locale locale = LocaleContextHolder.getLocale();
        return tenantTx.call(tenantId, () -> {
            List<MessageView> msgs = store.messages(tenantId, id, null).stream()
                .map(m -> new MessageView(m.author(), WbSupport.iso(m.at()), m.text())).toList();
            RequestStore.Contact c = store.contact(r);
            List<RequestStore.Step> recorded = store.steps(id);
            List<StepView> steps = new ArrayList<>();
            for (String step : STEPS) {
                RequestStore.Step last = null;
                for (RequestStore.Step s : recorded) if (s.step().equals(step)) last = s;
                steps.add(new StepView(step, msg("wb.step." + step + ".title", locale), msg("wb.step." + step + ".guidance", locale),
                    last != null, last == null ? null : WbSupport.iso(last.at()), last == null ? null : last.handOffType(),
                    last == null || last.followUpDate() == null ? null : last.followUpDate().toString()));
            }
            audit.record(AuditAction.WB_REQUEST_VIEWED, id);
            return new RequestView(id, r.locationId(), r.status(), WbSupport.iso(r.submittedAt()), WbSupport.iso(r.deadline()),
                msgs, c == null ? null : new ContactView(c.email(), c.whatsapp()), steps, msg("wb.guide", locale),
                msg("wb.roleBoundary", locale), msg("wb.acute.hint", locale));
        });
    }

    private String msg(String key, Locale locale) { return messages.getMessage(key, null, locale); }

    @PostMapping("/api/v1/staff/wellbeing/requests/{id}/replies")
    @ResponseStatus(HttpStatus.CREATED)
    void reply(@PathVariable UUID id, @RequestBody(required = false) TextBody body) {
        AuthUser user = support.requireTrained();
        UUID tenantId = user.tenantIdOrNotFound();
        claimed(user, id);
        String text = body == null ? null : body.text();
        tenantTx.run(tenantId, () -> {
            RequestStore.Request r = store.lock(id).orElseThrow(ApiException::notFound);
            requireOpen(r);
            if (!Text.lengthBetween(text, 1, PublicRequests.MAX_MESSAGE)) throw new ApiException(ErrorCode.INVALID_MESSAGE);
            Instant now = support.now();
            store.addMessage(tenantId, id, RequestStore.STAFF, text.strip(), now);
            jdbc.sql("update wb_request set staff_replied = true, last_activity_at = :now where id = :id")
                .param("id", id).param("now", WbSupport.utc(now)).update();
            audit.record(AuditAction.WB_REPLY_SENT, id);
            RequestStore.Contact contact = store.contact(r);
            if (contact != null && contact.email() != null) mails.replyNotice(contact.email(), r.language());
        });
    }

    @PostMapping("/api/v1/staff/wellbeing/requests/{id}/steps")
    Map<String, String> step(@PathVariable UUID id, @RequestBody(required = false) Map<String, Object> body) {
        AuthUser user = support.requireTrained();
        UUID tenantId = user.tenantIdOrNotFound();
        RequestStore.Request found = claimed(user, id);
        StepBody b = stepBody(body);
        tenantTx.run(tenantId, () -> {
            RequestStore.Request r = store.lock(id).orElseThrow(ApiException::notFound);
            requireOpen(r);
            LocationInfo location = locations.find(tenantId, found.locationId()).orElseThrow(ApiException::notFound);
            LocalDate today = support.today(location.timeZone());
            String step = b.step();
            boolean handOff = "HAND_OFF".equals(step), stayOpen = "STAY_OPEN".equals(step);
            LocalDate date = WbSupport.parseDate(b.followUpDate());
            new FieldErrors()
                .check(step != null && STEPS.contains(step), "step")
                .check(handOff ? b.handOffType() != null && HAND_OFF_TYPES.contains(b.handOffType()) : b.handOffType() == null,
                    "handOffType")
                .check(stayOpen ? date != null && date.isAfter(today) && !date.isAfter(today.plusDays(21)) : b.followUpDate() == null,
                    "followUpDate")
                .throwIfAny();
            Instant now = support.now();
            store.addStep(tenantId, id, step, handOff ? b.handOffType() : null, stayOpen ? date : null, user.userId(), now);
            store.touch(id, now);
            if (handOff && r.statisticId() != null) {
                jdbc.sql("update wb_statistic set hand_off_type = :type where id = :id")
                    .param("id", r.statisticId()).param("type", b.handOffType()).update();
            }
            if (stayOpen) {
                jdbc.sql("update wb_request set follow_up_date = :d, follow_up_reminded = false where id = :id")
                    .param("id", id).param("d", date).update();
            }
        });
        return Map.of("step", b.step());
    }

    @PostMapping("/api/v1/staff/wellbeing/requests/{id}/close")
    Map<String, String> close(@PathVariable UUID id) {
        AuthUser user = support.requireTrained();
        UUID tenantId = user.tenantIdOrNotFound();
        claimed(user, id);
        tenantTx.run(tenantId, () -> {
            RequestStore.Request r = store.lock(id).orElseThrow(ApiException::notFound);
            requireOpen(r);
            jdbc.sql("update wb_request set status = 'CLOSED', closed_at = :now where id = :id")
                .param("id", id).param("now", WbSupport.utc(support.now())).update();
            audit.record(AuditAction.WB_STATUS_CHANGED, id);
        });
        return Map.of("status", RequestStore.CLOSED);
    }

    /** REQ-WB-009: emergency number, crisis lines and the stay-with-the-person instruction at once. */
    @PostMapping("/api/v1/staff/wellbeing/requests/{id}/acute-danger")
    AcuteDanger acuteDanger(@PathVariable UUID id) {
        AuthUser user = support.requireTrained();
        UUID tenantId = user.tenantIdOrNotFound();
        RequestStore.Request r = claimed(user, id);
        LocationInfo location = locations.find(tenantId, r.locationId()).orElseThrow(ApiException::notFound);
        PublicRequests.CrisisView crisis = publicRequests.crisis(location);
        tenantTx.run(tenantId, () -> audit.record(AuditAction.ACUTE_DANGER_SHOWN, id));
        return new AcuteDanger(crisis.emergencyNumber(), crisis.nationalEmergencyNumber(), crisis.lines(), crisis.crisisPageUrl(),
            msg("wb.acute.instruction", LocaleContextHolder.getLocale()));
    }
}
