package app.kawan.members.api;

import java.time.LocalDate;

/**
 * Period of a plan. Period arithmetic follows the PL-003 clamp rule: the n-th period after {@code start} begins on
 * {@code start + n periods}, computed from {@code start} every time (so the clamp is not cumulative: 31 Jan + 1 month
 * = 28 Feb, 31 Jan + 2 months = 31 Mar).
 */
public enum PlanPeriod {
    MONTH, WEEK, DAY;

    /** {@code periodStart(start, n)} of wave1.md 13.3. */
    public LocalDate periodStart(LocalDate start, long n) {
        return switch (this) {
            case MONTH -> start.plusMonths(n);
            case WEEK -> start.plusWeeks(n);
            case DAY -> start.plusDays(n);
        };
    }

    /** Index of the period containing {@code date} (0 for the first period; dates before {@code start} give 0). */
    public long periodIndex(LocalDate start, LocalDate date) {
        if (!date.isAfter(start)) return 0;
        long n = switch (this) {
            case MONTH -> java.time.temporal.ChronoUnit.MONTHS.between(start, date);
            case WEEK -> java.time.temporal.ChronoUnit.WEEKS.between(start, date);
            case DAY -> java.time.temporal.ChronoUnit.DAYS.between(start, date);
        };
        // ChronoUnit.MONTHS does not apply the clamp rule; adjust to the largest n with periodStart(start, n) <= date.
        while (n > 0 && periodStart(start, n).isAfter(date)) n--;
        while (!periodStart(start, n + 1).isAfter(date)) n++;
        return n;
    }

    /** Start of the period containing {@code date}. */
    public LocalDate currentPeriodStart(LocalDate start, LocalDate date) {
        return periodStart(start, periodIndex(start, date));
    }

    /** Completed whole months between {@code from} and {@code to} with the clamp rule (CI-003); 0 if {@code to} is before. */
    public static long completedMonths(LocalDate from, LocalDate to) {
        return MONTH.periodIndex(from, to);
    }
}
