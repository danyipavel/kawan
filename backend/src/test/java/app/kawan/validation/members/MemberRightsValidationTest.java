package app.kawan.validation.members;

import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.World;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** REQ-MB-005 member rights (rectification, export, erasure) and REQ-MB-006 retention of member data. */
class MemberRightsValidationTest extends MembersValidationBase {

    private static Map<String, Object> editBody(String fullName, String email, String phone, String company) {
        Map<String, Object> body = new java.util.HashMap<>();
        body.put("fullName", fullName);
        body.put("email", email);
        body.put("phone", phone);
        body.put("company", company);
        return body;
    }

    private static Api.Res edit(Api api, String memberId, Map<String, Object> body) {
        return api.put("/api/v1/staff/members/" + memberId, body);
    }

    private static Api.Res export(Api api, String memberId) { return api.get("/api/v1/admin/members/" + memberId + "/export"); }

    private static Api.Res erase(Api api, String memberId) { return api.post("/api/v1/admin/members/" + memberId + "/erase"); }

    // ======================= REQ-MB-005 rectification =======================

    @Test
    @DisplayName("REQ-MB-005: staff edit a member's name, email, phone and company and the change is saved (email lower-cased)")
    void staffRectifiesMember() {
        World.Tenant t = tenant();
        World.Staff staff = staff(t);
        String id = createMember(t.admin, "Wayan Old", email("old"));
        String newEmail = email("new");

        Api.Res res = edit(staff.api, id, editBody("Wayan New", newEmail.toUpperCase(), "+6281234567890", "New Co"));

        assertStatus(res, 200);
        Api.Res read = getMember(staff.api, id);
        assertThat(read.str("$.fullName")).isEqualTo("Wayan New");
        assertThat(read.str("$.email")).isEqualTo(newEmail);
        assertThat(read.str("$.phone")).isEqualTo("+6281234567890");
        assertThat(read.str("$.company")).isEqualTo("New Co");
    }

    @Test
    @DisplayName("REQ-MB-005: rectification applies the MB-001 field rules: full name of 121 code points answers 422 VALIDATION_FAILED fullName")
    void rectificationValidatesFields() {
        World.Tenant t = tenant();
        String email = email("valid");
        String id = createMember(t.admin, "Wayan Valid", email);

        assertValidation(edit(t.admin, id, editBody("a".repeat(121), email, null, null)), "fullName");
        assertValidation(edit(t.admin, id, editBody("Wayan Valid", email, "0812", null)), "phone");
        assertThat(getMember(t.admin, id).str("$.fullName")).isEqualTo("Wayan Valid");
    }

    @Test
    @DisplayName("REQ-MB-005: rectifying to an email of another member of the tenant answers 409 EMAIL_TAKEN")
    void rectificationEmailTaken() {
        World.Tenant t = tenant();
        String taken = email("taken");
        createMember(t.admin, "Ketut Owner", taken);
        String id = createMember(t.admin, "Ketut Other", email("other"));

        assertError(edit(t.admin, id, editBody("Ketut Other", taken.toUpperCase(), null, null)), 409, "EMAIL_TAKEN");
    }

    @Test
    @DisplayName("REQ-MB-005: reading or editing a member of another tenant answers 404 NOT_FOUND")
    void otherTenantMemberNotFound() {
        World.Tenant t1 = tenant();
        World.Tenant t2 = tenant();
        String email = email("foreign");
        String id = createMember(t2.admin, "Foreign Member", email);

        assertError(getMember(t1.admin, id), 404, "NOT_FOUND");
        assertError(edit(t1.admin, id, editBody("Hijacked", email, null, null)), 404, "NOT_FOUND");
        assertThat(getMember(t2.admin, id).str("$.fullName")).isEqualTo("Foreign Member");
    }

    // ======================= REQ-MB-005 export =======================

    @Test
    @DisplayName("REQ-MB-005: the admin export is a JSON download with profile, memberships, bookings and check-ins")
    void adminExportsMember() {
        World.Tenant t = tenant();
        World.Member m = member(t);
        world.membership(t, m.id, world.flexMonthly(t, "10.00"), world.today());
        String room = world.room(t, 100_000, "2.00");
        String booking = book(m.api, room, "2026-12-15T10:00", "2026-12-15T11:00").expect(201).str("$.id");
        checkin(t, m).expect(200);

        Api.Res res = export(t.admin, m.id);

        assertStatus(res, 200);
        assertThat(res.contentType()).contains("json");
        assertThat(res.header("Content-Disposition")).contains("attachment");
        assertThat(res.str("$.profile.email")).isEqualTo(m.email);
        assertThat(res.<List<Object>>json("$.memberships")).hasSize(1);
        assertThat(res.<List<Object>>json("$.bookings[*].id")).containsExactly(booking);
        assertThat(res.<List<Object>>json("$.checkins")).hasSize(1);
    }

    @Test
    @DisplayName("REQ-MB-005: STAFF cannot export a member (403 FORBIDDEN)")
    void staffCannotExport() {
        World.Tenant t = tenant();
        World.Staff staff = staff(t);
        String id = createMember(t.admin, "Export Target", email("exp"));
        assertError(export(staff.api, id), 403, "FORBIDDEN");
    }

    @Test
    @DisplayName("REQ-MB-005: exporting a member of another tenant answers 404 NOT_FOUND")
    void exportOtherTenantNotFound() {
        World.Tenant t1 = tenant();
        World.Tenant t2 = tenant();
        String email = email("exp2");
        String id = createMember(t2.admin, "Export Foreign", email);

        Api.Res res = export(t1.admin, id);
        assertError(res, 404, "NOT_FOUND");
        assertThat(res.body()).doesNotContain(email);
    }

    // ======================= REQ-MB-005 erasure =======================

    @Test
    @DisplayName("REQ-MB-005: erasing a member with charges not yet invoiced answers 409 ERASURE_BLOCKED and restricts the member")
    void erasureBlockedByUninvoicedCharges() {
        World.Tenant t = tenant();
        World.Member m = member(t);
        world.membership(t, m.id, world.flexMonthly(t, "0.00"), world.today());
        String room = world.room(t, 100_000, "2.00");
        Api.Res booking = book(m.api, room, "2026-12-15T10:00", "2026-12-15T11:00").expect(201);
        assertThat(booking.str("$.chargeMinor")).isEqualTo("100000");

        assertError(erase(t.admin, m.id), 409, "ERASURE_BLOCKED");

        Api.Res read = getMember(t.admin, m.id).expect(200);
        assertThat(read.str("$.email")).isEqualTo(m.email);
        assertError(book(m.api, room, "2026-12-16T10:00", "2026-12-16T11:00"), 403, "MEMBER_RESTRICTED");
        assertError(checkin(t, m), 403, "MEMBER_RESTRICTED");
    }

    @Test
    @DisplayName("REQ-MB-005: erasing a member without charges deletes name, email, phone, company; disables the account; bookings stay anonymous")
    void erasureWithoutCharges() {
        World.Tenant t = tenant();
        World.Member m = member(t);
        Map<String, Object> details = editBody("Erasable Person", m.email, "+6289999999999", "Erasable Company");
        edit(t.admin, m.id, details).expect(200);
        world.membership(t, m.id, world.flexMonthly(t, "10.00"), world.today());
        String room = world.room(t, 100_000, "2.00");
        String booking = book(m.api, room, "2026-12-15T10:00", "2026-12-15T11:00").expect(201).str("$.id");
        checkin(t, m).expect(200);

        assertStatus(erase(t.admin, m.id), 204);

        String profile = getMember(t.admin, m.id).body();
        assertThat(profile).doesNotContain("Erasable Person", m.email, "+6289999999999", "Erasable Company");
        assertThat(search(t.admin, "").<Integer>json("$.total")).as("erased members are excluded from search").isZero();
        Api.Res bookingAfter = t.admin.get("/api/v1/bookings/" + booking);
        assertStatus(bookingAfter, 200);
        assertThat(bookingAfter.body()).doesNotContain("Erasable Person", m.email);
        Api.Res login = world.api().post("/api/v1/auth/login", Map.of("email", m.email, "password", World.PASSWORD));
        assertError(login, 401, "INVALID_CREDENTIALS");
    }

    @Test
    @DisplayName("REQ-MB-005: erasure deletes the external ID, so re-importing the same row creates a new member")
    void erasureDeletesExternalId() {
        World.Tenant t = tenant();
        byte[] csv = ("external_id,full_name,email,phone,company,adult_confirmed\n"
            + "X-77,Imported Person,imported.person@import.test,,,yes\n").getBytes(StandardCharsets.UTF_8);
        String dryRunId = t.admin.multipart("/api/v1/admin/imports", "m.csv", csv, Map.of("format", "GENERIC")).expect(200).str("$.dryRunId");
        t.admin.post("/api/v1/admin/imports/" + dryRunId + "/confirm").expect(200);
        String id = search(t.admin, "imported.person@import.test").<List<Object>>json("$.items[*].id").get(0).toString();

        assertStatus(erase(t.admin, id), 204);

        Api.Res again = t.admin.multipart("/api/v1/admin/imports", "m.csv", csv, Map.of("format", "GENERIC")).expect(200);
        List<Object> actions = again.json("$.rows[?(@.line == 2)].action");
        assertThat(actions).hasSize(1);
        assertThat(actions.get(0).toString()).isEqualToIgnoringCase("create");
    }

    @Test
    @DisplayName("REQ-MB-005: STAFF cannot erase a member (403 FORBIDDEN)")
    void staffCannotErase() {
        World.Tenant t = tenant();
        World.Staff staff = staff(t);
        String email = email("keep");
        String id = createMember(t.admin, "Keep Me", email);

        assertError(erase(staff.api, id), 403, "FORBIDDEN");
        assertThat(getMember(t.admin, id).str("$.email")).isEqualTo(email);
    }

    @Test
    @DisplayName("REQ-MB-005: erasing a member of another tenant answers 404 NOT_FOUND and erases nothing")
    void eraseOtherTenantNotFound() {
        World.Tenant t1 = tenant();
        World.Tenant t2 = tenant();
        String email = email("safe");
        String id = createMember(t2.admin, "Safe Member", email);

        assertError(erase(t1.admin, id), 404, "NOT_FOUND");
        assertThat(getMember(t2.admin, id).str("$.email")).isEqualTo(email);
    }

    // ======================= REQ-MB-006 retention =======================

    @Test
    @DisplayName("REQ-MB-006: check-ins older than 24 months are deleted by the retention job; younger ones stay")
    void oldCheckinsDeleted() {
        World.Tenant t = tenant();
        World.Member m = member(t);
        world.membership(t, m.id, world.flexMonthly(t, "10.00"), world.today());
        checkin(t, m).expect(200);

        travelTo("2028-12-13T10:00");
        assertThat(export(t.admin, m.id).expect(200).<List<Object>>json("$.checkins")).hasSize(1);

        travelTo("2028-12-15T10:00");
        assertThat(export(t.admin, m.id).expect(200).<List<Object>>json("$.checkins")).isEmpty();
    }

    @Test
    @DisplayName("REQ-MB-006: a member inactive for more than 24 months (from the deactivation date) without blocking charges is erased")
    void longInactiveMemberErased() {
        World.Tenant t = tenant();
        String email = email("gone");
        String id = createMember(t.admin, "Long Gone", email);
        deactivate(t.admin, id, world.today()).expect(200);

        travelTo("2028-12-13T10:00");
        assertThat(search(t.admin, email).<Integer>json("$.total")).isEqualTo(1);

        travelTo("2028-12-15T10:00");
        assertThat(search(t.admin, email).<Integer>json("$.total")).isZero();
        assertThat(getMember(t.admin, id).body()).doesNotContain(email, "Long Gone");
    }

    @Test
    @DisplayName("REQ-MB-006: a member inactive for more than 24 months but with uninvoiced charges is not erased")
    void inactiveMemberWithChargesKept() {
        World.Tenant t = tenant();
        World.Member m = member(t);
        world.membership(t, m.id, world.flexMonthly(t, "0.00"), world.today());
        String room = world.room(t, 100_000, "2.00");
        Api.Res booking = book(m.api, room, "2026-12-14T10:15", "2026-12-14T11:15").expect(201);
        assertThat(booking.str("$.chargeMinor")).isEqualTo("100000");
        travelTo("2026-12-14T10:45"); // booking in progress: it stays, and so does its charge
        deactivate(t.admin, m.id, world.today()).expect(200);

        travelTo("2028-12-15T10:00");

        assertThat(search(t.admin, m.email).<Integer>json("$.total")).isEqualTo(1);
        assertThat(getMember(t.admin, m.id).expect(200).str("$.email")).isEqualTo(m.email);
    }
}
