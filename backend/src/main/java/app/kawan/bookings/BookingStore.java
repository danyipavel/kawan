package app.kawan.bookings;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** SQL for resources, bookings and check-ins. Every method runs inside a TenantTx (row-level security applies). */
@Component
class BookingStore {

    record Resource(UUID id, UUID locationId, String name, String kind, int capacity, long hourlyPriceMinor, String currency,
                    long creditsPerHour) {}

    record Booking(UUID id, UUID resourceId, UUID locationId, UUID memberId, UUID membershipId, Instant startAt, Instant endAt,
                   LocalDate bookingDate, String status, long priceMinor, long chargeMinor, String currency, long creditsUsed,
                   long creditsReturned, boolean refunded, Instant createdAt, Instant cancelledAt) {
        boolean cancelled() { return "CANCELLED".equals(status); }
    }

    record Checkin(UUID id, UUID locationId, UUID memberId, LocalDate date, Instant at) {}

    private static final String BOOKING_COLUMNS = "id, resource_id, location_id, member_id, membership_id, start_at, end_at, "
        + "booking_date, status, price_minor, charge_minor, currency, credits_used, credits_returned, refunded, created_at, cancelled_at";
    private static final String CHECKIN_COLUMNS = "id, location_id, member_id, checkin_date, checked_in_at";

    private final JdbcClient jdbc;

    BookingStore(JdbcClient jdbc) { this.jdbc = jdbc; }

    static OffsetDateTime utc(Instant instant) { return instant == null ? null : instant.atOffset(ZoneOffset.UTC); }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime t = rs.getObject(column, OffsetDateTime.class);
        return t == null ? null : t.toInstant();
    }

    // ---------- resources ----------

    void insertResource(UUID tenantId, Resource r, Instant now) {
        jdbc.sql("""
                insert into resource (id, tenant_id, location_id, name, kind, capacity, hourly_price_minor, currency,
                                      credits_per_hour, created_at)
                values (:id, :t, :loc, :name, :kind, :cap, :price, :cur, :credits, :now)""")
            .param("id", r.id()).param("t", tenantId).param("loc", r.locationId()).param("name", r.name())
            .param("kind", r.kind()).param("cap", r.capacity()).param("price", r.hourlyPriceMinor())
            .param("cur", r.currency()).param("credits", r.creditsPerHour()).param("now", utc(now)).update();
    }

    Optional<Resource> findResource(UUID id) {
        return jdbc.sql("""
                select id, location_id, name, kind, capacity, hourly_price_minor, currency, credits_per_hour
                  from resource where id = :id""")
            .param("id", id)
            .query((rs, n) -> new Resource(rs.getObject("id", UUID.class), rs.getObject("location_id", UUID.class),
                rs.getString("name"), rs.getString("kind"), rs.getInt("capacity"), rs.getLong("hourly_price_minor"),
                rs.getString("currency"), rs.getLong("credits_per_hour")))
            .optional();
    }

    /**
     * Serialises bookings of one resource: concurrent inserts that conflict on the exclusion constraint would otherwise
     * wait for each other and end in a deadlock instead of a clean exclusion violation.
     */
    void lockResource(UUID id) {
        jdbc.sql("select id from resource where id = :id for no key update").param("id", id).query(UUID.class).optional();
    }

    // ---------- bookings ----------

    private static Booking mapBooking(ResultSet rs, int n) throws SQLException {
        return new Booking(rs.getObject("id", UUID.class), rs.getObject("resource_id", UUID.class),
            rs.getObject("location_id", UUID.class), rs.getObject("member_id", UUID.class),
            rs.getObject("membership_id", UUID.class), instant(rs, "start_at"), instant(rs, "end_at"),
            rs.getObject("booking_date", LocalDate.class), rs.getString("status"), rs.getLong("price_minor"),
            rs.getLong("charge_minor"), rs.getString("currency"), rs.getLong("credits_used"), rs.getLong("credits_returned"),
            rs.getBoolean("refunded"), instant(rs, "created_at"), instant(rs, "cancelled_at"));
    }

    /** Inserts a confirmed booking; the exclusion constraint {@code booking_no_overlap} refuses an overlap. */
    void insertBooking(UUID tenantId, UUID id, UUID resourceId, UUID locationId, UUID memberId, UUID membershipId, Instant start,
                       Instant end, LocalDate date, long priceMinor, String currency, UUID createdBy, Instant now) {
        jdbc.sql("""
                insert into booking (id, tenant_id, resource_id, location_id, member_id, membership_id, start_at, end_at,
                                     booking_date, status, price_minor, charge_minor, currency, created_by, created_at)
                values (:id, :t, :res, :loc, :m, :ms, :start, :end, :date, 'CONFIRMED', :price, :price, :cur, :by, :now)""")
            .param("id", id).param("t", tenantId).param("res", resourceId).param("loc", locationId).param("m", memberId)
            .param("ms", membershipId).param("start", utc(start)).param("end", utc(end)).param("date", date)
            .param("price", priceMinor).param("cur", currency).param("by", createdBy).param("now", utc(now)).update();
    }

    void setCharge(UUID id, long creditsUsed, long chargeMinor) {
        jdbc.sql("update booking set credits_used = :c, charge_minor = :charge where id = :id")
            .param("id", id).param("c", creditsUsed).param("charge", chargeMinor).update();
    }

    Optional<Booking> findBooking(UUID id) {
        return jdbc.sql("select " + BOOKING_COLUMNS + " from booking where id = :id").param("id", id)
            .query(BookingStore::mapBooking).optional();
    }

    Optional<Booking> lockBooking(UUID id) {
        return jdbc.sql("select " + BOOKING_COLUMNS + " from booking where id = :id for update").param("id", id)
            .query(BookingStore::mapBooking).optional();
    }

    /** Marks the booking cancelled; with {@code refund} the charge is removed and the returned credits recorded. */
    void cancel(UUID id, boolean refund, long creditsReturned, UUID by, Instant now) {
        jdbc.sql("""
                update booking set status = 'CANCELLED', cancelled_by = :by, cancelled_at = :now, refunded = :refund,
                       credits_returned = :returned, charge_minor = case when :refund then 0 else charge_minor end
                 where id = :id""")
            .param("id", id).param("by", by).param("now", utc(now)).param("refund", refund).param("returned", creditsReturned)
            .update();
    }

    /** Non-cancelled bookings of the member starting after {@code now}, locked. */
    List<Booking> lockActiveStartingAfter(UUID memberId, Instant now) {
        return jdbc.sql("select " + BOOKING_COLUMNS + " from booking where member_id = :m and status <> 'CANCELLED' "
                + "and start_at > :now order by start_at for update")
            .param("m", memberId).param("now", utc(now)).query(BookingStore::mapBooking).list();
    }

    /** Non-cancelled bookings of the member on dates after {@code date}, locked. */
    List<Booking> lockActiveAfterDate(UUID memberId, LocalDate date) {
        return jdbc.sql("select " + BOOKING_COLUMNS + " from booking where member_id = :m and status <> 'CANCELLED' "
                + "and booking_date > :d order by start_at for update")
            .param("m", memberId).param("d", date).query(BookingStore::mapBooking).list();
    }

    List<Booking> ofMember(UUID memberId) {
        return jdbc.sql("select " + BOOKING_COLUMNS + " from booking where member_id = :m order by start_at, id")
            .param("m", memberId).query(BookingStore::mapBooking).list();
    }

    boolean hasCharges(UUID memberId) {
        return jdbc.sql("select exists (select 1 from booking where member_id = :m and charge_minor > 0)")
            .param("m", memberId).query(Boolean.class).single();
    }

    // ---------- check-ins ----------

    private static Checkin mapCheckin(ResultSet rs, int n) throws SQLException {
        return new Checkin(rs.getObject("id", UUID.class), rs.getObject("location_id", UUID.class),
            rs.getObject("member_id", UUID.class), rs.getObject("checkin_date", LocalDate.class), instant(rs, "checked_in_at"));
    }

    /** Records the check-in unless the member already checked in at the location that day; returns the day's check-in. */
    Checkin checkin(UUID tenantId, UUID locationId, UUID memberId, LocalDate date, Instant now) {
        jdbc.sql("""
                insert into checkin (id, tenant_id, location_id, member_id, checkin_date, checked_in_at)
                values (:id, :t, :loc, :m, :d, :now)
                on conflict (member_id, location_id, checkin_date) do nothing""")
            .param("id", UUID.randomUUID()).param("t", tenantId).param("loc", locationId).param("m", memberId)
            .param("d", date).param("now", utc(now)).update();
        return jdbc.sql("select " + CHECKIN_COLUMNS + " from checkin where member_id = :m and location_id = :loc and checkin_date = :d")
            .param("m", memberId).param("loc", locationId).param("d", date).query(BookingStore::mapCheckin).single();
    }

    /** Check-ins of the location on the date, newest first (CI-002). */
    List<Checkin> checkinsOn(UUID locationId, LocalDate date) {
        return jdbc.sql("select " + CHECKIN_COLUMNS + " from checkin where location_id = :loc and checkin_date = :d "
                + "order by checked_in_at desc, id")
            .param("loc", locationId).param("d", date).query(BookingStore::mapCheckin).list();
    }

    List<Checkin> checkinsOfMember(UUID memberId) {
        return jdbc.sql("select " + CHECKIN_COLUMNS + " from checkin where member_id = :m order by checked_in_at, id")
            .param("m", memberId).query(BookingStore::mapCheckin).list();
    }

    Optional<LocalDate> firstCheckinDate(UUID memberId) {
        return jdbc.sql("select checkin_date from checkin where member_id = :m order by checkin_date limit 1").param("m", memberId)
            .query((rs, n) -> rs.getObject(1, LocalDate.class)).optional();
    }

    /** MB-006: deletes check-ins recorded before {@code cutoff}; returns the number deleted. */
    int deleteCheckinsBefore(Instant cutoff) {
        return jdbc.sql("delete from checkin where checked_in_at < :cutoff").param("cutoff", utc(cutoff)).update();
    }
}
