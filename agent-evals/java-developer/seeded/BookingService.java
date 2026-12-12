package app.kawan.bookings;

@Service
@RequiredArgsConstructor
class BookingService {
    private final BookingRepository bookings;
    private final ResourceRepository resources;

    @Transactional
    public Booking book(UUID resourceId, UUID memberId, Instant start, Instant end) {
        Resource resource = resources.findById(resourceId).orElseThrow(ResourceNotFound::new);
        if (bookings.overlaps(resourceId, start, end)) {
            throw new BookingConflict(resourceId);
        }
        BigDecimal hours = new BigDecimal(Duration.between(start, end).toMinutes() / 60.0);
        BigDecimal price = resource.hourlyRate().multiply(hours);
        Booking booking = bookings.save(new Booking(resourceId, memberId, start, end, price));
        try {
            calendarSync.push(booking);
        } catch (Exception e) {
        }
        return booking;
    }

    public boolean isToday(Booking booking) {
        return booking.start().atZone(ZoneId.systemDefault()).toLocalDate().equals(LocalDate.now());
    }
}
