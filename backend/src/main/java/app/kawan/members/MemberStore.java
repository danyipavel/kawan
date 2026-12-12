package app.kawan.members;

import app.kawan.members.api.MemberStatus;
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

/** SQL for the member table. Every method must run inside a TenantTx (RLS scopes it to the tenant). */
@Component
class MemberStore {
    record Row(UUID id, UUID tenantId, int memberNumber, String fullName, String email, String phone, String company,
               String externalId, MemberStatus status, boolean restricted, LocalDate deactivatedOn) {}

    private static final String COLUMNS = """
        id, tenant_id, member_number, full_name, email, phone, company, external_id, status, restricted, deactivated_on""";

    private final JdbcClient jdbc;

    MemberStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    static OffsetDateTime utc(Instant instant) { return instant.atOffset(ZoneOffset.UTC); }

    private static Row map(ResultSet rs, int n) throws SQLException {
        return new Row(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class), rs.getInt("member_number"),
            rs.getString("full_name"), rs.getString("email"), rs.getString("phone"), rs.getString("company"),
            rs.getString("external_id"), MemberStatus.valueOf(rs.getString("status")), rs.getBoolean("restricted"),
            rs.getObject("deactivated_on", LocalDate.class));
    }

    Optional<Row> find(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from member where id = :id").param("id", id).query(MemberStore::map).optional();
    }

    Optional<Row> lockForUpdate(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from member where id = :id for update").param("id", id).query(MemberStore::map).optional();
    }

    Optional<Row> findByEmail(String email) {
        return jdbc.sql("select " + COLUMNS + " from member where email = :e").param("e", email).query(MemberStore::map).optional();
    }

    Optional<Row> findByExternalId(String externalId) {
        return jdbc.sql("select " + COLUMNS + " from member where external_id = :x").param("x", externalId).query(MemberStore::map).optional();
    }

    boolean emailTaken(String email, UUID exceptId) {
        return jdbc.sql("select count(*) from member where email = :e and (cast(:id as uuid) is null or id <> :id)")
            .param("e", email).param("id", exceptId).query(Long.class).single() > 0;
    }

    /** Next member number of the tenant (MB-001), serialised by the counter row lock. */
    int nextMemberNumber(UUID tenantId) {
        return jdbc.sql("""
                insert into member_counter (tenant_id, last_number) values (:t, 1)
                on conflict (tenant_id) do update set last_number = member_counter.last_number + 1
                returning last_number""").param("t", tenantId).query(Integer.class).single();
    }

    void insert(UUID id, UUID tenantId, int number, String fullName, String email, String phone, String company,
                String externalId, Instant now) {
        jdbc.sql("""
                insert into member (id, tenant_id, member_number, full_name, email, phone, company, external_id,
                                    adult_confirmed, status, created_at, updated_at)
                values (:id, :t, :n, :name, :email, :phone, :company, :ext, true, 'ACTIVE', :now, :now)""")
            .param("id", id).param("t", tenantId).param("n", number).param("name", fullName).param("email", email)
            .param("phone", phone).param("company", company).param("ext", externalId).param("now", utc(now)).update();
    }

    void update(UUID id, String fullName, String email, String phone, String company, String externalId, Instant now) {
        jdbc.sql("""
                update member set full_name = :name, email = :email, phone = :phone, company = :company,
                                  external_id = :ext, updated_at = :now where id = :id""")
            .param("id", id).param("name", fullName).param("email", email).param("phone", phone).param("company", company)
            .param("ext", externalId).param("now", utc(now)).update();
    }

    void deactivate(UUID id, LocalDate on, Instant now) {
        jdbc.sql("update member set status = 'INACTIVE', deactivated_on = :on, updated_at = :now where id = :id")
            .param("id", id).param("on", on).param("now", utc(now)).update();
    }

    void restrict(UUID id, Instant now) {
        jdbc.sql("update member set restricted = true, updated_at = :now where id = :id").param("id", id).param("now", utc(now)).update();
    }

    void erase(UUID id, Instant now) {
        jdbc.sql("""
                update member set full_name = null, email = null, phone = null, company = null, external_id = null,
                                  status = 'ERASED', erased_at = :now, updated_at = :now where id = :id""")
            .param("id", id).param("now", utc(now)).update();
    }

    record Page(List<Row> items, long total) {}

    /** MB-002 / 13.3: ACTIVE and INACTIVE members whose name or email contains {@code q}, ICU-sorted by name. */
    Page search(String q, int page, int size) {
        String pattern = "%" + q.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        String where = """
             where status <> 'ERASED'
               and (:q = '' or full_name ilike :p escape '!' or email ilike :p escape '!')""";
        long total = jdbc.sql("select count(*) from member " + where).param("q", q).param("p", pattern).query(Long.class).single();
        List<Row> items = jdbc.sql("select " + COLUMNS + " from member " + where
                + " order by full_name collate \"und-x-icu\", member_number limit :size offset :offset")
            .param("q", q).param("p", pattern).param("size", size).param("offset", (long) page * size)
            .query(MemberStore::map).list();
        return new Page(items, total);
    }

    /** INACTIVE members whose deactivation date is before {@code cutoff} (MB-006). */
    List<UUID> inactiveSince(LocalDate cutoff) {
        return jdbc.sql("select id from member where status = 'INACTIVE' and deactivated_on < :c order by id")
            .param("c", cutoff).query(UUID.class).list();
    }

    void rightsRequest(UUID tenantId, UUID memberId, String kind, String outcome, UUID by, Instant requested, Instant completed) {
        jdbc.sql("""
                insert into member_rights_request (id, tenant_id, member_id, kind, outcome, requested_by, requested_at, completed_at)
                values (:id, :t, :m, :k, :o, :by, :req, :done)""")
            .param("id", UUID.randomUUID()).param("t", tenantId).param("m", memberId).param("k", kind).param("o", outcome)
            .param("by", by).param("req", utc(requested)).param("done", completed == null ? null : utc(completed)).update();
    }
}
