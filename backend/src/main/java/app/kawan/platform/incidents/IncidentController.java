package app.kawan.platform.incidents;

import app.kawan.shared.audit.AuditAction;
import app.kawan.shared.error.FieldErrors;
import app.kawan.shared.tenancy.PlatformTx;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * NFR-007 incident support: for a time range, the tenants and data categories touched according to the audit
 * log. IDs and categories only, never content. PLATFORM_ADMIN only (cross-tenant by nature: PlatformTx).
 */
@RestController
class IncidentController {
    record TenantCategories(UUID tenantId, List<String> categories) {}

    private final PlatformTx platformTx;
    private final JdbcClient jdbc;

    IncidentController(PlatformTx platformTx, JdbcClient jdbc) {
        this.platformTx = platformTx;
        this.jdbc = jdbc;
    }

    @GetMapping("/api/v1/platform/incidents")
    List<TenantCategories> report(@RequestParam(required = false) String from, @RequestParam(required = false) String to) {
        Instant start = parse(from);
        Instant end = parse(to);
        new FieldErrors().check(start != null, "from").check(end != null && (start == null || end.isAfter(start)), "to")
            .throwIfAny();
        record Row(UUID tenantId, String action) {}
        List<Row> rows = platformTx.call(() -> jdbc.sql("""
                select distinct tenant_id, action from audit_log
                 where tenant_id is not null and occurred_at >= :from and occurred_at < :to""")
            .param("from", LocalDateTime.ofInstant(start, ZoneOffset.UTC)).param("to", LocalDateTime.ofInstant(end, ZoneOffset.UTC))
            .query((rs, n) -> new Row(rs.getObject("tenant_id", UUID.class), rs.getString("action"))).list());
        Map<UUID, Set<AuditAction.Category>> byTenant = new LinkedHashMap<>();
        for (Row r : rows) {
            AuditAction action;
            try {
                action = AuditAction.valueOf(r.action());
            } catch (IllegalArgumentException e) {
                continue;
            }
            byTenant.computeIfAbsent(r.tenantId(), k -> EnumSet.noneOf(AuditAction.Category.class)).add(action.category());
        }
        List<TenantCategories> out = new ArrayList<>();
        byTenant.forEach((t, c) -> out.add(new TenantCategories(t, c.stream().map(Enum::name).toList())));
        return out;
    }

    private static Instant parse(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            return OffsetDateTime.parse(s).toInstant();
        } catch (DateTimeParseException e) {
            try {
                return Instant.parse(s);
            } catch (DateTimeParseException e2) {
                return null;
            }
        }
    }
}
