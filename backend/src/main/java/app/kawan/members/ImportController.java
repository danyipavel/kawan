package app.kawan.members;

import app.kawan.shared.error.ApiException;
import app.kawan.shared.security.AuthUser;
import app.kawan.shared.security.CurrentUser;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** MB-004: dry run ({@code POST /admin/imports}) and confirmation. ADMIN only (AccessRules). */
@RestController
class ImportController {
    private final ImportService imports;

    ImportController(ImportService imports) {
        this.imports = imports;
    }

    @PostMapping("/api/v1/admin/imports")
    Map<String, Object> upload(@RequestParam(name = "file", required = false) MultipartFile file,
                               @RequestParam(name = "format", required = false) String format) throws IOException {
        AuthUser admin = CurrentUser.require();
        UUID tenantId = admin.tenantIdOrNotFound();
        if (file == null) throw ApiException.validation("file");
        if (file.getSize() > ImportService.MAX_BYTES) throw new ApiException(app.kawan.shared.error.ErrorCode.FILE_TOO_LARGE);
        String f = format == null ? ImportService.GENERIC : format.strip();
        return ImportService.report(imports.dryRun(tenantId, admin.userId(), f, file.getBytes()));
    }

    @PostMapping("/api/v1/admin/imports/{dryRunId}/confirm")
    Map<String, Object> confirm(@PathVariable UUID dryRunId) {
        AuthUser admin = CurrentUser.require();
        return ImportService.summary(imports.confirm(admin.tenantIdOrNotFound(), admin.userId(), dryRunId));
    }
}
