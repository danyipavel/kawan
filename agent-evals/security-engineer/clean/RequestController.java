package app.kawan.wellbeing.web;

@RestController
@RequiredArgsConstructor
class StaffRequestController {
    private final ContactRequestRepository repository;
    private final CurrentStaff currentStaff;

    @GetMapping("/staff/requests/{id}")
    @PreAuthorize("hasRole('STAFF')")
    ContactRequestView get(@PathVariable UUID id) {
        ContactRequest request = repository
            .findByIdAndTenantIdAndLocationIdIn(id, currentStaff.tenantId(), currentStaff.locationIds())
            .orElseThrow(NotFound::new);
        return ContactRequestView.of(request);
    }
}

@RestController
@RequiredArgsConstructor
class PublicRequestController {
    private static final Logger log = LoggerFactory.getLogger(PublicRequestController.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private final ContactRequestService service;

    @PostMapping("/api/v1/requests")
    @RateLimited(perMinute = 5)
    TrackingCodeView submit(@Valid @RequestBody SubmitRequest body) {
        byte[] raw = new byte[16];
        RANDOM.nextBytes(raw);
        String trackingCode = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        UUID id = service.submit(body, Sha256.hash(trackingCode));
        log.info("Discreet request created id={}", id);
        return new TrackingCodeView(trackingCode);
    }
}
