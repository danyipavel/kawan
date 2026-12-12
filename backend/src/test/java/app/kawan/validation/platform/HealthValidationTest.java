package app.kawan.validation.platform;

import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.IntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** REQ-PLT-005 Health and readiness (reachable database). The outage case is in {@link HealthDownValidationTest}. */
class HealthValidationTest extends IntegrationTest {

    @Test
    @DisplayName("REQ-PLT-005: with a reachable database GET /actuator/health/readiness answers 200 with status UP, without a session")
    void readinessUp() {
        Api.Res res = anonymous().get("/actuator/health/readiness");

        assertThat(res.status()).isEqualTo(200);
        assertThat(res.str("$.status")).isEqualTo("UP");
    }
}
