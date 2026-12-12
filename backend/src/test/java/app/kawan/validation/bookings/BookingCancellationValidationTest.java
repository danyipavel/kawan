package app.kawan.validation.bookings;

import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.World;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * REQ-BK-005 Cancel booking, including the 13.3 rule that refunds return credits to the period of the booking.
 *
 * <p>Standard setup: room at 100,000 IDR and 2 credits per hour, member with 1.00 credit; a 1-hour booking
 * therefore uses 1.00 credit and charges 50,000 IDR. The booking starts Tuesday 2026-12-15 10:15, so at
 * Monday 10:14 it starts in 24 h 1 min (more than 24 h) and at Monday 10:15 in exactly 24 h (24 h or less).
 */
class BookingCancellationValidationTest extends BookingValidationBase {

    private static final String START = TUE + "T10:15";
    private static final String END = TUE + "T11:15";

    private record Fixture(World.Tenant t, String room, Booker booker, String bookingId) {}

    private Fixture bookedWithCreditAndCharge() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "2.00");
        Booker b = memberWithCredits(t, "1.00");
        Api.Res r = book(b.api(), room, START, END);
        expectStatus(r, 201);
        assertThat(r.str("$.creditsUsed")).isEqualTo("1.00");
        assertThat(chargeMinor(r)).isEqualTo(50_000);
        assertThat(creditBalance(t, b.id(), b.membershipId())).isEqualTo("0.00");
        return new Fixture(t, room, b, r.str("$.id"));
    }

    private void expectCancelled(Api.Res r, String creditsReturned, long chargeMinor) {
        expectStatus(r, 200);
        assertThat(r.str("$.status")).as("status, body %s", r.body()).isEqualTo("CANCELLED");
        assertThat(r.str("$.creditsReturned")).as("creditsReturned, body %s", r.body()).isEqualTo(creditsReturned);
        assertThat(chargeMinor(r)).as("chargeMinor, body %s", r.body()).isEqualTo(chargeMinor);
    }

    private void expectBookingStatus(Api api, String bookingId, String status) {
        Api.Res r = api.get("/api/v1/bookings/" + bookingId);
        expectStatus(r, 200);
        assertThat(r.str("$.status")).as("booking status, body %s", r.body()).isEqualTo(status);
    }

    // ---------- more than 24 hours before start ----------

    @Test
    @DisplayName("REQ-BK-005: member cancels 24 h 1 min before start: CANCELLED, credits returned in full, charge removed")
    void memberCancelsMoreThan24hBefore() {
        Fixture f = bookedWithCreditAndCharge();
        setLocalNow(MON + "T10:14");
        expectCancelled(cancel(f.booker().api(), f.bookingId()), "1.00", 0);
        assertThat(creditBalance(f.t(), f.booker().id(), f.booker().membershipId())).isEqualTo("1.00");
        expectBookingStatus(f.booker().api(), f.bookingId(), "CANCELLED");
    }

    @Test
    @DisplayName("REQ-BK-005: staff cancels 24 h 1 min before start: CANCELLED, credits returned in full, charge removed")
    void staffCancelsMoreThan24hBefore() {
        Fixture f = bookedWithCreditAndCharge();
        World.Staff s = world.staff(f.t());
        setLocalNow(MON + "T10:14");
        expectCancelled(cancel(s.api, f.bookingId()), "1.00", 0);
        assertThat(creditBalance(f.t(), f.booker().id(), f.booker().membershipId())).isEqualTo("1.00");
    }

    @Test
    @DisplayName("REQ-BK-005: returned credits can be used again – after a full refund the member books 1 h again using 1.00 credit")
    void returnedCreditsAreUsable() {
        Fixture f = bookedWithCreditAndCharge();
        setLocalNow(MON + "T10:14");
        expectCancelled(cancel(f.booker().api(), f.bookingId()), "1.00", 0);
        Api.Res again = book(f.booker().api(), f.room(), WED + "T10:00", WED + "T11:00");
        expectStatus(again, 201);
        assertThat(again.str("$.creditsUsed")).isEqualTo("1.00");
        assertThat(chargeMinor(again)).isEqualTo(50_000);
    }

    // ---------- 24 hours or less before start ----------

    @Test
    @DisplayName("REQ-BK-005: member cancels exactly 24 h before start: CANCELLED, credits and charge stay")
    void memberCancelsExactly24hBefore() {
        Fixture f = bookedWithCreditAndCharge();
        setLocalNow(MON + "T10:15");
        expectCancelled(cancel(f.booker().api(), f.bookingId()), "0.00", 50_000);
        assertThat(creditBalance(f.t(), f.booker().id(), f.booker().membershipId())).isEqualTo("0.00");
        expectBookingStatus(f.booker().api(), f.bookingId(), "CANCELLED");
    }

    @Test
    @DisplayName("REQ-BK-005: member cancels 1 min before start: CANCELLED, credits and charge stay")
    void memberCancelsOneMinuteBeforeStart() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "2.00");
        Booker b = memberWithCredits(t, "1.00");
        String id = booked(b.api(), room, MON + "T10:15", MON + "T11:15");
        setLocalNow(MON + "T10:14");
        expectCancelled(cancel(b.api(), id), "0.00", 50_000);
        assertThat(creditBalance(t, b.id(), b.membershipId())).isEqualTo("0.00");
    }

    @Test
    @DisplayName("REQ-BK-005: member sending refund=true 24 h or less before start gets no refund (credits and charge stay)")
    void memberCannotForceRefund() {
        Fixture f = bookedWithCreditAndCharge();
        setLocalNow(MON + "T10:15");
        expectCancelled(cancel(f.booker().api(), f.bookingId(), true), "0.00", 50_000);
        assertThat(creditBalance(f.t(), f.booker().id(), f.booker().membershipId())).isEqualTo("0.00");
    }

    @Test
    @DisplayName("REQ-BK-005: staff cancels with refund=true exactly 24 h before start: credits returned, charge removed")
    void staffRefundWithin24h() {
        Fixture f = bookedWithCreditAndCharge();
        World.Staff s = world.staff(f.t());
        setLocalNow(MON + "T10:15");
        expectCancelled(cancel(s.api, f.bookingId(), true), "1.00", 0);
        assertThat(creditBalance(f.t(), f.booker().id(), f.booker().membershipId())).isEqualTo("1.00");
        expectBookingStatus(s.api, f.bookingId(), "CANCELLED");
    }

    @Test
    @DisplayName("REQ-BK-005: staff cancels without refund 24 h or less before start: CANCELLED, credits and charge stay")
    void staffCancelWithoutRefundWithin24h() {
        Fixture f = bookedWithCreditAndCharge();
        World.Staff s = world.staff(f.t());
        setLocalNow(MON + "T10:15");
        expectCancelled(cancel(s.api, f.bookingId(), false), "0.00", 50_000);
        assertThat(creditBalance(f.t(), f.booker().id(), f.booker().membershipId())).isEqualTo("0.00");
    }

    // ---------- started or ended ----------

    @Test
    @DisplayName("REQ-BK-005: member cancels a booking at its start time answers 409 CANCELLATION_NOT_ALLOWED and it stays booked")
    void cancelAtStartRefused() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "2.00");
        Booker b = memberWithCredits(t, "1.00");
        Booker other = memberWithCredits(t, "1.00");
        String id = booked(b.api(), room, MON + "T10:15", MON + "T11:15");
        setLocalNow(MON + "T10:15");
        expectError(cancel(b.api(), id), 409, "CANCELLATION_NOT_ALLOWED");
        Api.Res after = b.api().get("/api/v1/bookings/" + id);
        expectStatus(after, 200);
        assertThat(after.str("$.status")).isNotEqualTo("CANCELLED");
        expectError(book(other.api(), room, MON + "T10:45", MON + "T11:30"), 409, "BOOKING_CONFLICT");
    }

    @Test
    @DisplayName("REQ-BK-005: staff cancelling a started booking with refund=true answers 409 CANCELLATION_NOT_ALLOWED")
    void staffCancelStartedRefused() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "2.00");
        Booker b = memberWithCredits(t, "1.00");
        World.Staff s = world.staff(t);
        String id = booked(b.api(), room, MON + "T10:15", MON + "T11:15");
        setLocalNow(MON + "T10:20");
        expectError(cancel(s.api, id, true), 409, "CANCELLATION_NOT_ALLOWED");
        assertThat(creditBalance(t, b.id(), b.membershipId())).isEqualTo("0.00");
    }

    @Test
    @DisplayName("REQ-BK-005: cancelling a booking that has ended answers 409 CANCELLATION_NOT_ALLOWED for member and staff")
    void cancelEndedRefused() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "2.00");
        Booker b = memberWithCredits(t, "1.00");
        String id = booked(b.api(), room, MON + "T10:30", MON + "T11:00");
        setLocalNow(MON + "T12:00");
        relogin(b.member());
        reloginAdmin(t);
        expectError(cancel(b.api(), id), 409, "CANCELLATION_NOT_ALLOWED");
        expectError(cancel(t.admin, id, true), 409, "CANCELLATION_NOT_ALLOWED");
    }

    // ---------- 13.3: refunds return credits to the period of the booking ----------

    @Test
    @DisplayName("REQ-BK-005: refunding a next-period booking returns its credits to that period, not to the current balance")
    void refundGoesToBookingPeriod() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "2.00");
        Booker b = memberWithCredits(t, "2.00");
        String future = booked(b.api(), room, "2027-01-14T10:00", "2027-01-14T11:00"); // next period
        assertThat(creditBalance(t, b.id(), b.membershipId())).isEqualTo("2.00");
        expectCancelled(cancel(b.api(), future), "2.00", 0);
        // the current period balance is not inflated
        assertThat(creditBalance(t, b.id(), b.membershipId())).isEqualTo("2.00");
        Api.Res current1 = book(b.api(), room, TUE + "T10:00", TUE + "T11:00");
        expectStatus(current1, 201);
        assertThat(current1.str("$.creditsUsed")).isEqualTo("2.00");
        Api.Res current2 = book(b.api(), room, TUE + "T11:00", TUE + "T12:00");
        expectStatus(current2, 201);
        assertThat(current2.str("$.creditsUsed")).isEqualTo("0.00");
        assertThat(chargeMinor(current2)).isEqualTo(100_000);
        // the next period has its 2.00 credits available again
        Api.Res nextAgain = book(b.api(), room, "2027-01-15T10:00", "2027-01-15T11:00");
        expectStatus(nextAgain, 201);
        assertThat(nextAgain.str("$.creditsUsed")).isEqualTo("2.00");
        assertThat(chargeMinor(nextAgain)).isZero();
    }

    @Test
    @DisplayName("REQ-BK-005: refunding a current-period booking restores the current balance")
    void refundCurrentPeriod() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "2.00");
        Booker b = memberWithCredits(t, "3.00");
        String id = booked(b.api(), room, WED + "T10:00", WED + "T11:00");
        assertThat(creditBalance(t, b.id(), b.membershipId())).isEqualTo("1.00");
        expectCancelled(cancel(b.api(), id), "2.00", 0);
        assertThat(creditBalance(t, b.id(), b.membershipId())).isEqualTo("3.00");
    }

    // ---------- permissions ----------

    @Test
    @DisplayName("REQ-BK-005: a member cancelling another member's booking answers 403 FORBIDDEN and the booking stays")
    void memberCannotCancelOthersBooking() {
        Fixture f = bookedWithCreditAndCharge();
        Booker intruder = memberWithCredits(f.t(), "1.00");
        expectError(cancel(intruder.api(), f.bookingId()), 403, "FORBIDDEN");
        Api.Res after = f.booker().api().get("/api/v1/bookings/" + f.bookingId());
        expectStatus(after, 200);
        assertThat(after.str("$.status")).isNotEqualTo("CANCELLED");
        assertThat(creditBalance(f.t(), f.booker().id(), f.booker().membershipId())).isEqualTo("0.00");
    }

    @Test
    @DisplayName("REQ-BK-005: staff of another tenant cancelling a booking answers 404 NOT_FOUND")
    void otherTenantCannotCancel() {
        Fixture f = bookedWithCreditAndCharge();
        World.Tenant other = world.tenant();
        expectError(cancel(other.admin, f.bookingId(), true), 404, "NOT_FOUND");
        assertThat(creditBalance(f.t(), f.booker().id(), f.booker().membershipId())).isEqualTo("0.00");
    }

    @Test
    @DisplayName("REQ-BK-005: cancelling without a session answers 401 UNAUTHENTICATED")
    void anonymousCannotCancel() {
        Fixture f = bookedWithCreditAndCharge();
        expectError(cancel(anonymous(), f.bookingId()), 401, "UNAUTHENTICATED");
    }
}
