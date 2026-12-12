package app.kawan.platform.users;

import app.kawan.shared.security.Role;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * SQL for {@code app_user} and {@code user_location}. Runs in whatever scope the caller opened (TenantTx for
 * tenant work, PlatformTx for login by email); it never opens transactions itself.
 */
@Component
public class UserStore {
    static final String COLUMNS = """
        id, tenant_id, role, email, full_name, language, status, password_hash, totp_secret, totp_pending_secret,
        totp_enrolled, recovery_code_hashes, session_epoch""";

    private final JdbcClient jdbc;
    private final Clock clock;

    public UserStore(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    static final RowMapper<UserRow> MAPPER = (ResultSet rs, int n) -> new UserRow(
        rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class), Role.valueOf(rs.getString("role")),
        rs.getString("email"), rs.getString("full_name"), rs.getString("language"), rs.getString("status"),
        rs.getString("password_hash"), rs.getBytes("totp_secret"), rs.getBytes("totp_pending_secret"),
        rs.getBoolean("totp_enrolled"), strings(rs.getArray("recovery_code_hashes")), rs.getInt("session_epoch"));

    private static List<String> strings(Array array) throws SQLException {
        if (array == null) return List.of();
        return Arrays.asList((String[]) array.getArray());
    }

    public Optional<UserRow> find(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from app_user where id = :id").param("id", id).query(MAPPER).optional();
    }

    /** Accounts with the (normalised) email in any tenant; call inside PlatformTx. */
    public List<UserRow> findByEmailAnyTenant(String email) {
        return jdbc.sql("select " + COLUMNS + " from app_user where email = :email order by created_at, id")
            .param("email", email).query(MAPPER).list();
    }

    public boolean emailTakenInTenant(UUID tenantId, String email) {
        return jdbc.sql("select count(*) from app_user where tenant_id = :t and email = :e")
            .param("t", tenantId).param("e", email).query(Long.class).single() > 0;
    }

    public void insert(UUID id, UUID tenantId, Role role, String email, String fullName, String language, String status,
                       String passwordHash) {
        jdbc.sql("""
                insert into app_user (id, tenant_id, role, email, full_name, language, status, password_hash, created_at)
                values (:id, :tenant, :role, :email, :name, :lang, :status, :hash, :at)""")
            .param("id", id).param("tenant", tenantId).param("role", role.name()).param("email", email)
            .param("name", fullName).param("lang", language).param("status", status).param("hash", passwordHash)
            .param("at", now()).update();
    }

    public List<UUID> locationIds(UUID userId) {
        return jdbc.sql("select location_id from user_location where user_id = :u order by location_id")
            .param("u", userId).query(UUID.class).list();
    }

    public void replaceLocations(UUID tenantId, UUID userId, List<UUID> locationIds) {
        jdbc.sql("delete from user_location where user_id = :u").param("u", userId).update();
        for (UUID loc : locationIds) {
            jdbc.sql("insert into user_location (tenant_id, user_id, location_id) values (:t, :u, :l) on conflict do nothing")
                .param("t", tenantId).param("u", userId).param("l", loc).update();
        }
    }

    public void setPassword(UUID userId, String hash) {
        jdbc.sql("update app_user set password_hash = :h, status = 'ACTIVE', session_epoch = session_epoch + 1 where id = :id")
            .param("h", hash).param("id", userId).update();
    }

    public void setRole(UUID userId, Role role) {
        jdbc.sql("update app_user set role = :r where id = :id").param("r", role.name()).param("id", userId).update();
    }

    public void setPendingTotp(UUID userId, byte[] sealed) {
        jdbc.sql("update app_user set totp_pending_secret = :s where id = :id").param("s", sealed).param("id", userId).update();
    }

    public void confirmTotp(UUID userId, byte[] sealedSecret, List<String> recoveryHashes) {
        jdbc.sql("""
                update app_user set totp_secret = :s, totp_pending_secret = null, totp_enrolled = true,
                       recovery_code_hashes = :codes where id = :id""")
            .param("s", sealedSecret).param("codes", recoveryHashes.toArray(new String[0])).param("id", userId).update();
    }

    public void resetTotp(UUID userId) {
        jdbc.sql("""
                update app_user set totp_secret = null, totp_pending_secret = null, totp_enrolled = false,
                       recovery_code_hashes = '{}', session_epoch = session_epoch + 1 where id = :id""")
            .param("id", userId).update();
    }

    /** Removes one recovery code atomically; true when it was present (single use). */
    public boolean useRecoveryCode(UUID userId, String hash) {
        return jdbc.sql("""
                update app_user set recovery_code_hashes = array_remove(recovery_code_hashes, :h)
                 where id = :id and :h = any(recovery_code_hashes)""")
            .param("h", hash).param("id", userId).update() == 1;
    }

    public boolean platformAdminExists() {
        return jdbc.sql("select count(*) from app_user where role = 'PLATFORM_ADMIN'").query(Long.class).single() > 0;
    }

    private OffsetDateTime now() {
        return OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC);
    }
}
