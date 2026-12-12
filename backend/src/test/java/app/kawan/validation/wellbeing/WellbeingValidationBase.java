package app.kawan.validation.wellbeing;

import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.IntegrationTest;
import app.kawan.support.World;
import java.sql.Connection;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;

/**
 * Shared black-box helpers for the wellbeing validation tests. Everything goes through the HTTP API, except the
 * database scans (encryption and "no IP stored" proofs) and running the scheduled jobs, which is done by invoking
 * every task registered with Spring's scheduler (the jobs read the injected clock, so this is deterministic).
 */
abstract class WellbeingValidationBase extends IntegrationTest {
    static final ZoneId MAKASSAR = ZoneId.of("Asia/Makassar");
    static final String QUEUE = "/api/v1/staff/wellbeing/queue";
    static final String REQUESTS = "/api/v1/requests";
    static final String STATUS = "/api/v1/requests/status";
    static final String FOLLOW_UP = "/api/v1/requests/follow-up";
    static final String WITHDRAW = "/api/v1/requests/withdraw";
    static final String NOT_MONITORED_EN = "not monitored around the clock";
    static final String NOT_EMERGENCY_EN = "not an emergency service";
    static final String CRISIS_LINE_NAME = "Into The Light Indonesia";
    static final List<String> HAND_OFF_TYPES = List.of("NONE", "PEER_SUPPORT", "PROFESSIONAL", "TELEHEALTH", "CRISIS_LINE", "EMERGENCY");
    static final List<String> STEPS = List.of("NOTICE", "CHECK_IN", "LISTEN", "HAND_OFF", "STAY_OPEN");

    private static final AtomicInteger IP_SEQ = new AtomicInteger();

    @Autowired private ObjectProvider<ScheduledTaskHolder> scheduledTaskHolders;

    // ---------- clients ----------

    /** A fresh client IP that no other test uses (198.18.0.0/15 benchmark range). */
    static String nextIp() {
        int n = IP_SEQ.incrementAndGet();
        return "198." + (18 + (n / 62500) % 2) + "." + ((n / 250) % 250) + "." + (n % 250 + 1);
    }

    Api visitor() { return anonymous().from(nextIp()); }

    Api relogin(World.Staff s) {
        Api api = world.loginWith2fa(s.email, World.PASSWORD, s.totpSecret).api();
        s.api = api;
        return api;
    }

    Api reloginAdmin(World.Tenant t) {
        Api api = world.loginWith2fa(t.adminEmail, World.PASSWORD, t.adminTotpSecret).api();
        t.admin = api;
        return api;
    }

    // ---------- submitter side ----------

    Map<String, Object> requestBody(String discreetToken, String message) {
        Map<String, Object> body = new HashMap<>();
        body.put("discreetToken", discreetToken);
        body.put("message", message);
        body.put("consent", false);
        body.put("website", "");
        body.put("renderedAt", clock.millis() - 10_000);
        return body;
    }

    Api.Res submit(Api client, World.Tenant t, String message) {
        return client.post(REQUESTS, requestBody(t.discreetToken, message));
    }

    String submitCode(World.Tenant t, String message) {
        return submit(visitor(), t, message).expect(201).str("$.trackingCode");
    }

    Api.Res status(String code) { return visitor().post(STATUS, Map.of("trackingCode", code)); }

    String statusOf(String code) { return status(code).expect(200).str("$.status"); }

    Api.Res followUp(String code, String message) {
        return visitor().post(FOLLOW_UP, Map.of("trackingCode", code, "message", message));
    }

    Api.Res withdraw(String code) { return visitor().post(WITHDRAW, Map.of("trackingCode", code)); }

    // ---------- staff side ----------

    record Req(String code, String id, Instant submittedAt) {}

    List<String> queueIds(Api staff) {
        List<String> ids = staff.get(QUEUE).expect(200).json("$[*].id");
        return ids;
    }

    /** Submits a request and finds its ID through the queue of a trained user (diff before/after). */
    Req submitAndLocate(World.Tenant t, Api trainedQueueReader, String message) {
        Set<String> before = new HashSet<>(queueIds(trainedQueueReader));
        Instant at = clock.instant();
        String code = submitCode(t, message);
        List<String> added = new ArrayList<>(queueIds(trainedQueueReader));
        added.removeAll(before);
        assertThat(added).as("exactly one new queue entry after one submission").hasSize(1);
        return new Req(code, added.get(0), at);
    }

    Req submitAndLocate(World.Wellbeing w, String message) {
        return submitAndLocate(w.tenant, w.trainedStaff.api, message);
    }

    /** Submits n requests at the current instant (distinct client IPs) and returns their queue IDs. */
    List<String> submitMany(World.Wellbeing w, int n, String prefix) {
        Set<String> before = new HashSet<>(queueIds(w.trainedStaff.api));
        for (int i = 0; i < n; i++) submitCode(w.tenant, prefix + " " + i);
        List<String> added = new ArrayList<>(queueIds(w.trainedStaff.api));
        added.removeAll(before);
        assertThat(added).hasSize(n);
        return added;
    }

    static String req(String id) { return "/api/v1/staff/wellbeing/requests/" + id; }

    Api.Res claim(Api staff, String id) { return staff.post(req(id) + "/claim"); }

    Api.Res step(Api staff, String id, Map<String, Object> body) { return staff.post(req(id) + "/steps", body); }

    Api.Res handOff(Api staff, String id, String type) {
        return step(staff, id, Map.of("step", "HAND_OFF", "handOffType", type));
    }

    // ---------- jobs ----------

    /** Runs every scheduled job once, in the test thread, at the current test-clock time. */
    void runJobs() {
        List<ScheduledTask> tasks = scheduledTaskHolders.orderedStream()
            .flatMap(h -> h.getScheduledTasks().stream()).toList();
        assertThat(tasks).as("the application must register its background jobs (escalation, retention, reminders) with the scheduler").isNotEmpty();
        tasks.forEach(t -> t.getTask().getRunnable().run());
    }

    // ---------- time ----------

    LocalDate today() { return clock.instant().atZone(MAKASSAR).toLocalDate(); }

    static Instant makassar(String localDateTime) { return LocalDateTime.parse(localDateTime).atZone(MAKASSAR).toInstant(); }

    static Instant parseInstant(String s) {
        try { return Instant.parse(s); } catch (Exception e) { return OffsetDateTime.parse(s).toInstant(); }
    }

    // ---------- text ----------

    static String codePoints(int n) { return "\uD83C\uDF3F".repeat(n); } // U+1F33F, two UTF-16 units, one code point

    // ---------- database scans ----------

    /**
     * Returns "schema.table.column" for every column (text-like, json, inet, uuid, enum, array or bytea) of every
     * user table or view whose value contains the needle (bytea: as UTF-8 bytes).
     */
    List<String> dbColumnsContaining(String needle) {
        return jdbc.execute((ConnectionCallback<List<String>>) (Connection c) -> {
            List<String> hits = new ArrayList<>();
            List<String[]> cols = new ArrayList<>();
            try (var st = c.createStatement(); var rs = st.executeQuery(
                "select table_schema, table_name, column_name, data_type from information_schema.columns "
                    + "where table_schema not in ('pg_catalog','information_schema') and table_schema not like 'pg_toast%' "
                    + "and data_type in ('text','character varying','character','json','jsonb','inet','cidr','uuid','bytea','ARRAY','USER-DEFINED')")) {
                while (rs.next()) cols.add(new String[] {rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)});
            }
            for (String[] col : cols) {
                String ref = "\"" + col[0].replace("\"", "\"\"") + "\".\"" + col[1].replace("\"", "\"\"") + "\"";
                String column = "\"" + col[2].replace("\"", "\"\"") + "\"";
                String predicate = "bytea".equals(col[3])
                    ? "position(convert_to(?, 'UTF8') in " + column + ") > 0"
                    : "strpos(" + column + "::text, ?) > 0";
                try (var ps = c.prepareStatement("select count(*) from " + ref + " where " + predicate)) {
                    ps.setString(1, needle);
                    try (var rs = ps.executeQuery()) {
                        if (rs.next() && rs.getLong(1) > 0) hits.add(col[0] + "." + col[1] + "." + col[2]);
                    }
                } catch (java.sql.SQLException e) {
                    throw new IllegalStateException("scan failed on " + ref + "." + column, e);
                }
            }
            return hits;
        });
    }

    /** Counts occurrences (rows) of the needle over all scanned columns. */
    long dbOccurrences(String needle) {
        return jdbc.execute((ConnectionCallback<Long>) (Connection c) -> {
            long total = 0;
            List<String[]> cols = new ArrayList<>();
            try (var st = c.createStatement(); var rs = st.executeQuery(
                "select table_schema, table_name, column_name, data_type from information_schema.columns "
                    + "where table_schema not in ('pg_catalog','information_schema') and table_schema not like 'pg_toast%' "
                    + "and data_type in ('text','character varying','character','json','jsonb','uuid','ARRAY','USER-DEFINED')")) {
                while (rs.next()) cols.add(new String[] {rs.getString(1), rs.getString(2), rs.getString(3)});
            }
            for (String[] col : cols) {
                String ref = "\"" + col[0].replace("\"", "\"\"") + "\".\"" + col[1].replace("\"", "\"\"") + "\"";
                try (var ps = c.prepareStatement("select count(*) from " + ref + " where strpos(\"" + col[2].replace("\"", "\"\"") + "\"::text, ?) > 0")) {
                    ps.setString(1, needle);
                    try (var rs = ps.executeQuery()) { if (rs.next()) total += rs.getLong(1); }
                }
            }
            return total;
        });
    }

    // ---------- HTML ----------

    private static final Pattern INTERACTIVE = Pattern.compile("<(a|button|input|select|textarea|summary)\\b([^>]*)>", Pattern.CASE_INSENSITIVE);
    private static final Pattern ATTR = Pattern.compile("([a-zA-Z_:][-a-zA-Z0-9_:.]*)\\s*=\\s*(\"([^\"]*)\"|'([^']*)')");

    static Map<String, String> attrs(String tagAttributes) {
        Map<String, String> m = new LinkedHashMap<>();
        Matcher a = ATTR.matcher(tagAttributes);
        while (a.find()) m.put(a.group(1).toLowerCase(), unescape(a.group(3) != null ? a.group(3) : a.group(4)));
        return m;
    }

    static String unescape(String s) {
        return s.replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">");
    }

    static String bodyOf(String html) {
        int b = html.toLowerCase().indexOf("<body");
        return b >= 0 ? html.substring(b) : html;
    }

    /** The first interactive element of the page body: tag name and attributes. */
    record Element(String tag, Map<String, String> attrs, int index) {}

    static Element firstInteractive(String html) {
        String body = bodyOf(html);
        Matcher m = INTERACTIVE.matcher(body);
        assertThat(m.find()).as("page has an interactive element").isTrue();
        return new Element(m.group(1).toLowerCase(), attrs(m.group(2)), m.start());
    }

    /** Index (in the body) of the first anchor whose href satisfies the predicate, or -1. */
    static int anchorIndex(String html, java.util.function.Predicate<String> href) {
        String body = bodyOf(html);
        Matcher m = Pattern.compile("<a\\b([^>]*)>", Pattern.CASE_INSENSITIVE).matcher(body);
        while (m.find()) {
            String h = attrs(m.group(1)).get("href");
            if (h != null && href.test(h)) return m.start();
        }
        return -1;
    }

    static int indexOfIgnoreCase(String html, String needle) {
        return bodyOf(html).toLowerCase().indexOf(needle.toLowerCase());
    }

    static int formIndex(String html) {
        String body = bodyOf(html).toLowerCase();
        int form = body.indexOf("<form");
        int textarea = body.indexOf("<textarea");
        if (form < 0) return textarea;
        if (textarea < 0) return form;
        return Math.min(form, textarea);
    }

    static boolean isCrisisLink(String href, String slug) { return href.contains("/l/" + slug + "/crisis"); }

    /**
     * Asserts the 13.1 rule: the emergency number and the crisis-lines link come first. The first interactive element
     * is the emergency number (tel:) or the crisis-lines link, and both appear before any form control.
     */
    static void assertCrisisFirst(String html, String emergencyNumber, String slug) {
        Element first = firstInteractive(html);
        assertThat(first.tag()).as("first interactive element is a link").isEqualTo("a");
        String href = first.attrs().getOrDefault("href", "");
        assertThat(href.replace(" ", "").contains("tel:" + emergencyNumber) || (slug != null ? isCrisisLink(href, slug) : href.contains("crisis")))
            .as("first interactive element is the emergency number or the crisis-lines link, but was href=" + href).isTrue();
        int crisis = anchorIndex(html, h -> slug != null ? isCrisisLink(h, slug) : h.contains("crisis"));
        int emergency = bodyOf(html).indexOf(emergencyNumber);
        assertThat(crisis).as("crisis-lines link present").isGreaterThanOrEqualTo(0);
        assertThat(emergency).as("emergency number present").isGreaterThanOrEqualTo(0);
        int form = formIndex(html);
        if (form >= 0) {
            assertThat(crisis).as("crisis link before the form").isLessThan(form);
            assertThat(emergency).as("emergency number before the form").isLessThan(form);
        }
    }

    /** The discreet form as rendered: action, fields (hidden and honeypot inputs) and the message field name. */
    record DiscreetForm(String action, Map<String, String> fields, String messageField, String html) {}

    static DiscreetForm parseForm(String html) {
        Matcher f = Pattern.compile("<form\\b([^>]*)>", Pattern.CASE_INSENSITIVE).matcher(html);
        assertThat(f.find()).as("page contains a form").isTrue();
        String action = attrs(f.group(1)).getOrDefault("action", "");
        int end = html.toLowerCase().indexOf("</form>", f.end());
        String formHtml = html.substring(f.end(), end < 0 ? html.length() : end);
        Map<String, String> fields = new LinkedHashMap<>();
        Matcher in = Pattern.compile("<input\\b([^>]*)>", Pattern.CASE_INSENSITIVE).matcher(formHtml);
        while (in.find()) {
            Map<String, String> a = attrs(in.group(1));
            String type = a.getOrDefault("type", "text").toLowerCase();
            if (!a.containsKey("name") || type.equals("submit") || type.equals("checkbox") || type.equals("radio")) continue;
            fields.put(a.get("name"), a.getOrDefault("value", ""));
        }
        Matcher ta = Pattern.compile("<textarea\\b([^>]*)>", Pattern.CASE_INSENSITIVE).matcher(formHtml);
        assertThat(ta.find()).as("form has a message textarea").isTrue();
        return new DiscreetForm(action, fields, attrs(ta.group(1)).get("name"), html);
    }

    /** Opens the discreet page and posts the HTML form with the given message after a human-like fill time. */
    Api.Res postForm(Api client, String discreetToken, String message) {
        DiscreetForm form = parseForm(client.get("/r/" + discreetToken).expect(200).body());
        clock.advance(java.time.Duration.ofSeconds(10));
        Map<String, String> fields = new LinkedHashMap<>(form.fields());
        fields.put(form.messageField(), message);
        String path = form.action().replaceFirst("^https?://[^/]+", "");
        return client.form(path.isEmpty() ? "/r/" + discreetToken : path, fields);
    }
}
