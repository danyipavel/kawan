package app.kawan.support;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import org.junit.jupiter.api.BeforeEach;
import app.kawan.shared.state.ResettableState;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Base class for validation tests. Real PostgreSQL 17 (embedded binaries, no Docker needed), real Flyway
 * migrations, the full Spring context, a movable clock and a recording mailer. Tests isolate themselves by
 * creating their own tenant; the database is not truncated between tests.
 */
@SpringBootTest(properties = {
    "kawan.bootstrap.admin-email=" + World.PLATFORM_ADMIN_EMAIL,
    "kawan.bootstrap.admin-password=" + World.PASSWORD,
    "kawan.crypto.kek=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
    "kawan.hmac-secret=test-hmac-secret-0123456789abcdef",
    "kawan.base-url=https://kawan.test"
})
@AutoConfigureMockMvc
@Import(TestSupportConfig.class)
public abstract class IntegrationTest {
    static final EmbeddedPostgres PG;
    static {
        try { PG = EmbeddedPostgres.builder().start(); } catch (IOException e) { throw new IllegalStateException(e); }
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> PG.getJdbcUrl("postgres", "postgres"));
        r.add("spring.datasource.username", () -> "postgres");
        r.add("spring.datasource.password", () -> "");
    }

    @Autowired protected MockMvc mvc;
    @Autowired protected MutableClock clock;
    @Autowired protected RecordingMailer mail;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired private ApplicationContext resettableStateContext;
    protected World world;

    @BeforeEach
    void resetWorld() {
        clock.reset();
        resettableStateContext.getBeansOfType(ResettableState.class).values().forEach(ResettableState::reset);
        mail.clear();
        world = new World(mvc, clock, mail);
    }

    protected Api anonymous() { return new Api(mvc); }
}
