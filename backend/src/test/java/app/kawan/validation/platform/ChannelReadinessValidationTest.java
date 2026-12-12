package app.kawan.validation.platform;

import static app.kawan.validation.platform.PlatformChecks.assertError;
import static app.kawan.validation.platform.PlatformChecks.runScheduledJobs;
import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.IntegrationTest;
import app.kawan.support.World;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

/**
 * REQ-PLT-008 Wellbeing channel readiness, with the 13.2 rule: the channel needs an emergency number, at least one
 * active crisis line, at least one trained ADMIN and one trained STAFF or a second trained ADMIN; when readiness
 * lapses the channel switches to the disabled state automatically and the admins get an email.
 *
 * <p>Assumptions: the disabled page is served with 200 and contains the text "not available" in {@code en}; it
 * has no message field ({@code <textarea}). Training is valid through the day before the same date 12 months
 * later (13.3), so a training recorded with {@code trainedOn = today − 12 months + 1 day} lapses tomorrow.
 */
class ChannelReadinessValidationTest extends IntegrationTest {

    @Autowired ApplicationContext ctx;

    private static final String LINE_NAME = "Into The Light Indonesia";

    private void crisisLine(World.Tenant t, boolean active) {
        t.admin.post("/api/v1/admin/locations/" + t.locationId + "/crisis-lines", Map.of("name", LINE_NAME,
            "contact", "https://www.intothelightid.org", "languages", List.of("id", "en"), "hours", "24/7",
            "verifiedOn", "2026-12-01", "active", active)).expect(201);
    }

    private Api.Res enable(World.Tenant t) {
        return t.admin.post("/api/v1/admin/locations/" + t.locationId + "/wellbeing/enable");
    }

    private void trainOn(Api recorder, String userId, String trainedOn) {
        recorder.post("/api/v1/admin/users/" + userId + "/training", Map.of("trainedOn", trainedOn, "trainer", "Dr. Trainer",
            "quizPassed", true)).expect(201);
    }

    private static void assertDisabledPage(Api.Res page) {
        assertThat(page.status()).isEqualTo(200);
        assertThat(page.body()).containsIgnoringCase("not available").contains(LINE_NAME).doesNotContain("<textarea");
    }

    @Test
    @DisplayName("REQ-PLT-008: enabling with crisis line, trained ADMIN and trained STAFF succeeds (204) and the form is offered")
    void readyChannelEnables() {
        World.Tenant t = world.tenant();
        crisisLine(t, true);
        World.Staff admin2 = world.staff(t, "ADMIN", List.of(t.locationId));
        world.train(admin2.api, t.adminUserId);
        World.Staff staff = world.staff(t);
        world.train(t.admin, staff.userId);

        assertThat(enable(t).status()).isEqualTo(204);
        Api.Res page = anonymous().language("en").get("/r/" + t.discreetToken);
        assertThat(page.status()).isEqualTo(200);
        assertThat(page.body()).contains("<textarea");
    }

    @Test
    @DisplayName("REQ-PLT-008: enabling with crisis line and two trained ADMINs (no staff) succeeds (204)")
    void twoTrainedAdminsSuffice() {
        World.Tenant t = world.tenant();
        crisisLine(t, true);
        World.Staff admin2 = world.staff(t, "ADMIN", List.of(t.locationId));
        world.train(admin2.api, t.adminUserId);
        world.train(t.admin, admin2.userId);

        assertThat(enable(t).status()).isEqualTo(204);
    }

    @Test
    @DisplayName("REQ-PLT-008: enabling without any crisis line answers 409 CHANNEL_NOT_READY")
    void noCrisisLine() {
        World.Tenant t = world.tenant();
        World.Staff admin2 = world.staff(t, "ADMIN", List.of(t.locationId));
        world.train(admin2.api, t.adminUserId);
        world.train(t.admin, admin2.userId);

        assertError(enable(t), 409, "CHANNEL_NOT_READY");
    }

    @Test
    @DisplayName("REQ-PLT-008: enabling with only an inactive crisis line answers 409 CHANNEL_NOT_READY")
    void onlyInactiveCrisisLine() {
        World.Tenant t = world.tenant();
        crisisLine(t, false);
        World.Staff admin2 = world.staff(t, "ADMIN", List.of(t.locationId));
        world.train(admin2.api, t.adminUserId);
        world.train(t.admin, admin2.userId);

        assertError(enable(t), 409, "CHANNEL_NOT_READY");
    }

    @Test
    @DisplayName("REQ-PLT-008: enabling with nobody trained answers 409 CHANNEL_NOT_READY")
    void nobodyTrained() {
        World.Tenant t = world.tenant();
        crisisLine(t, true);
        world.staff(t);

        assertError(enable(t), 409, "CHANNEL_NOT_READY");
    }

    @Test
    @DisplayName("REQ-PLT-008: enabling with trained STAFF but no trained ADMIN answers 409 CHANNEL_NOT_READY")
    void noTrainedAdmin() {
        World.Tenant t = world.tenant();
        crisisLine(t, true);
        World.Staff staff = world.staff(t);
        world.train(t.admin, staff.userId);

        assertError(enable(t), 409, "CHANNEL_NOT_READY");
    }

    @Test
    @DisplayName("REQ-PLT-008: enabling with one trained ADMIN and no second trained person answers 409 CHANNEL_NOT_READY")
    void onlyOneTrainedAdmin() {
        World.Tenant t = world.tenant();
        crisisLine(t, true);
        World.Staff admin2 = world.staff(t, "ADMIN", List.of(t.locationId));
        world.train(admin2.api, t.adminUserId); // admin2 itself stays untrained
        world.staff(t); // untrained staff

        assertError(enable(t), 409, "CHANNEL_NOT_READY");
    }

    @Test
    @DisplayName("REQ-PLT-008: training recorded 12 months ago (expired today) does not count; enabling answers 409 CHANNEL_NOT_READY")
    void expiredTrainingDoesNotCount() {
        World.Tenant t = world.tenant();
        crisisLine(t, true);
        World.Staff admin2 = world.staff(t, "ADMIN", List.of(t.locationId));
        world.train(admin2.api, t.adminUserId);
        String expired = LocalDate.parse(world.today()).minusMonths(12).toString(); // last valid day was yesterday
        trainOn(t.admin, admin2.userId, expired);

        assertError(enable(t), 409, "CHANNEL_NOT_READY");
    }

    @Test
    @DisplayName("REQ-PLT-008: training recorded 12 months minus 1 day ago still counts (last valid day is today); enabling succeeds")
    void trainingOnLastValidDayCounts() {
        World.Tenant t = world.tenant();
        crisisLine(t, true);
        World.Staff admin2 = world.staff(t, "ADMIN", List.of(t.locationId));
        world.train(admin2.api, t.adminUserId);
        String lastDayToday = LocalDate.parse(world.today()).minusMonths(12).plusDays(1).toString();
        trainOn(t.admin, admin2.userId, lastDayToday);

        assertThat(enable(t).status()).isEqualTo(204);
    }

    @Test
    @DisplayName("REQ-PLT-008: a channel that was never enabled shows the crisis lines and a 'not available' text instead of the form")
    void disabledChannelPage() {
        World.Tenant t = world.tenant();
        crisisLine(t, true);

        assertDisabledPage(anonymous().language("en").get("/r/" + t.discreetToken));
    }

    @Test
    @DisplayName("REQ-PLT-008: after the admin disables the channel the QR page shows the crisis lines and 'not available'")
    void explicitlyDisabledChannelPage() {
        World.Wellbeing w = world.wellbeing();
        w.tenant.admin.post("/api/v1/admin/locations/" + w.tenant.locationId + "/wellbeing/disable").expect(204);

        assertDisabledPage(anonymous().language("en").get("/r/" + w.tenant.discreetToken));
    }

    @Test
    @DisplayName("REQ-PLT-008: when training lapses the channel disables itself and the admins get an email without request content")
    void lapsedReadinessDisablesChannel() {
        World.Tenant t = world.tenant();
        crisisLine(t, true);
        World.Staff admin2 = world.staff(t, "ADMIN", List.of(t.locationId));
        world.train(admin2.api, t.adminUserId);
        trainOn(t.admin, admin2.userId, LocalDate.parse(world.today()).minusMonths(12).plusDays(1).toString()); // lapses tomorrow
        assertThat(enable(t).status()).isEqualTo(204);
        String message = "Readiness lapse probe " + World.unique("m");
        world.submitRequest(t, message);
        mail.clear();

        clock.advance(Duration.ofHours(14)); // 00:00 next day in Asia/Makassar
        runScheduledJobs(ctx);

        assertDisabledPage(anonymous().language("en").get("/r/" + t.discreetToken));
        assertThat(mail.to(t.adminEmail)).isNotEmpty();
        assertThat(mail.to(admin2.email)).isNotEmpty();
        assertThat(PlatformChecks.allMailText(mail)).doesNotContain(message);
    }
}
