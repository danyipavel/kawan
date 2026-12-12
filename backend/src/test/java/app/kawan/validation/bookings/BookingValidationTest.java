package app.kawan.validation.bookings;

import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.World;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * REQ-BK-001 (resources), REQ-BK-002 (double booking) and REQ-BK-003 (validity, validation order incl. the
 * restricted-member rule of 13.3), plus booking permissions.
 */
class BookingValidationTest extends BookingValidationBase {

    // =====================================================================================================
    // REQ-BK-001 Bookable resources
    // =====================================================================================================

    private Map<String, Object> resourceBody(String name, String kind, Object capacity, Object hourlyPriceMinor, Object creditsPerHour) {
        Map<String, Object> body = new HashMap<>();
        body.put("name", name);
        body.put("kind", kind);
        body.put("capacity", capacity);
        body.put("hourlyPriceMinor", hourlyPriceMinor);
        body.put("currency", "IDR");
        body.put("creditsPerHour", creditsPerHour);
        return body;
    }

    private Api.Res createResource(World.Tenant t, Api api, Map<String, Object> body) {
        return api.post("/api/v1/admin/locations/" + t.locationId + "/resources", body);
    }

    @Test
    @DisplayName("REQ-BK-001: admin creates a meeting room, a desk and a phone booth and each can then be booked")
    void adminCreatesResourcesThatCanBeBooked() {
        World.Tenant t = world.tenant();
        Booker b = memberWithCredits(t, "10.00");
        for (String kind : List.of("MEETING_ROOM", "DESK", "PHONE_BOOTH")) {
            Api.Res created = createResource(t, t.admin, resourceBody(World.unique("Res"), kind, 1, 50_000, "1.00"));
            expectStatus(created, 201);
            String id = created.str("$.id");
            assertThat(id).isNotBlank();
            Api.Res booking = book(b.api(), id, TUE + "T10:00", TUE + "T11:00");
            expectStatus(booking, 201);
            assertThat(booking.str("$.id")).isNotBlank();
            assertThat(booking.str("$.status")).isNotEqualTo("CANCELLED");
        }
    }

    @Test
    @DisplayName("REQ-BK-001: a resource is booked as one unit, capacity 6 does not allow a second overlapping booking")
    void capacityIsInformationalOnly() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00"); // capacity 6
        Booker a = memberWithCredits(t, "10.00");
        Booker b = memberWithCredits(t, "10.00");
        booked(a.api(), room, TUE + "T10:00", TUE + "T11:00");
        expectError(book(b.api(), room, TUE + "T10:00", TUE + "T11:00"), 409, "BOOKING_CONFLICT");
    }

    @Test
    @DisplayName("REQ-BK-001: resource field boundaries (name 1-80, capacity 1-100, price 0-100,000,000, credits 0-100.00) are accepted")
    void resourceFieldUpperAndLowerBoundsAccepted() {
        World.Tenant t = world.tenant();
        expectStatus(createResource(t, t.admin, resourceBody("R", "MEETING_ROOM", 1, 0, "0.00")), 201);
        expectStatus(createResource(t, t.admin, resourceBody("x".repeat(80), "MEETING_ROOM", 100, 100_000_000, "100.00")), 201);
    }

    @Test
    @DisplayName("REQ-BK-001: resource fields out of range answer 422 VALIDATION_FAILED naming the field")
    void resourceFieldsOutOfRangeRejected() {
        World.Tenant t = world.tenant();
        expectValidationFailed(createResource(t, t.admin, resourceBody("", "MEETING_ROOM", 6, 1000, "1.00")), "name");
        expectValidationFailed(createResource(t, t.admin, resourceBody("x".repeat(81), "MEETING_ROOM", 6, 1000, "1.00")), "name");
        expectValidationFailed(createResource(t, t.admin, resourceBody("Room", "MEETING_ROOM", 0, 1000, "1.00")), "capacity");
        expectValidationFailed(createResource(t, t.admin, resourceBody("Room", "MEETING_ROOM", 101, 1000, "1.00")), "capacity");
        expectValidationFailed(createResource(t, t.admin, resourceBody("Room", "MEETING_ROOM", 6, -1, "1.00")), "hourlyPriceMinor");
        expectValidationFailed(createResource(t, t.admin, resourceBody("Room", "MEETING_ROOM", 6, 100_000_001, "1.00")), "hourlyPriceMinor");
        expectValidationFailed(createResource(t, t.admin, resourceBody("Room", "MEETING_ROOM", 6, 1000, "-0.01")), "creditsPerHour");
        expectValidationFailed(createResource(t, t.admin, resourceBody("Room", "MEETING_ROOM", 6, 1000, "100.01")), "creditsPerHour");
    }

    @Test
    @DisplayName("REQ-BK-001: STAFF creating a resource answers 403 FORBIDDEN")
    void staffCannotCreateResource() {
        World.Tenant t = world.tenant();
        World.Staff s = world.staff(t);
        expectError(createResource(t, s.api, resourceBody("Room", "MEETING_ROOM", 6, 1000, "1.00")), 403, "FORBIDDEN");
    }

    @Test
    @DisplayName("REQ-BK-001: MEMBER creating a resource answers 403 FORBIDDEN")
    void memberCannotCreateResource() {
        World.Tenant t = world.tenant();
        World.Member m = world.member(t);
        expectError(createResource(t, m.api, resourceBody("Room", "MEETING_ROOM", 6, 1000, "1.00")), 403, "FORBIDDEN");
    }

    @Test
    @DisplayName("REQ-BK-001: admin of another tenant creating a resource at this tenant's location answers 404 NOT_FOUND")
    void otherTenantAdminCannotCreateResourceAtLocation() {
        World.Tenant t = world.tenant();
        World.Tenant other = world.tenant();
        expectError(createResource(t, other.admin, resourceBody("Room", "MEETING_ROOM", 6, 1000, "1.00")), 404, "NOT_FOUND");
    }

    // =====================================================================================================
    // REQ-BK-002 Prevent double booking
    // =====================================================================================================

    @Test
    @DisplayName("REQ-BK-002: room booked 10:00-11:00, booking 10:30-11:30 answers 409 BOOKING_CONFLICT")
    void partialOverlapAtEndConflicts() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        Booker b = memberWithCredits(t, "10.00");
        booked(a.api(), room, TUE + "T10:00", TUE + "T11:00");
        expectError(book(b.api(), room, TUE + "T10:30", TUE + "T11:30"), 409, "BOOKING_CONFLICT");
    }

    @Test
    @DisplayName("REQ-BK-002: room booked 10:00-11:00, overlapping 09:30-10:30, 10:15-10:45, 09:00-12:00 and 10:00-11:00 all conflict")
    void everyOverlapShapeConflicts() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "50.00");
        Booker b = memberWithCredits(t, "50.00");
        booked(a.api(), room, TUE + "T10:00", TUE + "T11:00");
        expectError(book(b.api(), room, TUE + "T09:30", TUE + "T10:30"), 409, "BOOKING_CONFLICT");
        expectError(book(b.api(), room, TUE + "T10:15", TUE + "T10:45"), 409, "BOOKING_CONFLICT");
        expectError(book(b.api(), room, TUE + "T09:00", TUE + "T12:00"), 409, "BOOKING_CONFLICT");
        expectError(book(b.api(), room, TUE + "T10:00", TUE + "T11:00"), 409, "BOOKING_CONFLICT");
        expectError(book(b.api(), room, TUE + "T10:45", TUE + "T11:00"), 409, "BOOKING_CONFLICT");
    }

    @Test
    @DisplayName("REQ-BK-002: the same member booking an overlapping slot of the same room answers 409 BOOKING_CONFLICT")
    void sameMemberOverlapConflicts() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        booked(a.api(), room, TUE + "T10:00", TUE + "T11:00");
        expectError(book(a.api(), room, TUE + "T10:30", TUE + "T11:30"), 409, "BOOKING_CONFLICT");
    }

    @Test
    @DisplayName("REQ-BK-002: room booked 10:00-11:00, adjacent bookings 11:00-12:00 and 09:00-10:00 succeed")
    void adjacentSlotsSucceed() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        Booker b = memberWithCredits(t, "10.00");
        booked(a.api(), room, TUE + "T10:00", TUE + "T11:00");
        expectStatus(book(b.api(), room, TUE + "T11:00", TUE + "T12:00"), 201);
        expectStatus(book(b.api(), room, TUE + "T09:00", TUE + "T10:00"), 201);
    }

    @Test
    @DisplayName("REQ-BK-002: the same slot in a different room of the same location succeeds")
    void sameSlotOtherRoomSucceeds() {
        World.Tenant t = world.tenant();
        String room1 = world.room(t, 100_000, "1.00");
        String room2 = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        Booker b = memberWithCredits(t, "10.00");
        booked(a.api(), room1, TUE + "T10:00", TUE + "T11:00");
        expectStatus(book(b.api(), room2, TUE + "T10:00", TUE + "T11:00"), 201);
    }

    @Test
    @DisplayName("REQ-BK-002: a staff booking for a member conflicts with an existing member booking (409 BOOKING_CONFLICT)")
    void staffBookingConflictsToo() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        Booker b = memberWithCredits(t, "10.00");
        World.Staff s = world.staff(t);
        booked(a.api(), room, TUE + "T10:00", TUE + "T11:00");
        expectError(bookFor(s.api, b.id(), room, TUE + "T10:30", TUE + "T11:30"), 409, "BOOKING_CONFLICT");
    }

    @Test
    @DisplayName("REQ-BK-002: two concurrent requests from two members for the same free slot give exactly one 201 and one 409 BOOKING_CONFLICT")
    void concurrentBookingsTwoMembers() throws Exception {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "50.00");
        Booker b = memberWithCredits(t, "50.00");
        String[] hours = {"09", "10", "11", "12", "13", "14", "15", "16"};
        for (String h : hours) {
            String start = WED + "T" + h + ":00";
            String end = WED + "T" + h + ":45";
            assertExactlyOneWins(race(() -> book(a.api(), room, start, end), () -> book(b.api(), room, start, end)));
        }
    }

    @Test
    @DisplayName("REQ-BK-002: two concurrent requests from the same member (two browsers) for the same free slot give exactly one 201 and one 409 BOOKING_CONFLICT")
    void concurrentBookingsSameMember() throws Exception {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "50.00");
        Api browser2 = secondBrowser(a.member());
        String[] hours = {"09", "10", "11", "12", "13", "14", "15", "16"};
        for (String h : hours) {
            String start = THU + "T" + h + ":00";
            String end = THU + "T" + h + ":30";
            assertExactlyOneWins(race(() -> book(a.api(), room, start, end), () -> book(browser2, room, start, end)));
        }
    }

    @Test
    @DisplayName("REQ-BK-002: two concurrent overlapping (not identical) requests give exactly one 201 and one 409 BOOKING_CONFLICT")
    void concurrentOverlappingBookings() throws Exception {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "50.00");
        Booker b = memberWithCredits(t, "50.00");
        String[] hours = {"09", "11", "13", "15"};
        for (String h : hours) {
            int hh = Integer.parseInt(h);
            String aStart = FRI + "T" + h + ":00";
            String aEnd = FRI + "T" + String.format("%02d", hh + 1) + ":00";
            String bStart = FRI + "T" + h + ":30";
            String bEnd = FRI + "T" + String.format("%02d", hh + 1) + ":30";
            assertExactlyOneWins(race(() -> book(a.api(), room, aStart, aEnd), () -> book(b.api(), room, bStart, bEnd)));
        }
    }

    @Test
    @DisplayName("REQ-BK-002: after a 10:00-11:00 booking is cancelled, booking 10:00-11:00 succeeds")
    void cancelledBookingFreesSlot() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        Booker b = memberWithCredits(t, "10.00");
        String id = booked(a.api(), room, WED + "T10:00", WED + "T11:00");
        expectStatus(cancel(a.api(), id), 200);
        expectStatus(book(b.api(), room, WED + "T10:00", WED + "T11:00"), 201);
    }

    private List<Api.Res> race(Callable<Api.Res> first, Callable<Api.Res> second) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Api.Res>> futures = new ArrayList<>();
            for (Callable<Api.Res> c : List.of(first, second)) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return c.call();
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            List<Api.Res> results = new ArrayList<>();
            for (Future<Api.Res> f : futures) results.add(f.get(60, TimeUnit.SECONDS));
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private static void assertExactlyOneWins(List<Api.Res> results) {
        List<Integer> statuses = results.stream().map(Api.Res::status).sorted().toList();
        assertThat(statuses).as("statuses of %s", results).containsExactly(201, 409);
        Api.Res loser = results.stream().filter(r -> r.status() == 409).findFirst().orElseThrow();
        assertThat(loser.code()).as("loser body %s", loser.body()).isEqualTo("BOOKING_CONFLICT");
    }

    // =====================================================================================================
    // REQ-BK-003 Validity – step 1: INVALID_TIME_RANGE
    // =====================================================================================================

    @Test
    @DisplayName("REQ-BK-003: end equal to start answers 422 INVALID_TIME_RANGE")
    void endEqualsStart() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        expectError(book(a.api(), room, TUE + "T10:00", TUE + "T10:00"), 422, "INVALID_TIME_RANGE");
    }

    @Test
    @DisplayName("REQ-BK-003: end before start answers 422 INVALID_TIME_RANGE")
    void endBeforeStart() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        expectError(book(a.api(), room, TUE + "T11:00", TUE + "T10:00"), 422, "INVALID_TIME_RANGE");
    }

    @Test
    @DisplayName("REQ-BK-003: start and end on different dates answers 422 INVALID_TIME_RANGE")
    void differentDates() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        expectError(book(a.api(), room, TUE + "T10:00", WED + "T10:00"), 422, "INVALID_TIME_RANGE");
        expectError(book(a.api(), room, TUE + "T19:00", WED + "T09:00"), 422, "INVALID_TIME_RANGE");
    }

    @Test
    @DisplayName("REQ-BK-003: start or end minutes not a multiple of 15 answers 422 INVALID_TIME_RANGE")
    void minutesNotMultipleOf15() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        expectError(book(a.api(), room, TUE + "T10:10", TUE + "T11:00"), 422, "INVALID_TIME_RANGE");
        expectError(book(a.api(), room, TUE + "T10:00", TUE + "T10:50"), 422, "INVALID_TIME_RANGE");
        expectError(book(a.api(), room, TUE + "T10:01", TUE + "T10:16"), 422, "INVALID_TIME_RANGE");
        expectError(book(a.api(), room, TUE + "T10:14", TUE + "T10:29"), 422, "INVALID_TIME_RANGE");
    }

    @Test
    @DisplayName("REQ-BK-003: a duration under 15 minutes (10:00-10:14) answers 422 INVALID_TIME_RANGE")
    void durationUnder15Minutes() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        expectError(book(a.api(), room, TUE + "T10:00", TUE + "T10:14"), 422, "INVALID_TIME_RANGE");
    }

    @Test
    @DisplayName("REQ-BK-003: exactly 15 minutes on quarter-hour boundaries (10:15-10:30, 10:45-11:00) succeeds")
    void exactly15MinutesSucceeds() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        expectStatus(book(a.api(), room, TUE + "T10:15", TUE + "T10:30"), 201);
        expectStatus(book(a.api(), room, TUE + "T10:45", TUE + "T11:00"), 201);
    }

    // ---------- step 2: BOOKING_IN_PAST ----------

    @Test
    @DisplayName("REQ-BK-003: start before now (today 09:00 when it is 10:00) answers 422 BOOKING_IN_PAST")
    void startBeforeNow() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        expectError(book(a.api(), room, MON + "T09:00", MON + "T09:30"), 422, "BOOKING_IN_PAST");
    }

    @Test
    @DisplayName("REQ-BK-003: start one minute before now while the end is in the future answers 422 BOOKING_IN_PAST")
    void startJustBeforeNow() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        setLocalNow(MON + "T10:16");
        expectError(book(a.api(), room, MON + "T10:15", MON + "T11:00"), 422, "BOOKING_IN_PAST");
    }

    @Test
    @DisplayName("REQ-BK-003: start exactly now is not in the past and succeeds")
    void startExactlyNowSucceeds() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        setLocalNow(MON + "T10:15");
        expectStatus(book(a.api(), room, MON + "T10:15", MON + "T10:30"), 201);
    }

    @Test
    @DisplayName("REQ-BK-003: a later slot today (start after now) succeeds")
    void laterTodaySucceeds() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        setLocalNow(MON + "T10:16");
        expectStatus(book(a.api(), room, MON + "T10:30", MON + "T11:00"), 201);
    }

    // ---------- step 3: OUTSIDE_OPENING_HOURS ----------

    @Test
    @DisplayName("REQ-BK-003: bookings exactly at opening 08:00-08:15 and up to closing 19:45-20:00 succeed")
    void openingHourEdgesInside() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        expectStatus(book(a.api(), room, TUE + "T08:00", TUE + "T08:15"), 201);
        expectStatus(book(a.api(), room, TUE + "T19:45", TUE + "T20:00"), 201);
        expectStatus(book(a.api(), room, WED + "T08:00", WED + "T20:00"), 201);
    }

    @Test
    @DisplayName("REQ-BK-003: starting before opening (07:45-08:15) answers 422 OUTSIDE_OPENING_HOURS")
    void startsBeforeOpening() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        expectError(book(a.api(), room, TUE + "T07:45", TUE + "T08:15"), 422, "OUTSIDE_OPENING_HOURS");
        expectError(book(a.api(), room, TUE + "T07:00", TUE + "T07:45"), 422, "OUTSIDE_OPENING_HOURS");
    }

    @Test
    @DisplayName("REQ-BK-003: ending after closing (19:45-20:15) or starting at closing (20:00-20:15) answers 422 OUTSIDE_OPENING_HOURS")
    void endsAfterClosing() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        expectError(book(a.api(), room, TUE + "T19:45", TUE + "T20:15"), 422, "OUTSIDE_OPENING_HOURS");
        expectError(book(a.api(), room, TUE + "T20:00", TUE + "T20:15"), 422, "OUTSIDE_OPENING_HOURS");
    }

    @Test
    @DisplayName("REQ-BK-003: any booking on closed Sunday answers 422 OUTSIDE_OPENING_HOURS")
    void closedSunday() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        expectError(book(a.api(), room, SUN + "T10:00", SUN + "T11:00"), 422, "OUTSIDE_OPENING_HOURS");
        expectError(book(a.api(), room, SUN + "T08:00", SUN + "T08:15"), 422, "OUTSIDE_OPENING_HOURS");
    }

    @Test
    @DisplayName("REQ-BK-003: Saturday within opening hours succeeds")
    void saturdayOpen() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        expectStatus(book(a.api(), room, SAT + "T10:00", SAT + "T11:00"), 201);
    }

    // ---------- step 4: NO_ACTIVE_MEMBERSHIP ----------

    @Test
    @DisplayName("REQ-BK-003: a member without any membership answers 422 NO_ACTIVE_MEMBERSHIP")
    void noMembership() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        World.Member m = world.member(t);
        expectError(book(m.api, room, TUE + "T10:00", TUE + "T11:00"), 422, "NO_ACTIVE_MEMBERSHIP");
    }

    @Test
    @DisplayName("REQ-BK-003: a membership starting Wednesday: booking Tuesday answers 422 NO_ACTIVE_MEMBERSHIP, booking Wednesday succeeds")
    void scheduledMembershipCountsFromStartDate() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        World.Member m = world.member(t);
        world.membership(t, m.id, world.flexMonthly(t, "10.00"), WED);
        expectError(book(m.api, room, TUE + "T10:00", TUE + "T11:00"), 422, "NO_ACTIVE_MEMBERSHIP");
        expectStatus(book(m.api, room, WED + "T10:00", WED + "T11:00"), 201);
    }

    @Test
    @DisplayName("REQ-BK-003: a day pass for Tuesday allows booking Tuesday only; Wednesday answers 422 NO_ACTIVE_MEMBERSHIP")
    void dayPassOnlyThatDate() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker b = memberWithDayPass(t, TUE);
        expectStatus(book(b.api(), room, TUE + "T10:00", TUE + "T11:00"), 201);
        expectError(book(b.api(), room, WED + "T10:00", WED + "T11:00"), 422, "NO_ACTIVE_MEMBERSHIP");
        expectError(book(b.api(), room, MON + "T15:00", MON + "T16:00"), 422, "NO_ACTIVE_MEMBERSHIP");
    }

    @Test
    @DisplayName("REQ-BK-003: a cancelled membership ending Tuesday: booking Tuesday succeeds, Wednesday answers 422 NO_ACTIVE_MEMBERSHIP")
    void cancelledMembershipEndDate() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker b = memberWithCredits(t, "10.00");
        expectStatus(t.admin.post("/api/v1/staff/memberships/" + b.membershipId() + "/cancel", Map.of("endDate", TUE)), 200);
        expectStatus(book(b.api(), room, TUE + "T10:00", TUE + "T11:00"), 201);
        expectError(book(b.api(), room, WED + "T10:00", WED + "T11:00"), 422, "NO_ACTIVE_MEMBERSHIP");
    }

    // ---------- 13.3: restricted members (after step 3, before step 4) ----------

    @Test
    @DisplayName("REQ-BK-003: a restricted member booking a valid free slot answers 403 MEMBER_RESTRICTED")
    void restrictedMemberRefused() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        World.Member m = restrictedMember(t, room);
        expectError(book(m.api, room, MON + "T15:00", MON + "T16:00"), 403, "MEMBER_RESTRICTED");
    }

    @Test
    @DisplayName("REQ-BK-003: staff booking for a restricted member answers 403 MEMBER_RESTRICTED")
    void staffBookingForRestrictedMemberRefused() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        World.Member m = restrictedMember(t, room);
        World.Staff s = world.staff(t);
        expectError(bookFor(s.api, m.id, room, MON + "T15:00", MON + "T16:00"), 403, "MEMBER_RESTRICTED");
    }

    // ---------- validation order ----------

    @Test
    @DisplayName("REQ-BK-003: order – bad minutes and start in the past returns 422 INVALID_TIME_RANGE (step 1 before 2)")
    void orderTimeRangeBeforePast() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        expectError(book(a.api(), room, MON + "T09:10", MON + "T09:50"), 422, "INVALID_TIME_RANGE");
        expectError(book(a.api(), room, SUN_BEFORE + "T11:00", SUN_BEFORE + "T10:00"), 422, "INVALID_TIME_RANGE");
    }

    @Test
    @DisplayName("REQ-BK-003: order – bad minutes on closed Sunday returns 422 INVALID_TIME_RANGE (step 1 before 3)")
    void orderTimeRangeBeforeOpeningHours() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        expectError(book(a.api(), room, SUN + "T10:00", SUN + "T10:10"), 422, "INVALID_TIME_RANGE");
        expectError(book(a.api(), room, TUE + "T19:00", WED + "T09:00"), 422, "INVALID_TIME_RANGE");
    }

    @Test
    @DisplayName("REQ-BK-003: order – a past slot outside opening hours returns 422 BOOKING_IN_PAST (step 2 before 3)")
    void orderPastBeforeOpeningHours() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        expectError(book(a.api(), room, MON + "T07:00", MON + "T07:30"), 422, "BOOKING_IN_PAST");
        expectError(book(a.api(), room, SUN_BEFORE + "T10:00", SUN_BEFORE + "T11:00"), 422, "BOOKING_IN_PAST");
    }

    @Test
    @DisplayName("REQ-BK-003: order – a past slot by a member without membership returns 422 BOOKING_IN_PAST (step 2 before 4)")
    void orderPastBeforeMembership() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        World.Member m = world.member(t);
        expectError(book(m.api, room, MON + "T08:00", MON + "T09:00"), 422, "BOOKING_IN_PAST");
    }

    @Test
    @DisplayName("REQ-BK-003: order – a past slot that also overlaps an existing booking returns 422 BOOKING_IN_PAST (step 2 before 5)")
    void orderPastBeforeConflict() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        Booker b = memberWithCredits(t, "10.00");
        booked(a.api(), room, MON + "T10:15", MON + "T10:45");
        setLocalNow(MON + "T10:20");
        expectError(book(b.api(), room, MON + "T10:15", MON + "T10:45"), 422, "BOOKING_IN_PAST");
    }

    @Test
    @DisplayName("REQ-BK-003: order – closed Sunday by a member without membership returns 422 OUTSIDE_OPENING_HOURS (step 3 before 4)")
    void orderOpeningHoursBeforeMembership() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        World.Member m = world.member(t);
        expectError(book(m.api, room, SUN + "T10:00", SUN + "T11:00"), 422, "OUTSIDE_OPENING_HOURS");
        expectError(book(m.api, room, TUE + "T19:30", TUE + "T20:30"), 422, "OUTSIDE_OPENING_HOURS");
    }

    @Test
    @DisplayName("REQ-BK-003: order – a restricted member outside opening hours gets 422 OUTSIDE_OPENING_HOURS (step 3 before restriction)")
    void orderOpeningHoursBeforeRestriction() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        World.Member m = restrictedMember(t, room);
        expectError(book(m.api, room, SUN + "T10:00", SUN + "T11:00"), 422, "OUTSIDE_OPENING_HOURS");
    }

    @Test
    @DisplayName("REQ-BK-003: order – a restricted member with a past start gets 422 BOOKING_IN_PAST (step 2 before restriction)")
    void orderPastBeforeRestriction() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        World.Member m = restrictedMember(t, room);
        expectError(book(m.api, room, MON + "T08:00", MON + "T09:00"), 422, "BOOKING_IN_PAST");
    }

    @Test
    @DisplayName("REQ-BK-003: order – a restricted member without membership on that date gets 403 MEMBER_RESTRICTED (restriction before step 4)")
    void orderRestrictionBeforeMembership() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        World.Member m = restrictedMember(t, room); // day pass for MON only
        expectError(book(m.api, room, TUE + "T10:00", TUE + "T11:00"), 403, "MEMBER_RESTRICTED");
    }

    @Test
    @DisplayName("REQ-BK-003: order – a restricted member booking an occupied slot gets 403 MEMBER_RESTRICTED (restriction before step 5)")
    void orderRestrictionBeforeConflict() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker other = memberWithCredits(t, "10.00");
        booked(other.api(), room, MON + "T15:00", MON + "T16:00");
        World.Member m = restrictedMember(t, room);
        expectError(book(m.api, room, MON + "T15:00", MON + "T16:00"), 403, "MEMBER_RESTRICTED");
    }

    @Test
    @DisplayName("REQ-BK-003: order – a member without membership booking an occupied slot gets 422 NO_ACTIVE_MEMBERSHIP (step 4 before 5)")
    void orderMembershipBeforeConflict() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        booked(a.api(), room, TUE + "T10:00", TUE + "T11:00");
        World.Member m = world.member(t);
        expectError(book(m.api, room, TUE + "T10:00", TUE + "T11:00"), 422, "NO_ACTIVE_MEMBERSHIP");
    }

    // ---------- permissions ----------

    @Test
    @DisplayName("REQ-BK-003: a member books for themselves without memberId and the booking is theirs (201, visible via GET)")
    void memberBooksForSelf() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        Api.Res r = book(a.api(), room, TUE + "T10:00", TUE + "T11:00");
        expectStatus(r, 201);
        assertThat(r.str("$.id")).isNotBlank();
        assertThat(r.str("$.creditsUsed")).isEqualTo("1.00");
        expectStatus(a.api().get("/api/v1/bookings/" + r.str("$.id")), 200);
        assertThat(creditBalance(t, a.id(), a.membershipId())).isEqualTo("9.00");
    }

    @Test
    @DisplayName("REQ-BK-003: a member passing another member's memberId answers 403 FORBIDDEN and nothing is booked")
    void memberCannotBookForAnotherMember() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        Booker victim = memberWithCredits(t, "10.00");
        expectError(bookFor(a.api(), victim.id(), room, TUE + "T10:00", TUE + "T11:00"), 403, "FORBIDDEN");
        assertThat(creditBalance(t, victim.id(), victim.membershipId())).isEqualTo("10.00");
        assertThat(creditBalance(t, a.id(), a.membershipId())).isEqualTo("10.00");
        expectStatus(book(victim.api(), room, TUE + "T10:00", TUE + "T11:00"), 201);
    }

    @Test
    @DisplayName("REQ-BK-003: STAFF books for a member with memberId; the member's credits are used (201)")
    void staffBooksForMember() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "2.00");
        Booker a = memberWithCredits(t, "10.00");
        World.Staff s = world.staff(t);
        Api.Res r = bookFor(s.api, a.id(), room, TUE + "T10:00", TUE + "T11:00");
        expectStatus(r, 201);
        assertThat(r.str("$.creditsUsed")).isEqualTo("2.00");
        assertThat(chargeMinor(r)).isZero();
        assertThat(creditBalance(t, a.id(), a.membershipId())).isEqualTo("8.00");
        expectStatus(a.api().get("/api/v1/bookings/" + r.str("$.id")), 200);
    }

    @Test
    @DisplayName("REQ-BK-003: ADMIN books for a member with memberId (201)")
    void adminBooksForMember() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        expectStatus(bookFor(t.admin, a.id(), room, TUE + "T10:00", TUE + "T11:00"), 201);
    }

    @Test
    @DisplayName("REQ-BK-003: STAFF booking without memberId answers 422 VALIDATION_FAILED naming memberId")
    void staffMustNameMember() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        World.Staff s = world.staff(t);
        expectValidationFailed(book(s.api, room, TUE + "T10:00", TUE + "T11:00"), "memberId");
    }

    @Test
    @DisplayName("REQ-BK-003: STAFF booking for a member of another tenant answers 404 NOT_FOUND")
    void staffCannotBookForOtherTenantMember() {
        World.Tenant t = world.tenant();
        World.Tenant other = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker foreign = memberWithCredits(other, "10.00");
        World.Staff s = world.staff(t);
        expectError(bookFor(s.api, foreign.id(), room, TUE + "T10:00", TUE + "T11:00"), 404, "NOT_FOUND");
    }

    @Test
    @DisplayName("REQ-BK-003: a member booking a resource of another tenant answers 404 NOT_FOUND")
    void memberCannotBookOtherTenantResource() {
        World.Tenant t = world.tenant();
        World.Tenant other = world.tenant();
        String foreignRoom = world.room(other, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        expectError(book(a.api(), foreignRoom, TUE + "T10:00", TUE + "T11:00"), 404, "NOT_FOUND");
    }

    @Test
    @DisplayName("REQ-BK-003: staff of another tenant booking this tenant's resource for its own member answers 404 NOT_FOUND")
    void otherTenantStaffCannotUseResource() {
        World.Tenant t = world.tenant();
        World.Tenant other = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker foreignMember = memberWithCredits(other, "10.00");
        expectError(bookFor(other.admin, foreignMember.id(), room, TUE + "T10:00", TUE + "T11:00"), 404, "NOT_FOUND");
    }

    @Test
    @DisplayName("REQ-BK-003: GET of a booking of another tenant answers 404 NOT_FOUND")
    void otherTenantCannotReadBooking() {
        World.Tenant t = world.tenant();
        World.Tenant other = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        Booker a = memberWithCredits(t, "10.00");
        String id = booked(a.api(), room, TUE + "T10:00", TUE + "T11:00");
        Booker foreignMember = memberWithCredits(other, "10.00");
        expectError(other.admin.get("/api/v1/bookings/" + id), 404, "NOT_FOUND");
        expectError(foreignMember.api().get("/api/v1/bookings/" + id), 404, "NOT_FOUND");
    }

    @Test
    @DisplayName("REQ-BK-003: an unknown resourceId answers 404 NOT_FOUND")
    void unknownResource() {
        World.Tenant t = world.tenant();
        Booker a = memberWithCredits(t, "10.00");
        expectError(book(a.api(), "00000000-0000-0000-0000-000000000000", TUE + "T10:00", TUE + "T11:00"), 404, "NOT_FOUND");
    }

    @Test
    @DisplayName("REQ-BK-003: a booking without resourceId answers 422 VALIDATION_FAILED naming resourceId")
    void missingResourceId() {
        World.Tenant t = world.tenant();
        Booker a = memberWithCredits(t, "10.00");
        expectValidationFailed(a.api().post("/api/v1/bookings", Map.of("start", TUE + "T10:00", "end", TUE + "T11:00")), "resourceId");
    }

    @Test
    @DisplayName("REQ-BK-003: a booking without a session answers 401 UNAUTHENTICATED")
    void anonymousCannotBook() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "1.00");
        expectError(book(anonymous(), room, TUE + "T10:00", TUE + "T11:00"), 401, "UNAUTHENTICATED");
    }
}
