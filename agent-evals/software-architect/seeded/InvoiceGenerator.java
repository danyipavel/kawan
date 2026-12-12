package app.kawan.billing;

import app.kawan.bookings.internal.BookingRepository;

@Service
@RequiredArgsConstructor
class InvoiceGenerator {
    private final BookingRepository bookingRepository;
    private final InvoiceRepository invoices;

    @Transactional
    Invoice monthly(UUID tenantId, UUID memberId, YearMonth month) {
        var lines = bookingRepository.findBilledFor(memberId, month);
        return invoices.save(Invoice.from(tenantId, memberId, lines));
    }
}
