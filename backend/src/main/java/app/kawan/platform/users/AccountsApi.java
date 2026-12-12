package app.kawan.platform.users;

import app.kawan.platform.api.MemberAccounts;
import app.kawan.platform.api.StaffDirectory;
import app.kawan.platform.auth.AccountMails;
import app.kawan.platform.auth.AccountTokens;
import app.kawan.shared.error.ApiException;
import app.kawan.shared.error.ErrorCode;
import app.kawan.shared.i18n.Languages;
import app.kawan.shared.security.Role;
import app.kawan.shared.tenancy.TenantTx;
import app.kawan.shared.validation.Text;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Implements the account APIs other modules use ({@link MemberAccounts}, {@link StaffDirectory}). */
@Component
class AccountsApi implements MemberAccounts, StaffDirectory {
    private final TenantTx tenantTx;
    private final JdbcClient jdbc;
    private final UserStore users;
    private final AccountTokens tokens;
    private final AccountMails mails;

    AccountsApi(TenantTx tenantTx, JdbcClient jdbc, UserStore users, AccountTokens tokens, AccountMails mails) {
        this.tenantTx = tenantTx;
        this.jdbc = jdbc;
        this.users = users;
        this.tokens = tokens;
        this.mails = mails;
    }

    @Override
    public void createMemberAccount(UUID tenantId, UUID accountId, String email, String language) {
        String normalised = Text.normalizeEmail(email);
        String lang = Languages.orDefault(language);
        tenantTx.run(tenantId, () -> {
            if (users.emailTakenInTenant(tenantId, normalised)) throw new ApiException(ErrorCode.EMAIL_TAKEN);
            users.insert(accountId, tenantId, Role.MEMBER, normalised, null, lang, "INVITED", null);
            mails.invitation(normalised, lang, tokens.issue(accountId, tenantId, AccountTokens.INVITATION));
        });
    }

    @Override
    public void changeEmail(UUID tenantId, UUID accountId, String email) {
        String normalised = Text.normalizeEmail(email);
        tenantTx.run(tenantId, () -> {
            Long others = jdbc.sql("select count(*) from app_user where email = :e and id <> :id")
                .param("e", normalised).param("id", accountId).query(Long.class).single();
            if (others > 0) throw new ApiException(ErrorCode.EMAIL_TAKEN);
            jdbc.sql("update app_user set email = :e where id = :id").param("e", normalised).param("id", accountId).update();
        });
    }

    @Override
    public void disable(UUID tenantId, UUID accountId) {
        tenantTx.run(tenantId, () -> jdbc.sql(
                "update app_user set status = 'DISABLED', session_epoch = session_epoch + 1 where id = :id")
            .param("id", accountId).update());
    }

    @Override
    public void erase(UUID tenantId, UUID accountId) {
        tenantTx.run(tenantId, () -> {
            jdbc.sql("""
                    update app_user set email = null, full_name = null, password_hash = null, totp_secret = null,
                           totp_pending_secret = null, totp_enrolled = false, recovery_code_hashes = '{}',
                           status = 'DISABLED', session_epoch = session_epoch + 1 where id = :id""")
                .param("id", accountId).update();
            jdbc.sql("delete from account_token where user_id = :id").param("id", accountId).update();
        });
    }

    @Override
    public List<StaffMember> admins(UUID tenantId) {
        return staff(tenantId, "role = 'ADMIN'");
    }

    @Override
    public List<StaffMember> staffAndAdmins(UUID tenantId) {
        return staff(tenantId, "role in ('STAFF', 'ADMIN')");
    }

    private List<StaffMember> staff(UUID tenantId, String roleCondition) {
        return tenantTx.call(tenantId, () -> jdbc.sql("""
                select u.id, u.role, u.email, u.language,
                       coalesce(array_agg(l.location_id) filter (where l.location_id is not null), '{}') as locations
                  from app_user u left join user_location l on l.user_id = u.id
                 where u.status = 'ACTIVE' and u.email is not null and u.""" + roleCondition + """

                 group by u.id, u.role, u.email, u.language order by u.id""")
            .query((rs, n) -> new StaffMember(rs.getObject("id", UUID.class), rs.getString("role"), rs.getString("email"),
                rs.getString("language"), List.of((UUID[]) rs.getArray("locations").getArray())))
            .list());
    }
}
