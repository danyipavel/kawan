package app.kawan.members;

import app.kawan.members.api.AccessType;
import app.kawan.members.api.Credits;
import app.kawan.members.api.PlanPeriod;
import app.kawan.shared.error.ApiException;
import app.kawan.shared.error.FieldErrors;
import app.kawan.shared.security.CurrentUser;
import app.kawan.shared.tenancy.CrossTenantGuard;
import app.kawan.shared.tenancy.TenantTx;
import app.kawan.shared.validation.Text;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** PL-001 plans (ADMIN), PL-002 assign and PL-004 cancel memberships (STAFF, ADMIN). */
@RestController
class PlanController {
    record PlanBody(String name, Long priceMinor, String currency, String period, Object creditsPerPeriod, String accessType,
                    Integer minimumTermPeriods, Integer noticeDays) {}
    record AssignBody(String planId, String startDate) {}
    record CancelBody(String endDate) {}

    static final long MAX_PRICE = 1_000_000_000L;
    static final long MAX_CREDITS = 100_000L; // 1000.00
    static final int MAX_TERM_PERIODS = 1000;
    static final int MAX_NOTICE_DAYS = 3660;

    private final TenantTx tenantTx;
    private final MembershipStore store;
    private final MembershipService service;
    private final MemberController members;
    private final CrossTenantGuard guard;
    private final Clock clock;

    PlanController(TenantTx tenantTx, MembershipStore store, MembershipService service, MemberController members,
                   CrossTenantGuard guard, Clock clock) {
        this.tenantTx = tenantTx;
        this.store = store;
        this.service = service;
        this.members = members;
        this.guard = guard;
        this.clock = clock;
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String value) {
        if (value == null) return null;
        try {
            return Enum.valueOf(type, value.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static boolean isCurrency(String code) {
        if (code == null || !code.matches("^[A-Z]{3}$")) return false;
        try {
            Currency.getInstance(code);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    static MembershipStore.PlanRow validate(UUID id, PlanBody body) {
        PlanBody b = body == null ? new PlanBody(null, null, null, null, null, null, null, null) : body;
        FieldErrors errors = new FieldErrors();
        errors.check(Text.lengthBetween(b.name(), 1, 80), "name");
        errors.check(b.priceMinor() != null && b.priceMinor() >= 0 && b.priceMinor() <= MAX_PRICE, "priceMinor");
        errors.check(isCurrency(b.currency()), "currency");
        PlanPeriod period = parseEnum(PlanPeriod.class, b.period());
        errors.check(period != null, "period");
        Long credits = Credits.parse(b.creditsPerPeriod());
        errors.check(credits != null && credits >= 0 && credits <= MAX_CREDITS, "creditsPerPeriod");
        AccessType access = parseEnum(AccessType.class, b.accessType());
        errors.check(access != null, "accessType");
        if (access == AccessType.DAY_PASS && period != null && period != PlanPeriod.DAY) errors.add("period");
        int term = b.minimumTermPeriods() == null ? 0 : b.minimumTermPeriods();
        int notice = b.noticeDays() == null ? 0 : b.noticeDays();
        errors.check(term >= 0 && term <= MAX_TERM_PERIODS, "minimumTermPeriods");
        errors.check(notice >= 0 && notice <= MAX_NOTICE_DAYS, "noticeDays");
        errors.throwIfAny();
        return new MembershipStore.PlanRow(id, Text.trim(b.name()), b.priceMinor(), b.currency(), period, credits, access, term, notice);
    }

    private MembershipStore.PlanRow plan(UUID tenantId, UUID id) {
        return tenantTx.call(tenantId, () -> store.findPlan(id)).orElseThrow(() -> guard.notFound("plan", id));
    }

    @PostMapping("/api/v1/admin/plans")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Object> create(@RequestBody(required = false) PlanBody body) {
        MembershipStore.PlanRow p = validate(UUID.randomUUID(), body);
        UUID tenantId = CurrentUser.require().tenantIdOrNotFound();
        tenantTx.run(tenantId, () -> store.insertPlan(tenantId, p, clock.instant()));
        return Map.of("id", p.id());
    }

    /** A price change applies to new memberships at once and to existing ones from their next renewal (PL-001). */
    @PutMapping("/api/v1/admin/plans/{id}")
    Map<String, Object> update(@PathVariable UUID id, @RequestBody(required = false) PlanBody body) {
        UUID tenantId = CurrentUser.require().tenantIdOrNotFound();
        plan(tenantId, id);
        MembershipStore.PlanRow p = validate(id, body);
        tenantTx.run(tenantId, () -> store.updatePlan(p, clock.instant()));
        return Map.of("id", id);
    }

    @PostMapping("/api/v1/staff/members/{id}/memberships")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Object> assign(@PathVariable UUID id, @RequestBody(required = false) AssignBody body) {
        UUID tenantId = CurrentUser.require().tenantIdOrNotFound();
        members.member(tenantId, id);
        AssignBody b = body == null ? new AssignBody(null, null) : body;
        FieldErrors errors = new FieldErrors();
        UUID planId = null;
        try {
            if (b.planId() != null) planId = UUID.fromString(b.planId().strip());
        } catch (IllegalArgumentException e) {
            planId = null;
        }
        errors.check(planId != null, "planId");
        LocalDate start = null;
        try {
            start = MemberController.parseDate(b.startDate(), "startDate");
        } catch (ApiException e) {
            errors.add("startDate");
        }
        errors.throwIfAny();
        MembershipStore.PlanRow plan = plan(tenantId, planId);
        MembershipStore.Row ms = service.assign(tenantId, id, plan, start);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", ms.id());
        out.put("status", ms.storedStatus().name());
        return out;
    }

    @PostMapping("/api/v1/staff/memberships/{id}/cancel")
    Map<String, Object> cancel(@PathVariable UUID id, @RequestBody(required = false) CancelBody body) {
        UUID tenantId = CurrentUser.require().tenantIdOrNotFound();
        tenantTx.call(tenantId, () -> store.find(id)).orElseThrow(() -> guard.notFound("membership", id));
        LocalDate end = MemberController.parseDate(body == null ? null : body.endDate(), "endDate");
        service.cancel(tenantId, id, end);
        MembershipStore.Row r = tenantTx.call(tenantId, () -> store.find(id)).orElseThrow(ApiException::notFound);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id);
        out.put("status", r.statusOn(service.today(tenantId)).name());
        out.put("endDate", end.toString());
        return out;
    }
}
