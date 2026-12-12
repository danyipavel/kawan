/**
 * Bookings and check-in (wave1.md sections 5 and 6, REQ-BK-001..005, REQ-CI-001..003, check-in retention of
 * REQ-MB-006): bookable resources, bookings with database-enforced double-booking prevention, credits first then
 * charge (via the members module's {@link app.kawan.members.api.MembershipQuery}), cancellation and refunds,
 * check-in by QR token and the presence list. Implements the members module's hooks
 * ({@link app.kawan.members.api.FutureBookingsCanceller}, {@link app.kawan.members.api.MemberCharges},
 * {@link app.kawan.members.api.MemberActivity}).
 */
package app.kawan.bookings;
