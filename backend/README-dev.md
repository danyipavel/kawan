# Kawan backend – developer notes (core and platform contracts)

Short guide for the module developers (`app.kawan.members`, `app.kawan.bookings`, `app.kawan.wellbeing`).
Requirements: `docs/requirements/wave1.md` (section 13 wins), HTTP contract: `docs/api/contract.md`.

Run tests: `mvn -q -B test -Dtest='app.kawan.validation.platform.**' -Dsurefire.failIfNoSpecifiedTests=false`.

## Packages and migrations

| Package | Owner |
| --- | --- |
| `app.kawan.shared.*` | core (open module: everything is API) |
| `app.kawan.platform.api` | platform API for modules (`LocationQuery`, `MemberAccounts`, `StaffDirectory`, `TrainingQuery`, `UserAccessChanged`) |
| `app.kawan.platform.*` (rest) | platform internals – do not use from modules |
| `app.kawan.members` / `.bookings` / `.wellbeing` | modules |

Flyway versions: core/platform `V1–V9`, members `V10–V19`, bookings `V20–V29`, wellbeing `V30–V39`.
JPA is not on the classpath; use `JdbcClient` with named parameters (never concatenate values into SQL).

## Database scope: TenantTx and PlatformTx (row-level security)

Every tenant-owned table has `tenant_id uuid not null` and, in its migration:

```sql
SELECT kawan_enable_tenant_rls('my_table');   -- ENABLE + FORCE RLS, policies for kawan_app and kawan_platform
```

Roles: `kawan_app` (tenant work, sees only `app.tenant_id`), `kawan_platform` (privileged cross-tenant path),
`kawan_retention` (may delete audit rows). Default privileges give `kawan_app`/`kawan_platform` DML on every
new table. The tests connect as superuser, which bypasses RLS – RLS is enforced only because all work runs
through one of these two helpers (`app.kawan.shared.tenancy`):

* **`TenantTx`** – `tenantTx.call(tenantId, () -> ...)` / `tenantTx.inCurrentTenant(() -> ...)` opens a
  transaction with `SET LOCAL ROLE kawan_app` and `set_config('app.tenant_id', …, true)`. Use it for every
  request and for every per-tenant job iteration. Same-tenant nesting joins; anything else fails fast. Do not
  use `@Transactional`. `inCurrentTenant` throws `404 NOT_FOUND` for a user without tenant (PLATFORM_ADMIN).
* **`PlatformTx`** – privileged (`kawan_platform`), always its own transaction. Only for things that are
  cross-tenant by nature: resolving a public token/slug to its tenant (`LocationQuery.public*`), login by
  email, tenant creation, incident report, listing tenants. Resolve the tenant, then continue in `TenantTx`.
* **`CrossTenantGuard.notFound("table", id)`** – returns the `404` to throw when an ID is not in the caller's
  tenant and writes `ACCESS_DENIED_CROSS_TENANT` if it exists in another tenant:
  `repo.find(id).orElseThrow(() -> guard.notFound("member", id))` (call it outside or inside TenantTx).
* Code that runs SQL outside both helpers works in tests (superuser) but sees nothing in production (owner with
  forced RLS) – always use the helpers.

## Jobs

`@Scheduled(cron = "...")` methods on beans (never fixed-rate: tests run every scheduled task directly), read the
injected `Clock`, are idempotent, and loop tenants with `TenantJobs.forEachTenant("name", tenantId -> ...)`.
Example: `shared.audit.AuditRetentionJob` (deletes audit rows older than one year as `kawan_retention`).

## Security (`app.kawan.shared.security`)

* All paths and their roles are declared in **`AccessRules`** (capability matrix, section 9). Undeclared paths
  answer `403 FORBIDDEN`; a new endpoint needs a rule there.
* Refusals are produced by the filter chain, before your controller runs: no session `401 UNAUTHENTICATED`,
  expired `401 SESSION_EXPIRED` (idle 30 min / absolute 12 h, measured with the injected clock), wrong role
  `403 FORBIDDEN`, staff without TOTP `403 TOTP_ENROLMENT_REQUIRED`, missing CSRF `403 FORBIDDEN`.
* **PLATFORM_ADMIN and tenant data:** rules registered with `tenantData(...)` (all member, booking and wellbeing
  paths, `/admin/members/**`, `/admin/imports/**`, `/admin/wellbeing/stats`) answer `404 NOT_FOUND` to a
  PLATFORM_ADMIN at the security layer, so modules never see one there. Defence in depth: get the tenant via
  `CurrentUser.require().tenantIdOrNotFound()` or `TenantTx.inCurrentTenant`.
* **`CurrentUser.require()`** returns `AuthUser(userId, role, tenantId, locationIds, language, totpEnrolled,
  enrolmentPending)`, reloaded from the database per request (role/location changes apply immediately).
  Never take tenant or location from headers, paths or bodies.
* CSRF: cookie `XSRF-TOKEN` / header `X-XSRF-TOKEN`; `/api/v1/requests/**` and `/r/**` are exempt and ignore any
  session (`AccessRules.ignoresSession`).
* Headers (CSP, HSTS on HTTPS, nosniff, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`) are set for
  every response, including errors.

## Errors (`app.kawan.shared.error`)

Throw `new ApiException(ErrorCode.X)` or `ApiException.validation("field", ...)` (or collect with `FieldErrors`).
`ErrorCode` holds the whole catalogue with HTTP status. Rendering: `application/problem+json` with `code`,
`title`, `status`, `correlationId`, and `fields` only for `VALIDATION_FAILED` on `/api/**`; the HTML error page
(`templates/error-page.html`, shared layout) on page paths. Bean validation and JSON type errors become `422`
with the JSON field names; unknown JSON fields are ignored (annotate a DTO with
`@JsonIgnoreProperties(ignoreUnknown = false)` where the spec demands rejection, e.g. WB-008). Never put values
into exceptions; unexpected exceptions are logged by class name only (`SafeThrowables`).

## Audit (`app.kawan.shared.audit`)

`auditService.record(AuditAction.X, recordId)` – actor and tenant from `CurrentUser`; joins the running
`TenantTx`. `record(action, tenantId, actorId, recordId)` for jobs; `recordIndependently(...)` for refusals that
must survive a rollback. IDs only, never content. `audit_log` is append-only for the application roles.

## Crypto (`app.kawan.shared.crypto`)

* `FieldCrypto.encrypt(tenantId, plaintext, aad)` / `decrypt(...)` (and `encryptString`/`decryptString`):
  AES-256-GCM, random 96-bit nonce, per-tenant data key wrapped by `kawan.crypto.kek`. Use
  `FieldCrypto.aad(tenantId, recordId, "field")` as associated data. `destroyDataKey(tenantId)` crypto-shreds.
* `Hmac.hex(purpose, value)` – HMAC-SHA-256 with `kawan.hmac-secret`, one purpose per use (tracking codes,
  hourly client keys: `hmac.hex("client-ip:" + hour, ip)`). `Hmac.constantTimeEquals` for comparisons.
* `Tokens.random(bytes)` – secure random, URL-safe.

## In-memory, clock-bound state: `ResettableState`

Rate limiters, lockout counters and replay caches live in memory and depend on the injected clock. Tests move
the clock back to the same instant before every test, so **every such bean implements
`app.kawan.shared.state.ResettableState`**; `IntegrationTest` resets all of them before each test. For limits
(WB-001: 5/min per client and location, WB-004: 10/min per client) use
`RateLimiters.create(max, window)` → `SlidingWindowLimiter.tryAcquire(key)`, which is already resettable and
uses the "within" rule (an event counts while `now < t + window`).

## Mail (`app.kawan.shared.notify`)

`Mails.sendAfterCommit(to, subject, body)` (sends after the current transaction commits) over the `Mailer`
interface (`SmtpMailer` in production, `RecordingMailer` in tests). Links with tokens only via
`Links.withToken(path, token)` (`kawan.base-url`). Never put wellbeing content, contact details, passwords or
other people's data into a mail.

## Platform API for modules (`app.kawan.platform.api`)

* `MemberAccounts` – members module: `createMemberAccount(tenantId, accountId = memberId, email, language)`
  (inside the member-creating `TenantTx`; sends the 72 h invitation after commit; `409 EMAIL_TAKEN` if any
  account of the tenant has the email), `changeEmail`, `disable`, `erase`.
* `LocationQuery` – `find/list/findByCheckinToken` (tenant scope), `publicBySlug/publicByDiscreetToken`
  (anonymous pages). `LocationInfo` carries time zone, emergency number, response window and opening hours.
* `TrainingQuery.isTrained(tenantId, userId, date)` / `isTrained(userId, date)` (inside a TenantTx) /
  `trainedUsers(tenantId, date)` – valid from `trainedOn` through `trainedOn + 12 months − 1 day`.
* `StaffDirectory.admins(tenantId)` / `staffAndAdmins(tenantId)` – for notification mails.
* `UserAccessChanged(tenantId, userId)` – Spring event published after an admin changes a user's role or
  locations (wellbeing: return claims to `ESCALATED`).

## Pages and i18n

* Bundles `messages.properties` (en), `messages_id.properties`, `messages_cs.properties`: every key in all three.
* Language: `?lang=` switcher, else (non-public pages) the user's language, else `Accept-Language` by q-value
  (ties keep header order), else `en` (`shared.i18n.KawanLocaleResolver`, `Languages`).
* Layout: `templates/layout.html`, used as
  `<html th:replace="~{layout :: page(~{::title}, ~{::main})}">`. It sets `<html lang>`, the language switcher,
  external CSS only, and the footer with the source link (AGPL-3.0 §13) and – when the model has
  `privacySlug` (the location slug) – the link to `/l/{slug}/privacy`. Put `privacySlug` on every public
  wellbeing page. No inline scripts, styles or event handlers (CSP).
* `${kawanPage.date(localDate)}` formats dates as `d MMM yyyy` in the page language.
* HTML error pages: `ErrorPages.page(code)` returns the shared error view; add model attributes (crisis lines)
  before returning it from a wellbeing exception handler.

## Logging (NFR-003)

Never log request bodies, emails, IPs, tokens, tracking codes or exception messages. Tomcat access logs are off.
