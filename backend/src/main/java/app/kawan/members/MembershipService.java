package app.kawan.members;

import app.kawan.members.api.AccessType;
import app.kawan.members.api.CreditPeriod;
import app.kawan.members.api.MemberInfo;
import app.kawan.members.api.MemberStatus;
import app.kawan.members.api.MembershipInfo;
import app.kawan.members.api.MembershipQuery;
import app.kawan.members.api.MembershipStatus;
import app.kawan.members.api.PlanPeriod;
import app.kawan.shared.error.ApiException;
import app.kawan.shared.error.ErrorCode;
import app.kawan.shared.tenancy.TenantTx;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Memberships and day passes (PL-002..005) and the {@link MembershipQuery} API for the bookings module. All public
 * methods open (or join) a TenantTx of the given tenant.
 */
@Service
class MembershipService implements MembershipQuery {
    private final TenantTx tenantTx;
    private final MembershipStore store;
    private final MemberStore members;
    private final TenantCalendar calendar;
    private final Hooks hooks;

    MembershipService(TenantTx tenantTx, MembershipStore store, MemberStore members, TenantCalendar calendar, Hooks hooks) {
        this.tenantTx = tenantTx;
        this.store = store;
        this.members = members;
        this.calendar = calendar;
        this.hooks = hooks;
    }

    private Instant now() { return calendar.clock().instant(); }

    // ---------- terms and periods ----------

    /** Price and credits of the period starting {@code periodStart}: the stored terms up to their period, then the plan's. */
    private long[] terms(MembershipStore.Row r, LocalDate periodStart) {
        if (!periodStart.isAfter(r.termsPeriodStart())) return new long[] {r.priceMinor(), r.credits()};
        return store.findPlan(r.planId()).map(p -> new long[] {p.priceMinor(), p.credits()})
            .orElse(new long[] {r.priceMinor(), r.credits()});
    }

    private CreditPeriod period(MembershipStore.Row r, LocalDate date) {
        PlanPeriod p = r.period();
        long index = p.periodIndex(r.startDate(), date);
        LocalDate start = p.periodStart(r.startDate(), index);
        LocalDate end = p.periodStart(r.startDate(), index + 1);
        long[] t = terms(r, start);
        return new CreditPeriod(r.id(), start, end, t[1], store.reserved(r.id(), start), t[0], r.currency());
    }

    /** The date whose period is shown for a membership: today, clamped into [start, end]. */
    static LocalDate displayDate(MembershipStore.Row r, LocalDate today) {
        if (today.isBefore(r.startDate()) || r.isVoid()) return r.startDate();
        if (r.endDate() != null && today.isAfter(r.endDate())) return r.endDate();
        return today;
    }

    /** One entry of {@code GET /staff/members/{id}/memberships} and of the export. */
    record View(UUID id, UUID planId, String status, String accessType, String period, String startDate, String endDate,
                String creditBalance, long priceMinor, String currency) {}

    View view(MembershipStore.Row r, LocalDate today) {
        CreditPeriod cp = period(r, displayDate(r, today));
        return new View(r.id(), r.planId(), r.statusOn(today).name(), r.accessType().name(), r.period().name(),
            r.startDate().toString(), r.endDate() == null ? null : r.endDate().toString(),
            app.kawan.members.api.Credits.format(cp.available()), cp.priceMinor(), r.currency());
    }

    List<View> views(UUID tenantId, UUID memberId) {
        return tenantTx.call(tenantId, () -> {
            LocalDate today = calendar.today(tenantId);
            return store.ofMember(memberId).stream().map(r -> view(r, today)).toList();
        });
    }

    // ---------- PL-002 assign ----------

    /** Assigns a plan from {@code startDate}; the member and plan must already be known to exist in the tenant. */
    MembershipStore.Row assign(UUID tenantId, UUID memberId, MembershipStore.PlanRow plan, LocalDate startDate) {
        return tenantTx.call(tenantId, () -> {
            MemberStore.Row member = members.lockForUpdate(memberId).orElseThrow(ApiException::notFound);
            if (member.status() != MemberStatus.ACTIVE) throw new ApiException(ErrorCode.MEMBER_INACTIVE);
            boolean dayPass = plan.accessType() == AccessType.DAY_PASS;
            for (MembershipStore.Row other : store.ofMember(memberId)) {
                if (other.isVoid() || other.isDayPass() != dayPass) continue;
                boolean overlaps = dayPass
                    ? other.startDate().equals(startDate)
                    : other.endDate() == null || !other.endDate().isBefore(startDate);
                if (overlaps) throw new ApiException(ErrorCode.MEMBERSHIP_OVERLAP);
            }
            LocalDate today = calendar.today(tenantId);
            MembershipStore.Row row = new MembershipStore.Row(UUID.randomUUID(), memberId, plan.id(), plan.accessType(),
                plan.period(), plan.currency(), plan.minimumTermPeriods(), plan.noticeDays(), startDate,
                dayPass ? startDate : null, MembershipStatus.SCHEDULED, startDate, plan.priceMinor(), plan.credits());
            MembershipStore.Row stored = withStatus(row, row.statusOn(today));
            store.insert(tenantId, stored, now());
            return stored;
        });
    }

    private static MembershipStore.Row withStatus(MembershipStore.Row r, MembershipStatus s) {
        return new MembershipStore.Row(r.id(), r.memberId(), r.planId(), r.accessType(), r.period(), r.currency(),
            r.minimumTermPeriods(), r.noticeDays(), r.startDate(), r.endDate(), s, r.termsPeriodStart(), r.priceMinor(), r.credits());
    }

    // ---------- PL-004 cancel ----------

    /** Sets the end date after checking the 13.3 formulas; {@code 422 INVALID_END_DATE} otherwise. */
    void cancel(UUID tenantId, UUID membershipId, LocalDate endDate) {
        tenantTx.run(tenantId, () -> {
            MembershipStore.Row r = store.lockForUpdate(membershipId).orElseThrow(ApiException::notFound);
            LocalDate today = calendar.today(tenantId);
            if (r.statusOn(today) == MembershipStatus.ENDED) throw new ApiException(ErrorCode.INVALID_END_DATE);
            LocalDate earliestByTerm = r.period().periodStart(r.startDate(), r.minimumTermPeriods()).minusDays(1);
            boolean valid = !endDate.isBefore(today)
                && !endDate.isBefore(earliestByTerm)
                && !endDate.isBefore(today.plusDays(r.noticeDays()))
                && (!r.isDayPass() || !endDate.isAfter(r.startDate()));
            if (!valid) throw new ApiException(ErrorCode.INVALID_END_DATE);
            store.setEndDate(membershipId, endDate, now());
            store.lockForUpdate(membershipId).ifPresent(updated -> sync(tenantId, updated, today));
        });
    }

    /** MB-003 / MB-005: every membership of the member that would run past {@code date} ends on {@code date}. */
    void endAllOn(UUID tenantId, UUID memberId, LocalDate date) {
        tenantTx.run(tenantId, () -> {
            LocalDate today = calendar.today(tenantId);
            for (MembershipStore.Row r : store.ofMember(memberId)) {
                if (r.endDate() == null || r.endDate().isAfter(date)) {
                    store.setEndDate(r.id(), date, now());
                    store.lockForUpdate(r.id()).ifPresent(updated -> sync(tenantId, updated, today));
                }
            }
        });
    }

    // ---------- job: status, renewal (PL-002, PL-003, PL-004, PL-005) ----------

    /** Brings stored status and terms up to date for {@code today}; idempotent. */
    void sync(UUID tenantId, MembershipStore.Row r, LocalDate today) {
        MembershipStatus actual = r.statusOn(today);
        if (actual == MembershipStatus.ACTIVE && !r.isDayPass()) {
            LocalDate ps = r.period().currentPeriodStart(r.startDate(), today);
            if (ps.isAfter(r.termsPeriodStart())) {
                long[] t = terms(r, ps);
                store.renew(r.id(), ps, t[0], t[1], now());
            }
        }
        if (actual != r.storedStatus()) {
            if (actual == MembershipStatus.ENDED && r.endDate() != null) {
                hooks.cancelBookingsAfterMembershipEnd(tenantId, r.memberId(), r.id(), r.endDate());
            }
            store.setStatus(r.id(), actual, now());
        }
    }

    void syncTenant(UUID tenantId) {
        tenantTx.run(tenantId, () -> {
            LocalDate today = calendar.today(tenantId);
            for (MembershipStore.Row r : store.notEnded()) sync(tenantId, r, today);
        });
    }

    // ---------- MembershipQuery ----------

    @Override
    public ZoneId zone(UUID tenantId) { return calendar.zone(tenantId); }

    @Override
    public LocalDate today(UUID tenantId) { return calendar.today(tenantId); }

    @Override
    public Optional<MemberInfo> member(UUID tenantId, UUID memberId) {
        return tenantTx.call(tenantId, () -> members.find(memberId)
            .map(m -> new MemberInfo(m.id(), m.memberNumber(), m.fullName(), m.status(), m.restricted())));
    }

    @Override
    public boolean isRestricted(UUID tenantId, UUID memberId) {
        return member(tenantId, memberId).map(MemberInfo::restricted).orElse(false);
    }

    private MembershipInfo info(MembershipStore.Row r, LocalDate today) {
        return new MembershipInfo(r.id(), r.memberId(), r.planId(), r.accessType(), r.period(), r.currency(), r.startDate(),
            r.endDate(), r.statusOn(today));
    }

    @Override
    public List<MembershipInfo> memberships(UUID tenantId, UUID memberId) {
        return tenantTx.call(tenantId, () -> {
            LocalDate today = calendar.today(tenantId);
            return store.ofMember(memberId).stream().map(r -> info(r, today)).toList();
        });
    }

    @Override
    public Optional<MembershipInfo> accessOn(UUID tenantId, UUID memberId, LocalDate date) {
        return tenantTx.call(tenantId, () -> {
            Optional<MemberStore.Row> member = members.find(memberId);
            if (member.isEmpty() || member.get().status() != MemberStatus.ACTIVE) return Optional.<MembershipInfo>empty();
            LocalDate today = calendar.today(tenantId);
            return store.ofMember(memberId).stream()
                .filter(r -> !r.isVoid())
                .map(r -> info(r, today))
                .filter(m -> m.covers(date))
                .min(Comparator.comparing(MembershipInfo::isDayPass).thenComparing(MembershipInfo::startDate));
        });
    }

    @Override
    public CreditPeriod periodOn(UUID tenantId, UUID membershipId, LocalDate date) {
        return tenantTx.call(tenantId, () -> period(store.find(membershipId).orElseThrow(ApiException::notFound), date));
    }

    @Override
    public long reserveCredits(UUID tenantId, UUID membershipId, LocalDate date, UUID bookingId, long requiredHundredths) {
        if (requiredHundredths < 0) throw new IllegalArgumentException("required credits must not be negative");
        return tenantTx.call(tenantId, () -> {
            MembershipStore.Row r = store.lockForUpdate(membershipId).orElseThrow(ApiException::notFound);
            long existing = store.reservedFor(bookingId);
            if (existing > 0) return existing;
            CreditPeriod cp = period(r, date);
            long used = Math.min(cp.available(), requiredHundredths);
            if (used > 0) store.reserve(tenantId, membershipId, cp.start(), bookingId, used, now());
            return used;
        });
    }

    @Override
    public long releaseCredits(UUID tenantId, UUID bookingId) {
        return tenantTx.call(tenantId, () -> store.release(bookingId));
    }

    @Override
    public long reservedFor(UUID tenantId, UUID bookingId) {
        return tenantTx.call(tenantId, () -> store.reservedFor(bookingId));
    }
}
