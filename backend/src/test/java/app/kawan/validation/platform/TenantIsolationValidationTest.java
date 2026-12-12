package app.kawan.validation.platform;

import static app.kawan.validation.platform.PlatformChecks.assertError;
import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.IntegrationTest;
import app.kawan.support.World;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * REQ-PLT-001 Tenant isolation.
 *
 * <p>Database assumptions: tenant-owned tables are the tables (outside system schemas) with a column
 * {@code tenant_id}; {@code audit_log} is excluded because the platform incident report (NFR-007) reads it across
 * tenants. The application role is {@code kawan_app}. Row-level-security policies read the tenant from a
 * per-transaction setting, so with no tenant set a query sees no tenant rows.
 */
class TenantIsolationValidationTest extends IntegrationTest {

    private static final String TENANT_TABLES = """
        select c.relname, c.relrowsecurity from pg_class c
          join pg_namespace n on n.oid = c.relnamespace
         where c.relkind in ('r', 'p')
           and n.nspname not in ('pg_catalog', 'information_schema') and n.nspname not like 'pg\\_%'
           and c.relname <> 'audit_log'
           and exists (select 1 from pg_attribute a where a.attrelid = c.oid and a.attname = 'tenant_id' and not a.attisdropped)
        """;

    private record Booked(World.Tenant tenant, World.Member member, String bookingId, String membershipId) {}

    private Booked tenantWithBooking() {
        World.Tenant t = world.tenant();
        World.Member m = world.member(t);
        String plan = world.flexMonthly(t, "10.00");
        String membership = world.membership(t, m.id, plan, world.today());
        String room = world.room(t, 100_000, "2.00");
        String booking = m.api.post("/api/v1/bookings", Map.of("resourceId", room,
            "start", world.inDays(1) + "T10:00", "end", world.inDays(1) + "T11:00")).expect(201).str("$.id");
        return new Booked(t, m, booking, membership);
    }

    @Test
    @DisplayName("REQ-PLT-001: an admin of T1 requesting T2 records by ID gets 404 NOT_FOUND on every endpoint")
    void adminOfT1GetsNotFoundForT2Ids() {
        World.Tenant t1 = world.tenant();
        Booked b2 = tenantWithBooking();
        World.Tenant t2 = b2.tenant();
        World.Staff staff2 = world.staff(t2);
        Api a = t1.admin;

        assertError(a.get("/api/v1/staff/members/" + b2.member().id), 404, "NOT_FOUND");
        assertError(a.put("/api/v1/staff/members/" + b2.member().id, Map.of("fullName", "Hijack", "email", b2.member().email,
            "phone", "+6281234567890", "company", "X")), 404, "NOT_FOUND");
        assertError(a.post("/api/v1/staff/members/" + b2.member().id + "/deactivate", Map.of("date", world.today())), 404, "NOT_FOUND");
        assertError(a.get("/api/v1/staff/members/" + b2.member().id + "/memberships"), 404, "NOT_FOUND");
        assertError(a.post("/api/v1/staff/memberships/" + b2.membershipId() + "/cancel", Map.of("endDate", world.inDays(40))), 404, "NOT_FOUND");
        assertError(a.get("/api/v1/bookings/" + b2.bookingId()), 404, "NOT_FOUND");
        assertError(a.post("/api/v1/bookings/" + b2.bookingId() + "/cancel", Map.of()), 404, "NOT_FOUND");
        assertError(a.get("/api/v1/admin/members/" + b2.member().id + "/export"), 404, "NOT_FOUND");
        assertError(a.post("/api/v1/admin/members/" + b2.member().id + "/erase"), 404, "NOT_FOUND");
        assertError(a.put("/api/v1/admin/locations/" + t2.locationId, World.locationBody(World.unique("hijack"))), 404, "NOT_FOUND");
        assertError(a.post("/api/v1/admin/locations/" + t2.locationId + "/rotate-token", Map.of("kind", "DISCREET")), 404, "NOT_FOUND");
        assertError(a.get("/api/v1/admin/locations/" + t2.locationId + "/crisis-lines"), 404, "NOT_FOUND");
        assertError(a.get("/api/v1/admin/locations/" + t2.locationId + "/referrals"), 404, "NOT_FOUND");
        assertError(a.post("/api/v1/admin/locations/" + t2.locationId + "/wellbeing/enable"), 404, "NOT_FOUND");
        assertError(a.put("/api/v1/admin/users/" + staff2.userId, Map.of("role", "ADMIN", "locationIds", List.of(t1.locationId))), 404, "NOT_FOUND");
        assertError(a.post("/api/v1/admin/users/" + staff2.userId + "/totp-reset"), 404, "NOT_FOUND");
        assertError(a.get("/api/v1/staff/locations/" + t2.locationId + "/presence"), 404, "NOT_FOUND");
        assertError(a.get("/api/v1/admin/wellbeing/stats?locationId=" + t2.locationId), 404, "NOT_FOUND");

        // nothing in T2 changed
        assertThat(t2.admin.get("/api/v1/staff/members/" + b2.member().id).expect(200).str("$.status")).isEqualTo("ACTIVE");
        assertThat(t2.admin.get("/api/v1/bookings/" + b2.bookingId()).expect(200).str("$.status")).isNotEqualTo("CANCELLED");
    }

    @Test
    @DisplayName("REQ-PLT-001: staff and members of T1 requesting T2 records by ID get 404 NOT_FOUND")
    void staffAndMemberOfT1GetNotFound() {
        World.Tenant t1 = world.tenant();
        World.Staff staff1 = world.staff(t1);
        World.Member member1 = world.member(t1);
        Booked b2 = tenantWithBooking();

        assertError(staff1.api.get("/api/v1/staff/members/" + b2.member().id), 404, "NOT_FOUND");
        assertError(staff1.api.get("/api/v1/bookings/" + b2.bookingId()), 404, "NOT_FOUND");
        assertError(staff1.api.post("/api/v1/staff/members/" + b2.member().id + "/memberships",
            Map.of("planId", "00000000-0000-0000-0000-000000000000", "startDate", world.today())), 404, "NOT_FOUND");
        assertError(member1.api.get("/api/v1/bookings/" + b2.bookingId()), 404, "NOT_FOUND");
        assertError(member1.api.post("/api/v1/bookings/" + b2.bookingId() + "/cancel", Map.of()), 404, "NOT_FOUND");
        assertError(member1.api.post("/api/v1/checkin/" + b2.tenant().checkinToken), 404, "NOT_FOUND");
    }

    @Test
    @DisplayName("REQ-PLT-001: a T1 booking cannot use a T2 resource or a T2 member (404 NOT_FOUND)")
    void crossTenantReferencesInBodiesAreNotFound() {
        Booked b1 = tenantWithBooking();
        World.Tenant t2 = world.tenant();
        World.Member m2 = world.member(t2);
        String room2 = world.room(t2, 100_000, "2.00");
        String plan2 = world.flexMonthly(t2, "10.00");

        assertError(b1.member().api.post("/api/v1/bookings", Map.of("resourceId", room2,
            "start", world.inDays(2) + "T10:00", "end", world.inDays(2) + "T11:00")), 404, "NOT_FOUND");
        assertError(b1.tenant().admin.post("/api/v1/staff/members/" + b1.member().id + "/memberships",
            Map.of("planId", plan2, "startDate", world.inDays(60))), 404, "NOT_FOUND");
        String room1 = world.room(b1.tenant(), 100_000, "2.00");
        assertError(b1.tenant().admin.post("/api/v1/bookings", Map.of("resourceId", room1, "memberId", m2.id,
            "start", world.inDays(2) + "T12:00", "end", world.inDays(2) + "T13:00")), 404, "NOT_FOUND");
    }

    @Test
    @DisplayName("REQ-PLT-001: listing members in T1 never returns members of T2")
    void memberListIsTenantScoped() {
        World.Tenant t1 = world.tenant();
        World.Staff staff1 = world.staff(t1);
        world.member(t1);
        World.Tenant t2 = world.tenant();
        String marker = World.unique("Zebedee");
        String t2Id = t2.admin.post("/api/v1/staff/members", Map.of("fullName", marker, "email", marker.toLowerCase() + "@nomad.test",
            "adultConfirmed", true)).expect(201).str("$.id");

        for (Api api : List.of(t1.admin, staff1.api)) {
            Api.Res byName = api.get("/api/v1/staff/members?q=" + marker + "&page=0&size=100");
            assertThat(byName.status()).isEqualTo(200);
            assertThat(byName.<Integer>json("$.total")).isZero();
            Api.Res all = api.get("/api/v1/staff/members?q=&page=0&size=100");
            assertThat(all.status()).isEqualTo(200);
            List<String> ids = all.json("$.items[*].id");
            assertThat(ids).isNotEmpty().doesNotContain(t2Id);
            assertThat(all.body()).doesNotContain(marker);
        }
    }

    @Test
    @DisplayName("REQ-PLT-001: listing presence, crisis lines and the wellbeing queue in T1 never returns T2 items")
    void otherCollectionsAreTenantScoped() {
        World.Wellbeing w1 = world.wellbeing();
        World.Wellbeing w2 = world.wellbeing();
        String code2 = world.submitRequest(w2.tenant, "Tenant two message " + World.unique("m"));
        World.Member m2 = world.member(w2.tenant);
        String plan2 = world.flexMonthly(w2.tenant, "10.00");
        world.membership(w2.tenant, m2.id, plan2, world.today());
        m2.api.post("/api/v1/checkin/" + w2.tenant.checkinToken).expect(200);
        assertThat(code2).isNotBlank();

        Api.Res queue = w1.trainedStaff.api.get("/api/v1/staff/wellbeing/queue");
        assertThat(queue.status()).isEqualTo(200);
        List<String> queueLocations = queue.json("$[*].locationId");
        assertThat(queueLocations).doesNotContain(w2.tenant.locationId);
        Api.Res adminQueue = w1.tenant.admin.get("/api/v1/staff/wellbeing/queue");
        assertThat(adminQueue.status()).isEqualTo(200);
        assertThat(adminQueue.<List<String>>json("$[*].locationId")).doesNotContain(w2.tenant.locationId);

        Api.Res presence = w1.tenant.admin.get("/api/v1/staff/locations/" + w1.tenant.locationId + "/presence");
        assertThat(presence.status()).isEqualTo(200);
        assertThat(presence.<List<String>>json("$[*].memberId")).doesNotContain(m2.id);

        Api.Res lines = w1.tenant.admin.get("/api/v1/admin/locations/" + w1.tenant.locationId + "/crisis-lines");
        assertThat(lines.status()).isEqualTo(200);
        assertThat(lines.<List<Object>>json("$")).hasSize(1);
    }

    @Test
    @DisplayName("REQ-PLT-001: a tenantId sent in a request body is ignored; the record is created in the caller's tenant")
    void tenantFromPrincipalNotBody() {
        World.Tenant t1 = world.tenant();
        World.Tenant t2 = world.tenant();
        String marker = World.unique("Bodytenant");
        Map<String, Object> body = new HashMap<>(Map.of("fullName", marker, "email", marker.toLowerCase() + "@nomad.test",
            "adultConfirmed", true));
        body.put("tenantId", t2.tenantId);

        Api.Res res = t1.admin.post("/api/v1/staff/members", body);

        // ASSUMPTION: unknown body members are ignored (not rejected) on this endpoint.
        assertThat(res.status()).isEqualTo(201);
        assertThat(t2.admin.get("/api/v1/staff/members?q=" + marker).expect(200).<Integer>json("$.total")).isZero();
        assertThat(t1.admin.get("/api/v1/staff/members?q=" + marker).expect(200).<Integer>json("$.total")).isEqualTo(1);
    }

    @Test
    @DisplayName("REQ-PLT-001: PLATFORM_ADMIN calling member, booking or wellbeing endpoints of a tenant gets 404 NOT_FOUND")
    void platformAdminCannotSeeTenantData() {
        Booked b = tenantWithBooking();
        World.Wellbeing w = world.wellbeing();
        world.submitRequest(w.tenant, "Platform must not see " + World.unique("m"));
        String requestId = w.trainedStaff.api.get("/api/v1/staff/wellbeing/queue").expect(200).str("$[0].id");
        Api p = world.platformAdmin();

        assertError(p.get("/api/v1/staff/members/" + b.member().id), 404, "NOT_FOUND");
        assertError(p.get("/api/v1/staff/members?q="), 404, "NOT_FOUND");
        assertError(p.get("/api/v1/staff/members/" + b.member().id + "/memberships"), 404, "NOT_FOUND");
        assertError(p.get("/api/v1/admin/members/" + b.member().id + "/export"), 404, "NOT_FOUND");
        assertError(p.get("/api/v1/bookings/" + b.bookingId()), 404, "NOT_FOUND");
        assertError(p.post("/api/v1/bookings/" + b.bookingId() + "/cancel", Map.of()), 404, "NOT_FOUND");
        assertError(p.get("/api/v1/staff/wellbeing/queue"), 404, "NOT_FOUND");
        assertError(p.post("/api/v1/staff/wellbeing/requests/" + requestId + "/claim"), 404, "NOT_FOUND");
        assertError(p.get("/api/v1/staff/wellbeing/requests/" + requestId), 404, "NOT_FOUND");
        assertError(p.get("/api/v1/admin/wellbeing/stats?locationId=" + w.tenant.locationId), 404, "NOT_FOUND");

        assertThat(w.trainedStaff.api.post("/api/v1/staff/wellbeing/requests/" + requestId + "/claim").status()).isEqualTo(200);
    }

    @Test
    @DisplayName("REQ-PLT-001: row-level security is enabled on every tenant-owned table")
    void rowLevelSecurityEnabled() {
        world.tenant(); // make sure migrations ran and data exists
        List<Map<String, Object>> tables = jdbc.queryForList(TENANT_TABLES);

        assertThat(tables).as("tenant-owned tables (with tenant_id)").isNotEmpty();
        assertThat(tables).allSatisfy(row -> assertThat(row.get("relrowsecurity"))
            .as("relrowsecurity of %s", row.get("relname")).isEqualTo(true));
    }

    @Test
    @DisplayName("REQ-PLT-001: without a tenant scope the application role sees no tenant rows, so background jobs must run per tenant")
    void noRowsWithoutTenantScope() {
        // Closest black-box check for "every job query is scoped to one tenant": as kawan_app, with no tenant set
        // in the transaction, row-level security hides every tenant row, so an unscoped job query finds nothing.
        World.Tenant t = world.tenant();
        world.member(t);
        List<Map<String, Object>> tables = jdbc.queryForList(TENANT_TABLES);
        assertThat(tables).isNotEmpty();

        for (Map<String, Object> row : tables) {
            String table = (String) row.get("relname");
            long visible = PlatformChecks.countAsRole(jdbc, "kawan_app", "select count(*) from \"" + table + "\"");
            assertThat(visible).as("rows of %s visible to kawan_app without tenant scope", table).isZero();
        }
    }

    @Test
    @DisplayName("REQ-PLT-001: a cross-tenant ID request is logged as ACCESS_DENIED_CROSS_TENANT and answers 404 NOT_FOUND")
    void crossTenantAccessIsAudited() {
        World.Tenant t1 = world.tenant();
        World.Tenant t2 = world.tenant();
        World.Member m2 = world.member(t2);

        assertError(t1.admin.get("/api/v1/staff/members/" + m2.id), 404, "NOT_FOUND");

        assertThat(new AuditRows(jdbc).rows("ACCESS_DENIED_CROSS_TENANT", t1.adminUserId)).isNotEmpty();
    }
}
