package app.kawan.validation.members;

import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.IntegrationTest;
import app.kawan.support.World;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.annotation.Schedules;
import org.springframework.util.ReflectionUtils;

/**
 * Shared helpers for the member / plan / membership validation tests. Everything goes through the HTTP API,
 * except {@link #runJobs()}, which triggers every {@code @Scheduled} job of the application once ("when the job
 * runs") because the contract has no endpoint to trigger background jobs.
 */
abstract class MembersValidationBase extends IntegrationTest {
    static final ZoneId MAKASSAR = ZoneId.of("Asia/Makassar");

    @Autowired private ApplicationContext context;

    /** Actions that re-establish every session the test uses after the clock jumps (sessions idle out after 30 min). */
    private final List<Runnable> relogins = new ArrayList<>();

    @BeforeEach
    void clearActors() { relogins.clear(); }

    // ---------- actors ----------

    World.Tenant tenant() {
        World.Tenant t = world.tenant();
        relogins.add(() -> t.admin = world.loginWith2fa(t.adminEmail, World.PASSWORD, t.adminTotpSecret).api());
        return t;
    }

    World.Staff staff(World.Tenant t) {
        World.Staff s = world.staff(t);
        relogins.add(() -> s.api = world.loginWith2fa(s.email, World.PASSWORD, s.totpSecret).api());
        return s;
    }

    World.Member member(World.Tenant t) {
        World.Member m = world.member(t);
        relogins.add(() -> { // tolerant: a deactivated or erased member may legitimately be refused
            m.api = world.api();
            m.api.post("/api/v1/auth/login", Map.of("email", m.email, "password", World.PASSWORD));
        });
        return m;
    }

    void loginMember(World.Member m) {
        m.api = world.api();
        m.api.post("/api/v1/auth/login", Map.of("email", m.email, "password", World.PASSWORD)).expect(200);
    }

    // ---------- time ----------

    static Instant local(String localDateTime) {
        return LocalDateTime.parse(localDateTime).atZone(MAKASSAR).toInstant();
    }

    /**
     * Moves the clock to the given local (Asia/Makassar) date-time, logs every tracked actor in again shortly
     * before it (so sessions are fresh), and runs the scheduled jobs.
     */
    void travelTo(String localDateTime) {
        Instant when = local(localDateTime);
        if (Duration.between(clock.instant(), when).compareTo(Duration.ofMinutes(20)) > 0) {
            clock.set(when.minusSeconds(60));
            relogins.forEach(Runnable::run);
        }
        clock.set(when);
        runJobs();
    }

    /** Runs every {@code @Scheduled} method of the application's beans once. */
    void runJobs() {
        for (String name : context.getBeanDefinitionNames()) {
            Object bean;
            try {
                bean = context.getBean(name);
            } catch (Exception e) {
                continue;
            }
            Class<?> target = AopUtils.getTargetClass(bean);
            if (!target.getName().startsWith("app.kawan.") || target.getName().startsWith("app.kawan.support.")
                || target.getName().startsWith("app.kawan.validation.")) {
                continue;
            }
            Map<Method, Set<Scheduled>> jobs = MethodIntrospector.selectMethods(target,
                (MethodIntrospector.MetadataLookup<Set<Scheduled>>) m -> {
                    Set<Scheduled> s = AnnotatedElementUtils.getMergedRepeatableAnnotations(m, Scheduled.class, Schedules.class);
                    return s.isEmpty() ? null : s;
                });
            for (Method m : jobs.keySet()) {
                Method invocable = AopUtils.selectInvocableMethod(m, bean.getClass());
                ReflectionUtils.makeAccessible(invocable);
                ReflectionUtils.invokeMethod(invocable, bean);
            }
        }
    }

    // ---------- members ----------

    static String email(String prefix) { return World.unique(prefix) + "@nomad.test"; }

    static Map<String, Object> memberBody(String fullName, String email) {
        Map<String, Object> body = new HashMap<>();
        body.put("fullName", fullName);
        body.put("email", email);
        body.put("adultConfirmed", true);
        return body;
    }

    static Api.Res createMember(Api api, Map<String, Object> body) { return api.post("/api/v1/staff/members", body); }

    static String createMember(Api api, String fullName, String email) {
        return createMember(api, memberBody(fullName, email)).expect(201).str("$.id");
    }

    static Api.Res getMember(Api api, String memberId) { return api.get("/api/v1/staff/members/" + memberId); }

    static Api.Res search(Api api, String q) {
        return api.get("/api/v1/staff/members?q=" + java.net.URLEncoder.encode(q, java.nio.charset.StandardCharsets.UTF_8) + "&page=0&size=100");
    }

    static Api.Res deactivate(Api api, String memberId, String date) {
        return api.post("/api/v1/staff/members/" + memberId + "/deactivate", Map.of("date", date));
    }

    Api.Res checkin(World.Tenant t, World.Member m) { return m.api.post("/api/v1/checkin/" + t.checkinToken); }

    // ---------- plans and memberships ----------

    static Map<String, Object> planBody(String name, long priceMinor, String period, String credits, String accessType) {
        Map<String, Object> body = new HashMap<>();
        body.put("name", name);
        body.put("priceMinor", priceMinor);
        body.put("currency", "IDR");
        body.put("period", period);
        body.put("creditsPerPeriod", credits);
        body.put("accessType", accessType);
        return body;
    }

    static String createPlan(Api admin, Map<String, Object> body) {
        return admin.post("/api/v1/admin/plans", body).expect(201).str("$.id");
    }

    static String termPlan(Api admin, String period, int minimumTermPeriods, int noticeDays) {
        Map<String, Object> body = planBody(World.unique("Term"), 2_500_000, period, "10.00", "FLEX_DESK");
        body.put("minimumTermPeriods", minimumTermPeriods);
        body.put("noticeDays", noticeDays);
        return createPlan(admin, body);
    }

    static String dayPassPlan(Api admin) {
        return createPlan(admin, planBody(World.unique("Day pass"), 150_000, "DAY", "0.00", "DAY_PASS"));
    }

    static Api.Res assign(Api api, String memberId, String planId, String startDate) {
        return api.post("/api/v1/staff/members/" + memberId + "/memberships", Map.of("planId", planId, "startDate", startDate));
    }

    static Api.Res cancel(Api api, String membershipId, String endDate) {
        return api.post("/api/v1/staff/memberships/" + membershipId + "/cancel", Map.of("endDate", endDate));
    }

    /** A field of one membership from {@code GET /staff/members/{id}/memberships}. */
    static String membershipField(Api api, String memberId, String membershipId, String field) {
        Api.Res res = api.get("/api/v1/staff/members/" + memberId + "/memberships").expect(200);
        List<Object> values = res.json("$[?(@.id == '" + membershipId + "')]." + field);
        assertThat(values).as("membership %s in %s", membershipId, res.body()).hasSize(1);
        return values.get(0) == null ? null : values.get(0).toString();
    }

    static Api.Res book(Api api, String resourceId, String start, String end) {
        return api.post("/api/v1/bookings", Map.of("resourceId", resourceId, "start", start, "end", end));
    }

    // ---------- assertions ----------

    static void assertStatus(Api.Res res, int status) {
        assertThat(res.status()).as("response %s", res).isEqualTo(status);
    }

    static void assertError(Api.Res res, int status, String code) {
        assertThat(res.status()).as("response %s", res).isEqualTo(status);
        assertThat(res.code()).as("error code in %s", res).isEqualTo(code);
    }

    static void assertValidation(Api.Res res, String... fields) {
        assertError(res, 422, "VALIDATION_FAILED");
        List<String> reported = res.json("$.fields");
        assertThat(reported).as("fields in %s", res).contains(fields);
    }

    // ---------- misc ----------

    static String repeat(String s, int n) { return s.repeat(n); }

    static byte[] resource(String path) {
        try (InputStream in = MembersValidationBase.class.getResourceAsStream(path)) {
            if (in == null) throw new IllegalStateException("missing test resource " + path);
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A syntactically valid, unique, lower-case email address of exactly {@code length} characters (length >= 40). */
    static String emailOfLength(int length) {
        String local = (World.unique("m").replaceAll("[^a-z0-9-]", "") + "x".repeat(64)).substring(0, 64);
        int domainLength = length - local.length() - 1;
        String tld = ".test";
        int rem = domainLength - tld.length();
        StringBuilder domain = new StringBuilder();
        while (rem > 0) {
            int label = Math.min(63, rem);
            if (rem - label == 1) label--; // never leave room for a dot without a label
            domain.append("d".repeat(label));
            rem -= label;
            if (rem > 0) { domain.append('.'); rem--; }
        }
        String result = local + "@" + domain + tld;
        if (result.length() != length) throw new IllegalStateException("email length " + result.length() + " != " + length);
        return result;
    }
}
