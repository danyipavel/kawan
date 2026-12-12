package app.kawan.validation.platform;

import static app.kawan.validation.platform.PlatformChecks.assertError;
import static app.kawan.validation.platform.PlatformChecks.freshIp;
import static app.kawan.validation.platform.PlatformChecks.runScheduledJobs;
import static app.kawan.validation.platform.PlatformChecks.sqlStateAsRole;
import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.IntegrationTest;
import app.kawan.support.Totp;
import app.kawan.support.World;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

/**
 * REQ-PLT-004 Audit log (with 13.3: audit actions added, roles {@code kawan_app} and {@code kawan_retention}).
 *
 * <p>Database assumptions (see {@link AuditRows}): table {@code audit_log} with column {@code action}; UUID IDs;
 * roles {@code kawan_app} (insert and select only) and {@code kawan_retention} (may delete). The event time is
 * taken from the injectable clock. The retention job is a Spring {@code @Scheduled} task (see
 * {@link PlatformChecks#runScheduledJobs}). "Older than 1 year" means {@code now > time + 1 calendar year}.
 */
class AuditValidationTest extends IntegrationTest {

    @Autowired ApplicationContext ctx;

    private AuditRows audit() { return new AuditRows(jdbc); }

    private String requestIdOf(World.Wellbeing w) {
        return w.trainedStaff.api.get("/api/v1/staff/wellbeing/queue").expect(200).str("$[0].id");
    }

    // ---------- events ----------

    @Test
    @DisplayName("REQ-PLT-004: LOGIN_SUCCESS and LOGIN_FAILURE store actor, record, tenant and time, never the password or email")
    void loginEventsAudited() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        Api api = world.api().from(freshIp());
        String badPassword = "Wrong-" + World.unique("pw");
        assertError(api.post("/api/v1/auth/login", Map.of("email", s.email, "password", badPassword)), 401, "INVALID_CREDENTIALS");
        clock.advance(Duration.ofSeconds(31));
        api.post("/api/v1/auth/login", Map.of("email", s.email, "password", World.PASSWORD,
            "totp", Totp.code(s.totpSecret, clock.instant()))).expect(200);

        audit().assertEntry("LOGIN_FAILURE", t.tenantId, s.userId, null, clock.instant(), badPassword, s.email);
        audit().assertEntry("LOGIN_SUCCESS", t.tenantId, s.userId, null, clock.instant(), World.PASSWORD, s.email);
    }

    @Test
    @DisplayName("REQ-PLT-004: ACCOUNT_LOCKED is audited when the 5th failed login locks the account")
    void accountLockedAudited() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        Api api = world.api().from(freshIp());
        for (int i = 0; i < 5; i++) api.post("/api/v1/auth/login", Map.of("email", s.email, "password", "wrong password " + i));
        assertError(api.post("/api/v1/auth/login", Map.of("email", s.email, "password", World.PASSWORD)), 423, "ACCOUNT_LOCKED");

        audit().assertEntry("ACCOUNT_LOCKED", t.tenantId, s.userId, null, clock.instant(), s.email);
    }

    @Test
    @DisplayName("REQ-PLT-004: a failed login for an unknown email never stores that email in the audit log")
    void unknownEmailNotStored() {
        String ghost = World.unique("ghost") + "@coworking.test";
        assertError(world.api().from(freshIp()).post("/api/v1/auth/login", Map.of("email", ghost, "password", "wrong password 1")),
            401, "INVALID_CREDENTIALS");

        assertThat(audit().anyRowContains(ghost)).isFalse();
    }

    @Test
    @DisplayName("REQ-PLT-004: TOTP_ENROLLED and TOTP_RESET are audited with actor, record and tenant")
    void totpEventsAudited() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        audit().assertEntry("TOTP_ENROLLED", t.tenantId, s.userId, null, clock.instant(), s.email);

        t.admin.post("/api/v1/admin/users/" + s.userId + "/totp-reset").expect(204);

        audit().assertEntry("TOTP_RESET", t.tenantId, t.adminUserId, s.userId, clock.instant(), s.email);
    }

    @Test
    @DisplayName("REQ-PLT-004: ROLE_CHANGED and LOCATIONS_CHANGED are audited with actor, record and tenant")
    void roleAndLocationChangesAudited() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        String loc2 = world.location(t, World.unique("loc")).str("$.id");

        t.admin.put("/api/v1/admin/users/" + s.userId, Map.of("role", "STAFF", "locationIds", List.of(t.locationId, loc2))).expect(200);
        audit().assertEntry("LOCATIONS_CHANGED", t.tenantId, t.adminUserId, s.userId, clock.instant(), s.email);

        t.admin.put("/api/v1/admin/users/" + s.userId, Map.of("role", "ADMIN", "locationIds", List.of(t.locationId, loc2))).expect(200);
        audit().assertEntry("ROLE_CHANGED", t.tenantId, t.adminUserId, s.userId, clock.instant(), s.email);
    }

    @Test
    @DisplayName("REQ-PLT-004: TRAINING_RECORDED is audited with actor, record and tenant")
    void trainingAudited() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        t.admin.post("/api/v1/admin/users/" + s.userId + "/training", Map.of("trainedOn", world.today(),
            "trainer", "Dr. Uniquetrainer", "quizPassed", true)).expect(201);

        audit().assertEntry("TRAINING_RECORDED", t.tenantId, t.adminUserId, s.userId, clock.instant(), s.email);
    }

    @Test
    @DisplayName("REQ-PLT-004: wellbeing events (viewed, claimed, status changed, reply sent, acute danger) are audited without content")
    void wellbeingEventsAuditedWithoutContent() {
        World.Wellbeing w = world.wellbeing();
        String message = "I feel unsafe tonight " + World.unique("msg");
        String code = world.submitRequest(w.tenant, message);
        String id = requestIdOf(w);
        Api s = w.trainedStaff.api;
        String reply = "Thank you for writing " + World.unique("reply");

        s.post("/api/v1/staff/wellbeing/requests/" + id + "/claim").expect(200);
        s.get("/api/v1/staff/wellbeing/requests/" + id).expect(200);
        s.post("/api/v1/staff/wellbeing/requests/" + id + "/replies", Map.of("text", reply)).expect(201);
        s.post("/api/v1/staff/wellbeing/requests/" + id + "/acute-danger").expect(200);
        s.post("/api/v1/staff/wellbeing/requests/" + id + "/close").expect(200);

        String tenant = w.tenant.tenantId;
        String actor = w.trainedStaff.userId;
        Instant now = clock.instant();
        for (String action : List.of("WB_REQUEST_CLAIMED", "WB_REQUEST_VIEWED", "WB_STATUS_CHANGED", "WB_REPLY_SENT", "ACUTE_DANGER_SHOWN")) {
            audit().assertEntry(action, tenant, actor, id, now, message, reply, code);
        }
        assertThat(audit().rows("WB_STATUS_CHANGED", tenant, actor, id)).as("claim and close are two status changes").hasSizeGreaterThanOrEqualTo(2);
    }

    @Test
    @DisplayName("REQ-PLT-004: MEMBER_EXPORTED and MEMBER_ERASED are audited without the member's personal data")
    void memberRightsAudited() {
        World.Tenant t = world.tenant();
        String email = World.unique("member") + "@nomad.test";
        String name = "Uniquename " + World.unique("n");
        String id = t.admin.post("/api/v1/staff/members", Map.of("fullName", name, "email", email, "phone", "+6281299887766",
            "adultConfirmed", true)).expect(201).str("$.id");

        t.admin.get("/api/v1/admin/members/" + id + "/export").expect(200);
        audit().assertEntry("MEMBER_EXPORTED", t.tenantId, t.adminUserId, id, clock.instant(), email, name, "6281299887766");

        t.admin.post("/api/v1/admin/members/" + id + "/erase").expect(204);
        audit().assertEntry("MEMBER_ERASED", t.tenantId, t.adminUserId, id, clock.instant(), email, name, "6281299887766");
    }

    @Test
    @DisplayName("REQ-PLT-004: MEMBER_IMPORT_APPLIED is audited when an import is confirmed, without imported personal data")
    void importAudited() {
        World.Tenant t = world.tenant();
        String email = World.unique("imported") + "@nomad.test";
        byte[] csv = ("external_id,full_name,email,phone,company,adult_confirmed\n"
            + "EXT-" + World.unique("x") + ",Imported Person," + email + ",,,yes\n").getBytes(StandardCharsets.UTF_8);
        String dryRun = t.admin.multipart("/api/v1/admin/imports", "members.csv", csv, Map.of("format", "GENERIC")).expect(200).str("$.dryRunId");

        t.admin.post("/api/v1/admin/imports/" + dryRun + "/confirm").expect(200);

        audit().assertEntry("MEMBER_IMPORT_APPLIED", t.tenantId, t.adminUserId, null, clock.instant(), email, "Imported Person");
    }

    @Test
    @DisplayName("REQ-PLT-004: ACCESS_DENIED_CROSS_TENANT is audited with the caller as actor and the caller's tenant")
    void crossTenantDenialAudited() {
        World.Tenant t1 = world.tenant();
        World.Tenant t2 = world.tenant();
        World.Member m2 = world.member(t2);

        assertError(t1.admin.get("/api/v1/staff/members/" + m2.id), 404, "NOT_FOUND");

        audit().assertEntry("ACCESS_DENIED_CROSS_TENANT", t1.tenantId, t1.adminUserId, null, clock.instant(), m2.email);
    }

    @Test
    @DisplayName("REQ-PLT-004: BOOKING_REFUNDED is audited when staff cancel a booking within 24 hours with refund")
    void bookingRefundAudited() {
        World.Tenant t = world.tenant();
        World.Member m = world.member(t);
        world.membership(t, m.id, world.flexMonthly(t, "10.00"), world.today());
        String room = world.room(t, 100_000, "2.00");
        // now is Monday 10:00 local; Tuesday 09:00 is 23 hours away
        String booking = m.api.post("/api/v1/bookings", Map.of("resourceId", room, "start", world.inDays(1) + "T09:00",
            "end", world.inDays(1) + "T10:00")).expect(201).str("$.id");

        t.admin.post("/api/v1/bookings/" + booking + "/cancel", Map.of("refund", true)).expect(200);

        audit().assertEntry("BOOKING_REFUNDED", t.tenantId, t.adminUserId, booking, clock.instant(), m.email);
    }

    @Test
    @DisplayName("REQ-PLT-004: CHANNEL_DISABLED is audited when an admin disables the wellbeing channel")
    void channelDisabledAudited() {
        World.Wellbeing w = world.wellbeing();

        w.tenant.admin.post("/api/v1/admin/locations/" + w.tenant.locationId + "/wellbeing/disable").expect(204);

        audit().assertEntry("CHANNEL_DISABLED", w.tenant.tenantId, w.tenant.adminUserId, w.tenant.locationId, clock.instant());
    }

    // ---------- immutability ----------

    @Test
    @DisplayName("REQ-PLT-004: the application role kawan_app cannot UPDATE audit rows")
    void appRoleCannotUpdate() {
        World.Tenant t = world.tenant();
        assertThat(audit().countMentioning(t.adminUserId)).isPositive();

        String state = sqlStateAsRole(jdbc, "kawan_app",
            "update audit_log set action = action where position('" + t.adminUserId + "' in to_jsonb(audit_log)::text) > 0");

        assertThat(state).as("SQLState of UPDATE as kawan_app").isEqualTo("42501");
    }

    @Test
    @DisplayName("REQ-PLT-004: the application role kawan_app cannot DELETE or TRUNCATE audit rows")
    void appRoleCannotDelete() {
        World.Tenant t = world.tenant();
        long before = audit().countMentioning(t.adminUserId);
        assertThat(before).isPositive();

        assertThat(sqlStateAsRole(jdbc, "kawan_app",
            "delete from audit_log where position('" + t.adminUserId + "' in to_jsonb(audit_log)::text) > 0"))
            .as("SQLState of DELETE as kawan_app").isEqualTo("42501");
        assertThat(sqlStateAsRole(jdbc, "kawan_app", "truncate audit_log")).as("SQLState of TRUNCATE as kawan_app").isEqualTo("42501");
        assertThat(audit().countMentioning(t.adminUserId)).isEqualTo(before);
    }

    @Test
    @DisplayName("REQ-PLT-004: kawan_app may insert and select audit rows; kawan_retention may delete but not update them")
    void rolePrivileges() {
        world.tenant();
        assertThat(sqlStateAsRole(jdbc, "kawan_app", "select count(*) from audit_log")).isNull();
        assertThat(jdbc.queryForObject("select has_table_privilege('kawan_app', 'audit_log', 'INSERT')", Boolean.class)).isTrue();
        assertThat(jdbc.queryForObject("select has_table_privilege('kawan_app', 'audit_log', 'UPDATE')", Boolean.class)).isFalse();
        assertThat(jdbc.queryForObject("select has_table_privilege('kawan_app', 'audit_log', 'DELETE')", Boolean.class)).isFalse();
        assertThat(jdbc.queryForObject("select has_table_privilege('kawan_retention', 'audit_log', 'DELETE')", Boolean.class)).isTrue();
        assertThat(jdbc.queryForObject("select has_table_privilege('kawan_retention', 'audit_log', 'UPDATE')", Boolean.class)).isFalse();
        assertThat(sqlStateAsRole(jdbc, "kawan_retention", "update audit_log set action = action")).isEqualTo("42501");
    }

    // ---------- retention ----------

    @Test
    @DisplayName("REQ-PLT-004: the retention job keeps an audit entry exactly 1 year old and deletes it 1 second later, keeping newer entries")
    void retentionDeletesEntriesOlderThanOneYear() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t); // its audit entries (TOTP_ENROLLED, LOGIN_SUCCESS, ...) are written now
        Instant written = clock.instant();
        long old = audit().countMentioning(s.userId);
        assertThat(old).isPositive();
        Instant oneYearLater = written.atZone(ZoneOffset.UTC).plusYears(1).toInstant();

        clock.set(oneYearLater);
        runScheduledJobs(ctx);
        assertThat(audit().countMentioning(s.userId)).as("entries exactly 1 year old are kept").isEqualTo(old);

        world.api().from(freshIp()).post("/api/v1/auth/login", Map.of("email", s.email, "password", World.PASSWORD,
            "totp", Totp.code(s.totpSecret, clock.instant()))).expect(200);
        long withNew = audit().countMentioning(s.userId);
        assertThat(withNew).isGreaterThan(old);

        clock.set(oneYearLater.plusSeconds(1));
        runScheduledJobs(ctx);
        assertThat(audit().countMentioning(s.userId)).as("only the new entries remain").isEqualTo(withNew - old);
    }
}
