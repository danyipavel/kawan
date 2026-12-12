package app.kawan.validation.members;

import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.World;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** REQ-MB-001 create, REQ-MB-002 search, REQ-MB-003 deactivate, plus the 13.3 "completed months" arithmetic. */
class MemberValidationTest extends MembersValidationBase {

    // ======================= REQ-MB-001 Create member =======================

    @Test
    @DisplayName("REQ-MB-001: staff creates a member with name, email, phone, company and adult confirmation; status ACTIVE, member number 1 then 2")
    void createsActiveMemberWithSequentialNumbers() {
        World.Tenant t = tenant();
        World.Staff staff = staff(t);
        String email = email("ayu");
        Map<String, Object> body = memberBody("Ayu Lestari", email);
        body.put("phone", "+6281234567890");
        body.put("company", "Lestari Studio");

        Api.Res first = createMember(staff.api, body);
        assertStatus(first, 201);
        assertThat(first.str("$.id")).isNotBlank();
        assertThat(first.str("$.status")).isEqualTo("ACTIVE");
        assertThat(first.str("$.memberNumber")).isEqualTo("1");

        Api.Res second = createMember(staff.api, memberBody("Budi Santoso", email("budi")));
        assertStatus(second, 201);
        assertThat(second.str("$.memberNumber")).isEqualTo("2");

        Api.Res read = getMember(staff.api, first.str("$.id"));
        assertStatus(read, 200);
        assertThat(read.str("$.fullName")).isEqualTo("Ayu Lestari");
        assertThat(read.str("$.email")).isEqualTo(email);
        assertThat(read.str("$.phone")).isEqualTo("+6281234567890");
        assertThat(read.str("$.company")).isEqualTo("Lestari Studio");
        assertThat(read.str("$.status")).isEqualTo("ACTIVE");
        assertThat(mail.to(email)).as("invitation email").isNotEmpty();
    }

    @Test
    @DisplayName("REQ-MB-001: member numbers are counted per tenant, so the first member of every tenant gets number 1")
    void memberNumberStartsAtOnePerTenant() {
        World.Tenant t1 = tenant();
        createMember(t1.admin, "Citra Dewi", email("citra"));
        createMember(t1.admin, "Dewa Putu", email("dewa"));
        World.Tenant t2 = tenant();

        Api.Res res = createMember(t2.admin, memberBody("Eka Putri", email("eka")));

        assertStatus(res, 201);
        assertThat(res.str("$.memberNumber")).isEqualTo("1");
    }

    @Test
    @DisplayName("REQ-MB-001: optional phone and company may be omitted")
    void phoneAndCompanyAreOptional() {
        World.Tenant t = tenant();
        Api.Res res = createMember(t.admin, memberBody("Fajar Nugroho", email("fajar")));
        assertStatus(res, 201);
    }

    @Test
    @DisplayName("REQ-MB-001: a full name of exactly 120 code points (non-BMP characters count once) is accepted")
    void fullName120CodePointsAccepted() {
        World.Tenant t = tenant();
        String name = "😀".repeat(120); // 120 code points, 240 UTF-16 chars
        Api.Res res = createMember(t.admin, memberBody(name, email("emoji")));
        assertStatus(res, 201);
        assertThat(getMember(t.admin, res.str("$.id")).str("$.fullName")).isEqualTo(name);
    }

    @Test
    @DisplayName("REQ-MB-001: a full name of 120 characters surrounded by whitespace is accepted (length counted after trimming)")
    void fullNameTrimmedBeforeCounting() {
        World.Tenant t = tenant();
        Api.Res res = createMember(t.admin, memberBody("   " + "a".repeat(120) + "  ", email("trim")));
        assertStatus(res, 201);
    }

    @Test
    @DisplayName("REQ-MB-001: a full name of 121 code points answers 422 VALIDATION_FAILED with field fullName")
    void fullName121Rejected() {
        World.Tenant t = tenant();
        assertValidation(createMember(t.admin, memberBody("a".repeat(121), email("long"))), "fullName");
    }

    @Test
    @DisplayName("REQ-MB-001: an empty or whitespace-only full name answers 422 VALIDATION_FAILED with field fullName")
    void blankFullNameRejected() {
        World.Tenant t = tenant();
        assertValidation(createMember(t.admin, memberBody("", email("empty"))), "fullName");
        assertValidation(createMember(t.admin, memberBody("   ", email("blank"))), "fullName");
    }

    @Test
    @DisplayName("REQ-MB-001: without the 18-or-older confirmation (false or missing) the member is not created: 422 VALIDATION_FAILED adultConfirmed")
    void adultConfirmationRequired() {
        World.Tenant t = tenant();
        Map<String, Object> notConfirmed = memberBody("Gede Minor", email("minor"));
        notConfirmed.put("adultConfirmed", false);
        assertValidation(createMember(t.admin, notConfirmed), "adultConfirmed");

        Map<String, Object> missing = memberBody("Gede Missing", email("missing"));
        missing.remove("adultConfirmed");
        assertValidation(createMember(t.admin, missing), "adultConfirmed");

        assertThat(search(t.admin, "").<Integer>json("$.total")).isZero();
    }

    @Test
    @DisplayName("REQ-MB-001: an email of exactly 254 characters is accepted")
    void email254Accepted() {
        World.Tenant t = tenant();
        String email = emailOfLength(254);
        assertStatus(createMember(t.admin, memberBody("Hadi Long", email)), 201);
    }

    @Test
    @DisplayName("REQ-MB-001: an email of 255 characters answers 422 VALIDATION_FAILED with field email")
    void email255Rejected() {
        World.Tenant t = tenant();
        assertValidation(createMember(t.admin, memberBody("Hadi Longer", emailOfLength(255))), "email");
    }

    @Test
    @DisplayName("REQ-MB-001: an email without RFC 5322 basic syntax answers 422 VALIDATION_FAILED with field email")
    void invalidEmailSyntaxRejected() {
        World.Tenant t = tenant();
        for (String bad : List.of("no-at-sign.test", "two@@nomad.test", "@nomad.test", "user@", "user name@nomad.test", "")) {
            assertValidation(createMember(t.admin, memberBody("Indah Bad", bad)), "email");
        }
    }

    @Test
    @DisplayName("REQ-MB-001: the email is stored lower-case")
    void emailStoredLowerCase() {
        World.Tenant t = tenant();
        String email = email("joko");
        Api.Res res = createMember(t.admin, memberBody("Joko Widodo", email.toUpperCase()));
        assertStatus(res, 201);
        assertThat(getMember(t.admin, res.str("$.id")).str("$.email")).isEqualTo(email.toLowerCase());
    }

    @Test
    @DisplayName("REQ-MB-001: an email that matches an existing member of the tenant case-insensitively answers 409 EMAIL_TAKEN")
    void duplicateEmailCaseInsensitiveRejected() {
        World.Tenant t = tenant();
        String email = email("kadek");
        createMember(t.admin, "Kadek One", email);

        assertError(createMember(t.admin, memberBody("Kadek Two", email.toUpperCase())), 409, "EMAIL_TAKEN");
        assertThat(search(t.admin, "").<Integer>json("$.total")).isEqualTo(1);
    }

    @Test
    @DisplayName("REQ-MB-001: an email of an INACTIVE member of the same tenant answers 409 EMAIL_TAKEN")
    void inactiveMembersEmailTaken() {
        World.Tenant t = tenant();
        String email = email("komang");
        String id = createMember(t.admin, "Komang Gone", email);
        deactivate(t.admin, id, world.today()).expect(200);

        assertError(createMember(t.admin, memberBody("Komang Again", email)), 409, "EMAIL_TAKEN");
    }

    @Test
    @DisplayName("REQ-MB-001: the same email in another tenant is allowed")
    void sameEmailInOtherTenantAllowed() {
        World.Tenant t1 = tenant();
        World.Tenant t2 = tenant();
        String email = email("lina");
        createMember(t1.admin, "Lina First", email);

        assertStatus(createMember(t2.admin, memberBody("Lina Second", email)), 201);
    }

    @Test
    @DisplayName("REQ-MB-001: phone in E.164 with 8 and with 15 digits is accepted")
    void phoneBoundariesAccepted() {
        World.Tenant t = tenant();
        Map<String, Object> eight = memberBody("Made Eight", email("p8"));
        eight.put("phone", "+12345678");
        assertStatus(createMember(t.admin, eight), 201);
        Map<String, Object> fifteen = memberBody("Made Fifteen", email("p15"));
        fifteen.put("phone", "+123456789012345");
        assertStatus(createMember(t.admin, fifteen), 201);
    }

    @Test
    @DisplayName("REQ-MB-001: phone with 7 or 16 digits, without '+' or with other characters answers 422 VALIDATION_FAILED phone")
    void phoneOutsideE164Rejected() {
        World.Tenant t = tenant();
        for (String bad : List.of("+1234567", "+1234567890123456", "6281234567890", "+62 812 3456 7890", "+62-812-345")) {
            Map<String, Object> body = memberBody("Nyoman Phone", email("pbad"));
            body.put("phone", bad);
            assertValidation(createMember(t.admin, body), "phone");
        }
    }

    @Test
    @DisplayName("REQ-MB-001: company of 120 characters is accepted, 121 answers 422 VALIDATION_FAILED company")
    void companyLengthBoundary() {
        World.Tenant t = tenant();
        Map<String, Object> ok = memberBody("Putu Company", email("c120"));
        ok.put("company", "c".repeat(120));
        assertStatus(createMember(t.admin, ok), 201);

        Map<String, Object> tooLong = memberBody("Putu Company", email("c121"));
        tooLong.put("company", "c".repeat(121));
        assertValidation(createMember(t.admin, tooLong), "company");
    }

    @Test
    @DisplayName("REQ-MB-001: a MEMBER cannot create members (403 FORBIDDEN)")
    void memberCannotCreateMembers() {
        World.Tenant t = tenant();
        World.Member m = member(t);
        assertError(createMember(m.api, memberBody("Rudi Sneaky", email("rudi"))), 403, "FORBIDDEN");
    }

    @Test
    @DisplayName("REQ-MB-001: without a session creating a member answers 401 UNAUTHENTICATED")
    void anonymousCannotCreateMembers() {
        assertError(createMember(anonymous(), memberBody("Sari Anon", email("sari"))), 401, "UNAUTHENTICATED");
    }

    // ======================= REQ-MB-002 Search and list =======================

    @Test
    @DisplayName("REQ-MB-002: search by part of the name is case-insensitive")
    void searchByNamePartCaseInsensitive() {
        World.Tenant t = tenant();
        String wayan = createMember(t.admin, "Wayan Suarsana", email("w1"));
        createMember(t.admin, "Ketut Rai", email("k1"));

        Api.Res res = search(world.staff(t).api, "SUARS");
        assertStatus(res, 200);
        List<String> ids = res.json("$.items[*].id");
        assertThat(ids).containsExactly(wayan);
        assertThat(res.<Integer>json("$.total")).isEqualTo(1);
    }

    @Test
    @DisplayName("REQ-MB-002: search by part of the email is case-insensitive")
    void searchByEmailPartCaseInsensitive() {
        World.Tenant t = tenant();
        String id = createMember(t.admin, "Agung Email", "agung.prasetyo@studio-ubud.test");
        createMember(t.admin, "Bagus Other", email("bagus"));

        Api.Res res = search(t.admin, "PRASETYO@Studio");
        assertStatus(res, 200);
        List<String> ids = res.json("$.items[*].id");
        assertThat(ids).containsExactly(id);
    }

    @Test
    @DisplayName("REQ-MB-002: results are sorted by full name ascending (ICU collation, case-insensitive), then member number")
    void sortedByNameThenMemberNumber() {
        World.Tenant t = tenant();
        createMember(t.admin, "budi", email("s1"));          // #1
        createMember(t.admin, "Dewi", email("s2"));          // #2
        createMember(t.admin, "Ayu", email("s3"));           // #3
        createMember(t.admin, "Dewi", email("s4"));          // #4
        createMember(t.admin, "agus", email("s5"));          // #5
        createMember(t.admin, "Citra", email("s6"));         // #6

        Api.Res res = search(t.admin, "");
        assertStatus(res, 200);
        List<String> names = res.json("$.items[*].fullName");
        assertThat(names).containsExactly("agus", "Ayu", "budi", "Citra", "Dewi", "Dewi");
        List<Object> numbers = res.json("$.items[?(@.fullName == 'Dewi')].memberNumber");
        assertThat(numbers).extracting(Object::toString).containsExactly("2", "4");
    }

    @Test
    @DisplayName("REQ-MB-002: an empty query lists all members of the own tenant with page, size and total")
    void emptyQueryListsAll() {
        World.Tenant t = tenant();
        for (int i = 0; i < 3; i++) createMember(t.admin, "Member " + i, email("all"));

        Api.Res res = t.admin.get("/api/v1/staff/members?q=");
        assertStatus(res, 200);
        assertThat(res.<Integer>json("$.total")).isEqualTo(3);
        assertThat(res.<List<Object>>json("$.items")).hasSize(3);
        assertThat(res.str("$.page")).isEqualTo("0");
        assertThat(res.str("$.size")).isEqualTo("20");
    }

    @Test
    @DisplayName("REQ-MB-002: search includes INACTIVE members with their status")
    void searchIncludesInactiveWithStatus() {
        World.Tenant t = tenant();
        String active = createMember(t.admin, "Lestari Active", email("la"));
        String inactive = createMember(t.admin, "Lestari Inactive", email("li"));
        deactivate(t.admin, inactive, world.today()).expect(200);

        Api.Res res = search(t.admin, "lestari");
        assertStatus(res, 200);
        assertThat(res.<List<Object>>json("$.items[?(@.id == '" + active + "')].status")).containsExactly("ACTIVE");
        assertThat(res.<List<Object>>json("$.items[?(@.id == '" + inactive + "')].status")).containsExactly("INACTIVE");
    }

    @Test
    @DisplayName("REQ-MB-002: members of another tenant are never returned")
    void otherTenantNotListed() {
        World.Tenant t1 = tenant();
        World.Tenant t2 = tenant();
        createMember(t1.admin, "Tenant One Person", email("t1"));
        createMember(t2.admin, "Tenant Two Person", email("t2"));

        Api.Res res = search(t1.admin, "Person");
        assertThat(res.<List<String>>json("$.items[*].fullName")).containsExactly("Tenant One Person");
        assertThat(search(t1.admin, "Tenant Two").<Integer>json("$.total")).isZero();
    }

    @Test
    @DisplayName("REQ-MB-002: page size 1 and 100 are accepted, 0 and 101 answer 422 VALIDATION_FAILED size")
    void pageSizeBoundaries() {
        World.Tenant t = tenant();
        createMember(t.admin, "Paging One", email("pg"));
        createMember(t.admin, "Paging Two", email("pg"));

        Api.Res one = t.admin.get("/api/v1/staff/members?q=&page=0&size=1");
        assertStatus(one, 200);
        assertThat(one.<List<Object>>json("$.items")).hasSize(1);
        assertThat(one.<Integer>json("$.total")).isEqualTo(2);
        assertStatus(t.admin.get("/api/v1/staff/members?q=&page=0&size=100"), 200);
        assertValidation(t.admin.get("/api/v1/staff/members?q=&page=0&size=0"), "size");
        assertValidation(t.admin.get("/api/v1/staff/members?q=&page=0&size=101"), "size");
    }

    @Test
    @DisplayName("REQ-MB-002: a MEMBER cannot search members (403 FORBIDDEN)")
    void memberCannotSearch() {
        World.Tenant t = tenant();
        World.Member m = member(t);
        assertError(search(m.api, ""), 403, "FORBIDDEN");
    }

    // ======================= REQ-MB-003 Deactivate =======================

    @Test
    @DisplayName("REQ-MB-003: staff deactivates an active member today; status becomes INACTIVE")
    void deactivateSetsInactive() {
        World.Tenant t = tenant();
        World.Staff staff = staff(t);
        String id = createMember(t.admin, "Nengah Leaving", email("leave"));

        assertStatus(deactivate(staff.api, id, world.today()), 200);
        assertThat(getMember(staff.api, id).str("$.status")).isEqualTo("INACTIVE");
    }

    @Test
    @DisplayName("REQ-MB-003: a deactivation date in the future answers 422 VALIDATION_FAILED date and nothing changes")
    void futureDeactivationDateRejected() {
        World.Tenant t = tenant();
        String id = createMember(t.admin, "Nengah Future", email("future"));

        assertValidation(deactivate(t.admin, id, world.inDays(1)), "date");
        assertThat(getMember(t.admin, id).str("$.status")).isEqualTo("ACTIVE");
    }

    @Test
    @DisplayName("REQ-MB-003: a deactivation date in the past answers 422 VALIDATION_FAILED date (must be today)")
    void pastDeactivationDateRejected() {
        World.Tenant t = tenant();
        String id = createMember(t.admin, "Nengah Past", email("past"));

        assertValidation(deactivate(t.admin, id, world.inDays(-1)), "date");
        assertThat(getMember(t.admin, id).str("$.status")).isEqualTo("ACTIVE");
    }

    @Test
    @DisplayName("REQ-MB-003: 'today' is the location date: at 00:30 Makassar (16:30 UTC the day before) the Makassar date is accepted")
    void deactivationDateUsesLocationTimeZone() {
        World.Tenant t = tenant();
        String id = createMember(t.admin, "Nengah Zone", email("zone"));
        travelTo("2026-12-15T00:30");

        assertValidation(deactivate(t.admin, id, "2026-12-14"), "date");
        assertStatus(deactivate(t.admin, id, "2026-12-15"), 200);
    }

    @Test
    @DisplayName("REQ-MB-003: after deactivation, check-in answers 403 NO_ACCESS_TODAY and the active membership ends on that date")
    void deactivationEndsMembershipAndBlocksCheckin() {
        World.Tenant t = tenant();
        World.Member m = member(t);
        String plan = world.flexMonthly(t, "10.00");
        String ms = world.membership(t, m.id, plan, world.today());

        assertStatus(deactivate(t.admin, m.id, world.today()), 200);

        assertError(checkin(t, m), 403, "NO_ACCESS_TODAY");
        travelTo("2026-12-15T00:00:01");
        assertThat(membershipField(t.admin, m.id, ms, "status")).isEqualTo("ENDED");
        assertError(checkin(t, m), 403, "NO_ACCESS_TODAY");
    }

    @Test
    @DisplayName("REQ-MB-003: bookings starting after now are cancelled on deactivation with credits returned in full")
    void futureBookingsCancelledWithCreditsReturned() {
        World.Tenant t = tenant();
        World.Member m = member(t);
        String plan = world.flexMonthly(t, "10.00");
        String ms = world.membership(t, m.id, plan, world.today());
        String room = world.room(t, 100_000, "2.00");
        String booking = book(m.api, room, "2026-12-15T10:00", "2026-12-15T11:00").expect(201).str("$.id");
        assertThat(membershipField(t.admin, m.id, ms, "creditBalance")).isEqualTo("8.00");

        assertStatus(deactivate(t.admin, m.id, world.today()), 200);

        assertThat(t.admin.get("/api/v1/bookings/" + booking).expect(200).str("$.status")).isEqualTo("CANCELLED");
        assertThat(membershipField(t.admin, m.id, ms, "creditBalance")).isEqualTo("10.00");
    }

    @Test
    @DisplayName("REQ-MB-003: a booking in progress at deactivation stays and is not cancelled")
    void bookingInProgressStays() {
        World.Tenant t = tenant();
        World.Member m = member(t);
        String plan = world.flexMonthly(t, "10.00");
        world.membership(t, m.id, plan, world.today());
        String room = world.room(t, 100_000, "2.00");
        String booking = book(m.api, room, "2026-12-14T10:15", "2026-12-14T11:15").expect(201).str("$.id");
        travelTo("2026-12-14T10:45");

        assertStatus(deactivate(t.admin, m.id, world.today()), 200);

        assertThat(t.admin.get("/api/v1/bookings/" + booking).expect(200).str("$.status")).isNotEqualTo("CANCELLED");
    }

    @Test
    @DisplayName("REQ-MB-003: deactivating a member of another tenant answers 404 NOT_FOUND")
    void deactivateOtherTenantNotFound() {
        World.Tenant t1 = tenant();
        World.Tenant t2 = tenant();
        String id = createMember(t2.admin, "Other Tenant", email("ot"));

        assertError(deactivate(t1.admin, id, world.today()), 404, "NOT_FOUND");
        assertThat(getMember(t2.admin, id).str("$.status")).isEqualTo("ACTIVE");
    }

    @Test
    @DisplayName("REQ-MB-003: a MEMBER cannot deactivate members (403 FORBIDDEN)")
    void memberCannotDeactivate() {
        World.Tenant t = tenant();
        World.Member m = member(t);
        String other = createMember(t.admin, "Victim Member", email("victim"));
        assertError(deactivate(m.api, other, world.today()), 403, "FORBIDDEN");
    }

    // ======================= 13.3 month arithmetic: completed months of stay =======================

    @Test
    @DisplayName("REQ-CI-003: a member without check-ins has monthsOfStay null")
    void noCheckinsGivesNull() {
        World.Tenant t = tenant();
        String id = createMember(t.admin, "Never Here", email("never"));
        Api.Res res = getMember(t.admin, id);
        assertStatus(res, 200);
        assertThat(res.<Object>json("$.monthsOfStay")).isNull();
    }

    @Test
    @DisplayName("REQ-CI-003: first check-in 31 Jan gives 0 completed months on 27 Feb and 1 on 28 Feb (clamp rule)")
    void completedMonthsClampAtMonthEnd() {
        World.Tenant t = tenant();
        World.Member m = member(t);
        world.membership(t, m.id, world.flexMonthly(t, "10.00"), world.today());
        travelTo("2027-01-31T10:00");
        assertStatus(checkin(t, m), 200);

        travelTo("2027-02-27T10:00");
        assertThat(getMember(t.admin, m.id).str("$.monthsOfStay")).isEqualTo("0");
        travelTo("2027-02-28T10:00");
        assertThat(getMember(t.admin, m.id).str("$.monthsOfStay")).isEqualTo("1");
    }

    @Test
    @DisplayName("REQ-CI-003: first check-in 15 Mar gives 1 completed month on 14 May and 2 on 15 May")
    void completedMonthsWorkedExample() {
        World.Tenant t = tenant();
        World.Member m = member(t);
        world.membership(t, m.id, world.flexMonthly(t, "10.00"), world.today());
        travelTo("2027-03-15T10:00");
        assertStatus(checkin(t, m), 200);

        travelTo("2027-05-14T10:00");
        assertThat(getMember(t.admin, m.id).str("$.monthsOfStay")).isEqualTo("1");
        travelTo("2027-05-15T10:00");
        assertThat(getMember(t.admin, m.id).str("$.monthsOfStay")).isEqualTo("2");
    }
}
