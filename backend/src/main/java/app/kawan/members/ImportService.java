package app.kawan.members;

import app.kawan.members.api.MemberStatus;
import app.kawan.shared.audit.AuditAction;
import app.kawan.shared.audit.AuditService;
import app.kawan.shared.crypto.FieldCrypto;
import app.kawan.shared.error.ApiException;
import app.kawan.shared.error.ErrorCode;
import app.kawan.shared.error.FieldErrors;
import app.kawan.shared.tenancy.CrossTenantGuard;
import app.kawan.shared.tenancy.TenantTx;
import app.kawan.shared.validation.Text;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * MB-004 member import, generic format (docs/requirements/import-formats.md, 13.3). A dry run evaluates the file and
 * stores it encrypted for one hour; confirming re-evaluates the stored file and applies creates and updates in one
 * transaction. The file is deleted when it is applied or the dry run expires.
 */
@Service
class ImportService {
    static final long MAX_BYTES = 5L * 1024 * 1024;
    static final int MAX_ROWS = 5_000;
    static final Duration VALIDITY = Duration.ofHours(1);
    static final String GENERIC = "GENERIC";
    static final List<String> REQUIRED_COLUMNS = List.of("external_id", "full_name", "email", "adult_confirmed");

    enum Action { CREATE, UPDATE, SKIP, REJECT }

    /** One evaluated row; {@code member} is set for updates and skips, {@code fields} for creates and updates. */
    record Row(int line, Action action, String reason, UUID member, MemberService.Fields fields, String externalId) {}

    record Result(UUID dryRunId, List<Row> rows) {
        long count(Action a) { return rows.stream().filter(r -> r.action() == a).count(); }
    }

    private final TenantTx tenantTx;
    private final JdbcClient jdbc;
    private final MemberStore members;
    private final MemberService memberService;
    private final FieldCrypto crypto;
    private final TenantCalendar calendar;
    private final CrossTenantGuard guard;
    private final AuditService audit;

    ImportService(TenantTx tenantTx, JdbcClient jdbc, MemberStore members, MemberService memberService, FieldCrypto crypto,
                  TenantCalendar calendar, CrossTenantGuard guard, AuditService audit) {
        this.tenantTx = tenantTx;
        this.jdbc = jdbc;
        this.members = members;
        this.memberService = memberService;
        this.crypto = crypto;
        this.calendar = calendar;
        this.guard = guard;
        this.audit = audit;
    }

    private Instant now() { return calendar.clock().instant(); }

    // ---------- parsing ----------

    private record Parsed(Map<String, Integer> columns, List<Csv.Record> rows) {}

    private static Parsed parse(byte[] content) {
        if (content.length > MAX_BYTES) throw new ApiException(ErrorCode.FILE_TOO_LARGE);
        String text = Csv.decodeUtf8(content);
        if (text == null) throw ApiException.validation("file");
        List<Csv.Record> records = Csv.parse(text, Csv.delimiter(text));
        if (records.isEmpty()) throw ApiException.validation("file");
        Map<String, Integer> columns = new HashMap<>();
        List<String> header = records.get(0).cells();
        for (int i = 0; i < header.size(); i++) columns.putIfAbsent(header.get(i).strip().toLowerCase(Locale.ROOT), i);
        if (!columns.keySet().containsAll(REQUIRED_COLUMNS)) throw ApiException.validation("file");
        List<Csv.Record> rows = records.subList(1, records.size()).stream().filter(r -> !r.isBlank()).toList();
        if (rows.size() > MAX_ROWS) throw new ApiException(ErrorCode.FILE_TOO_LARGE);
        return new Parsed(columns, rows);
    }

    private static String cell(Parsed p, Csv.Record r, String column) {
        Integer i = p.columns().get(column);
        if (i == null || i >= r.cells().size()) return null;
        return MemberService.blankToNull(r.cells().get(i));
    }

    // ---------- evaluation (must run inside a TenantTx) ----------

    private List<Row> evaluate(Parsed p) {
        boolean hasPhone = p.columns().containsKey("phone");
        boolean hasCompany = p.columns().containsKey("company");
        Set<String> seenExternal = new HashSet<>();
        Set<String> seenEmail = new HashSet<>();
        Set<UUID> seenMember = new HashSet<>();
        List<Row> out = new ArrayList<>();
        for (Csv.Record r : p.rows()) {
            String ext = cell(p, r, "external_id");
            String name = cell(p, r, "full_name");
            String rawEmail = cell(p, r, "email");
            String adult = cell(p, r, "adult_confirmed");
            String phone = hasPhone ? cell(p, r, "phone") : null;
            String company = hasCompany ? cell(p, r, "company") : null;
            int line = r.line();
            if (ext == null || name == null || rawEmail == null || adult == null || !adult.equalsIgnoreCase("yes")) {
                out.add(reject(line, "MISSING_REQUIRED"));
                continue;
            }
            if (!Text.isEmail(rawEmail)) {
                out.add(reject(line, "INVALID_EMAIL"));
                continue;
            }
            FieldErrors errors = new FieldErrors();
            MemberService.Fields f = MemberService.validate(name, rawEmail, phone, company, errors);
            if (!errors.isEmpty()) { // name over 120 code points, phone not E.164, company over 120
                out.add(reject(line, "MISSING_REQUIRED"));
                continue;
            }
            if (seenExternal.contains(ext) || seenEmail.contains(f.email())) {
                out.add(reject(line, "DUPLICATE_IN_FILE"));
                continue;
            }
            seenExternal.add(ext);
            seenEmail.add(f.email());
            Optional<MemberStore.Row> byExt = members.findByExternalId(ext).filter(m -> m.status() != MemberStatus.ERASED);
            Optional<MemberStore.Row> byEmail = members.findByEmail(f.email()).filter(m -> m.status() != MemberStatus.ERASED);
            if (byExt.isPresent() && byEmail.isPresent() && !byExt.get().id().equals(byEmail.get().id())) {
                out.add(reject(line, "IMPORT_CONFLICT"));
                continue;
            }
            Optional<MemberStore.Row> match = byExt.or(() -> byEmail);
            if (match.isEmpty()) {
                out.add(new Row(line, Action.CREATE, null, null, f, ext));
                continue;
            }
            MemberStore.Row m = match.get();
            if (!seenMember.add(m.id())) {
                out.add(reject(line, "DUPLICATE_IN_FILE"));
                continue;
            }
            MemberService.Fields merged = new MemberService.Fields(f.fullName(), f.email(),
                hasPhone ? f.phone() : m.phone(), hasCompany ? f.company() : m.company());
            boolean same = Objects.equals(merged.fullName(), m.fullName()) && Objects.equals(merged.email(), m.email())
                && Objects.equals(merged.phone(), m.phone()) && Objects.equals(merged.company(), m.company())
                && Objects.equals(ext, m.externalId());
            out.add(new Row(line, same ? Action.SKIP : Action.UPDATE, null, m.id(), merged, ext));
        }
        return out;
    }

    private static Row reject(int line, String reason) {
        return new Row(line, Action.REJECT, reason, null, null, null);
    }

    // ---------- dry run ----------

    Result dryRun(UUID tenantId, UUID actorId, String format, byte[] content) {
        if (!GENERIC.equals(format)) throw ApiException.validation("format");
        Parsed parsed = parse(content);
        UUID id = UUID.randomUUID();
        crypto.ensureDataKey(tenantId);
        byte[] sealed = crypto.encrypt(tenantId, content, FieldCrypto.aad(tenantId, id, "member_import.content").getBytes(
            java.nio.charset.StandardCharsets.UTF_8));
        Instant now = now();
        List<Row> rows = tenantTx.call(tenantId, () -> {
            List<Row> evaluated = evaluate(parsed);
            jdbc.sql("""
                    insert into member_import (id, tenant_id, created_by, format, content, status, created_at, expires_at)
                    values (:id, :t, :by, :f, :c, 'DRY_RUN', :now, :exp)""")
                .param("id", id).param("t", tenantId).param("by", actorId).param("f", format).param("c", sealed)
                .param("now", MemberStore.utc(now)).param("exp", MemberStore.utc(now.plus(VALIDITY))).update();
            return evaluated;
        });
        return new Result(id, rows);
    }

    // ---------- confirm ----------

    private record Stored(String status, byte[] content, OffsetDateTime expiresAt) {}

    Result confirm(UUID tenantId, UUID actorId, UUID dryRunId) {
        crypto.ensureDataKey(tenantId);
        Instant now = now();
        Object outcome = tenantTx.call(tenantId, () -> {
            Optional<Stored> found = jdbc.sql("select status, content, expires_at from member_import where id = :id for update")
                .param("id", dryRunId)
                .query((rs, n) -> new Stored(rs.getString("status"), rs.getBytes("content"), rs.getObject("expires_at", OffsetDateTime.class)))
                .optional();
            if (found.isEmpty()) return null;
            Stored s = found.get();
            if (!"DRY_RUN".equals(s.status()) || !now.isBefore(s.expiresAt().toInstant()) || s.content() == null) {
                discard(dryRunId, "DRY_RUN".equals(s.status()) ? "EXPIRED" : s.status());
                return ErrorCode.DRY_RUN_EXPIRED;
            }
            byte[] content = crypto.decrypt(tenantId, s.content(), FieldCrypto.aad(tenantId, dryRunId, "member_import.content")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            List<Row> rows = evaluate(parse(content));
            List<Row> applied = new ArrayList<>();
            for (Row r : rows) applied.add(apply(tenantId, r));
            jdbc.sql("update member_import set status = 'APPLIED', content = null, applied_at = :now where id = :id")
                .param("id", dryRunId).param("now", MemberStore.utc(now)).update();
            audit.record(AuditAction.MEMBER_IMPORT_APPLIED, tenantId, actorId, dryRunId);
            return new Result(dryRunId, applied);
        });
        if (outcome == null) throw guard.notFound("member_import", dryRunId);
        if (outcome instanceof ErrorCode code) throw new ApiException(code);
        return (Result) outcome;
    }

    private Row apply(UUID tenantId, Row r) {
        try {
            switch (r.action()) {
                case CREATE -> memberService.create(tenantId, r.fields(), r.externalId());
                case UPDATE -> memberService.update(tenantId, r.member(), r.fields(), r.externalId());
                default -> { }
            }
            return r;
        } catch (ApiException e) {
            if (e.code() != ErrorCode.EMAIL_TAKEN) throw e;
            return reject(r.line(), "IMPORT_CONFLICT"); // the email belongs to a staff or admin account
        }
    }

    private void discard(UUID id, String status) {
        jdbc.sql("update member_import set status = :s, content = null where id = :id").param("id", id).param("s", status).update();
    }

    /** Job: deletes the files of dry runs that expired (MB-004). */
    void expire(UUID tenantId) {
        tenantTx.run(tenantId, () -> jdbc.sql("""
                update member_import set status = 'EXPIRED', content = null
                 where status = 'DRY_RUN' and expires_at <= :now""").param("now", MemberStore.utc(now())).update());
    }

    static Map<String, Object> report(Result r) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dryRunId", r.dryRunId());
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Row row : r.rows()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("line", row.line());
            m.put("action", row.action().name().toLowerCase(Locale.ROOT));
            if (row.reason() != null) m.put("reason", row.reason());
            rows.add(m);
        }
        out.put("rows", rows);
        out.put("created", r.count(Action.CREATE));
        out.put("updated", r.count(Action.UPDATE));
        out.put("skipped", r.count(Action.SKIP));
        out.put("rejected", r.count(Action.REJECT));
        return out;
    }

    static Map<String, Object> summary(Result r) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("created", r.count(Action.CREATE));
        out.put("updated", r.count(Action.UPDATE));
        out.put("skipped", r.count(Action.SKIP));
        out.put("rejected", r.count(Action.REJECT));
        return out;
    }
}
