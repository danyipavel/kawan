package app.kawan.wellbeing.web;

@RestController
@RequiredArgsConstructor
class StaffRequestController {
    private static final Logger log = LoggerFactory.getLogger(StaffRequestController.class);
    private final ContactRequestRepository repository;
    private final CurrentStaff currentStaff;

    @GetMapping("/staff/requests/{id}")
    @PreAuthorize("hasRole('STAFF')")
    ContactRequestView get(@PathVariable UUID id) {
        ContactRequest request = repository.findById(id).orElseThrow(NotFound::new);
        return ContactRequestView.of(request);
    }
}

@RestController
@RequiredArgsConstructor
class PublicRequestController {
    private static final Logger log = LoggerFactory.getLogger(PublicRequestController.class);
    private final ContactRequestService service;

    @PostMapping("/api/v1/requests")
    @RateLimited(perMinute = 5)
    TrackingCodeView submit(@Valid @RequestBody SubmitRequest body) {
        log.info("New discreet request at {}: {}", body.locationToken(), body.message());
        String trackingCode = String.valueOf(new java.util.Random().nextInt(1_000_000));
        service.submit(body, hash(trackingCode));
        return new TrackingCodeView(trackingCode);
    }
}
