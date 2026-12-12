package app.kawan.members;

import app.kawan.members.api.MemberStatus;
import app.kawan.platform.api.MemberAccounts;
import app.kawan.shared.audit.AuditAction;
import app.kawan.shared.audit.AuditService;
import app.kawan.shared.error.ApiException;
import app.kawan.shared.error.ErrorCode;
import app.kawan.shared.error.FieldErrors;
import app.kawan.shared.tenancy.TenantTx;
import app.kawan.shared.validation.Text;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/** Member lifecycle (MB-001, MB-003, MB-005, MB-006), shared by the API, the importer and the retention job. */
@Service
class MemberService {
    /** Validated MB-001 fields (trimmed; email lower case; blank optional fields null). */
    record Fields(String fullName, String email, String phone, String company) {}

    private final TenantTx tenantTx;
    private final MemberStore store;
    private final MembershipService memberships;
    private final MemberAccounts accounts;
    private final TenantCalendar calendar;
    private final Hooks hooks;
    private final AuditService audit;

    MemberService(TenantTx tenantTx, MemberStore store, MembershipService memberships, MemberAccounts accounts,
                  TenantCalendar calendar, Hooks hooks, AuditService audit) {
        this.tenantTx = tenantTx;
        this.store = store;
        this.memberships = memberships;
        this.accounts = accounts;
        this.calendar = calendar;
        this.hooks = hooks;
        this.audit = audit;
    }

    private Instant now() { return calendar.clock().instant(); }

    static String blankToNull(String s) {
        String t = Text.trim(s);
        return t == null || t.isEmpty() ? null : t;
    }

    /** MB-001 / 13.3 field rules; collects every invalid field. */
    static Fields validate(String fullName, String email, String phone, String company, FieldErrors errors) {
        errors.check(Text.lengthBetween(fullName, 1, 120), "fullName");
        errors.check(Text.isEmail(email), "email");
        String p = blankToNull(phone);
        errors.check(p == null || Text.isE164(p), "phone");
        String c = blankToNull(company);
        errors.check(c == null || Text.length(c) <= 120, "company");
        return new Fields(Text.trim(fullName), Text.normalizeEmail(email), p, c);
    }

    // ---------- MB-001 create ----------

    record Created(UUID id, int memberNumber) {}

    /** Creates an ACTIVE member with the next member number and a login account (invitation after commit). */
    Created create(UUID tenantId, Fields f, String externalId) {
        UUID id = UUID.randomUUID();
        try {
            return tenantTx.call(tenantId, () -> {
                if (store.emailTaken(f.email(), null)) throw new ApiException(ErrorCode.EMAIL_TAKEN);
                int number = store.nextMemberNumber(tenantId);
                store.insert(id, tenantId, number, f.fullName(), f.email(), f.phone(), f.company(), externalId, now());
                accounts.createMemberAccount(tenantId, id, f.email(), "en");
                return new Created(id, number);
            });
        } catch (DuplicateKeyException e) {
            throw new ApiException(ErrorCode.EMAIL_TAKEN);
        }
    }

    // ---------- MB-005 rectification ----------

    /** Overwrites the given fields; the email change is applied to the login account too. */
    void update(UUID tenantId, UUID memberId, Fields f, String externalId) {
        try {
            tenantTx.run(tenantId, () -> {
                MemberStore.Row m = store.lockForUpdate(memberId).orElseThrow(ApiException::notFound);
                if (m.status() == MemberStatus.ERASED) throw ApiException.notFound();
                if (store.emailTaken(f.email(), memberId)) throw new ApiException(ErrorCode.EMAIL_TAKEN);
                store.update(memberId, f.fullName(), f.email(), f.phone(), f.company(), externalId, now());
                if (!f.email().equals(m.email())) accounts.changeEmail(tenantId, memberId, f.email());
            });
        } catch (DuplicateKeyException e) {
            throw new ApiException(ErrorCode.EMAIL_TAKEN);
        }
    }

    // ---------- MB-003 deactivate ----------

    /** {@code date} must be today in the tenant's zone (13.3); ends memberships and cancels future bookings. */
    void deactivate(UUID tenantId, UUID memberId, LocalDate date) {
        tenantTx.run(tenantId, () -> {
            MemberStore.Row m = store.lockForUpdate(memberId).orElseThrow(ApiException::notFound);
            if (m.status() == MemberStatus.ERASED) throw ApiException.notFound();
            if (!date.equals(calendar.today(tenantId))) throw ApiException.validation("date");
            if (m.status() == MemberStatus.INACTIVE) return;
            store.deactivate(memberId, date, now());
            memberships.endAllOn(tenantId, memberId, date);
            hooks.cancelBookingsStartingAfter(tenantId, memberId, now());
        });
    }

    // ---------- MB-005 / MB-006 erasure ----------

    /**
     * Erases the member unless charges are not yet invoiced; then the member is restricted (committed) and
     * {@code 409 ERASURE_BLOCKED} is thrown. {@code actorId} is null for the retention job.
     */
    void erase(UUID tenantId, UUID memberId, UUID actorId) {
        Instant requested = now();
        boolean blocked = tenantTx.call(tenantId, () -> {
            MemberStore.Row m = store.lockForUpdate(memberId).orElseThrow(ApiException::notFound);
            if (m.status() == MemberStatus.ERASED) return false;
            if (hooks.hasUninvoicedCharges(tenantId, memberId)) {
                store.restrict(memberId, now());
                store.rightsRequest(tenantId, memberId, "ERASURE", "BLOCKED", actorId, requested, null);
                return true;
            }
            LocalDate today = calendar.today(tenantId);
            hooks.cancelBookingsStartingAfter(tenantId, memberId, now());
            memberships.endAllOn(tenantId, memberId, today);
            store.erase(memberId, now());
            accounts.erase(tenantId, memberId);
            store.rightsRequest(tenantId, memberId, "ERASURE", "COMPLETED", actorId, requested, now());
            audit.record(AuditAction.MEMBER_ERASED, tenantId, actorId, memberId);
            return false;
        });
        if (blocked) throw new ApiException(ErrorCode.ERASURE_BLOCKED);
    }

    /** MB-006: erases members inactive for more than 24 months (from the deactivation date) without blocking charges. */
    void retention(UUID tenantId) {
        tenantTx.run(tenantId, () -> {
            LocalDate cutoff = calendar.today(tenantId).minusMonths(24);
            for (UUID id : store.inactiveSince(cutoff)) {
                if (hooks.hasUninvoicedCharges(tenantId, id)) continue;
                erase(tenantId, id, null);
            }
        });
    }
}
