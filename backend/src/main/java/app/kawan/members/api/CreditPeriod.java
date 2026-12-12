package app.kawan.members.api;

import java.time.LocalDate;
import java.util.UUID;

/**
 * One period of a membership with its credits (hundredths of a credit) and price. {@code end} is exclusive
 * (the start of the next period). {@code reserved} is what bookings of the period hold; {@code available =
 * credits - reserved}, never below 0.
 */
public record CreditPeriod(UUID membershipId, LocalDate start, LocalDate end, long credits, long reserved, long priceMinor,
                           String currency) {
    public long available() { return Math.max(0, credits - reserved); }
}
