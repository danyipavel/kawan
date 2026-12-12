package app.kawan.wellbeing;

import app.kawan.shared.crypto.FieldCrypto;
import app.kawan.shared.tenancy.TenantTx;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * SQL and field encryption for discreet requests. Every method must run inside a {@link TenantTx} of the request's
 * tenant. Texts and contact details are encrypted with the tenant's data key; the associated data binds each value to
 * its tenant, record and field (REQ-WB-003).
 */
@Component
class RequestStore {
    static final String OPEN = "OPEN", ESCALATED = "ESCALATED", IN_PROGRESS = "IN_PROGRESS", CLOSED = "CLOSED";
    static final String SUBMITTER = "SUBMITTER", STAFF = "STAFF";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    record Request(UUID id, UUID tenantId, UUID locationId, UUID statisticId, String language, String status,
                   Instant submittedAt, Instant deadline, Instant escalatedAt, Instant nextReminderAt, UUID claimedBy,
                   Instant claimedAt, Instant lastActivityAt, Instant closeWarningFor, Instant closedAt, boolean staffReplied,
                   byte[] contact, LocalDate followUpDate, boolean followUpReminded) {}

    record Message(UUID id, String author, Instant at, String text) {}

    record Step(String step, String handOffType, LocalDate followUpDate, Instant at) {}

    record Contact(String email, String whatsapp) {}

    static final RowMapper<Request> MAPPER = (rs, n) -> new Request(rs.getObject("id", UUID.class),
        rs.getObject("tenant_id", UUID.class), rs.getObject("location_id", UUID.class),
        rs.getObject("statistic_id", UUID.class), rs.getString("language"), rs.getString("status"),
        WbSupport.instant(rs, "submitted_at"), WbSupport.instant(rs, "deadline"), WbSupport.instant(rs, "escalated_at"),
        WbSupport.instant(rs, "next_reminder_at"), rs.getObject("claimed_by", UUID.class), WbSupport.instant(rs, "claimed_at"),
        WbSupport.instant(rs, "last_activity_at"), WbSupport.instant(rs, "close_warning_for"),
        WbSupport.instant(rs, "closed_at"), rs.getBoolean("staff_replied"), rs.getBytes("contact"),
        rs.getObject("follow_up_date", LocalDate.class), rs.getBoolean("follow_up_reminded"));

    static final String COLUMNS = "id, tenant_id, location_id, statistic_id, language, status, submitted_at, deadline, "
        + "escalated_at, next_reminder_at, claimed_by, claimed_at, last_activity_at, close_warning_for, closed_at, "
        + "staff_replied, contact, follow_up_date, follow_up_reminded";

    private final JdbcClient jdbc;
    private final FieldCrypto crypto;

    RequestStore(JdbcClient jdbc, FieldCrypto crypto) {
        this.jdbc = jdbc;
        this.crypto = crypto;
    }

    Optional<Request> find(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from wb_request where id = :id").param("id", id).query(MAPPER).optional();
    }

    /** Row-locking read, for state changes. */
    Optional<Request> lock(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from wb_request where id = :id for update").param("id", id).query(MAPPER).optional();
    }

    List<Request> where(String condition, Instant now) {
        return jdbc.sql("select " + COLUMNS + " from wb_request where " + condition + " order by submitted_at, id")
            .param("now", WbSupport.utc(now)).query(MAPPER).list();
    }

    void insert(UUID tenantId, UUID id, UUID locationId, UUID statisticId, String codeHash, String language, Instant now,
                Instant deadline, Contact contact, String consentVersion) {
        byte[] sealedContact = contact == null ? null
            : crypto.encryptString(tenantId, JSON.writeValueAsString(contact), FieldCrypto.aad(tenantId, id, "contact"));
        jdbc.sql("""
                insert into wb_request (id, tenant_id, location_id, statistic_id, code_hash, language, status, submitted_at,
                                        deadline, contact, consent_version, consent_at)
                values (:id, :t, :l, :s, :hash, :lang, 'OPEN', :now, :deadline, :contact, :consent, :consentAt)""")
            .param("id", id).param("t", tenantId).param("l", locationId).param("s", statisticId).param("hash", codeHash)
            .param("lang", language).param("now", WbSupport.utc(now)).param("deadline", WbSupport.utc(deadline))
            .param("contact", sealedContact).param("consent", contact == null ? null : consentVersion)
            .param("consentAt", contact == null ? null : WbSupport.utc(now))
            .update();
    }

    Contact contact(Request r) {
        if (r.contact() == null) return null;
        String json = crypto.decryptString(r.tenantId(), r.contact(), FieldCrypto.aad(r.tenantId(), r.id(), "contact"));
        return JSON.readValue(json, Contact.class);
    }

    void addMessage(UUID tenantId, UUID requestId, String author, String text, Instant at) {
        UUID id = UUID.randomUUID();
        byte[] body = crypto.encryptString(tenantId, text, FieldCrypto.aad(tenantId, id, "body"));
        jdbc.sql("""
                insert into wb_message (id, tenant_id, request_id, author, created_at, body)
                values (:id, :t, :r, :author, :at, :body)""")
            .param("id", id).param("t", tenantId).param("r", requestId).param("author", author)
            .param("at", WbSupport.utc(at)).param("body", body).update();
    }

    List<Message> messages(UUID tenantId, UUID requestId, String authorOrNull) {
        String filter = authorOrNull == null ? "" : " and author = :author";
        var spec = jdbc.sql("select id, author, created_at, body from wb_message where request_id = :r" + filter + " order by seq")
            .param("r", requestId);
        if (authorOrNull != null) spec = spec.param("author", authorOrNull);
        return spec.query((rs, n) -> {
            UUID id = rs.getObject("id", UUID.class);
            String text = crypto.decryptString(tenantId, rs.getBytes("body"), FieldCrypto.aad(tenantId, id, "body"));
            return new Message(id, rs.getString("author"), WbSupport.instant(rs, "created_at"), text);
        }).list();
    }

    List<Step> steps(UUID requestId) {
        return jdbc.sql("select step, hand_off_type, follow_up_date, recorded_at from wb_step where request_id = :r order by seq")
            .param("r", requestId)
            .query((rs, n) -> new Step(rs.getString("step"), rs.getString("hand_off_type"),
                rs.getObject("follow_up_date", LocalDate.class), WbSupport.instant(rs, "recorded_at")))
            .list();
    }

    void addStep(UUID tenantId, UUID requestId, String step, String handOffType, LocalDate followUpDate, UUID by, Instant at) {
        jdbc.sql("""
                insert into wb_step (id, tenant_id, request_id, step, hand_off_type, follow_up_date, recorded_by, recorded_at)
                values (:id, :t, :r, :step, :type, :date, :by, :at)""")
            .param("id", UUID.randomUUID()).param("t", tenantId).param("r", requestId).param("step", step)
            .param("type", handOffType).param("date", followUpDate).param("by", by).param("at", WbSupport.utc(at)).update();
    }

    void touch(UUID requestId, Instant at) {
        jdbc.sql("update wb_request set last_activity_at = :at where id = :id")
            .param("id", requestId).param("at", WbSupport.utc(at)).update();
    }

    /** Deletes the request with its messages, steps and contact. The anonymous statistic stays unless told otherwise. */
    void delete(Request r, boolean withStatistic) {
        jdbc.sql("delete from wb_request where id = :id").param("id", r.id()).update();
        if (withStatistic && r.statisticId() != null) {
            jdbc.sql("delete from wb_statistic where id = :id").param("id", r.statisticId()).update();
        }
    }

    void escalate(UUID requestId, Instant now) {
        jdbc.sql("""
                update wb_request set status = 'ESCALATED', escalated_at = :now, next_reminder_at = :next, claimed_by = null,
                       close_warning_for = null
                 where id = :id""")
            .param("id", requestId).param("now", WbSupport.utc(now)).param("next", WbSupport.utc(now.plus(Jobs.REMINDER_EVERY)))
            .update();
    }
}
