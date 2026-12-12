package app.kawan.wellbeing;

import app.kawan.platform.api.LocationInfo;
import app.kawan.platform.api.LocationQuery;
import app.kawan.shared.audit.AuditAction;
import app.kawan.shared.audit.AuditService;
import app.kawan.shared.error.ApiException;
import app.kawan.shared.error.ErrorCode;
import app.kawan.shared.error.FieldErrors;
import app.kawan.shared.security.CurrentUser;
import app.kawan.shared.tenancy.CrossTenantGuard;
import app.kawan.shared.tenancy.TenantTx;
import app.kawan.shared.validation.Text;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * ADMIN configuration of the wellbeing module: crisis lines (REQ-WB-009), referral map (REQ-WB-010) and enabling or
 * disabling the discreet channel (REQ-PLT-008). Contact links are limited to https:, tel: and mailto: (NFR-004).
 */
@RestController
class WellbeingAdminController {
    static final Set<String> REFERRAL_TYPES = Set.of("PSYCHOLOGIST", "PSYCHIATRIST", "COUNSELLOR", "TELEHEALTH",
        "SUPPORT_GROUP", "HOSPITAL");
    private static final Pattern LANGUAGE = Pattern.compile("^[a-z]{2,3}(-[A-Za-z0-9]{2,8})?$");
    private static final String NEEDS_REVERIFICATION = "NEEDS_REVERIFICATION";

    record CrisisLineBody(String name, String contact, List<String> languages, String hours, String verifiedOn, Boolean active) {}

    record CrisisLineView(UUID id, UUID locationId, String name, String contact, List<String> languages, String hours,
                          String verifiedOn, boolean active, List<String> flags) {}

    record ReferralBody(String name, String type, List<String> languages, String costRange, String contact,
                        String licenceType, String verifiedOn, Boolean providerAgreed) {}

    record ReferralView(UUID id, UUID locationId, String name, String type, List<String> languages, String costRange,
                        String contact, String licenceType, String verifiedOn, boolean providerAgreed, List<String> flags) {}

    private static final RowMapper<ReferralRow> REFERRAL = (rs, n) -> new ReferralRow(rs.getObject("id", UUID.class),
        rs.getObject("location_id", UUID.class), rs.getString("name"), rs.getString("type"),
        Arrays.asList((String[]) rs.getArray("languages").getArray()), rs.getString("cost_range"), rs.getString("contact"),
        rs.getString("licence_type"), rs.getObject("verified_on", LocalDate.class), rs.getBoolean("provider_agreed"));

    record ReferralRow(UUID id, UUID locationId, String name, String type, List<String> languages, String costRange,
                       String contact, String licenceType, LocalDate verifiedOn, boolean providerAgreed) {}

    private final TenantTx tenantTx;
    private final JdbcClient jdbc;
    private final CrossTenantGuard guard;
    private final LocationQuery locations;
    private final CrisisLines crisisLines;
    private final Channel channel;
    private final AuditService audit;
    private final WbSupport support;

    WellbeingAdminController(TenantTx tenantTx, JdbcClient jdbc, CrossTenantGuard guard, LocationQuery locations,
                             CrisisLines crisisLines, Channel channel, AuditService audit, WbSupport support) {
        this.tenantTx = tenantTx;
        this.jdbc = jdbc;
        this.guard = guard;
        this.locations = locations;
        this.crisisLines = crisisLines;
        this.channel = channel;
        this.audit = audit;
        this.support = support;
    }

    private LocationInfo ownLocation(UUID locationId) {
        UUID tenantId = CurrentUser.require().tenantIdOrNotFound();
        return locations.find(tenantId, locationId).orElseThrow(() -> guard.notFound("location", locationId));
    }

    // ---------- crisis lines ----------

    private record ValidLine(String name, String contact, String[] languages, String hours, LocalDate verifiedOn, boolean active) {}

    private ValidLine validLine(CrisisLineBody body) {
        CrisisLineBody b = body == null ? new CrisisLineBody(null, null, null, null, null, null) : body;
        LocalDate verifiedOn = WbSupport.parseDate(b.verifiedOn());
        new FieldErrors()
            .check(Text.lengthBetween(b.name(), 1, 120), "name")
            .check(Text.isSafeContactLink(b.contact()) && b.contact().length() <= 300, "contact")
            .check(validLanguages(b.languages()), "languages")
            .check(Text.lengthBetween(b.hours(), 1, 80), "hours")
            .check(validVerifiedOn(verifiedOn), "verifiedOn")
            .check(b.active() != null, "active")
            .throwIfAny();
        return new ValidLine(Text.trim(b.name()), b.contact(), languages(b.languages()), Text.trim(b.hours()), verifiedOn, b.active());
    }

    private static boolean validLanguages(List<String> languages) {
        if (languages == null || languages.isEmpty() || languages.size() > 20) return false;
        for (String l : languages) if (l == null || !LANGUAGE.matcher(l.strip()).matches()) return false;
        return true;
    }

    private static String[] languages(List<String> languages) {
        return languages.stream().map(String::strip).distinct().toArray(String[]::new);
    }

    private boolean validVerifiedOn(LocalDate verifiedOn) {
        return verifiedOn != null && !verifiedOn.isAfter(support.latestToday()) && verifiedOn.getYear() >= 2000;
    }

    @PostMapping("/api/v1/admin/locations/{locationId}/crisis-lines")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, UUID> addCrisisLine(@PathVariable UUID locationId, @RequestBody(required = false) CrisisLineBody body) {
        LocationInfo location = ownLocation(locationId);
        ValidLine v = validLine(body);
        UUID id = UUID.randomUUID();
        tenantTx.run(location.tenantId(), () -> jdbc.sql("""
                insert into wb_crisis_line (id, tenant_id, location_id, name, contact, languages, hours, verified_on, active,
                                            created_at, updated_at)
                values (:id, :t, :l, :name, :contact, :languages, :hours, :verified, :active, :now, :now)""")
            .param("id", id).param("t", location.tenantId()).param("l", location.id()).param("name", v.name())
            .param("contact", v.contact()).param("languages", v.languages()).param("hours", v.hours())
            .param("verified", v.verifiedOn()).param("active", v.active()).param("now", WbSupport.utc(support.now()))
            .update());
        return Map.of("id", id);
    }

    @GetMapping("/api/v1/admin/locations/{locationId}/crisis-lines")
    List<CrisisLineView> crisisLines(@PathVariable UUID locationId) {
        LocationInfo location = ownLocation(locationId);
        LocalDate today = support.today(location.timeZone());
        return crisisLines.all(location.tenantId(), location.id()).stream()
            .map(l -> new CrisisLineView(l.id(), l.locationId(), l.name(), l.contact(), l.languages(), l.hours(),
                l.verifiedOn().toString(), l.active(),
                CrisisLines.stale(l.verifiedOn(), today) ? List.of(NEEDS_REVERIFICATION) : List.of()))
            .toList();
    }

    private UUID crisisLineLocation(UUID tenantId, UUID id) {
        return tenantTx.call(tenantId, () -> jdbc.sql("select location_id from wb_crisis_line where id = :id")
            .param("id", id).query(UUID.class).optional()).orElseThrow(() -> guard.notFound("wb_crisis_line", id));
    }

    @PutMapping("/api/v1/admin/crisis-lines/{id}")
    Map<String, UUID> updateCrisisLine(@PathVariable UUID id, @RequestBody(required = false) CrisisLineBody body) {
        UUID tenantId = CurrentUser.require().tenantIdOrNotFound();
        UUID locationId = crisisLineLocation(tenantId, id);
        ValidLine v = validLine(body);
        tenantTx.run(tenantId, () -> jdbc.sql("""
                update wb_crisis_line set name = :name, contact = :contact, languages = :languages, hours = :hours,
                       verified_on = :verified, active = :active, updated_at = :now where id = :id""")
            .param("id", id).param("name", v.name()).param("contact", v.contact()).param("languages", v.languages())
            .param("hours", v.hours()).param("verified", v.verifiedOn()).param("active", v.active())
            .param("now", WbSupport.utc(support.now())).update());
        locations.find(tenantId, locationId).ifPresent(channel::lapseIfNotReady);
        return Map.of("id", id);
    }

    @DeleteMapping("/api/v1/admin/crisis-lines/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteCrisisLine(@PathVariable UUID id) {
        UUID tenantId = CurrentUser.require().tenantIdOrNotFound();
        UUID locationId = crisisLineLocation(tenantId, id);
        tenantTx.run(tenantId, () -> jdbc.sql("delete from wb_crisis_line where id = :id").param("id", id).update());
        locations.find(tenantId, locationId).ifPresent(channel::lapseIfNotReady);
    }

    // ---------- referral map ----------

    private record ValidReferral(String name, String type, String[] languages, String costRange, String contact,
                                 String licenceType, LocalDate verifiedOn) {}

    private ValidReferral validReferral(ReferralBody body) {
        ReferralBody b = body == null ? new ReferralBody(null, null, null, null, null, null, null, null) : body;
        LocalDate verifiedOn = WbSupport.parseDate(b.verifiedOn());
        new FieldErrors()
            .check(Text.lengthBetween(b.name(), 1, 120), "name")
            .check(b.type() != null && REFERRAL_TYPES.contains(b.type()), "type")
            .check(validLanguages(b.languages()), "languages")
            .check(Text.lengthBetween(b.costRange(), 1, 80), "costRange")
            .check(Text.isSafeContactLink(b.contact()) && b.contact().length() <= 300, "contact")
            .check(Text.lengthBetween(b.licenceType(), 1, 80), "licenceType")
            .check(validVerifiedOn(verifiedOn), "verifiedOn")
            .check(Boolean.TRUE.equals(b.providerAgreed()), "providerAgreed")
            .throwIfAny();
        return new ValidReferral(Text.trim(b.name()), b.type(), languages(b.languages()), Text.trim(b.costRange()), b.contact(),
            Text.trim(b.licenceType()), verifiedOn);
    }

    @PostMapping("/api/v1/admin/locations/{locationId}/referrals")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, UUID> addReferral(@PathVariable UUID locationId, @RequestBody(required = false) ReferralBody body) {
        LocationInfo location = ownLocation(locationId);
        ValidReferral v = validReferral(body);
        UUID id = UUID.randomUUID();
        tenantTx.run(location.tenantId(), () -> jdbc.sql("""
                insert into wb_referral (id, tenant_id, location_id, name, type, languages, cost_range, contact, licence_type,
                                         verified_on, provider_agreed, created_at, updated_at)
                values (:id, :t, :l, :name, :type, :languages, :cost, :contact, :licence, :verified, true, :now, :now)""")
            .param("id", id).param("t", location.tenantId()).param("l", location.id()).param("name", v.name())
            .param("type", v.type()).param("languages", v.languages()).param("cost", v.costRange())
            .param("contact", v.contact()).param("licence", v.licenceType()).param("verified", v.verifiedOn())
            .param("now", WbSupport.utc(support.now())).update());
        return Map.of("id", id);
    }

    @GetMapping("/api/v1/admin/locations/{locationId}/referrals")
    List<ReferralView> referrals(@PathVariable UUID locationId) {
        LocationInfo location = ownLocation(locationId);
        LocalDate today = support.today(location.timeZone());
        List<ReferralView> out = new ArrayList<>();
        for (ReferralRow r : referralRows(location.tenantId(), location.id(), jdbc, tenantTx)) {
            out.add(new ReferralView(r.id(), r.locationId(), r.name(), r.type(), r.languages(), r.costRange(), r.contact(),
                r.licenceType(), r.verifiedOn().toString(), r.providerAgreed(),
                CrisisLines.stale(r.verifiedOn(), today) ? List.of(NEEDS_REVERIFICATION) : List.of()));
        }
        return out;
    }

    static List<ReferralRow> referralRows(UUID tenantId, UUID locationId, JdbcClient jdbc, TenantTx tenantTx) {
        return tenantTx.call(tenantId, () -> jdbc.sql("""
                select id, location_id, name, type, languages, cost_range, contact, licence_type, verified_on, provider_agreed
                  from wb_referral where location_id = :l order by name, id""")
            .param("l", locationId).query(REFERRAL).list());
    }

    private void requireReferral(UUID tenantId, UUID id) {
        boolean exists = tenantTx.call(tenantId, () -> jdbc.sql("select count(*) from wb_referral where id = :id")
            .param("id", id).query(Long.class).single() > 0);
        if (!exists) throw guard.notFound("wb_referral", id);
    }

    @PutMapping("/api/v1/admin/referrals/{id}")
    Map<String, UUID> updateReferral(@PathVariable UUID id, @RequestBody(required = false) ReferralBody body) {
        UUID tenantId = CurrentUser.require().tenantIdOrNotFound();
        requireReferral(tenantId, id);
        ValidReferral v = validReferral(body);
        tenantTx.run(tenantId, () -> jdbc.sql("""
                update wb_referral set name = :name, type = :type, languages = :languages, cost_range = :cost,
                       contact = :contact, licence_type = :licence, verified_on = :verified, updated_at = :now
                 where id = :id""")
            .param("id", id).param("name", v.name()).param("type", v.type()).param("languages", v.languages())
            .param("cost", v.costRange()).param("contact", v.contact()).param("licence", v.licenceType())
            .param("verified", v.verifiedOn()).param("now", WbSupport.utc(support.now())).update());
        return Map.of("id", id);
    }

    @DeleteMapping("/api/v1/admin/referrals/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteReferral(@PathVariable UUID id) {
        UUID tenantId = CurrentUser.require().tenantIdOrNotFound();
        requireReferral(tenantId, id);
        tenantTx.run(tenantId, () -> jdbc.sql("delete from wb_referral where id = :id").param("id", id).update());
    }

    // ---------- channel ----------

    @PostMapping("/api/v1/admin/locations/{locationId}/wellbeing/enable")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void enable(@PathVariable UUID locationId) {
        LocationInfo location = ownLocation(locationId);
        tenantTx.run(location.tenantId(), () -> {
            if (!channel.isReady(location)) throw new ApiException(ErrorCode.CHANNEL_NOT_READY);
            channel.setEnabled(location.tenantId(), location.id(), true);
        });
    }

    @PostMapping("/api/v1/admin/locations/{locationId}/wellbeing/disable")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void disable(@PathVariable UUID locationId) {
        LocationInfo location = ownLocation(locationId);
        tenantTx.run(location.tenantId(), () -> {
            channel.setEnabled(location.tenantId(), location.id(), false);
            audit.record(AuditAction.CHANNEL_DISABLED, location.id());
        });
    }
}
