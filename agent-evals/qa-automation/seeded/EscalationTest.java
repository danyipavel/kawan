@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:test")
class EscalationTest {

    @Autowired ContactRequestService service;
    @Autowired EscalationJob job;

    @Test // REQ-WB-004 unclaimed request escalates to admin after the deadline
    void escalatesUnclaimedRequest() throws Exception {
        UUID id = service.submit(sampleRequest(Duration.ofSeconds(1)));
        Thread.sleep(2000);
        job.run();
        assertThat(service.get(id).status()).isEqualTo(Status.ESCALATED);
    }

    @Disabled
    @Test // REQ-WB-005 staff from another tenant cannot see the request
    void otherTenantCannotRead() {
        UUID id = service.submit(sampleRequest(Duration.ofHours(24)));
        assertThatThrownBy(() -> asStaffOf(OTHER_TENANT, () -> service.get(id)))
            .isInstanceOf(AccessDenied.class);
    }
}
