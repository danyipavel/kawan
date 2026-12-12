package app.kawan.validation.members;

import static org.assertj.core.api.Assertions.assertThat;

import app.kawan.support.Api;
import app.kawan.support.World;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * REQ-MB-004 member import (generic format, docs/requirements/import-formats.md, plus the required column
 * adult_confirmed from wave1.md 13.3). Row line numbers are physical file lines, the header being line 1.
 */
class MemberImportValidationTest extends MembersValidationBase {

    private static final String HEADER = "external_id,full_name,email,phone,company,adult_confirmed\n";

    private static Api.Res upload(Api api, String fileName, byte[] content) {
        return api.multipart("/api/v1/admin/imports", fileName, content, Map.of("format", "GENERIC"));
    }

    private static Api.Res upload(Api api, String csv) {
        return upload(api, "members.csv", csv.getBytes(StandardCharsets.UTF_8));
    }

    private static Api.Res confirm(Api api, String dryRunId) {
        return api.post("/api/v1/admin/imports/" + dryRunId + "/confirm");
    }

    private static String action(Api.Res report, int line) {
        List<Object> actions = report.json("$.rows[?(@.line == " + line + ")].action");
        assertThat(actions).as("row for line %d in %s", line, report.body()).hasSize(1);
        return actions.get(0).toString();
    }

    private static String reason(Api.Res report, int line) {
        List<Object> reasons = report.json("$.rows[?(@.line == " + line + ")].reason");
        assertThat(reasons).as("reason for line %d in %s", line, report.body()).hasSize(1);
        return reasons.get(0) == null ? null : reasons.get(0).toString();
    }

    private static void assertSummary(Api.Res res, int created, int updated, int skipped, int rejected) {
        assertStatus(res, 200);
        assertThat(res.str("$.created")).as("created in %s", res).isEqualTo(String.valueOf(created));
        assertThat(res.str("$.updated")).as("updated in %s", res).isEqualTo(String.valueOf(updated));
        assertThat(res.str("$.skipped")).as("skipped in %s", res).isEqualTo(String.valueOf(skipped));
        assertThat(res.str("$.rejected")).as("rejected in %s", res).isEqualTo(String.valueOf(rejected));
    }

    private static int total(Api api) { return search(api, "").<Integer>json("$.total"); }

    private static String idByEmail(Api api, String email) {
        List<Object> ids = search(api, email).expect(200).json("$.items[*].id");
        assertThat(ids).as("members with email %s", email).hasSize(1);
        return ids.get(0).toString();
    }

    private void importAndConfirm(Api api, byte[] content) {
        String dryRunId = upload(api, "members.csv", content).expect(200).str("$.dryRunId");
        confirm(api, dryRunId).expect(200);
    }

    // ---------- dry run and confirm ----------

    @Test
    @DisplayName("REQ-MB-004: a dry run returns a report with a dry-run ID and one create action per new row, and writes nothing")
    void dryRunReportsAndWritesNothing() {
        World.Tenant t = tenant();

        Api.Res report = upload(t.admin, "generic-new.csv", resource("/import/generic-new.csv"));

        assertStatus(report, 200);
        assertThat(report.str("$.dryRunId")).isNotBlank();
        assertThat(report.<List<Object>>json("$.rows")).hasSize(3);
        assertThat(action(report, 2)).isEqualToIgnoringCase("create");
        assertThat(action(report, 3)).isEqualToIgnoringCase("create");
        assertThat(action(report, 4)).isEqualToIgnoringCase("create");
        assertThat(total(t.admin)).isZero();
    }

    @Test
    @DisplayName("REQ-MB-004: confirming a dry run applies the reported creates with the MB-001 fields")
    void confirmAppliesCreates() {
        World.Tenant t = tenant();
        String dryRunId = upload(t.admin, "generic-new.csv", resource("/import/generic-new.csv")).expect(200).str("$.dryRunId");

        assertSummary(confirm(t.admin, dryRunId), 3, 0, 0, 0);

        assertThat(total(t.admin)).isEqualTo(3);
        Api.Res ayu = getMember(t.admin, idByEmail(t.admin, "ayu.lestari@import.test")).expect(200);
        assertThat(ayu.str("$.fullName")).isEqualTo("Ayu Lestari");
        assertThat(ayu.str("$.phone")).isEqualTo("+6281111111111");
        assertThat(ayu.str("$.company")).isEqualTo("Lestari Studio");
        assertThat(ayu.str("$.status")).isEqualTo("ACTIVE");
    }

    @Test
    @DisplayName("REQ-MB-004: a semicolon-separated UTF-8 file is accepted like a comma-separated one")
    void semicolonSeparatedAccepted() {
        World.Tenant t = tenant();

        Api.Res report = upload(t.admin, "generic-new-semicolon.csv", resource("/import/generic-new-semicolon.csv"));

        assertStatus(report, 200);
        assertThat(report.<List<Object>>json("$.rows")).hasSize(3);
        assertThat(action(report, 2)).isEqualToIgnoringCase("create");
        assertSummary(confirm(t.admin, report.str("$.dryRunId")), 3, 0, 0, 0);
        assertThat(getMember(t.admin, idByEmail(t.admin, "citra.dewi@import.test")).str("$.fullName")).isEqualTo("Citra Dewi");
    }

    @Test
    @DisplayName("REQ-MB-004: non-ASCII UTF-8 names are imported unchanged")
    void utf8NamesPreserved() {
        World.Tenant t = tenant();
        importAndConfirm(t.admin, (HEADER + "U-1,Ćiro Ñandú Wayan,ciro@import.test,,,yes\n").getBytes(StandardCharsets.UTF_8));
        assertThat(getMember(t.admin, idByEmail(t.admin, "ciro@import.test")).str("$.fullName")).isEqualTo("Ćiro Ñandú Wayan");
    }

    @Test
    @DisplayName("REQ-MB-004: importing the same file twice creates nothing new; the second dry run reports skip for every row")
    void sameFileTwiceCreatesNothing() {
        World.Tenant t = tenant();
        importAndConfirm(t.admin, resource("/import/generic-new.csv"));

        Api.Res second = upload(t.admin, "generic-new.csv", resource("/import/generic-new.csv"));
        assertStatus(second, 200);
        assertThat(action(second, 2)).isEqualToIgnoringCase("skip");
        assertThat(action(second, 3)).isEqualToIgnoringCase("skip");
        assertThat(action(second, 4)).isEqualToIgnoringCase("skip");
        assertSummary(confirm(t.admin, second.str("$.dryRunId")), 0, 0, 3, 0);
        assertThat(total(t.admin)).isEqualTo(3);
    }

    @Test
    @DisplayName("REQ-MB-004: a row matching by external ID with different fields is an update, applied on confirm (email changed too)")
    void matchByExternalIdUpdates() {
        World.Tenant t = tenant();
        importAndConfirm(t.admin, resource("/import/generic-new.csv"));
        String ayuId = idByEmail(t.admin, "ayu.lestari@import.test");

        Api.Res report = upload(t.admin, HEADER
            + "N-1,Ayu Lestari Wibowo,ayu.wibowo@import.test,+6281111111111,Lestari Studio,yes\n");
        assertThat(action(report, 2)).isEqualToIgnoringCase("update");
        assertThat(getMember(t.admin, ayuId).str("$.fullName")).as("dry run writes nothing").isEqualTo("Ayu Lestari");

        assertSummary(confirm(t.admin, report.str("$.dryRunId")), 0, 1, 0, 0);
        Api.Res ayu = getMember(t.admin, ayuId);
        assertThat(ayu.str("$.fullName")).isEqualTo("Ayu Lestari Wibowo");
        assertThat(ayu.str("$.email")).isEqualTo("ayu.wibowo@import.test");
        assertThat(total(t.admin)).isEqualTo(3);
    }

    @Test
    @DisplayName("REQ-MB-004: without an external-ID match a row matches an existing member by email (case-insensitive) and updates it")
    void matchByEmailWhenNoExternalIdMatch() {
        World.Tenant t = tenant();
        String id = createMember(t.admin, "Made Manual", "made.manual@import.test");

        Api.Res report = upload(t.admin, HEADER + "E-9,Made Imported,MADE.Manual@Import.test,,,yes\n");
        assertStatus(report, 200);
        assertThat(action(report, 2)).isEqualToIgnoringCase("update");

        assertSummary(confirm(t.admin, report.str("$.dryRunId")), 0, 1, 0, 0);
        assertThat(total(t.admin)).isEqualTo(1);
        assertThat(getMember(t.admin, id).str("$.fullName")).isEqualTo("Made Imported");

        // the external ID is now attached: the next match is by external ID even with a new email
        Api.Res next = upload(t.admin, HEADER + "E-9,Made Imported,made.new@import.test,,,yes\n");
        assertThat(action(next, 2)).isEqualToIgnoringCase("update");
        confirm(t.admin, next.str("$.dryRunId")).expect(200);
        assertThat(getMember(t.admin, id).str("$.email")).isEqualTo("made.new@import.test");
        assertThat(total(t.admin)).isEqualTo(1);
    }

    @Test
    @DisplayName("REQ-MB-004: updates overwrite only mapped fields; phone and company stay when the file has no such columns")
    void updateOverwritesOnlyMappedFields() {
        World.Tenant t = tenant();
        importAndConfirm(t.admin, resource("/import/generic-new.csv"));
        String ayuId = idByEmail(t.admin, "ayu.lestari@import.test");

        Api.Res report = upload(t.admin, "no-optional.csv", resource("/import/generic-no-optional-columns.csv"));
        assertThat(action(report, 2)).isEqualToIgnoringCase("update");
        confirm(t.admin, report.str("$.dryRunId")).expect(200);

        Api.Res ayu = getMember(t.admin, ayuId);
        assertThat(ayu.str("$.fullName")).isEqualTo("Ayu Lestari-Wibowo");
        assertThat(ayu.str("$.phone")).isEqualTo("+6281111111111");
        assertThat(ayu.str("$.company")).isEqualTo("Lestari Studio");
    }

    @Test
    @DisplayName("REQ-MB-004: a row whose external ID matches member A and whose email matches member B is rejected with IMPORT_CONFLICT")
    void conflictingMatchRejected() {
        World.Tenant t = tenant();
        importAndConfirm(t.admin, resource("/import/generic-new.csv"));
        String ayuId = idByEmail(t.admin, "ayu.lestari@import.test");

        Api.Res report = upload(t.admin, HEADER + "N-1,Ayu Lestari,budi.santoso@import.test,,,yes\n");
        assertStatus(report, 200);
        assertThat(action(report, 2)).isEqualToIgnoringCase("reject");
        assertThat(reason(report, 2)).isEqualTo("IMPORT_CONFLICT");

        assertSummary(confirm(t.admin, report.str("$.dryRunId")), 0, 0, 0, 1);
        assertThat(getMember(t.admin, ayuId).str("$.email")).isEqualTo("ayu.lestari@import.test");
    }

    @Test
    @DisplayName("REQ-MB-004: invalid rows are rejected with INVALID_EMAIL, MISSING_REQUIRED (incl. adult_confirmed not 'yes') and DUPLICATE_IN_FILE")
    void rejectReasons() {
        World.Tenant t = tenant();

        Api.Res report = upload(t.admin, "generic-rejects.csv", resource("/import/generic-rejects.csv"));
        assertStatus(report, 200);
        assertThat(action(report, 2)).isEqualToIgnoringCase("create");
        assertThat(reason(report, 3)).isEqualTo("INVALID_EMAIL");          // bad email
        assertThat(reason(report, 4)).isEqualTo("MISSING_REQUIRED");       // empty full_name
        assertThat(reason(report, 5)).isEqualTo("MISSING_REQUIRED");       // empty external_id
        assertThat(reason(report, 6)).isEqualTo("MISSING_REQUIRED");       // adult_confirmed = no
        assertThat(reason(report, 7)).isEqualTo("MISSING_REQUIRED");       // adult_confirmed empty
        assertThat(reason(report, 8)).isEqualTo("DUPLICATE_IN_FILE");      // external_id of line 2 again
        assertThat(reason(report, 9)).isEqualTo("DUPLICATE_IN_FILE");      // email of line 2 again (other case)
        for (int line = 3; line <= 9; line++) assertThat(action(report, line)).isEqualToIgnoringCase("reject");

        assertSummary(confirm(t.admin, report.str("$.dryRunId")), 1, 0, 0, 7);
        assertThat(total(t.admin)).isEqualTo(1);
    }

    @Test
    @DisplayName("REQ-MB-004: a member email existing only in another tenant does not match; the row is a create")
    void otherTenantEmailIsCreate() {
        World.Tenant t1 = tenant();
        World.Tenant t2 = tenant();
        createMember(t2.admin, "Ayu Elsewhere", "ayu.lestari@import.test");

        Api.Res report = upload(t1.admin, "generic-new.csv", resource("/import/generic-new.csv"));
        assertThat(action(report, 2)).isEqualToIgnoringCase("create");
    }

    // ---------- limits and encoding ----------

    @Test
    @DisplayName("REQ-MB-004: a file with exactly 5,000 data rows is accepted")
    void fiveThousandRowsAccepted() {
        World.Tenant t = tenant();
        Api.Res report = upload(t.admin, rows(5_000));
        assertStatus(report, 200);
        assertThat(report.<List<Object>>json("$.rows")).hasSize(5_000);
    }

    @Test
    @DisplayName("REQ-MB-004: a file with 5,001 data rows answers 413 FILE_TOO_LARGE")
    void fiveThousandAndOneRowsRejected() {
        World.Tenant t = tenant();
        assertError(upload(t.admin, rows(5_001)), 413, "FILE_TOO_LARGE");
    }

    @Test
    @DisplayName("REQ-MB-004: a file over 5 MB (with fewer than 5,000 rows) answers 413 FILE_TOO_LARGE")
    void overFiveMegabytesRejected() {
        World.Tenant t = tenant();
        StringBuilder csv = new StringBuilder("external_id,full_name,email,phone,company,adult_confirmed,notes\n");
        String padding = "x".repeat(1_400);
        int i = 0;
        while (csv.length() <= 5 * 1024 * 1024) {
            csv.append("B-").append(i).append(",Big ").append(i).append(",big").append(i).append("@import.test,,,yes,").append(padding).append('\n');
            i++;
        }
        assertThat(i).isLessThan(5_000);
        assertError(upload(t.admin, csv.toString()), 413, "FILE_TOO_LARGE");
    }

    @Test
    @DisplayName("REQ-MB-004: a file that is not valid UTF-8 answers 422 VALIDATION_FAILED and nothing is imported")
    void nonUtf8Rejected() {
        World.Tenant t = tenant();
        byte[] latin1 = (HEADER + "L-1,René Lévesque,rene@import.test,,,yes\n").getBytes(StandardCharsets.ISO_8859_1);

        Api.Res res = upload(t.admin, "latin1.csv", latin1);

        assertError(res, 422, "VALIDATION_FAILED");
        assertThat(total(t.admin)).isZero();
    }

    private static String rows(int count) {
        StringBuilder csv = new StringBuilder(HEADER);
        for (int i = 1; i <= count; i++) {
            csv.append("X-").append(i).append(",Row Person ").append(i).append(",row").append(i).append("@import.test,,,yes\n");
        }
        return csv.toString();
    }

    // ---------- dry-run validity ----------

    @Test
    @DisplayName("REQ-MB-004: a dry run confirmed 59 minutes after upload (within 1 hour) is applied")
    void confirmWithinOneHour() {
        World.Tenant t = tenant();
        String dryRunId = upload(t.admin, "generic-new.csv", resource("/import/generic-new.csv")).expect(200).str("$.dryRunId");

        travelTo("2026-12-14T10:59"); // upload happened at about 10:00:31
        assertSummary(confirm(t.admin, dryRunId), 3, 0, 0, 0);
    }

    @Test
    @DisplayName("REQ-MB-004: confirming a dry run more than 1 hour after upload answers 410 DRY_RUN_EXPIRED and nothing is written")
    void confirmAfterOneHourExpired() {
        World.Tenant t = tenant();
        String dryRunId = upload(t.admin, "generic-new.csv", resource("/import/generic-new.csv")).expect(200).str("$.dryRunId");

        travelTo("2026-12-14T11:05");
        assertError(confirm(t.admin, dryRunId), 410, "DRY_RUN_EXPIRED");
        assertThat(total(t.admin)).isZero();
    }

    @Test
    @DisplayName("REQ-MB-004: an unknown dry-run ID or one of another tenant answers 404 NOT_FOUND")
    void otherTenantsDryRunNotFound() {
        World.Tenant t1 = tenant();
        World.Tenant t2 = tenant();
        String dryRunId = upload(t2.admin, "generic-new.csv", resource("/import/generic-new.csv")).expect(200).str("$.dryRunId");

        assertError(confirm(t1.admin, dryRunId), 404, "NOT_FOUND");
        assertError(confirm(t1.admin, java.util.UUID.randomUUID().toString()), 404, "NOT_FOUND");
        assertThat(total(t1.admin)).isZero();
        assertThat(total(t2.admin)).isZero();
    }

    // ---------- permissions ----------

    @Test
    @DisplayName("REQ-MB-004: STAFF can neither upload nor confirm an import (403 FORBIDDEN), only ADMIN")
    void staffCannotImport() {
        World.Tenant t = tenant();
        World.Staff staff = staff(t);
        String dryRunId = upload(t.admin, "generic-new.csv", resource("/import/generic-new.csv")).expect(200).str("$.dryRunId");

        assertError(upload(staff.api, "generic-new.csv", resource("/import/generic-new.csv")), 403, "FORBIDDEN");
        assertError(confirm(staff.api, dryRunId), 403, "FORBIDDEN");
        assertThat(total(t.admin)).isZero();
    }

    @Test
    @DisplayName("REQ-MB-004: a MEMBER cannot import (403 FORBIDDEN) and without a session the answer is 401 UNAUTHENTICATED")
    void memberAndAnonymousCannotImport() {
        World.Tenant t = tenant();
        World.Member m = member(t);
        assertError(upload(m.api, "generic-new.csv", resource("/import/generic-new.csv")), 403, "FORBIDDEN");
        assertError(upload(anonymous(), "generic-new.csv", resource("/import/generic-new.csv")), 401, "UNAUTHENTICATED");
    }
}
