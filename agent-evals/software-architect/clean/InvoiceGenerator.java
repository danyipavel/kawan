package app.kawan.billing;

import app.kawan.bookings.BookingQueries;

@Service
@RequiredArgsConstructor
class InvoiceGenerator {
    private final BookingQueries bookingQueries;
    private final InvoiceRepository invoices;

    @Transactional
    Invoice monthly(UUID tenantId, UUID memberId, YearMonth month) {
        var lines = bookingQueries.billedFor(tenantId, memberId, month);
        return invoices.save(Invoice.from(tenantId, memberId, lines));
    }
}
