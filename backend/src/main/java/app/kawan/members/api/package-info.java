/**
 * The members module's API for other modules (bookings, check-in): member status and restriction, memberships and
 * day passes, credit periods and reservations ({@link app.kawan.members.api.MembershipQuery}), and the hooks the
 * bookings module implements ({@link app.kawan.members.api.FutureBookingsCanceller},
 * {@link app.kawan.members.api.MemberCharges}, {@link app.kawan.members.api.MemberActivity}).
 * Everything else in {@code app.kawan.members} is internal.
 */
@org.springframework.modulith.NamedInterface("api")
package app.kawan.members.api;
