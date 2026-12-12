package app.kawan.platform.training;

import app.kawan.platform.api.StaffDirectory;
import app.kawan.platform.api.TrainingQuery;
import app.kawan.shared.audit.AuditAction;
import app.kawan.shared.audit.AuditService;
import app.kawan.shared.error.ApiException;
import app.kawan.shared.error.ErrorCode;
import app.kawan.shared.error.FieldErrors;
import app.kawan.shared.i18n.Languages;
import app.kawan.shared.notify.Links;
import app.kawan.shared.notify.Mails;
import app.kawan.shared.security.AuthUser;
import app.kawan.shared.security.CurrentUser;
import app.kawan.shared.tenancy.CrossTenantGuard;
import app.kawan.shared.tenancy.TenantTx;
import app.kawan.shared.validation.Text;
import app.kawan.shared.web.PageSupport;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * REQ-WB-005 training records (13.2, 13.3): only an ADMIN records, never their own training
 * ({@code 403 SELF_TRAINING_NOT_ALLOWED}); valid through the day before the same date 12 months later; audited as
 * {@code TRAINING_RECORDED}; every other admin of the tenant gets an email without personal data.
 */
@RestController
class TrainingService implements TrainingQuery {
    record TrainingBody(String trainedOn, String trainer, Boolean quizPassed) {}

    private final TenantTx tenantTx;
    private final JdbcClient jdbc;
    private final AuditService audit;
    private final CrossTenantGuard guard;
    private final StaffDirectory directory;
    private final Mails mails;
    private final Links links;
    private final MessageSource messages;
    private final Clock clock;

    TrainingService(TenantTx tenantTx, JdbcClient jdbc, AuditService audit, CrossTenantGuard guard, StaffDirectory directory,
                    Mails mails, Links links, MessageSource messages, Clock clock) {
        this.tenantTx = tenantTx;
        this.jdbc = jdbc;
        this.audit = audit;
        this.guard = guard;
        this.directory = directory;
        this.mails = mails;
        this.links = links;
        this.messages = messages;
        this.clock = clock;
    }

    /** Last valid day of a training recorded on {@code trainedOn}. */
    static LocalDate validUntil(LocalDate trainedOn) {
        return trainedOn.plusMonths(12).minusDays(1);
    }

    @PostMapping("/api/v1/admin/users/{id}/training")
    @ResponseStatus(HttpStatus.CREATED)
    void record(@PathVariable UUID id, @RequestBody(required = false) TrainingBody body) {
        TrainingBody b = body == null ? new TrainingBody(null, null, null) : body;
        AuthUser admin = CurrentUser.require();
        UUID tenantId = admin.tenantIdOrNotFound();
        String role = tenantTx.call(tenantId, () -> jdbc.sql("select role from app_user where id = :id and status <> 'DISABLED'")
            .param("id", id).query(String.class).optional()).orElseThrow(() -> guard.notFound("app_user", id));
        if (!"STAFF".equals(role) && !"ADMIN".equals(role)) throw ApiException.notFound();
        if (id.equals(admin.userId())) throw new ApiException(ErrorCode.SELF_TRAINING_NOT_ALLOWED);

        LocalDate trainedOn = parseDate(b.trainedOn());
        // "today" in the easternmost zone: a training date cannot lie in the future anywhere
        LocalDate latest = LocalDate.now(clock.withZone(ZoneOffset.ofHours(14)));
        new FieldErrors()
            .check(trainedOn != null && !trainedOn.isAfter(latest) && trainedOn.isAfter(latest.minusYears(5)), "trainedOn")
            .check(Text.lengthBetween(b.trainer(), 1, 120), "trainer")
            .check(b.quizPassed() != null, "quizPassed")
            .throwIfAny();

        tenantTx.run(tenantId, () -> {
            jdbc.sql("""
                    insert into training_record (id, tenant_id, user_id, trained_on, valid_until, trainer, quiz_passed,
                                                 recorded_by, recorded_at)
                    values (:id, :tenant, :user, :on, :until, :trainer, :quiz, :by, :at)""")
                .param("id", UUID.randomUUID()).param("tenant", tenantId).param("user", id).param("on", trainedOn)
                .param("until", validUntil(trainedOn)).param("trainer", Text.trim(b.trainer()))
                .param("quiz", b.quizPassed()).param("by", admin.userId())
                .param("at", OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC)).update();
            audit.record(AuditAction.TRAINING_RECORDED, id);
            for (StaffDirectory.StaffMember other : directory.admins(tenantId)) {
                if (other.userId().equals(admin.userId())) continue;
                Locale locale = Locale.forLanguageTag(Languages.orDefault(other.language()));
                mails.sendAfterCommit(other.email(), messages.getMessage("mail.training.subject", null, locale),
                    messages.getMessage("mail.training.body",
                        new Object[] {PageSupport.formatDate(trainedOn, locale), links.to("/")}, locale));
            }
        });
    }

    private static LocalDate parseDate(String s) {
        try {
            return s == null ? null : LocalDate.parse(s);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    @Override
    public boolean isTrained(UUID tenantId, UUID userId, LocalDate on) {
        return tenantTx.call(tenantId, () -> jdbc.sql("""
                select count(*) from training_record t join app_user u on u.id = t.user_id
                 where t.user_id = :u and t.quiz_passed and t.trained_on <= :on and t.valid_until >= :on
                   and u.status = 'ACTIVE' and u.role in ('STAFF', 'ADMIN')""")
            .param("u", userId).param("on", on).query(Long.class).single() > 0);
    }

    @Override
    public boolean isTrained(UUID userId, LocalDate on) {
        return isTrained(TenantTx.requireActiveTenant(), userId, on);
    }

    @Override
    public Set<UUID> trainedUsers(UUID tenantId, LocalDate on) {
        return tenantTx.call(tenantId, () -> new HashSet<>(jdbc.sql("""
                select distinct t.user_id from training_record t join app_user u on u.id = t.user_id
                 where t.quiz_passed and t.trained_on <= :on and t.valid_until >= :on
                   and u.status = 'ACTIVE' and u.role in ('STAFF', 'ADMIN')""")
            .param("on", on).query(UUID.class).list()));
    }
}
