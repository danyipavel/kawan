package app.kawan.validation.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Reads the audit log directly from the database.
 *
 * <p>ASSUMPTIONS (the requirements name the table and the roles, not the columns): the table is {@code audit_log}
 * with a text column {@code action}; IDs are UUIDs. All other columns are read through {@code to_jsonb(row)}, so
 * the checks do not depend on their names: a row "stores" actor, record and tenant when their IDs appear in the
 * row, and "stores the time" when the date of the event (by the test clock) appears in it.
 */
final class AuditRows {
    private final JdbcTemplate jdbc;

    AuditRows(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    /** JSON text of every audit row with the action that mentions all the given values. */
    List<String> rows(String action, String... mustContain) {
        StringBuilder sql = new StringBuilder("select to_jsonb(a)::text from audit_log a where a.action = ?");
        Object[] args = new Object[mustContain.length + 1];
        args[0] = action;
        for (int i = 0; i < mustContain.length; i++) {
            sql.append(" and position(? in to_jsonb(a)::text) > 0");
            args[i + 1] = mustContain[i];
        }
        return jdbc.queryForList(sql.toString(), String.class, args);
    }

    /** Number of audit rows (any action) that mention the value. */
    long countMentioning(String value) {
        Long n = jdbc.queryForObject("select count(*) from audit_log a where position(? in to_jsonb(a)::text) > 0", Long.class, value);
        return n == null ? 0 : n;
    }

    /** Whether any audit row (any action) contains the text. */
    boolean anyRowContains(String text) {
        return countMentioning(text) > 0;
    }

    /**
     * Asserts an entry exists with the action, tenant, actor and (if not null) record ID, dated on the day of
     * {@code at}, and that none of the forbidden texts appear in it.
     */
    void assertEntry(String action, String tenantId, String actorId, String recordId, Instant at, String... forbidden) {
        List<String> found = recordId == null ? rows(action, tenantId, actorId) : rows(action, tenantId, actorId, recordId);
        assertThat(found).as("audit rows %s for tenant %s, actor %s, record %s", action, tenantId, actorId, recordId).isNotEmpty();
        String day = at.atOffset(ZoneOffset.UTC).toLocalDate().toString();
        assertThat(found).as("audit %s stores the time of the event", action).anySatisfy(r -> assertThat(r).contains(day));
        for (String row : found) {
            for (String f : forbidden) {
                assertThat(row).as("audit %s must not store content", action).doesNotContainIgnoringCase(f);
            }
        }
    }
}
