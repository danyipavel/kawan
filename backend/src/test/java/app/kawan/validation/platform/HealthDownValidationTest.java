package app.kawan.validation.platform;

import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.IntegrationTest;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.datasource.DelegatingDataSource;

/**
 * REQ-PLT-005 Health and readiness with an unreachable database.
 *
 * <p>Closest black-box test: the embedded PostgreSQL is shared by all test classes and cannot be stopped, so this
 * class runs in its own application context in which the application's DataSource is wrapped by a switch that
 * makes every new connection fail like an unreachable server. Nothing of the production code is replaced. The
 * nested {@code @TestConfiguration} is picked up by Spring Boot in addition to the application configuration.
 */
class HealthDownValidationTest extends IntegrationTest {

    static final AtomicBoolean DOWN = new AtomicBoolean();

    @TestConfiguration(proxyBeanMethods = false)
    static class OutageConfig {
        @Bean
        static BeanPostProcessor databaseOutageSwitch() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) {
                    return bean instanceof DataSource ds && !(bean instanceof SwitchableDataSource) ? new SwitchableDataSource(ds) : bean;
                }
            };
        }
    }

    static final class SwitchableDataSource extends DelegatingDataSource {
        SwitchableDataSource(DataSource target) { super(target); }

        @Override
        public Connection getConnection() throws SQLException {
            if (DOWN.get()) throw new SQLTransientConnectionException("simulated outage: database unreachable", "08001");
            return super.getConnection();
        }

        @Override
        public Connection getConnection(String username, String password) throws SQLException {
            if (DOWN.get()) throw new SQLTransientConnectionException("simulated outage: database unreachable", "08001");
            return super.getConnection(username, password);
        }
    }

    @AfterEach
    void restore() { DOWN.set(false); }

    @Test
    @DisplayName("REQ-PLT-005: with an unreachable database GET /actuator/health/readiness answers 503 with status DOWN")
    void readinessDown() {
        assertThat(anonymous().get("/actuator/health/readiness").status()).isEqualTo(200);

        DOWN.set(true);
        Api.Res res = anonymous().get("/actuator/health/readiness");

        assertThat(res.status()).isEqualTo(503);
        assertThat(res.str("$.status")).isEqualTo("DOWN");
    }

    @Test
    @DisplayName("REQ-PLT-005: readiness returns to 200 UP when the database is reachable again")
    void readinessRecovers() {
        DOWN.set(true);
        assertThat(anonymous().get("/actuator/health/readiness").status()).isEqualTo(503);

        DOWN.set(false);
        Api.Res res = anonymous().get("/actuator/health/readiness");

        assertThat(res.status()).isEqualTo(200);
        assertThat(res.str("$.status")).isEqualTo("UP");
    }
}
