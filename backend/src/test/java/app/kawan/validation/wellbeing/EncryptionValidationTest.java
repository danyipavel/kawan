package app.kawan.validation.wellbeing;

import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.World;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** REQ-WB-003 (encryption at rest), plus the "never persisted or logged" parts of REQ-WB-001 and REQ-WB-004. */
@ExtendWith(OutputCaptureExtension.class)
class EncryptionValidationTest extends WellbeingValidationBase {

    private static final String KEK_BASE64 = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";
    private static final String KEK_RAW = "0123456789abcdef0123456789abcdef";

    /** Values used in one complete flow, all unique so a database or log hit cannot come from another test. */
    private record Flow(World.Wellbeing w, String message, String followUp, String reply, String email, String whatsapp,
                        String code, String ip) {}

    private Flow fullFlow() {
        var w = world.wellbeing();
        String tag = World.unique("enc").replace("-", "");
        String message = "I feel overwhelmed lately " + tag;
        String followUp = "Thank you, a follow-up note " + tag;
        String reply = "Thanks for writing, I am here to listen " + tag;
        String email = tag.toLowerCase() + "@private.test";
        String whatsapp = "+62812" + String.format("%07d", Math.abs(tag.hashCode()) % 10_000_000);
        String ip = nextIp();

        var before = new HashSet<>(queueIds(w.trainedStaff.api));
        Map<String, Object> body = requestBody(w.tenant.discreetToken, message);
        body.put("contact", Map.of("email", email, "whatsapp", whatsapp));
        body.put("consent", true);
        String code = anonymous().from(ip).post(REQUESTS, body).expect(201).str("$.trackingCode");
        var ids = new ArrayList<>(queueIds(w.trainedStaff.api));
        ids.removeAll(before);
        assertThat(ids).hasSize(1);
        String id = ids.get(0);

        anonymous().from(ip).post(FOLLOW_UP, Map.of("trackingCode", code, "message", followUp)).expect(201);
        claim(w.trainedStaff.api, id).expect(200);
        var view = w.trainedStaff.api.get(req(id)).expect(200);
        assertThat(view.body()).contains(message).contains(followUp);
        w.trainedStaff.api.post(req(id) + "/replies", Map.of("text", reply)).expect(201);
        anonymous().from(ip).post(STATUS, Map.of("trackingCode", code)).expect(200);
        step(w.trainedStaff.api, id, Map.of("step", "LISTEN")).expect(200);
        return new Flow(w, message, followUp, reply, email, whatsapp, code, ip);
    }

    @Test
    @DisplayName("REQ-WB-003: no message, follow-up, reply, email or WhatsApp contact appears in plain text in any database column")
    void noPlaintextInDatabase() {
        Flow f = fullFlow();
        assertThat(dbColumnsContaining(f.w().tenant.adminEmail)).as("positive control: the scan can see tenant data").isNotEmpty();
        assertThat(dbColumnsContaining(CRISIS_LINE_NAME)).as("positive control: the scan can see tenant-owned rows").isNotEmpty();
        assertThat(dbColumnsContaining(f.message())).as("message").isEmpty();
        assertThat(dbColumnsContaining(f.followUp())).as("follow-up").isEmpty();
        assertThat(dbColumnsContaining(f.reply())).as("reply").isEmpty();
        assertThat(dbColumnsContaining(f.email())).as("contact email").isEmpty();
        assertThat(dbColumnsContaining(f.whatsapp())).as("contact WhatsApp").isEmpty();
    }

    @Test
    @DisplayName("REQ-WB-003: the key-encryption key is never stored in the database (neither Base64 nor raw)")
    void kekNotInDatabase() {
        fullFlow();
        assertThat(dbColumnsContaining(KEK_BASE64)).isEmpty();
        assertThat(dbColumnsContaining(KEK_RAW)).isEmpty();
    }

    @Test
    @DisplayName("REQ-WB-003: messages, replies and contact details never appear in the application logs")
    void noContentInLogs(CapturedOutput output) {
        Flow f = fullFlow();
        String logs = output.getAll();
        assertThat(logs).doesNotContain(f.message()).doesNotContain(f.followUp()).doesNotContain(f.reply())
            .doesNotContain(f.email()).doesNotContain(f.whatsapp());
    }

    @Test
    @DisplayName("REQ-WB-003: a 422 validation error for a contact detail does not echo the message or the contact")
    void errorsDoNotEcho() {
        var w = world.wellbeing();
        String message = "do not echo this " + World.unique("e");
        Map<String, Object> body = requestBody(w.tenant.discreetToken, message);
        body.put("contact", Map.of("email", "broken@@mail"));
        body.put("consent", true);
        var res = visitor().post(REQUESTS, body);
        assertThat(res.status()).isEqualTo(422);
        assertThat(res.code()).isEqualTo("VALIDATION_FAILED");
        assertThat(res.body()).doesNotContain(message).doesNotContain("broken@@mail");
    }

    @Test
    @DisplayName("REQ-WB-004: the tracking code is never stored in plain text and never appears in logs")
    void trackingCodeNotStoredOrLogged(CapturedOutput output) {
        Flow f = fullFlow();
        assertThat(dbColumnsContaining(f.code())).isEmpty();
        assertThat(output.getAll()).doesNotContain(f.code());
    }

    @Test
    @DisplayName("REQ-WB-001: the submitter's IP address is not stored in any database column")
    void ipNotStored() {
        Flow f = fullFlow();
        assertThat(dbColumnsContaining(f.w().tenant.adminEmail)).as("positive control").isNotEmpty();
        assertThat(dbColumnsContaining(f.ip())).isEmpty();
    }

    @Test
    @DisplayName("REQ-WB-001: the submitter's IP address never appears in the application logs")
    void ipNotLogged(CapturedOutput output) {
        Flow f = fullFlow();
        // also trigger the rate limiter, which must key on an HMAC and never log the IP
        Api client = anonymous().from(f.ip());
        for (int i = 0; i < 6; i++) submit(client, f.w().tenant, "limit " + i);
        assertThat(output.getAll()).doesNotContain(f.ip());
    }

    @Test
    @DisplayName("REQ-WB-003: no email sent during the whole flow contains the message, follow-up, reply, contact details or tracking code")
    void mailsWithoutContent() {
        Flow f = fullFlow();
        List<String> texts = mail.all().stream().map(m -> m.subject() + "\n" + m.body()).toList();
        assertThat(texts).isNotEmpty();
        for (String t : texts) {
            assertThat(t).doesNotContain(f.message()).doesNotContain(f.followUp()).doesNotContain(f.reply())
                .doesNotContain(f.email()).doesNotContain(f.whatsapp()).doesNotContain(f.code());
        }
    }
}
