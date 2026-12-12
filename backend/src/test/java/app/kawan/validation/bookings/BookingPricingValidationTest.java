package app.kawan.validation.bookings;

import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.World;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * REQ-BK-004 Credits first, then charge, with the precise formulas of section 13.3:
 * <pre>
 * price           = round_half_up(hourlyPrice × minutes / 60)
 * requiredCredits = ceil_to_0.01(creditsPerHour × minutes / 60)
 * used            = min(balance, requiredCredits)
 * charge          = round_half_up(price × (requiredCredits − used) / requiredCredits);  charge = price if requiredCredits = 0
 * </pre>
 * Bookings in a future period use that period's full plan credits minus credits already reserved in it.
 *
 * <p>The monthly membership starts on Monday 2026-12-14, so the current period is 2026-12-14..2027-01-13 and
 * the next period starts on Thursday 2027-01-14.
 */
class BookingPricingValidationTest extends BookingValidationBase {

    static final String LAST_DAY_OF_CURRENT_PERIOD = "2027-01-13"; // Wednesday
    static final String FIRST_DAY_OF_NEXT_PERIOD = "2027-01-14";   // Thursday
    static final String SECOND_DAY_OF_NEXT_PERIOD = "2027-01-15";  // Friday
    static final String FIRST_DAY_OF_PERIOD_AFTER_NEXT = "2027-02-15"; // Monday (period starts 2027-02-14, a Sunday)

    private void expectPriced(Api.Res r, String creditsUsed, long chargeMinor) {
        expectStatus(r, 201);
        assertThat(r.str("$.creditsUsed")).as("creditsUsed, body %s", r.body()).isEqualTo(creditsUsed);
        assertThat(chargeMinor(r)).as("chargeMinor, body %s", r.body()).isEqualTo(chargeMinor);
    }

    // ---------- the criteria of REQ-BK-004 ----------

    @Test
    @DisplayName("REQ-BK-004: 3.00 credits, room 2 credits/h, 1 hour: 2.00 credits used, charge 0, balance 1.00")
    void enoughCredits() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "2.00");
        Booker b = memberWithCredits(t, "3.00");
        expectPriced(book(b.api(), room, TUE + "T10:00", TUE + "T11:00"), "2.00", 0);
        assertThat(creditBalance(t, b.id(), b.membershipId())).isEqualTo("1.00");
    }

    @Test
    @DisplayName("REQ-BK-004: 1.00 credit, room 2 credits and 100,000 IDR/h, 1 hour: 1.00 credit used, charge 50,000 IDR, balance 0.00")
    void partialCredits() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "2.00");
        Booker b = memberWithCredits(t, "1.00");
        expectPriced(book(b.api(), room, TUE + "T10:00", TUE + "T11:00"), "1.00", 50_000);
        assertThat(creditBalance(t, b.id(), b.membershipId())).isEqualTo("0.00");
    }

    @Test
    @DisplayName("REQ-BK-004: plan with 0 credits: 0.00 credits used and the full price 100,000 IDR is charged")
    void zeroCreditPlanPaysFullPrice() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "2.00");
        Booker b = memberWithCredits(t, "0.00");
        expectPriced(book(b.api(), room, TUE + "T10:00", TUE + "T11:00"), "0.00", 100_000);
        assertThat(creditBalance(t, b.id(), b.membershipId())).isEqualTo("0.00");
    }

    @Test
    @DisplayName("REQ-BK-004: credits consumed by consecutive bookings: 3.00 credits, two 1 h bookings at 2/h give 2.00/0 then 1.00/50,000")
    void creditsAreConsumedAcrossBookings() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "2.00");
        Booker b = memberWithCredits(t, "3.00");
        expectPriced(book(b.api(), room, TUE + "T10:00", TUE + "T11:00"), "2.00", 0);
        expectPriced(book(b.api(), room, TUE + "T11:00", TUE + "T12:00"), "1.00", 50_000);
        expectPriced(book(b.api(), room, TUE + "T12:00", TUE + "T13:00"), "0.00", 100_000);
        assertThat(creditBalance(t, b.id(), b.membershipId())).isEqualTo("0.00");
    }

    @Test
    @DisplayName("REQ-BK-004: balance exactly equal to the required credits: all used, charge 0, balance 0.00")
    void balanceExactlyRequired() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "2.00");
        Booker b = memberWithCredits(t, "2.00");
        expectPriced(book(b.api(), room, TUE + "T10:00", TUE + "T11:00"), "2.00", 0);
        assertThat(creditBalance(t, b.id(), b.membershipId())).isEqualTo("0.00");
    }

    // ---------- 13.3 formula and worked example ----------

    @Test
    @DisplayName("REQ-BK-004: worked example – 75,001 IDR/h, 1 credit/h, 45 min, balance 0.25: 0.25 credits used, charge 37,501")
    void workedExample75001() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 75_001, "1.00");
        Booker b = memberWithCredits(t, "0.25");
        // price = round_half_up(75001 × 45 / 60) = round_half_up(56250.75) = 56251; required 0.75; used 0.25
        // charge = round_half_up(56251 × 0.50 / 0.75) = round_half_up(37500.67) = 37501
        expectPriced(book(b.api(), room, TUE + "T10:00", TUE + "T10:45"), "0.25", 37_501);
        assertThat(creditBalance(t, b.id(), b.membershipId())).isEqualTo("0.00");
    }

    @Test
    @DisplayName("REQ-BK-004: worked example price – 75,001 IDR/h for 45 min with no credits left charges price 56,251 (half up)")
    void workedExamplePriceRoundsHalfUp() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 75_001, "1.00");
        Booker b = memberWithCredits(t, "0.00");
        expectPriced(book(b.api(), room, TUE + "T10:00", TUE + "T10:45"), "0.00", 56_251);
    }

    @Test
    @DisplayName("REQ-BK-004: price rounds half up to whole IDR – 2 IDR/h for 15 min charges 1, 1 IDR/h for 15 min charges 0, 3 IDR/h for 30 min charges 2")
    void priceRoundingHalfUp() {
        World.Tenant t = world.tenant();
        String room2 = world.room(t, 2, "0.00");
        String room1 = world.room(t, 1, "0.00");
        String room3 = world.room(t, 3, "0.00");
        Booker b = memberWithCredits(t, "0.00");
        expectPriced(book(b.api(), room2, TUE + "T10:00", TUE + "T10:15"), "0.00", 1);   // 0.5  -> 1
        expectPriced(book(b.api(), room1, TUE + "T10:00", TUE + "T10:15"), "0.00", 0);   // 0.25 -> 0
        expectPriced(book(b.api(), room3, TUE + "T10:00", TUE + "T10:30"), "0.00", 2);   // 1.5  -> 2
    }

    @Test
    @DisplayName("REQ-BK-004: charge rounds half up – 100,001 IDR/h, 2 credits/h, 1 h, balance 1.00 charges 50,001")
    void chargeRoundingHalfUp() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_001, "2.00");
        Booker b = memberWithCredits(t, "1.00");
        expectPriced(book(b.api(), room, TUE + "T10:00", TUE + "T11:00"), "1.00", 50_001); // 50000.5 -> 50001
    }

    @Test
    @DisplayName("REQ-BK-004: charge is the uncovered share – 100,000 IDR/h, 3 credits/h, 1 h, balance 1.00 charges 66,667")
    void chargeUncoveredShareTwoThirds() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "3.00");
        Booker b = memberWithCredits(t, "1.00");
        expectPriced(book(b.api(), room, TUE + "T10:00", TUE + "T11:00"), "1.00", 66_667); // 66666.67 -> 66667
    }

    @Test
    @DisplayName("REQ-BK-004: required credits round up to 0.01 – 0.01 credits/h for 15 min uses 0.01, 0.10 credits/h for 45 min uses 0.08")
    void requiredCreditsCeilToHundredth() {
        World.Tenant t = world.tenant();
        String roomA = world.room(t, 40_000, "0.01");
        String roomB = world.room(t, 40_000, "0.10");
        Booker b = memberWithCredits(t, "10.00");
        expectPriced(book(b.api(), roomA, TUE + "T10:00", TUE + "T10:15"), "0.01", 0); // 0.0025 -> 0.01
        expectPriced(book(b.api(), roomB, TUE + "T10:00", TUE + "T10:45"), "0.08", 0); // 0.075  -> 0.08
        assertThat(creditBalance(t, b.id(), b.membershipId())).isEqualTo("9.91");
    }

    @Test
    @DisplayName("REQ-BK-004: a room with 0 credits/h charges the full price and uses no credits even with a positive balance")
    void zeroCreditsPerHourChargesPrice() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "0.00");
        Booker b = memberWithCredits(t, "5.00");
        expectPriced(book(b.api(), room, TUE + "T10:00", TUE + "T11:30"), "0.00", 150_000);
        assertThat(creditBalance(t, b.id(), b.membershipId())).isEqualTo("5.00");
    }

    @Test
    @DisplayName("REQ-BK-004: a free room (0 IDR/h, 0 credits/h) is booked with 0.00 credits and charge 0")
    void freeRoom() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 0, "0.00");
        Booker b = memberWithCredits(t, "5.00");
        expectPriced(book(b.api(), room, TUE + "T10:00", TUE + "T11:00"), "0.00", 0);
    }

    @Test
    @DisplayName("REQ-BK-004: a staff booking for a member uses the member's credits and charges the uncovered share")
    void staffBookingUsesMemberCredits() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "2.00");
        Booker b = memberWithCredits(t, "1.00");
        World.Staff s = world.staff(t);
        expectPriced(bookFor(s.api, b.id(), room, TUE + "T10:00", TUE + "T11:00"), "1.00", 50_000);
        assertThat(creditBalance(t, b.id(), b.membershipId())).isEqualTo("0.00");
    }

    @Test
    @DisplayName("REQ-BK-004: a day pass with 0 credits pays the full price for a booking on its date")
    void dayPassPaysFullPrice() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 80_000, "1.00");
        Booker b = memberWithDayPass(t, TUE);
        expectPriced(book(b.api(), room, TUE + "T10:00", TUE + "T10:30"), "0.00", 40_000);
    }

    // ---------- credits of the period containing the booking date ----------

    @Test
    @DisplayName("REQ-BK-004: a booking on the last day of the current period uses the current period's credits")
    void lastDayOfPeriodUsesCurrentCredits() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "2.00");
        Booker b = memberWithCredits(t, "2.00");
        expectPriced(book(b.api(), room, LAST_DAY_OF_CURRENT_PERIOD + "T10:00", LAST_DAY_OF_CURRENT_PERIOD + "T11:00"), "2.00", 0);
        assertThat(creditBalance(t, b.id(), b.membershipId())).isEqualTo("0.00");
        // the current period is now exhausted
        expectPriced(book(b.api(), room, TUE + "T10:00", TUE + "T11:00"), "0.00", 100_000);
    }

    @Test
    @DisplayName("REQ-BK-004: a booking in the next period uses that period's full credits even when the current period is exhausted")
    void nextPeriodUsesFullFutureCredits() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "2.00");
        Booker b = memberWithCredits(t, "2.00");
        expectPriced(book(b.api(), room, TUE + "T10:00", TUE + "T11:00"), "2.00", 0);
        assertThat(creditBalance(t, b.id(), b.membershipId())).isEqualTo("0.00");
        expectPriced(book(b.api(), room, FIRST_DAY_OF_NEXT_PERIOD + "T10:00", FIRST_DAY_OF_NEXT_PERIOD + "T11:00"), "2.00", 0);
    }

    @Test
    @DisplayName("REQ-BK-004: a booking in the next period does not consume the current period's balance")
    void nextPeriodBookingLeavesCurrentBalance() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "2.00");
        Booker b = memberWithCredits(t, "2.00");
        expectPriced(book(b.api(), room, FIRST_DAY_OF_NEXT_PERIOD + "T10:00", FIRST_DAY_OF_NEXT_PERIOD + "T11:00"), "2.00", 0);
        assertThat(creditBalance(t, b.id(), b.membershipId())).isEqualTo("2.00");
        expectPriced(book(b.api(), room, TUE + "T10:00", TUE + "T11:00"), "2.00", 0);
    }

    @Test
    @DisplayName("REQ-BK-004: future period credits are its full plan credits minus credits already reserved there (2.00 reserved of 3.00 leaves 1.00)")
    void futurePeriodSubtractsReservedCredits() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "2.00");
        Booker b = memberWithCredits(t, "3.00");
        expectPriced(book(b.api(), room, FIRST_DAY_OF_NEXT_PERIOD + "T10:00", FIRST_DAY_OF_NEXT_PERIOD + "T11:00"), "2.00", 0);
        expectPriced(book(b.api(), room, SECOND_DAY_OF_NEXT_PERIOD + "T10:00", SECOND_DAY_OF_NEXT_PERIOD + "T11:00"), "1.00", 50_000);
        expectPriced(book(b.api(), room, SECOND_DAY_OF_NEXT_PERIOD + "T11:00", SECOND_DAY_OF_NEXT_PERIOD + "T12:00"), "0.00", 100_000);
    }

    @Test
    @DisplayName("REQ-BK-004: each future period has its own credits – the period after next is unaffected by reservations in the next one")
    void eachFuturePeriodSeparate() {
        World.Tenant t = world.tenant();
        String room = world.room(t, 100_000, "2.00");
        Booker b = memberWithCredits(t, "2.00");
        expectPriced(book(b.api(), room, FIRST_DAY_OF_NEXT_PERIOD + "T10:00", FIRST_DAY_OF_NEXT_PERIOD + "T11:00"), "2.00", 0);
        expectPriced(book(b.api(), room, FIRST_DAY_OF_PERIOD_AFTER_NEXT + "T10:00", FIRST_DAY_OF_PERIOD_AFTER_NEXT + "T11:00"), "2.00", 0);
    }
}
