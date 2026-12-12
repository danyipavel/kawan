package app.kawan.validation.wellbeing;

import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.World;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Access matrix 7.1 (REQ-WB-006 queue/claim and content endpoints, REQ-WB-005 training gate). */
class AccessMatrixValidationTest extends WellbeingValidationBase {

    private static final Set<String> QUEUE_FIELDS = Set.of("id", "locationId", "status", "ageMinutes", "deadline", "claimedBy");

    /** All content endpoints of 7.1 row "View content, reply, protocol steps, close" plus acute danger. */
    private static List<Function<Api, Api.Res>> contentCalls(String id) {
        return List.of(
            api -> api.get(req(id)),
            api -> api.post(req(id) + "/replies", Map.of("text", "hello")),
            api -> api.post(req(id) + "/steps", Map.of("step", "NOTICE")),
            api -> api.post(req(id) + "/close"),
            api -> api.post(req(id) + "/acute-danger"));
    }

    private static void assertStatusAndCode(Api.Res res, int status, String code) {
        assertThat(res.status()).as(res.toString()).isEqualTo(status);
        assertThat(res.code()).as(res.toString()).isEqualTo(code);
    }

    // ---------- list queue ----------

    @Test
    @DisplayName("REQ-WB-006: trained staff of the location lists OPEN requests with metadata only (no message text)")
    void trainedStaffListsMetadataOnly() {
        var w = world.wellbeing();
        String secret = "queue-metadata-secret " + World.unique("m");
        Req r = submitAndLocate(w, secret);
        var res = w.trainedStaff.api.get(QUEUE);
        assertThat(res.status()).isEqualTo(200);
        assertThat(res.body()).doesNotContain(secret).doesNotContain(r.code());
        List<Map<String, Object>> items = res.json("$[?(@.id=='" + r.id() + "')]");
        assertThat(items).hasSize(1);
        assertThat(items.get(0).keySet()).isSubsetOf(QUEUE_FIELDS);
        assertThat(items.get(0).get("status")).isEqualTo("OPEN");
        assertThat(items.get(0).get("locationId")).isEqualTo(w.tenant.locationId);
    }

    @Test
    @DisplayName("REQ-WB-006: a trained admin of the tenant lists the queue of the location")
    void trainedAdminListsQueue() {
        var w = world.wellbeing();
        Req r = submitAndLocate(w, "admin can see metadata");
        assertThat(queueIds(w.trainedAdmin.api)).contains(r.id());
        assertThat(queueIds(w.tenant.admin)).contains(r.id());
    }

    @Test
    @DisplayName("REQ-WB-005: untrained STAFF of the location opening the queue gets 403 TRAINING_REQUIRED")
    void untrainedStaffQueue() {
        var w = world.wellbeing();
        World.Staff untrained = world.staff(w.tenant);
        assertStatusAndCode(untrained.api.get(QUEUE), 403, "TRAINING_REQUIRED");
    }

    @Test
    @DisplayName("REQ-WB-005: untrained ADMIN of the tenant opening the queue gets 403 TRAINING_REQUIRED")
    void untrainedAdminQueue() {
        var w = world.wellbeing();
        World.Staff untrainedAdmin = world.staff(w.tenant, "ADMIN", List.of(w.tenant.locationId));
        assertStatusAndCode(untrainedAdmin.api.get(QUEUE), 403, "TRAINING_REQUIRED");
    }

    @Test
    @DisplayName("REQ-WB-005: untrained STAFF gets 403 TRAINING_REQUIRED on claim, view, reply, steps, close and acute danger")
    void untrainedStaffEveryEndpoint() {
        var w = world.wellbeing();
        Req r = submitAndLocate(w, "untrained must not act");
        World.Staff untrained = world.staff(w.tenant);
        assertStatusAndCode(claim(untrained.api, r.id()), 403, "TRAINING_REQUIRED");
        claim(w.trainedStaff.api, r.id()).expect(200);
        for (var call : contentCalls(r.id())) assertStatusAndCode(call.apply(untrained.api), 403, "TRAINING_REQUIRED");
    }

    @Test
    @DisplayName("REQ-WB-006: trained staff of another location of the same tenant does not see the request and gets 404 on claim and view")
    void otherLocationStaff() {
        var w = world.wellbeing();
        String loc2 = world.location(w.tenant, World.unique("loc2")).str("$.id");
        World.Staff other = world.staff(w.tenant, "STAFF", List.of(loc2));
        world.train(w.tenant.admin, other.userId);
        Req r = submitAndLocate(w, "other location must not see");
        var queue = other.api.get(QUEUE);
        assertThat(queue.status()).isEqualTo(200);
        assertThat(queue.body()).doesNotContain(r.id());
        assertStatusAndCode(claim(other.api, r.id()), 404, "NOT_FOUND");
        assertStatusAndCode(other.api.get(req(r.id())), 404, "NOT_FOUND");
        assertThat(statusOf(r.code())).isEqualTo("OPEN");
    }

    @Test
    @DisplayName("REQ-WB-006: trained staff and trained admin of another tenant get 404 NOT_FOUND on claim and every content endpoint and never list the request")
    void otherTenant() {
        var w = world.wellbeing();
        var other = world.wellbeing();
        Req r = submitAndLocate(w, "other tenant must not see");
        assertThat(other.trainedStaff.api.get(QUEUE).expect(200).body()).doesNotContain(r.id());
        assertThat(other.tenant.admin.get(QUEUE).expect(200).body()).doesNotContain(r.id());
        assertStatusAndCode(claim(other.trainedStaff.api, r.id()), 404, "NOT_FOUND");
        assertStatusAndCode(claim(other.tenant.admin, r.id()), 404, "NOT_FOUND");
        claim(w.trainedStaff.api, r.id()).expect(200);
        for (var call : contentCalls(r.id())) assertStatusAndCode(call.apply(other.trainedStaff.api), 404, "NOT_FOUND");
    }

    @Test
    @DisplayName("REQ-WB-006: PLATFORM_ADMIN gets 404 NOT_FOUND on the queue, claim and content endpoints")
    void platformAdmin() {
        var w = world.wellbeing();
        Req r = submitAndLocate(w, "platform must not see");
        Api platform = world.platformAdmin();
        assertStatusAndCode(platform.get(QUEUE), 404, "NOT_FOUND");
        assertStatusAndCode(claim(platform, r.id()), 404, "NOT_FOUND");
        assertStatusAndCode(platform.get(req(r.id())), 404, "NOT_FOUND");
        assertThat(statusOf(r.code())).isEqualTo("OPEN");
    }

    @Test
    @DisplayName("REQ-WB-006: a MEMBER calling the staff queue gets 403 FORBIDDEN")
    void memberForbidden() {
        var w = world.wellbeing();
        World.Member m = world.member(w.tenant);
        assertStatusAndCode(m.api.get(QUEUE), 403, "FORBIDDEN");
    }

    @Test
    @DisplayName("REQ-WB-006: an anonymous caller of the staff queue gets 401 UNAUTHENTICATED")
    void anonymousUnauthenticated() {
        world.wellbeing();
        assertStatusAndCode(visitor().get(QUEUE), 401, "UNAUTHENTICATED");
    }

    // ---------- content of unclaimed requests ----------

    @Test
    @DisplayName("REQ-WB-006: nobody, not even trained staff or a trained admin, can view the content of an unclaimed request (404 NOT_FOUND)")
    void unclaimedContentHidden() {
        var w = world.wellbeing();
        Req r = submitAndLocate(w, "unclaimed content");
        assertStatusAndCode(w.trainedStaff.api.get(req(r.id())), 404, "NOT_FOUND");
        assertStatusAndCode(w.trainedAdmin.api.get(req(r.id())), 404, "NOT_FOUND");
        assertStatusAndCode(w.tenant.admin.get(req(r.id())), 404, "NOT_FOUND");
    }

    // ---------- claim ----------

    @Test
    @DisplayName("REQ-WB-006: trained staff claims an OPEN request: 200 IN_PROGRESS, claimer sees the content, queue shows the claimer")
    void staffClaimsOpen() {
        var w = world.wellbeing();
        Req r = submitAndLocate(w, "please claim me");
        var res = claim(w.trainedStaff.api, r.id());
        assertThat(res.status()).isEqualTo(200);
        assertThat(res.str("$.status")).isEqualTo("IN_PROGRESS");
        assertThat(statusOf(r.code())).isEqualTo("IN_PROGRESS");
        var view = w.trainedStaff.api.get(req(r.id())).expect(200);
        assertThat(view.str("$.messages[0].text")).isEqualTo("please claim me");
        assertThat(view.str("$.status")).isEqualTo("IN_PROGRESS");
    }

    @Test
    @DisplayName("REQ-WB-006: a trained admin may claim an OPEN request (13.2 disclosure consistency)")
    void adminClaimsOpen() {
        var w = world.wellbeing();
        Req r = submitAndLocate(w, "admin claim");
        var res = claim(w.trainedAdmin.api, r.id());
        assertThat(res.status()).isEqualTo(200);
        assertThat(res.str("$.status")).isEqualTo("IN_PROGRESS");
        assertThat(w.trainedAdmin.api.get(req(r.id())).expect(200).str("$.messages[0].text")).isEqualTo("admin claim");
    }

    @Test
    @DisplayName("REQ-WB-006: trained staff can claim an ESCALATED request")
    void claimEscalated() {
        var w = world.wellbeing();
        Req r = submitAndLocate(w, "escalated claim");
        clock.set(r.submittedAt().plus(Duration.ofHours(24)).plusSeconds(1));
        runJobs();
        assertThat(statusOf(r.code())).isEqualTo("ESCALATED");
        Api staff = relogin(w.trainedStaff);
        var res = claim(staff, r.id());
        assertThat(res.status()).isEqualTo(200);
        assertThat(res.str("$.status")).isEqualTo("IN_PROGRESS");
    }

    @Test
    @DisplayName("REQ-WB-006: of two concurrent claims exactly one succeeds and the other gets 409 ALREADY_CLAIMED")
    void concurrentClaims() throws Exception {
        var w = world.wellbeing();
        Req r = submitAndLocate(w, "race");
        CyclicBarrier barrier = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Callable<Api.Res>> calls = List.of(
                () -> { barrier.await(); return claim(w.trainedStaff.api, r.id()); },
                () -> { barrier.await(); return claim(w.trainedAdmin.api, r.id()); });
            List<Api.Res> results = new ArrayList<>();
            for (Future<Api.Res> f : pool.invokeAll(calls)) results.add(f.get());
            assertThat(results).extracting(Api.Res::status).containsExactlyInAnyOrder(200, 409);
            Api.Res loser = results.stream().filter(x -> x.status() == 409).findFirst().orElseThrow();
            assertThat(loser.code()).isEqualTo("ALREADY_CLAIMED");
        } finally {
            pool.shutdownNow();
        }
        assertThat(statusOf(r.code())).isEqualTo("IN_PROGRESS");
    }

    @Test
    @DisplayName("REQ-WB-006: claiming an IN_PROGRESS request answers 409 ALREADY_CLAIMED")
    void secondClaim() {
        var w = world.wellbeing();
        Req r = submitAndLocate(w, "claimed once");
        claim(w.trainedStaff.api, r.id()).expect(200);
        assertStatusAndCode(claim(w.trainedAdmin.api, r.id()), 409, "ALREADY_CLAIMED");
    }

    @Test
    @DisplayName("REQ-WB-006: a trained user who is not the claimer gets 404 NOT_FOUND on view, reply, steps, close and acute danger")
    void nonClaimerContent() {
        var w = world.wellbeing();
        Req r = submitAndLocate(w, "claimer only");
        claim(w.trainedStaff.api, r.id()).expect(200);
        for (var call : contentCalls(r.id())) {
            assertStatusAndCode(call.apply(w.trainedAdmin.api), 404, "NOT_FOUND");
            assertStatusAndCode(call.apply(w.tenant.admin), 404, "NOT_FOUND");
        }
        assertThat(statusOf(r.code())).isEqualTo("IN_PROGRESS");
        assertThat(status(r.code()).expect(200).body()).doesNotContain("hello");
    }
}
