package app.kawan.validation.platform;

import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.RecordingMailer;
import com.jayway.jsonpath.JsonPath;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;

/**
 * Shared assertions and helpers for the platform validation tests. Test-side only; no production code.
 */
final class PlatformChecks {
    private PlatformChecks() {}

    private static final AtomicInteger IP_SEQ = new AtomicInteger();

    /**
     * A client IP no other test uses. Login throttling (PLT-002) and lookup throttling (WB-004) are keyed per
     * client, and the test clock is reset to the same instant for every test, so tests that count attempts
     * must use their own client address.
     */
    static String freshIp() {
        int n = IP_SEQ.incrementAndGet();
        return "100.64." + (n / 250 % 250) + "." + (n % 250 + 1);
    }

    /** Asserts the exact HTTP status and the exact error-catalogue code. */
    static void assertError(Api.Res res, int status, String code) {
        assertThat(res.status()).as("HTTP status of response %s", res).isEqualTo(status);
        assertThat(codeOf(res)).as("error code of response %s", res).isEqualTo(code);
    }

    /** The {@code code} member of a problem body, or a marker when the body is not JSON. */
    static String codeOf(Api.Res res) {
        try {
            return res.code();
        } catch (RuntimeException e) {
            return "<no JSON code in body: " + abbreviate(res.body()) + ">";
        }
    }

    /** The problem body as a map without the per-request {@code correlationId}, for "identical response" checks. */
    static Map<String, Object> problemWithoutCorrelationId(Api.Res res) {
        Map<String, Object> m = new LinkedHashMap<>(JsonPath.read(res.body(), "$"));
        m.remove("correlationId");
        return m;
    }

    static String abbreviate(String s) {
        return s == null ? "null" : s.length() > 300 ? s.substring(0, 300) + "..." : s;
    }

    /** Value of the lang attribute of the html element. */
    static String htmlLang(String html) {
        Matcher m = Pattern.compile("<html[^>]*\\blang=\"([A-Za-z-]+)\"", Pattern.CASE_INSENSITIVE).matcher(html);
        return m.find() ? m.group(1) : null;
    }

    /**
     * Runs every scheduled job of the application once, synchronously. ASSUMPTION: background jobs
     * (escalation, retention, readiness lapse, reminders) are Spring {@code @Scheduled} tasks
     * ({@code KawanApplication} has {@code @EnableScheduling}) and read the time from the injected clock, so a
     * test moves the clock and then calls this instead of waiting.
     */
    static void runScheduledJobs(ApplicationContext ctx) {
        for (ScheduledTaskHolder holder : ctx.getBeansOfType(ScheduledTaskHolder.class).values()) {
            for (ScheduledTask task : holder.getScheduledTasks()) {
                task.getTask().getRunnable().run();
            }
        }
    }

    /**
     * Runs one SQL statement as the given database role inside a transaction that is always rolled back.
     * Returns null when the statement succeeded, otherwise the SQLState of the refusal.
     */
    static String sqlStateAsRole(JdbcTemplate jdbc, String role, String sql) {
        return jdbc.execute((ConnectionCallback<String>) con -> runAs(con, role, sql));
    }

    private static String runAs(Connection con, String role, String sql) throws SQLException {
        boolean auto = con.getAutoCommit();
        con.setAutoCommit(false);
        try (Statement st = con.createStatement()) {
            st.execute("SET LOCAL ROLE " + role);
            try {
                st.execute(sql);
                return null;
            } catch (SQLException e) {
                return e.getSQLState();
            }
        } finally {
            con.rollback();
            con.setAutoCommit(auto);
        }
    }

    /** Counts rows returned by a query run as the given role (transaction rolled back). */
    static long countAsRole(JdbcTemplate jdbc, String role, String countSql) {
        return jdbc.execute((ConnectionCallback<Long>) con -> {
            boolean auto = con.getAutoCommit();
            con.setAutoCommit(false);
            try (Statement st = con.createStatement()) {
                st.execute("SET LOCAL ROLE " + role);
                try (var rs = st.executeQuery(countSql)) {
                    rs.next();
                    return rs.getLong(1);
                }
            } finally {
                con.rollback();
                con.setAutoCommit(auto);
            }
        });
    }

    /** All mail bodies and subjects concatenated, for leak checks. */
    static String allMailText(RecordingMailer mail) {
        StringBuilder sb = new StringBuilder();
        for (RecordingMailer.Mail m : mail.all()) sb.append(m.to()).append('\n').append(m.subject()).append('\n').append(m.body()).append('\n');
        return sb.toString();
    }

    static List<String> mailTextTo(RecordingMailer mail, String address) {
        return mail.to(address).stream().map(m -> m.subject() + "\n" + m.body()).toList();
    }
}
