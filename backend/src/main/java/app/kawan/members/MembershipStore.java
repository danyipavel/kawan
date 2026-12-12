package app.kawan.members;

import app.kawan.members.api.AccessType;
import app.kawan.members.api.MembershipStatus;
import app.kawan.members.api.PlanPeriod;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** SQL for plans, memberships and credit reservations. Every method must run inside a TenantTx. */
@Component
class MembershipStore {
    record PlanRow(UUID id, String name, long priceMinor, String currency, PlanPeriod period, long credits,
                   AccessType accessType, int minimumTermPeriods, int noticeDays) {}

    record Row(UUID id, UUID memberId, UUID planId, AccessType accessType, PlanPeriod period, String currency,
               int minimumTermPeriods, int noticeDays, LocalDate startDate, LocalDate endDate, MembershipStatus storedStatus,
               LocalDate termsPeriodStart, long priceMinor, long credits) {

        boolean isDayPass() { return accessType == AccessType.DAY_PASS; }

        /** A membership ended before it started (deactivation, cancellation before start) never gives access. */
        boolean isVoid() { return endDate != null && endDate.isBefore(startDate); }

        MembershipStatus statusOn(LocalDate today) {
            if (endDate != null && (today.isAfter(endDate) || isVoid())) return MembershipStatus.ENDED;
            if (today.isBefore(startDate)) return MembershipStatus.SCHEDULED;
            return MembershipStatus.ACTIVE;
        }
    }

    private static final String PLAN_COLUMNS = """
        id, name, price_minor, currency, period, credits_per_period, access_type, minimum_term_periods, notice_days""";
    private static final String COLUMNS = """
        id, member_id, plan_id, access_type, period, currency, minimum_term_periods, notice_days, start_date, end_date,
        status, terms_period_start, price_minor, credits_per_period""";

    private final JdbcClient jdbc;

    MembershipStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static PlanRow mapPlan(ResultSet rs, int n) throws SQLException {
        return new PlanRow(rs.getObject("id", UUID.class), rs.getString("name"), rs.getLong("price_minor"), rs.getString("currency"),
            PlanPeriod.valueOf(rs.getString("period")), rs.getLong("credits_per_period"), AccessType.valueOf(rs.getString("access_type")),
            rs.getInt("minimum_term_periods"), rs.getInt("notice_days"));
    }

    private static Row map(ResultSet rs, int n) throws SQLException {
        return new Row(rs.getObject("id", UUID.class), rs.getObject("member_id", UUID.class), rs.getObject("plan_id", UUID.class),
            AccessType.valueOf(rs.getString("access_type")), PlanPeriod.valueOf(rs.getString("period")), rs.getString("currency"),
            rs.getInt("minimum_term_periods"), rs.getInt("notice_days"), rs.getObject("start_date", LocalDate.class),
            rs.getObject("end_date", LocalDate.class), MembershipStatus.valueOf(rs.getString("status")),
            rs.getObject("terms_period_start", LocalDate.class), rs.getLong("price_minor"), rs.getLong("credits_per_period"));
    }

    // ---------- plans ----------

    Optional<PlanRow> findPlan(UUID id) {
        return jdbc.sql("select " + PLAN_COLUMNS + " from plan where id = :id").param("id", id).query(MembershipStore::mapPlan).optional();
    }

    void insertPlan(UUID tenantId, PlanRow p, Instant now) {
        jdbc.sql("""
                insert into plan (id, tenant_id, name, price_minor, currency, period, credits_per_period, access_type,
                                  minimum_term_periods, notice_days, created_at, updated_at)
                values (:id, :t, :name, :price, :cur, :period, :credits, :access, :term, :notice, :now, :now)""")
            .param("id", p.id()).param("t", tenantId).param("name", p.name()).param("price", p.priceMinor()).param("cur", p.currency())
            .param("period", p.period().name()).param("credits", p.credits()).param("access", p.accessType().name())
            .param("term", p.minimumTermPeriods()).param("notice", p.noticeDays()).param("now", MemberStore.utc(now)).update();
    }

    void updatePlan(PlanRow p, Instant now) {
        jdbc.sql("""
                update plan set name = :name, price_minor = :price, currency = :cur, period = :period,
                                credits_per_period = :credits, access_type = :access, minimum_term_periods = :term,
                                notice_days = :notice, updated_at = :now where id = :id""")
            .param("id", p.id()).param("name", p.name()).param("price", p.priceMinor()).param("cur", p.currency())
            .param("period", p.period().name()).param("credits", p.credits()).param("access", p.accessType().name())
            .param("term", p.minimumTermPeriods()).param("notice", p.noticeDays()).param("now", MemberStore.utc(now)).update();
    }

    // ---------- memberships ----------

    Optional<Row> find(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from membership where id = :id").param("id", id).query(MembershipStore::map).optional();
    }

    Optional<Row> lockForUpdate(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from membership where id = :id for update").param("id", id)
            .query(MembershipStore::map).optional();
    }

    List<Row> ofMember(UUID memberId) {
        return jdbc.sql("select " + COLUMNS + " from membership where member_id = :m order by start_date, created_at, id")
            .param("m", memberId).query(MembershipStore::map).list();
    }

    /** Memberships that are not yet ENDED in storage (the job's working set). */
    List<Row> notEnded() {
        return jdbc.sql("select " + COLUMNS + " from membership where status <> 'ENDED' order by id").query(MembershipStore::map).list();
    }

    void insert(UUID tenantId, Row r, Instant now) {
        jdbc.sql("""
                insert into membership (id, tenant_id, member_id, plan_id, access_type, period, currency, minimum_term_periods,
                                        notice_days, start_date, end_date, status, terms_period_start, price_minor,
                                        credits_per_period, created_at, updated_at)
                values (:id, :t, :m, :p, :access, :period, :cur, :term, :notice, :start, :end, :status, :terms, :price,
                        :credits, :now, :now)""")
            .param("id", r.id()).param("t", tenantId).param("m", r.memberId()).param("p", r.planId())
            .param("access", r.accessType().name()).param("period", r.period().name()).param("cur", r.currency())
            .param("term", r.minimumTermPeriods()).param("notice", r.noticeDays()).param("start", r.startDate())
            .param("end", r.endDate()).param("status", r.storedStatus().name()).param("terms", r.termsPeriodStart())
            .param("price", r.priceMinor()).param("credits", r.credits()).param("now", MemberStore.utc(now)).update();
    }

    void setEndDate(UUID id, LocalDate endDate, Instant now) {
        jdbc.sql("update membership set end_date = :end, cancelled_at = :now, updated_at = :now where id = :id")
            .param("id", id).param("end", endDate).param("now", MemberStore.utc(now)).update();
    }

    void setStatus(UUID id, MembershipStatus status, Instant now) {
        jdbc.sql("update membership set status = :s, updated_at = :now where id = :id")
            .param("id", id).param("s", status.name()).param("now", MemberStore.utc(now)).update();
    }

    void renew(UUID id, LocalDate periodStart, long priceMinor, long credits, Instant now) {
        jdbc.sql("""
                update membership set terms_period_start = :ps, price_minor = :price, credits_per_period = :credits,
                                      updated_at = :now where id = :id and terms_period_start < :ps""")
            .param("id", id).param("ps", periodStart).param("price", priceMinor).param("credits", credits)
            .param("now", MemberStore.utc(now)).update();
    }

    // ---------- credit reservations ----------

    long reserved(UUID membershipId, LocalDate periodStart) {
        return jdbc.sql("select coalesce(sum(amount), 0) from credit_reservation where membership_id = :m and period_start = :ps")
            .param("m", membershipId).param("ps", periodStart).query(Long.class).single();
    }

    long reservedFor(UUID bookingId) {
        return jdbc.sql("select coalesce(sum(amount), 0) from credit_reservation where booking_id = :b")
            .param("b", bookingId).query(Long.class).single();
    }

    void reserve(UUID tenantId, UUID membershipId, LocalDate periodStart, UUID bookingId, long amount, Instant now) {
        jdbc.sql("""
                insert into credit_reservation (id, tenant_id, membership_id, period_start, booking_id, amount, created_at)
                values (:id, :t, :m, :ps, :b, :a, :now)""")
            .param("id", UUID.randomUUID()).param("t", tenantId).param("m", membershipId).param("ps", periodStart)
            .param("b", bookingId).param("a", amount).param("now", MemberStore.utc(now)).update();
    }

    long release(UUID bookingId) {
        return jdbc.sql("delete from credit_reservation where booking_id = :b returning amount").param("b", bookingId)
            .query(Long.class).optional().orElse(0L);
    }
}
