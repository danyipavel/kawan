package app.kawan.validation.wellbeing;

import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.RecordingMailer;
import app.kawan.support.World;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** REQ-WB-008 staff protocol guide, REQ-WB-009 acute danger button and REQ-WB-013 staff replies. */
class ProtocolValidationTest extends WellbeingValidationBase {

    private static final List<String> FORBIDDEN_LABELS = List.of("suicidal", "depressed", "diagnos", "risk score",
        "risk level", "mentally ill");

    private Req claimed(World.Wellbeing w, String message) {
        Req r = submitAndLocate(w, message);
        claim(w.trainedStaff.api, r.id()).expect(200);
        return r;
    }

    private static void assertValidation(Api.Res res, String field) {
        assertThat(res.status()).as(res.toString()).isEqualTo(422);
        assertThat(res.code()).isEqualTo("VALIDATION_FAILED");
        if (field != null) {
            List<String> fields = res.json("$.fields");
            assertThat(fields).anySatisfy(f -> assertThat(f).containsIgnoringCase(field));
        }
    }

    private Api.Res stayOpen(Api staff, String id, String date) {
        return step(staff, id, Map.of("step", "STAY_OPEN", "followUpDate", date));
    }

    // ---------- guide ----------

    @Test
    @DisplayName("REQ-WB-008: the claimer sees the five steps with guidance text and a role-boundary reminder (listen, offer, hand on)")
    void guideShown() {
        var w = world.wellbeing();
        Req r = claimed(w, "hello there");
        var view = w.trainedStaff.api.language("en").get(req(r.id())).expect(200);
        assertThat(view.<Integer>json("$.steps.length()")).isEqualTo(5);
        String steps = view.str("$.steps").toUpperCase();
        for (String s : STEPS) assertThat(steps).contains(s);
        assertThat(view.str("$.guide")).isNotBlank();
        String reminder = view.str("$.roleBoundaryReminder").toLowerCase();
        assertThat(reminder).contains("listen").contains("offer").contains("hand on").contains("confidential");
    }

    @Test
    @DisplayName("REQ-WB-008: the staff view and guide contain no diagnosis, labels or risk scores")
    void noClinicalLabels() {
        var w = world.wellbeing();
        Req r = claimed(w, "hello there");
        String body = w.trainedStaff.api.language("en").get(req(r.id())).expect(200).body().toLowerCase();
        for (String label : FORBIDDEN_LABELS) assertThat(body).as("label '" + label + "'").doesNotContain(label);
    }

    // ---------- steps ----------

    @Test
    @DisplayName("REQ-WB-008: steps can be marked done in any order and are recorded")
    void stepsAnyOrder() {
        var w = world.wellbeing();
        Req r = claimed(w, "steps in any order");
        Api s = w.trainedStaff.api;
        assertThat(stayOpen(s, r.id(), world.inDays(7)).status()).isEqualTo(200);
        assertThat(handOff(s, r.id(), "PEER_SUPPORT").status()).isEqualTo(200);
        assertThat(step(s, r.id(), Map.of("step", "LISTEN")).status()).isEqualTo(200);
        assertThat(step(s, r.id(), Map.of("step", "NOTICE")).status()).isEqualTo(200);
        assertThat(step(s, r.id(), Map.of("step", "CHECK_IN")).status()).isEqualTo(200);
        String steps = s.get(req(r.id())).expect(200).str("$.steps");
        assertThat(steps).contains("PEER_SUPPORT").contains(world.inDays(7));
    }

    @Test
    @DisplayName("REQ-WB-008: every allowed hand-off type (NONE, PEER_SUPPORT, PROFESSIONAL, TELEHEALTH, CRISIS_LINE, EMERGENCY) is accepted")
    void allHandOffTypes() {
        var w = world.wellbeing();
        for (String type : HAND_OFF_TYPES) {
            Req r = claimed(w, "hand-off " + type);
            assertThat(handOff(w.trainedStaff.api, r.id(), type).status()).as(type).isEqualTo(200);
        }
    }

    @Test
    @DisplayName("REQ-WB-008: an unknown hand-off type answers 422 VALIDATION_FAILED naming handOffType")
    void unknownHandOffType() {
        var w = world.wellbeing();
        Req r = claimed(w, "bad type");
        assertValidation(handOff(w.trainedStaff.api, r.id(), "THERAPY"), "handOffType");
    }

    @Test
    @DisplayName("REQ-WB-008: a free-text note or any extra field in a step answers 422 VALIDATION_FAILED")
    void extraFieldRejected() {
        var w = world.wellbeing();
        Req r = claimed(w, "no notes");
        Map<String, Object> body = new HashMap<>();
        body.put("step", "HAND_OFF");
        body.put("handOffType", "PROFESSIONAL");
        body.put("note", "member seemed very low");
        assertValidation(step(w.trainedStaff.api, r.id(), body), null);
        assertThat(w.trainedStaff.api.get(req(r.id())).expect(200).body()).doesNotContain("member seemed very low");
    }

    @Test
    @DisplayName("REQ-WB-008: a follow-up date of today answers 422 VALIDATION_FAILED (window starts tomorrow)")
    void followUpToday() {
        var w = world.wellbeing();
        Req r = claimed(w, "follow-up today");
        assertValidation(stayOpen(w.trainedStaff.api, r.id(), world.today()), "followUpDate");
    }

    @Test
    @DisplayName("REQ-WB-008: a follow-up date of tomorrow is accepted")
    void followUpTomorrow() {
        var w = world.wellbeing();
        Req r = claimed(w, "follow-up tomorrow");
        assertThat(stayOpen(w.trainedStaff.api, r.id(), world.inDays(1)).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("REQ-WB-008: a follow-up date of today + 21 days is accepted")
    void followUpPlus21() {
        var w = world.wellbeing();
        Req r = claimed(w, "follow-up +21");
        assertThat(stayOpen(w.trainedStaff.api, r.id(), world.inDays(21)).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("REQ-WB-008: a follow-up date of today + 22 days answers 422 VALIDATION_FAILED")
    void followUpPlus22() {
        var w = world.wellbeing();
        Req r = claimed(w, "follow-up +22");
        assertValidation(stayOpen(w.trainedStaff.api, r.id(), world.inDays(22)), "followUpDate");
    }

    @Test
    @DisplayName("REQ-WB-008: the follow-up reminder email reaches the claimer at 09:00 location time on the date, once, without content")
    void followUpReminder() {
        var w = world.wellbeing();
        String message = "remind me later " + World.unique("f");
        Req r = claimed(w, message);
        String date = world.inDays(1);
        stayOpen(w.trainedStaff.api, r.id(), date).expect(200);
        int before = mail.to(w.trainedStaff.email).size();

        clock.set(makassar(date + "T08:59:00"));
        runJobs();
        assertThat(mail.to(w.trainedStaff.email)).hasSize(before);

        clock.set(makassar(date + "T09:00:30"));
        runJobs();
        runJobs();
        List<RecordingMailer.Mail> mails = mail.to(w.trainedStaff.email);
        assertThat(mails).hasSize(before + 1);
        RecordingMailer.Mail m = mails.get(mails.size() - 1);
        assertThat(m.subject() + m.body()).doesNotContain(message).doesNotContain(r.code());
    }

    // ---------- acute danger ----------

    @Test
    @DisplayName("REQ-WB-009: the claimer pressing Acute danger gets at once the emergency number, the crisis lines and the stay-with-the-person instruction")
    void acuteDanger() {
        var w = world.wellbeing();
        Req r = claimed(w, "acute");
        var res = w.trainedStaff.api.language("en").post(req(r.id()) + "/acute-danger");
        assertThat(res.status()).isEqualTo(200);
        assertThat(res.str("$.emergencyNumber")).isEqualTo("112");
        assertThat(res.str("$.crisisLines")).contains(CRISIS_LINE_NAME);
        assertThat(res.str("$.instruction").toLowerCase())
            .contains("stay with the person").contains("call the emergency number").contains("do not leave them alone");
    }

    // ---------- replies ----------

    @Test
    @DisplayName("REQ-WB-013: replies of 1 and 2000 code points are stored and shown on the submitter's status page")
    void replyBoundariesAccepted() {
        var w = world.wellbeing();
        Req r = claimed(w, "reply to me");
        Api s = w.trainedStaff.api;
        assertThat(s.post(req(r.id()) + "/replies", Map.of("text", "k")).status()).isEqualTo(201);
        assertThat(s.post(req(r.id()) + "/replies", Map.of("text", codePoints(2000))).status()).isEqualTo(201);
        var st = status(r.code()).expect(200);
        List<String> texts = st.json("$.replies[*].text");
        assertThat(texts).containsExactly("k", codePoints(2000));
    }

    @Test
    @DisplayName("REQ-WB-013: a reply of 2001 code points answers 422 INVALID_MESSAGE")
    void replyTooLong() {
        var w = world.wellbeing();
        Req r = claimed(w, "long reply");
        var res = w.trainedStaff.api.post(req(r.id()) + "/replies", Map.of("text", codePoints(2001)));
        assertThat(res.status()).isEqualTo(422);
        assertThat(res.code()).isEqualTo("INVALID_MESSAGE");
        List<Object> replies = status(r.code()).expect(200).json("$.replies");
        assertThat(replies).isEmpty();
    }

    @Test
    @DisplayName("REQ-WB-013: an empty or whitespace-only reply answers 422 INVALID_MESSAGE")
    void replyBlank() {
        var w = world.wellbeing();
        Req r = claimed(w, "blank reply");
        for (String text : new String[] {"", "  \n\t  "}) {
            var res = w.trainedStaff.api.post(req(r.id()) + "/replies", Map.of("text", text));
            assertThat(res.status()).isEqualTo(422);
            assertThat(res.code()).isEqualTo("INVALID_MESSAGE");
        }
    }

    @Test
    @DisplayName("REQ-WB-013: with consent and email, a reply triggers a notification to the contact without any content, contact or code")
    void replyNotification() {
        var w = world.wellbeing();
        String email = World.unique("notify") + "@nomad.test";
        String message = "please email me " + World.unique("n");
        String reply = "I have read your message " + World.unique("rp");
        var before = new HashSet<>(queueIds(w.trainedStaff.api));
        Map<String, Object> body = requestBody(w.tenant.discreetToken, message);
        body.put("contact", Map.of("email", email));
        body.put("consent", true);
        String code = visitor().post(REQUESTS, body).expect(201).str("$.trackingCode");
        var ids = new ArrayList<>(queueIds(w.trainedStaff.api));
        ids.removeAll(before);
        claim(w.trainedStaff.api, ids.get(0)).expect(200);
        assertThat(mail.to(email)).isEmpty();

        w.trainedStaff.api.post(req(ids.get(0)) + "/replies", Map.of("text", reply)).expect(201);
        List<RecordingMailer.Mail> mails = mail.to(email);
        assertThat(mails).hasSize(1);
        String all = mails.get(0).subject() + "\n" + mails.get(0).body();
        assertThat(all).containsIgnoringCase("use your code to read it");
        assertThat(all).doesNotContain(reply).doesNotContain(message).doesNotContain(email).doesNotContain(code);
    }

    @Test
    @DisplayName("REQ-WB-013: without consent and contact, a reply sends no notification email at all")
    void replyWithoutContactSendsNothing() {
        var w = world.wellbeing();
        Req r = claimed(w, "no contact given");
        int before = mail.all().size();
        w.trainedStaff.api.post(req(r.id()) + "/replies", Map.of("text", "Here if you need me")).expect(201);
        assertThat(mail.all()).hasSize(before);
    }
}
