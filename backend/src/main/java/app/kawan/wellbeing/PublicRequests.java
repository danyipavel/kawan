package app.kawan.wellbeing;

import app.kawan.platform.api.LocationInfo;
import app.kawan.platform.api.LocationQuery;
import app.kawan.shared.crypto.Hmac;
import app.kawan.shared.error.ApiException;
import app.kawan.shared.error.ErrorCode;
import app.kawan.shared.error.FieldErrors;
import app.kawan.shared.i18n.Languages;
import app.kawan.shared.ratelimit.RateLimiters;
import app.kawan.shared.ratelimit.SlidingWindowLimiter;
import app.kawan.shared.state.ResettableState;
import app.kawan.shared.tenancy.PlatformTx;
import app.kawan.shared.tenancy.TenantTx;
import app.kawan.shared.validation.Text;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.context.MessageSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The anonymous side of the discreet channel (REQ-WB-001, -002, -004; 13.1, 13.2), shared by the JSON API and the
 * HTML pages. Nothing here sees or stores an IP address, user agent, session or account: the client address only
 * becomes an hourly-rotated HMAC key of the in-memory limiters.
 */
@Component
class PublicRequests implements ResettableState {
    static final int MAX_MESSAGE = 2000;
    static final String CONSENT_VERSION = "wb-consent-v1";
    static final Duration MIN_FILL_TIME = Duration.ofSeconds(3);

    /** Submission data as it arrives from the JSON body or the HTML form. */
    record Submission(String discreetToken, String message, String email, String whatsapp, boolean consent, String website,
                      Long renderedAt) {}

    record Submitted(String trackingCode, LocationInfo location) {}

    record Reply(String at, String text) {}

    record CrisisLineView(String name, String contact, String hours, List<String> languages) {}

    record CrisisView(String emergencyNumber, String nationalEmergencyNumber, String crisisPageUrl, List<CrisisLineView> lines) {}

    record StatusView(String status, String statusText, List<Reply> replies, CrisisView crisis, String referralsUrl,
                      String keepCodeSafe) {}

    /** A located request for the status page (HTML needs the location for the crisis-first bar). */
    record Status(StatusView view, LocationInfo location, boolean canWrite) {}

    private final LocationQuery locations;
    private final Channel channel;
    private final CrisisLines crisisLines;
    private final RequestStore store;
    private final TrackingCodes codes;
    private final TenantTx tenantTx;
    private final PlatformTx platformTx;
    private final JdbcClient jdbc;
    private final MessageSource messages;
    private final WellbeingMails mails;
    private final WbSupport support;
    private final SlidingWindowLimiter perClient;
    private final SlidingWindowLimiter perLocation;
    private final SlidingWindowLimiter lookups;
    private final Map<UUID, Instant> capMailSent = new ConcurrentHashMap<>();

    PublicRequests(LocationQuery locations, Channel channel, CrisisLines crisisLines, RequestStore store, TrackingCodes codes,
                   TenantTx tenantTx, PlatformTx platformTx, JdbcClient jdbc, MessageSource messages, WellbeingMails mails,
                   WbSupport support, RateLimiters limiters) {
        this.locations = locations;
        this.channel = channel;
        this.crisisLines = crisisLines;
        this.store = store;
        this.codes = codes;
        this.tenantTx = tenantTx;
        this.platformTx = platformTx;
        this.jdbc = jdbc;
        this.messages = messages;
        this.mails = mails;
        this.support = support;
        this.perClient = limiters.create(5, Duration.ofMinutes(1));      // WB-001: 5 per minute per client and location
        this.perLocation = limiters.create(30, Duration.ofHours(1));     // 13.2: 30 per hour per location
        this.lookups = limiters.create(10, Duration.ofMinutes(1));       // WB-004 / 13.3: 10 per minute per client
    }

    @Override
    public void reset() { capMailSent.clear(); }

    // ---------- locations and crisis information ----------

    LocationInfo locationByToken(String discreetToken) {
        return locations.publicByDiscreetToken(discreetToken).orElseThrow(ApiException::notFound);
    }

    boolean enabled(LocationInfo location) { return channel.isEnabled(location.tenantId(), location.id()); }

    CrisisView crisis(LocationInfo location) {
        List<CrisisLineView> lines = crisisLines.active(location.tenantId(), location.id()).stream()
            .map(l -> new CrisisLineView(l.name(), l.contact(), l.hours(), l.languages())).toList();
        return new CrisisView(location.emergencyNumber(), CrisisLines.NATIONAL_FALLBACK, crisisPath(location), lines);
    }

    static String crisisPath(LocationInfo location) { return "/l/" + location.slug() + "/crisis"; }

    static String referralsPath(LocationInfo location) { return "/l/" + location.slug() + "/referrals"; }

    // ---------- submission ----------

    /**
     * Stores a request or refuses it. Order: unknown token 404, per-client limit 429, disabled channel 409, message
     * 422 INVALID_MESSAGE, contact 422 VALIDATION_FAILED, consent 422 CONSENT_REQUIRED, bot checks (answer like
     * success, store nothing), per-location cap 429.
     */
    Submitted submit(Submission s, String remoteAddress, String language) {
        LocationInfo location = locationByToken(s.discreetToken());
        String clientKey = codes.clientKey(remoteAddress) + ":" + location.id();
        if (perClient.count(clientKey) >= 5) throw new ApiException(ErrorCode.RATE_LIMITED);
        if (!enabled(location)) throw new ApiException(ErrorCode.CHANNEL_NOT_READY);
        if (!Text.lengthBetween(s.message(), 1, MAX_MESSAGE)) throw new ApiException(ErrorCode.INVALID_MESSAGE);

        String email = blankToNull(s.email());
        String whatsapp = blankToNull(s.whatsapp());
        new FieldErrors()
            .check(email == null || Text.isEmail(email), "contact.email")
            .check(whatsapp == null || Text.isE164(whatsapp), "contact.whatsapp")
            .throwIfAny();
        RequestStore.Contact contact = email == null && whatsapp == null ? null
            : new RequestStore.Contact(email == null ? null : Text.normalizeEmail(email), whatsapp == null ? null : whatsapp.strip());
        if (contact != null && !s.consent()) throw new ApiException(ErrorCode.CONSENT_REQUIRED);

        Instant now = support.now();
        String code = codes.generate();
        if (looksLikeBot(s, now)) {
            perClient.tryAcquire(clientKey);
            return new Submitted(code, location); // same answer as success, nothing stored (13.2)
        }
        if (perLocation.count(location.id().toString()) >= 30) {
            capReached(location, now);
            throw new ApiException(ErrorCode.RATE_LIMITED);
        }

        UUID tenantId = location.tenantId();
        UUID id = UUID.randomUUID();
        UUID statisticId = UUID.randomUUID();
        String month = now.atZone(location.timeZone()).format(DateTimeFormatter.ofPattern("yyyy-MM"));
        tenantTx.run(tenantId, () -> {
            jdbc.sql("insert into wb_statistic (id, tenant_id, location_id, month) values (:id, :t, :l, :m)")
                .param("id", statisticId).param("t", tenantId).param("l", location.id()).param("m", month).update();
            store.insert(tenantId, id, location.id(), statisticId, codes.hash(code), Languages.orDefault(language), now,
                now.plus(Duration.ofHours(location.responseWindowHours())), contact, CONSENT_VERSION);
            store.addMessage(tenantId, id, RequestStore.SUBMITTER, s.message().strip(), now);
        });
        perClient.tryAcquire(clientKey);
        perLocation.tryAcquire(location.id().toString());
        return new Submitted(code, location);
    }

    private static boolean looksLikeBot(Submission s, Instant now) {
        if (s.website() != null && !s.website().isEmpty()) return true;
        if (s.renderedAt() == null) return true;
        long elapsed = now.toEpochMilli() - s.renderedAt();
        return elapsed < MIN_FILL_TIME.toMillis();
    }

    /** 13.2: the per-location cap mails the admins at most once per hour, without content. */
    private void capReached(LocationInfo location, Instant now) {
        Instant[] send = new Instant[1];
        capMailSent.compute(location.id(), (k, last) -> {
            if (last == null || !now.isBefore(last.plus(Duration.ofHours(1))) || last.isAfter(now)) {
                send[0] = now;
                return now;
            }
            return last;
        });
        if (send[0] != null) {
            tenantTx.run(location.tenantId(), () -> mails.toStaff(mails.allAdmins(location.tenantId()), "cap", location.name()));
        }
    }

    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s; }

    // ---------- tracking code ----------

    private record Found(UUID tenantId, UUID requestId) {}

    /** Resolves a tracking code to its request (constant-time comparison of the HMAC), after the lookup limit. */
    private Found resolve(String trackingCode, String remoteAddress) {
        if (!lookups.tryAcquire(codes.clientKey(remoteAddress))) throw new ApiException(ErrorCode.RATE_LIMITED);
        String hash = codes.hash(trackingCode);
        if (hash == null) throw ApiException.notFound();
        record Row(UUID id, UUID tenantId, String hash) {}
        Row row = platformTx.call(() -> jdbc.sql("select id, tenant_id, code_hash from wb_request where code_hash = :h")
            .param("h", hash).query((rs, n) -> new Row(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class),
                rs.getString("code_hash"))).optional()).orElseThrow(ApiException::notFound);
        if (!Hmac.constantTimeEquals(row.hash(), hash)) throw ApiException.notFound();
        return new Found(row.tenantId(), row.id());
    }

    Status status(String trackingCode, String remoteAddress, Locale locale) {
        Found f = resolve(trackingCode, remoteAddress);
        return tenantTx.call(f.tenantId(), () -> {
            RequestStore.Request r = store.find(f.requestId()).orElseThrow(ApiException::notFound);
            LocationInfo location = locations.find(f.tenantId(), r.locationId()).orElseThrow(ApiException::notFound);
            List<Reply> replies = store.messages(f.tenantId(), r.id(), RequestStore.STAFF).stream()
                .map(m -> new Reply(WbSupport.iso(m.at()), m.text())).toList();
            String textKey = switch (r.status()) {
                case RequestStore.OPEN -> "wb.status.open";
                case RequestStore.ESCALATED -> "wb.status.escalated";
                case RequestStore.IN_PROGRESS -> "wb.status.inProgress";
                default -> r.staffReplied() ? "wb.status.closed" : "wb.status.closedNoReply";
            };
            StatusView view = new StatusView(r.status(), messages.getMessage(textKey, null, locale), replies, crisis(location),
                referralsPath(location), messages.getMessage("wb.status.keepSafe", null, locale));
            return new Status(view, location, !RequestStore.CLOSED.equals(r.status()));
        });
    }

    /** REQ-WB-004 follow-up message; activity for the 14-day timer (13.3); refused on CLOSED requests. */
    LocationInfo followUp(String trackingCode, String message, String remoteAddress) {
        Found f = resolve(trackingCode, remoteAddress);
        return tenantTx.call(f.tenantId(), () -> {
            RequestStore.Request r = store.lock(f.requestId()).orElseThrow(ApiException::notFound);
            LocationInfo location = locations.find(f.tenantId(), r.locationId()).orElseThrow(ApiException::notFound);
            if (RequestStore.CLOSED.equals(r.status())) throw new ApiException(ErrorCode.INVALID_TRANSITION);
            if (!Text.lengthBetween(message, 1, MAX_MESSAGE)) throw new ApiException(ErrorCode.INVALID_MESSAGE);
            Instant now = support.now();
            store.addMessage(f.tenantId(), r.id(), RequestStore.SUBMITTER, message.strip(), now);
            store.touch(r.id(), now);
            return location;
        });
    }

    /** REQ-WB-004 withdrawal: deletes the request at once in any status, including its statistic (13.3). */
    LocationInfo withdraw(String trackingCode, String remoteAddress) {
        Found f = resolve(trackingCode, remoteAddress);
        return tenantTx.call(f.tenantId(), () -> {
            RequestStore.Request r = store.lock(f.requestId()).orElseThrow(ApiException::notFound);
            LocationInfo location = locations.find(f.tenantId(), r.locationId()).orElseThrow(ApiException::notFound);
            store.delete(r, true);
            return location;
        });
    }
}
