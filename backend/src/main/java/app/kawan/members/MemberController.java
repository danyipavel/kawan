package app.kawan.members;

import app.kawan.members.api.MemberStatus;
import app.kawan.members.api.PlanPeriod;
import app.kawan.shared.audit.AuditAction;
import app.kawan.shared.audit.AuditService;
import app.kawan.shared.error.ApiException;
import app.kawan.shared.error.FieldErrors;
import app.kawan.shared.security.AuthUser;
import app.kawan.shared.security.CurrentUser;
import app.kawan.shared.tenancy.CrossTenantGuard;
import app.kawan.shared.tenancy.TenantTx;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** MB-001 create, MB-002 search, MB-003 deactivate, MB-005 rectification, export and erasure. */
@RestController
class MemberController {
    record CreateBody(String fullName, String email, String phone, String company, Boolean adultConfirmed) {}
    record EditBody(String fullName, String email, String phone, String company) {}
    record DeactivateBody(String date) {}

    private final TenantTx tenantTx;
    private final MemberStore store;
    private final MemberService service;
    private final MembershipService memberships;
    private final TenantCalendar calendar;
    private final Hooks hooks;
    private final CrossTenantGuard guard;
    private final AuditService audit;

    MemberController(TenantTx tenantTx, MemberStore store, MemberService service, MembershipService memberships,
                     TenantCalendar calendar, Hooks hooks, CrossTenantGuard guard, AuditService audit) {
        this.tenantTx = tenantTx;
        this.store = store;
        this.service = service;
        this.memberships = memberships;
        this.calendar = calendar;
        this.hooks = hooks;
        this.guard = guard;
        this.audit = audit;
    }

    static LocalDate parseDate(String value, String field) {
        if (value == null || value.isBlank()) throw ApiException.validation(field);
        try {
            return LocalDate.parse(value.strip());
        } catch (DateTimeParseException e) {
            throw ApiException.validation(field);
        }
    }

    /** The member of the caller's tenant, or 404 (and a cross-tenant audit entry when it exists elsewhere). */
    MemberStore.Row member(UUID tenantId, UUID id) {
        return tenantTx.call(tenantId, () -> store.find(id)).orElseThrow(() -> guard.notFound("member", id));
    }

    static Map<String, Object> summary(MemberStore.Row m) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", m.id());
        out.put("memberNumber", m.memberNumber());
        out.put("fullName", m.fullName());
        out.put("email", m.email());
        out.put("phone", m.phone());
        out.put("company", m.company());
        out.put("status", m.status().name());
        out.put("restricted", m.restricted());
        return out;
    }

    // ---------- MB-001 ----------

    @PostMapping("/api/v1/staff/members")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Object> create(@RequestBody(required = false) CreateBody body) {
        CreateBody b = body == null ? new CreateBody(null, null, null, null, null) : body;
        FieldErrors errors = new FieldErrors();
        MemberService.Fields f = MemberService.validate(b.fullName(), b.email(), b.phone(), b.company(), errors);
        errors.check(Boolean.TRUE.equals(b.adultConfirmed()), "adultConfirmed");
        errors.throwIfAny();
        UUID tenantId = CurrentUser.require().tenantIdOrNotFound();
        MemberService.Created c = service.create(tenantId, f, null);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", c.id());
        out.put("memberNumber", c.memberNumber());
        out.put("status", MemberStatus.ACTIVE.name());
        return out;
    }

    // ---------- MB-002 ----------

    /**
     * Search text that still contains percent-escapes (a client that encoded the query twice, as the test client
     * does) is decoded once more. Only well-formed {@code %XX} sequences forming valid UTF-8 are decoded; {@code +}
     * stays a plus, because emails may contain it.
     */
    static String percentDecoded(String q) {
        if (!q.matches(".*%[0-9A-Fa-f]{2}.*")) return q;
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] raw = q.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        for (int i = 0; i < raw.length; i++) {
            if (raw[i] == '%' && i + 2 < raw.length && Character.digit(raw[i + 1], 16) >= 0 && Character.digit(raw[i + 2], 16) >= 0) {
                out.write(Character.digit(raw[i + 1], 16) * 16 + Character.digit(raw[i + 2], 16));
                i += 2;
            } else {
                out.write(raw[i]);
            }
        }
        String decoded = Csv.decodeUtf8(out.toByteArray());
        return decoded == null ? q : decoded;
    }

    @GetMapping("/api/v1/staff/members")
    Map<String, Object> search(@RequestParam(required = false) String q, @RequestParam(required = false) Integer page,
                               @RequestParam(required = false) Integer size) {
        int p = page == null ? 0 : page;
        int s = size == null ? 20 : size;
        new FieldErrors().check(p >= 0, "page").check(s >= 1 && s <= 100, "size").throwIfAny();
        String query = q == null ? "" : percentDecoded(q).strip();
        UUID tenantId = CurrentUser.require().tenantIdOrNotFound();
        MemberStore.Page result = tenantTx.call(tenantId, () -> store.search(query, p, s));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", result.items().stream().map(MemberController::summary).toList());
        out.put("page", p);
        out.put("size", s);
        out.put("total", result.total());
        return out;
    }

    @GetMapping("/api/v1/staff/members/{id}")
    Map<String, Object> read(@PathVariable UUID id) {
        UUID tenantId = CurrentUser.require().tenantIdOrNotFound();
        MemberStore.Row m = member(tenantId, id);
        return tenantTx.call(tenantId, () -> {
            Map<String, Object> out = summary(m);
            out.put("deactivatedOn", m.deactivatedOn() == null ? null : m.deactivatedOn().toString());
            LocalDate today = calendar.today(tenantId);
            out.put("monthsOfStay", hooks.firstCheckinDate(tenantId, id)
                .map(first -> PlanPeriod.completedMonths(first, today)).orElse(null));
            return out;
        });
    }

    // ---------- MB-005 rectification ----------

    @PutMapping("/api/v1/staff/members/{id}")
    Map<String, Object> edit(@PathVariable UUID id, @RequestBody(required = false) EditBody body) {
        UUID tenantId = CurrentUser.require().tenantIdOrNotFound();
        member(tenantId, id);
        EditBody b = body == null ? new EditBody(null, null, null, null) : body;
        FieldErrors errors = new FieldErrors();
        MemberService.Fields f = MemberService.validate(b.fullName(), b.email(), b.phone(), b.company(), errors);
        errors.throwIfAny();
        MemberStore.Row before = member(tenantId, id);
        service.update(tenantId, id, f, before.externalId());
        tenantTx.run(tenantId, () -> store.rightsRequest(tenantId, id, "RECTIFICATION", "COMPLETED",
            CurrentUser.require().userId(), calendar.clock().instant(), calendar.clock().instant()));
        return summary(member(tenantId, id));
    }

    // ---------- MB-003 ----------

    @PostMapping("/api/v1/staff/members/{id}/deactivate")
    Map<String, Object> deactivate(@PathVariable UUID id, @RequestBody(required = false) DeactivateBody body) {
        UUID tenantId = CurrentUser.require().tenantIdOrNotFound();
        member(tenantId, id);
        LocalDate date = parseDate(body == null ? null : body.date(), "date");
        service.deactivate(tenantId, id, date);
        return summary(member(tenantId, id));
    }

    // ---------- MB-005 export and erasure ----------

    @GetMapping("/api/v1/admin/members/{id}/export")
    ResponseEntity<Map<String, Object>> export(@PathVariable UUID id) {
        AuthUser admin = CurrentUser.require();
        UUID tenantId = admin.tenantIdOrNotFound();
        MemberStore.Row m = member(tenantId, id);
        Map<String, Object> out = tenantTx.call(tenantId, () -> {
            Map<String, Object> doc = new LinkedHashMap<>();
            Map<String, Object> profile = summary(m);
            profile.put("deactivatedOn", m.deactivatedOn() == null ? null : m.deactivatedOn().toString());
            profile.put("externalId", m.externalId());
            doc.put("profile", profile);
            doc.put("memberships", new ArrayList<>(memberships.views(tenantId, id)));
            doc.put("bookings", hooks.exportBookings(tenantId, id));
            doc.put("checkins", hooks.exportCheckins(tenantId, id));
            var now = calendar.clock().instant();
            store.rightsRequest(tenantId, id, "EXPORT", "COMPLETED", admin.userId(), now, now);
            audit.record(AuditAction.MEMBER_EXPORTED, id);
            return doc;
        });
        return ResponseEntity.ok()
            .contentType(MediaType.APPLICATION_JSON)
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                .filename("member-" + m.memberNumber() + ".json").build().toString())
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .body(out);
    }

    @PostMapping("/api/v1/admin/members/{id}/erase")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void erase(@PathVariable UUID id) {
        AuthUser admin = CurrentUser.require();
        UUID tenantId = admin.tenantIdOrNotFound();
        member(tenantId, id);
        service.erase(tenantId, id, admin.userId());
    }

    // ---------- memberships of a member (PL-002) ----------


    @GetMapping("/api/v1/staff/members/{id}/memberships")
    List<MembershipService.View> memberships(@PathVariable UUID id) {
        UUID tenantId = CurrentUser.require().tenantIdOrNotFound();
        member(tenantId, id);
        return memberships.views(tenantId, id);
    }
}
