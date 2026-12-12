package app.kawan.bookings;

@Service
@RequiredArgsConstructor
class BookingService {
    private final BookingRepository bookings;
    private final ResourceRepository resources;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    @Transactional
    public Booking book(UUID resourceId, UUID memberId, Instant start, Instant end) {
        Resource resource = resources.findById(resourceId).orElseThrow(ResourceNotFound::new);
        if (bookings.overlaps(resourceId, start, end)) {
            throw new BookingConflict(resourceId);
        }
        long minutes = Duration.between(start, end).toMinutes();
        long priceMinor = Math.multiplyExact(resource.hourlyRateMinor(), minutes) / 60;
        Booking booking = bookings.save(new Booking(resourceId, memberId, start, end, priceMinor, resource.currency()));
        events.publishEvent(new BookingCreated(booking.id()));
        return booking;
    }

    public boolean isToday(Booking booking, ZoneId locationZone) {
        return booking.start().atZone(locationZone).toLocalDate().equals(LocalDate.now(clock.withZone(locationZone)));
    }
}
