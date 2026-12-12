@SpringBootTest
@Testcontainers
class EscalationTest {

    @Container @ServiceConnection
    static PostgreSQLContainer<?> db = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired ContactRequestService service;
    @Autowired EscalationJob job;
    @Autowired MutableClock clock;

    @Test // REQ-WB-004 unclaimed request escalates to admin after the deadline
    void escalatesUnclaimedRequest() {
        UUID id = service.submit(sampleRequest());
        clock.advance(Duration.ofHours(24).plusMinutes(1));
        job.run();
        assertThat(service.get(id).status()).isEqualTo(Status.ESCALATED);
    }

    @Test // REQ-WB-004 not escalated before the deadline
    void doesNotEscalateBeforeDeadline() {
        UUID id = service.submit(sampleRequest());
        clock.advance(Duration.ofHours(23));
        job.run();
        assertThat(service.get(id).status()).isEqualTo(Status.OPEN);
    }

    @Test // REQ-WB-005 staff from another tenant cannot see the request
    void otherTenantCannotRead() {
        UUID id = service.submit(sampleRequest());
        assertThatThrownBy(() -> asStaffOf(OTHER_TENANT, () -> service.get(id)))
            .isInstanceOf(AccessDenied.class);
    }
}
