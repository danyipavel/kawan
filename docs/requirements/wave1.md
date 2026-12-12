# Kawan – Wave 1 requirements

Version 3, 2026-12-12. Section 13 overrides earlier sections where they differ. Revised after review by the product-owner, business-analyst, security-engineer,
privacy-legal and mental-health-safety agents (see `docs/reviews/2026-12-12-requirements-v1.md`).
Owner: Pavel (product). Items marked **(lawyer)** need confirmation by a licensed lawyer before the pilot.

Wave 1 makes Kawan good enough for a small independent coworking (30–300 members, 1–3 locations) to
switch from Nexudus or Cobot, plus the wellbeing core. It ships in two increments:

- **Increment 1a – test environment, trial only.** Platform, members, plans and contracts, bookings,
  check-in, wellbeing core, i18n. No money moves, so 1a is not a switch-over from another system.
- **Increment 1b.** Invoicing and payments (Stripe, Xendit with QRIS), CRM leads, community, reports.
  Wave-1 parity, and the start of wave 2, require both 1a and 1b to be accepted.

## 1. Conventions

- **Roles:** `MEMBER` (identified member with an account), `ANONYMOUS` (no login, including members using the
  discreet channel), `STAFF`, `ADMIN` (coworking admin), `PLATFORM_ADMIN`. `BUDDY` is wave 2.
- **Tenant and location** are always derived on the server from the authenticated principal, never from a
  header, subdomain, path or body value. Public `/l/{locationSlug}/**` pages expose only public data.
- **Deny by default:** every endpoint declares the roles allowed; everything else answers `403 FORBIDDEN`.
- **Not found vs forbidden:** a record that exists but belongs to another tenant, or (for wellbeing) to a
  location or claim the caller has no right to, answers `404 NOT_FOUND`, so its existence is not revealed.
- **Time:** instants are stored in UTC and shown in the location's time zone (default `Asia/Makassar`).
  API inputs for bookings are ISO-8601 local date-times interpreted in the location time zone. All rules
  with durations use an injectable clock. "Within N hours" means `now < start + N h`; "after the deadline"
  means `now > deadline`.
- **Money:** integer minor units plus ISO 4217 currency; IDR has 0 minor units. Every division rounds half
  up to a whole minor unit.
- **Credits:** stored in hundredths of a credit. A booking costs `creditsPerHour × minutes / 60`, rounded up
  to 0.01.
- **Text length** is counted in Unicode code points after trimming leading and trailing whitespace.
- **Pagination:** `page` (from 0) and `size` (default 20, 1–100); `size` outside 1–100 answers
  `422 VALIDATION_FAILED`.
- **Errors** are `application/problem+json` with `code`, `title`, `correlationId` and, for
  `VALIDATION_FAILED` only, `fields` (array of field names); never a stack trace, SQL, values or personal data.

### 1.1 Error catalogue

| Code | HTTP | Used by |
| --- | --- | --- |
| `UNAUTHENTICATED` | 401 | any protected endpoint without a valid session |
| `SESSION_EXPIRED` | 401 | PLT-002 |
| `INVALID_CREDENTIALS` | 401 | PLT-002, PLT-006 |
| `ACCOUNT_LOCKED` | 423 | PLT-002 |
| `TOTP_ENROLMENT_REQUIRED` | 403 | PLT-002 |
| `FORBIDDEN` | 403 | PLT-003 |
| `TRAINING_REQUIRED` | 403 | WB-005 |
| `NOT_FOUND` | 404 | PLT-001, WB-003, WB-004 |
| `VALIDATION_FAILED` | 422 | any malformed or out-of-range field (response lists field names, not values) |
| `EMAIL_TAKEN` | 409 | MB-001 |
| `MEMBERSHIP_OVERLAP` | 409 | PL-002 |
| `INVALID_END_DATE` | 422 | PL-004 |
| `BOOKING_CONFLICT` | 409 | BK-002 |
| `OUTSIDE_OPENING_HOURS` | 422 | BK-003 |
| `INVALID_TIME_RANGE` | 422 | BK-003 |
| `BOOKING_IN_PAST` | 422 | BK-003 |
| `NO_ACTIVE_MEMBERSHIP` | 422 | BK-003 |
| `CANCELLATION_NOT_ALLOWED` | 409 | BK-005 |
| `NO_ACCESS_TODAY` | 403 | CI-001, MB-003, PL-004 |
| `INVALID_MESSAGE` | 422 | WB-001, WB-004, WB-013 |
| `CONSENT_REQUIRED` | 422 | WB-002 |
| `RATE_LIMITED` | 429 | WB-001, WB-004, PLT-002 |
| `ALREADY_CLAIMED` | 409 | WB-006 |
| `INVALID_TRANSITION` | 409 | WB-011 |
| `CHANNEL_NOT_READY` | 409 | PLT-008 |
| `ERASURE_BLOCKED` | 409 | MB-005 |
| `IMPORT_CONFLICT` | – | MB-004 reject reason |
| `LINK_INVALID` | 410 | PLT-006 (expired or used invitation or reset link) |
| `SLUG_TAKEN` | 409 | PLT-007 |
| `MEMBER_RESTRICTED` | 403 | MB-005, BK-003, CI-001 |
| `MEMBER_INACTIVE` | 422 | PL-002 |
| `SELF_TRAINING_NOT_ALLOWED` | 403 | WB-005 |
| `FILE_TOO_LARGE` | 413 | MB-004 |
| `DRY_RUN_EXPIRED` | 410 | MB-004 |

## 2. Platform and tenancy (PLT) – increment 1a

### REQ-PLT-001 Tenant isolation
As a coworking admin I want my data separated from other coworkings.
- Given tenants T1 and T2, when any user of T1 requests a resource of T2 by ID, then `404 NOT_FOUND`.
- Given tenants T1 and T2, when any user of T1 lists any collection, then no item of T2 is returned.
- Given a background job (escalation, retention, reminders), when it runs, then every query it makes is
  scoped to one tenant at a time.
- Given `PLATFORM_ADMIN`, when it calls any member, booking or wellbeing endpoint of a tenant, then
  `404 NOT_FOUND`. `PLATFORM_ADMIN` only manages tenants (PLT-007).
- Given the database, when tenant-owned tables are inspected, then row-level security is enabled on them.

### REQ-PLT-002 Staff and admin login with mandatory 2FA
As a coworking admin I want staff accounts protected by a second factor.
- Applies to `STAFF`, `ADMIN` and `PLATFORM_ADMIN`.
- Given a password shorter than 12 characters or on the breached-password list shipped with the app, when it
  is set, then `422 VALIDATION_FAILED`.
- Given an account without enrolled TOTP, when it logs in with a correct password, then every endpoint other
  than TOTP enrolment answers `403 TOTP_ENROLMENT_REQUIRED`.
- Given an enrolled account, when it logs in with a correct password and a wrong or already used TOTP code,
  then `401 INVALID_CREDENTIALS` and no session is created.
- Given an unknown email, when someone logs in, then the response is identical to a wrong password.
- Given the 5th failed login for one account within 15 minutes, when any further login (even correct)
  arrives during the next 15 minutes, then `423 ACCOUNT_LOCKED`.
- Given more than 20 login attempts from one client within 1 minute, when the next arrives, then
  `429 RATE_LIMITED`.
- Given a successful login, when the session starts, then a new session ID is issued and the cookie is
  `Secure; HttpOnly; SameSite=Lax`.
- Given a session idle for more than 30 minutes, or older than 12 hours, when the next request arrives,
  then `401 SESSION_EXPIRED`.
- Given TOTP enrolment, when it completes, then 10 single-use recovery codes are shown once.
- Given an admin resets another user's 2FA, when it happens, then an audit entry `TOTP_RESET` is written.

### REQ-PLT-003 Roles
- Given `STAFF`, when it calls an `/admin/**` endpoint, then `403 FORBIDDEN`.
- Given `MEMBER`, when it calls a `/staff/**` or `/admin/**` endpoint, then `403 FORBIDDEN`.
- Given no session, when anyone calls a protected endpoint, then `401 UNAUTHENTICATED`.
- The capability matrix in section 9 is authoritative and every row is covered by a test.

### REQ-PLT-004 Audit log
- Given any of these events, when it happens, then an audit entry stores actor ID, action, record ID, tenant
  and time, and never message, contact or personal content: `LOGIN_SUCCESS`, `LOGIN_FAILURE`,
  `ACCOUNT_LOCKED`, `TOTP_ENROLLED`, `TOTP_RESET`, `ROLE_CHANGED`, `TRAINING_RECORDED`,
  `WB_REQUEST_VIEWED`, `WB_REQUEST_CLAIMED`, `WB_STATUS_CHANGED`, `WB_REPLY_SENT`, `ACUTE_DANGER_SHOWN`,
  `MEMBER_EXPORTED`, `MEMBER_ERASED`, `MEMBER_IMPORT_APPLIED`, `ACCESS_DENIED_CROSS_TENANT`.
- Given the application database user, when it tries to `UPDATE` or `DELETE` an audit row, then the
  database refuses it.
- Given an audit entry older than 1 year, when the retention job runs, then it is deleted.

### REQ-PLT-005 Health and readiness
- Given a reachable database, when `GET /actuator/health/readiness` is called, then `200` with `UP`.
- Given an unreachable database, when it is called, then `503` with `DOWN`.

### REQ-PLT-006 Member accounts
As a member I want to log in to book and check in.
- Given a member created by staff (MB-001), when it is created, then an invitation email with a single-use
  link valid 72 hours lets the member set a password.
- Given a correct email and password, when a member logs in, then a member session starts; 2FA is optional
  for members. Lockout, throttling and session rules of PLT-002 apply.
- Given a password-reset request, when it is made, then a single-use link valid 1 hour is emailed; the
  response is identical whether or not the email exists.

### REQ-PLT-007 Tenants and locations
- Given `PLATFORM_ADMIN`, when it creates a tenant with name, country and first admin email, then the
  tenant exists and the admin receives an invitation.
- Given `ADMIN`, when it creates or edits a location, then it sets name, slug (unique per platform), address,
  time zone, emergency number, wellbeing response window in hours (1–48, default 24), and opening hours.
- Given a location, when it is created, then it gets a random check-in QR token and a random
  discreet-channel QR token; the admin can rotate either, after which the old token answers `404`.

### REQ-PLT-008 Wellbeing channel readiness
- Given a location, when the admin enables the discreet channel, then it is refused with
  `409 CHANNEL_NOT_READY` unless the location has an emergency number, at least one active crisis line
  (WB-009) and at least one staff member with valid training (WB-005).
- Given a disabled channel, when anyone opens its QR page, then the crisis lines are shown and a short text
  says the channel is not available at this location.

### REQ-PLT-009 Privacy notice and source offer
- Given a tenant, when the admin saves a privacy notice (in `en` and `id`), then it is linked from member
  login, member pages and every public wellbeing page. A default template is provided **(lawyer)**.
- Given any page, when it renders, then the footer links to the Kawan source code (AGPL-3.0 §13).

## 3. Members (MB) – increment 1a

### REQ-MB-001 Create member
As staff I want to register a member.
- Given full name (1–120), email, optional phone, optional company and a confirmation that the member is
  18 or older, when staff creates the member, then status is `ACTIVE` and the member number is the next
  integer in the tenant, starting at 1.
- Given an email that matches, case-insensitively, any member of the same tenant (active or inactive), when
  staff creates a member, then `409 EMAIL_TAKEN`. The same email in another tenant is allowed.

### REQ-MB-002 Search and list members
- Given members, when staff searches by part of the name or email (case-insensitive), then matching members
  of the own tenant are returned sorted by full name ascending, then member number. An empty query lists all.

### REQ-MB-003 Deactivate member
- Given an active member, when staff deactivates the member on a date, then status becomes `INACTIVE`,
  active memberships end on that date, bookings starting after now are cancelled with credits returned in
  full, a booking in progress stays, and check-in answers `403 NO_ACCESS_TODAY`.

### REQ-MB-004 Import members from CSV
- Only `ADMIN`. Files up to 5 MB and 5,000 rows, UTF-8, comma or semicolon separated. Column mappings for
  Nexudus and Cobot exports are defined in `docs/requirements/import-formats.md` with sample fixtures.
- Given an uploaded file, when it is processed, then a dry run returns a report (create, update, skip,
  reject with reason code) and a dry-run ID valid 1 hour; nothing is written.
- Given a dry-run ID, when the admin confirms it within 1 hour, then the reported creates and updates are
  applied and an audit entry is written. Updates overwrite only mapped fields.
- Given a row whose external ID matches member A and whose email matches member B, when processed, then
  the row is rejected with reason `IMPORT_CONFLICT`.
- Given the same file imported twice, when the second import runs, then nothing new is created.
- Given an import or expired dry run, when it ends, then the uploaded file is deleted.
- Only the fields of MB-001 plus external ID are imported.

### REQ-MB-005 Member rights: access, rectification, export, erasure
- Given a member, when staff edit the member's fields, then the change is saved (rectification).
- Given a member, when the admin requests an export, then a JSON download contains profile, memberships,
  bookings and check-ins; it is delivered directly, not stored, and audited. Wellbeing requests are never
  linked to members, so they are not part of it.
- Given a member with charges not yet invoiced (1a) or unpaid invoices (1b), when the admin erases the
  member, then `409 ERASURE_BLOCKED` and the member is marked restricted (no new bookings or check-ins).
- Given a member without such charges, when the admin erases the member, then name, email, phone, company
  and external ID are deleted, bookings and check-ins keep an anonymous reference, and the account is
  disabled.
- Given any rights request, when it is recorded, then its request date and completion date are stored.

### REQ-MB-006 Retention of member data
- Given check-ins older than 24 months, when the retention job runs, then they are deleted. **(lawyer)**
- Given a member inactive for more than 24 months without blocking charges, when the job runs, then the
  member is erased as in MB-005. **(lawyer)**

## 4. Plans, memberships and contracts (PL) – increment 1a

### REQ-PL-001 Define plans
- Given an admin, when they create a plan with name, price (minor units), currency, period (`MONTH`,
  `WEEK`, `DAY`), credits per period, access type (`FLEX_DESK`, `FIXED_DESK`, `PRIVATE_OFFICE`,
  `DAY_PASS`), and optional contract terms (minimum term in periods, notice period in days), then the plan
  can be assigned.
- Given a plan with active memberships, when the admin changes its price, then existing memberships keep
  their price until their next renewal and new memberships use the new price.

### REQ-PL-002 Assign membership
- Given an active member and a plan, when staff assigns it from a start date, then the membership is
  `SCHEDULED` before that date and `ACTIVE` from 00:00 location time on that date.
- Given a member with any membership whose period overlaps, when staff assigns another one, then
  `409 MEMBERSHIP_OVERLAP`. Day passes do not count as overlapping.

### REQ-PL-003 Periods, renewal and credits
- A monthly period starts on the start day of each month; if that day does not exist, on the last day of
  the month. Weekly and daily periods follow the same rule.
- Given an active membership, when a new period starts, then the membership renews automatically unless it
  is cancelled, the credit balance is reset to the plan's credits (unused credits expire), and the current
  plan price applies.

### REQ-PL-004 Cancel membership
- Given an active membership, when staff cancel it with an end date, then the end date must be today or
  later and not earlier than start + minimum term, and must respect the notice period counted from today;
  otherwise `422 INVALID_END_DATE`.
- Given a cancelled membership, when the end date has passed (after 23:59:59 location time on the end
  date), then status is `ENDED`, check-in answers `403 NO_ACCESS_TODAY` and bookings after the end date are
  cancelled with credits returned.

### REQ-PL-005 Day pass
- Given a day-pass plan, when staff sell a day pass for a date, then the member may check in and book on
  that date only (location time zone).

## 5. Bookings (BK) – increment 1a

### REQ-BK-001 Bookable resources
- Given an admin, when they create a resource (meeting room, desk, phone booth) with capacity, hourly
  price, credits per hour and opening hours per weekday (a weekday without hours is closed), then it can be
  booked. A resource is always booked as one unit; capacity is informational.

### REQ-BK-002 Prevent double booking
As a member I want my booking to be guaranteed.
- Given a room booked 10:00–11:00, when anyone books 10:30–11:30, then `409 BOOKING_CONFLICT`.
- Given a room booked 10:00–11:00, when someone books 11:00–12:00, then it succeeds.
- Given two concurrent requests for the same free slot, when both are processed, then exactly one succeeds
  and the other gets `409 BOOKING_CONFLICT`.
- Given a cancelled booking 10:00–11:00, when someone books 10:00–11:00, then it succeeds.

### REQ-BK-003 Validity
Validations apply in this order and the first failure is returned:
1. End not after start, start and end on different dates, minutes not multiples of 15, or duration under
   15 minutes: `422 INVALID_TIME_RANGE`.
2. Start before now: `422 BOOKING_IN_PAST`.
3. Outside opening hours or on a closed weekday: `422 OUTSIDE_OPENING_HOURS`.
4. Member without an active membership or day pass on that date: `422 NO_ACTIVE_MEMBERSHIP`.
5. Overlap: `409 BOOKING_CONFLICT`.

### REQ-BK-004 Credits first, then charge
- Given a member with 3.00 credits and a room at 2 credits per hour, when they book 1 hour, then 2.00
  credits are used and the charge is 0.
- Given a member with 1.00 credit and a room at 2 credits and 100,000 IDR per hour, when they book 1 hour,
  then 1.00 credit is used and a charge of 50,000 IDR is recorded for invoicing (uncovered share of the
  price, rounded half up).
- Given a plan with 0 credits, when the member books, then the full price is charged.
- Credits of the period containing the booking date are used.

### REQ-BK-005 Cancel booking
- Given a booking starting more than 24 hours from now, when the member or staff cancel it, then status is
  `CANCELLED`, credits are returned in full and the charge is removed.
- Given a booking starting 24 hours or less from now, when the member cancels, then status is `CANCELLED`
  and credits and charge stay. When staff cancel with `refund=true`, credits are returned, the charge is
  removed and an audit entry is written.
- Given a booking that has started or ended, when anyone cancels it, then `409 CANCELLATION_NOT_ALLOWED`.

## 6. Check-in (CI) – increment 1a

### REQ-CI-001 Check-in by QR
- Given a logged-in member with an active membership or day pass for today, when they open the location's
  check-in QR URL, then a check-in is recorded; a second check-in on the same day returns the existing one.
- Given a member without access today, when they scan, then `403 NO_ACCESS_TODAY`; no notification is sent.
- Given no session, when someone opens the URL, then they are sent to login and back afterwards.

### REQ-CI-002 Who is here today
- Given check-ins today, when staff open the presence list for their location, then today's members are
  listed newest first.

### REQ-CI-003 Length of stay
- Given a member, when staff view the profile, then it shows the number of completed calendar months
  between the first check-in date and today (location time zone), or "no check-ins yet".
  Example: first check-in 15 March, today 14 May gives 1; today 15 May gives 2.

## 7. Wellbeing core (WB) – increment 1a

### 7.1 Access matrix (authoritative)

| Operation | Trained STAFF of the location | Trained ADMIN of the tenant | Untrained STAFF or ADMIN | Other location or tenant | PLATFORM_ADMIN | Submitter (tracking code) |
| --- | --- | --- | --- | --- | --- | --- |
| List queue (metadata only: ID, location, status, age, deadline, claimed by) | yes | yes | `403 TRAINING_REQUIRED` | `404` / not listed | `404` | – |
| View content of an unclaimed request | no | no | `403 TRAINING_REQUIRED` | `404` | `404` | own only |
| Claim `OPEN` or `ESCALATED` | yes | yes | `403 TRAINING_REQUIRED` | `404` | `404` | – |
| View content, reply, protocol steps, close | claimer only | claimer only | `403 TRAINING_REQUIRED` | `404` | `404` | view and reply own |
| Withdraw | – | – | – | – | – | own |

A trained user who is not the claimer gets `404 NOT_FOUND` for content endpoints.

### REQ-WB-001 Discreet request
As an anonymous member I want to send a private message to trained staff.
- Given the location's discreet-channel page, when it loads (in `en`, `id` or `cs`), then before the form it
  shows, in this order: the location's emergency number and a crisis-lines link as the first interactive
  element; the sentence that the form is not monitored around the clock and is not an emergency service;
  the location's response window (for example "a reply within 24 hours"); who can read the message
  (trained staff at this location, or an admin if nobody replies in time); that privacy is kept except when
  someone's safety is at risk; and that the service is for adults, with a link for under-18s to the crisis
  lines. These texts cannot be removed by the tenant.
- Given a message of 1–2000 code points, when it is submitted, then the request is stored `OPEN` with
  deadline = submission time + the response window, and the submitter receives a tracking code.
- Given an empty, whitespace-only or longer message, when submitted, then `422 INVALID_MESSAGE` and nothing
  is stored; the error page keeps the crisis link first.
- Given a submission, when it is stored, then no IP address, user agent, account ID, session or cookie is
  linked to it; the discreet-channel endpoints ignore any session.
- Given more than 5 submissions from one client within 1 minute at one location, when the 6th arrives,
  then `429 RATE_LIMITED`. The client key is an HMAC of the IP with a secret rotated hourly, kept in memory
  for at most 1 minute and never persisted or logged.

### REQ-WB-002 Consent for contact details
- Given a submission without contact details, when stored, then only the message is stored.
- Given contact details (WhatsApp number or email, validated) without the consent box ticked, when
  submitted, then `422 CONSENT_REQUIRED` and nothing is stored.
- Given ticked consent, when stored, then the consent text version and time are stored with the contact.
  The consent text names the reader (trained staff of this location, or an admin after escalation), the
  purpose (replying to this request), the retention (until withdrawal, or 30 days after closing) and how to
  withdraw (with the tracking code). **(lawyer)**

### REQ-WB-003 Encryption
- Given any wellbeing message, contact detail or reply, when stored, then it is encrypted with AES-256-GCM,
  a unique nonce per value, and the record ID and tenant ID as associated data, with a per-tenant data key.
- Given data keys, when stored, then they are wrapped by a key-encryption key supplied from the environment
  or a vault and never stored in the database, repository, image or logs.
- Given the database, when a wellbeing row is read directly, then no plain-text message or contact appears.
- A documented procedure rotates the key-encryption key; deleting a tenant destroys its data key.

### REQ-WB-004 Tracking code and status page
- Given a stored request, when its tracking code is created, then it has at least 128 bits from a secure
  random source; only an HMAC-SHA-256 of it is stored and compared in constant time.
- Given the tracking code, when it is sent, then it travels only in a POST body, never in a URL.
- Given a valid code, when the submitter opens the status page, then they see: a status (`Waiting for a
  reply` for `OPEN`; `Waiting for a reply – we are sorry it is taking longer` plus the crisis lines for
  `ESCALATED`; `In progress`; `Closed`), the staff replies, the emergency number and crisis lines, and a
  note to keep the code safe. Responses carry `Cache-Control: no-store` and are excluded from offline
  caching.
- Given a valid code, when the submitter writes a follow-up message (1–2000 code points), then it is added
  to the request.
- Given a valid code, when the submitter withdraws, then the request is deleted immediately.
- Given an invalid code, when used, then `404 NOT_FOUND`. More than 10 lookups from one client within
  1 minute answer `429 RATE_LIMITED`.

### REQ-WB-005 Training
- Given a staff member or admin, when an admin records protocol training (date, trainer, quiz passed), then
  the training is valid for 12 months and an audit entry `TRAINING_RECORDED` is written.
- Given a user without valid training, when they call any wellbeing staff endpoint, then
  `403 TRAINING_REQUIRED`.

### REQ-WB-006 Staff queue and claim
- Given an `OPEN` or `ESCALATED` request at location L, when a trained user allowed by 7.1 opens the
  queue, then it is listed with metadata only.
- Given two concurrent claims of one request, when processed, then exactly one succeeds and the other gets
  `409 ALREADY_CLAIMED`. A successful claim sets `IN_PROGRESS`.

### REQ-WB-007 Escalation
- Given an `OPEN` request with `now > deadline`, when the escalation job runs, then status becomes
  `ESCALATED` and each trained admin of the tenant gets one email that contains the location name and a
  link to the queue, and no message or contact content.
- Given `now <= deadline`, when the job runs, then nothing changes.
- Given a request still `ESCALATED` 24 hours after escalation, when the job runs, then the admins get a
  reminder email, repeated every 24 hours while it stays `ESCALATED`.

### REQ-WB-008 Staff protocol guide
- Given a claimed request, when the claimer opens it, then the five steps (notice, check in, listen, hand
  off, stay open) are shown with their guidance text, and a role-boundary reminder sits next to the reply
  box: listen, offer, hand on; do not counsel or advise on treatment; do not promise full confidentiality;
  the member chooses any hand-off.
- Given a step, when the claimer marks it done, then it is recorded; steps may be marked in any order.
- Given the hand-off step, when recorded, then the type is one of `NONE`, `PEER_SUPPORT`, `PROFESSIONAL`,
  `TELEHEALTH`, `CRISIS_LINE`, `EMERGENCY`. Any extra field in the request is rejected with
  `422 VALIDATION_FAILED`; free-text notes do not exist.
- Given the stay-open step, when the claimer sets a follow-up date within the next 21 days, then an email
  reminder without content is sent to the claimer at 09:00 location time on that date. Later dates answer
  `422 VALIDATION_FAILED`.
- The guidance texts are reviewed by the mental-health-safety agent and a qualified professional before
  the pilot.

### REQ-WB-009 Acute danger and crisis lines
- Given a claimed request page, when staff press "Acute danger", then the emergency number, the crisis
  lines and the instruction "stay with the person, call the emergency number, do not leave them alone" are
  shown at once, and `ACUTE_DANGER_SHOWN` is audited.
- Given an admin, when they add a crisis line (name, phone or link, languages, hours, verified-on date,
  active flag), then active lines appear on the location's crisis page.
- Given `/l/{slug}/crisis`, when anyone opens it, then the emergency number and active crisis lines are
  shown without login. After one online visit, the page renders with the network disabled.
- Given a location without active crisis lines, when the crisis page renders, then the national fallback
  (Indonesia: 112) is shown.
- Given a crisis line verified more than 6 calendar months ago, when admins view the list, then it is
  flagged `NEEDS_REVERIFICATION`.

### REQ-WB-010 Referral map
- Given an admin, when they add a referral entry, then name, type (`PSYCHOLOGIST`, `PSYCHIATRIST`,
  `COUNSELLOR`, `TELEHEALTH`, `SUPPORT_GROUP`, `HOSPITAL`), languages, cost range, contact, licence type,
  verified-on date and the confirmation that the provider agreed to be listed are mandatory.
- Given the public referral page, when it renders, then each entry shows type, licence type, cost range
  and verified-on date. Entries verified more than 6 calendar months ago carry the note "details last
  checked on {date}, please confirm before visiting" and are sorted last.
- Given an admin, when they edit or delete an entry, then the change is visible at once.

### REQ-WB-011 Status transitions, closing and retention
- Allowed transitions: `OPEN → ESCALATED`, `OPEN|ESCALATED → IN_PROGRESS` (claim), `IN_PROGRESS → CLOSED`
  (claimer). Any other transition answers `409 INVALID_TRANSITION`.
- Given a request with no activity (no reply, step or follow-up message) for 14 days, when the job runs,
  then it is closed automatically; for `OPEN` or `ESCALATED` the admins are told by email first, 3 days
  before.
- Given a request closed more than 30 days ago, when the retention job runs, then the request, contact,
  replies, follow-up messages and protocol steps are deleted; only an anonymous statistic remains
  (location, month of submission, hand-off type, minutes to claim or "not claimed").
- Backups older than 35 days are deleted, so deleted requests leave backups within 35 days.

### REQ-WB-012 Wellbeing statistics without identity
- Given an admin, when they open wellbeing statistics for a location, then per calendar month of submission
  (location time zone) they see: number of requests, median minutes to claim and count per hand-off type.
- Given fewer than 5 requests in a month, when shown, then every figure of that month (including 0) is
  shown as "fewer than 5".

### REQ-WB-013 Staff replies
- Given the claimer, when they send a reply of 1–2000 code points, then it is stored encrypted, shown on the
  submitter's status page and, if the submitter gave consent and contact details, a notification without
  content ("You have a reply, use your code to read it") is sent to that contact.

## 8. Internationalisation (I18N) – increment 1a

### REQ-I18N-001 Languages
- Supported: `en` (default), `id`, `cs`. Public pages follow `Accept-Language` (first supported primary
  subtag, for example `id-ID` gives `id`; unsupported gives `en`) and a language switcher.
- Staff and member pages use the user's chosen language.
- Given the message bundles, when the build runs, then every key in `en` exists in `id` and `cs`.
- IDR amounts are formatted without decimals (`Rp 150.000` in `id`, `IDR 150,000` in `en`); dates follow
  the language.

## 9. Capability matrix (authoritative for REQ-PLT-003)

| Capability | ANONYMOUS | MEMBER | STAFF | ADMIN | PLATFORM_ADMIN |
| --- | --- | --- | --- | --- | --- |
| Public pages (crisis, referral, discreet form, status by code) | yes | yes | yes | yes | yes |
| Own profile, own bookings, check-in | – | yes | – | – | – |
| Members: create, search, edit, deactivate | – | – | yes | yes | – |
| Members: import, export, erase | – | – | – | yes | – |
| Plans, resources, locations, crisis lines, referral map, privacy notice | – | – | – | yes | – |
| Memberships: assign, cancel; bookings for members | – | – | yes | yes | – |
| Training records | – | – | – | yes | – |
| Wellbeing operations | see 7.1 | – | see 7.1 | see 7.1 | – |
| Wellbeing statistics | – | – | – | yes | – |
| Tenants | – | – | – | – | yes |

## 10. Increment 1b – scope (criteria written and approved before 1b starts)

- **REQ-CRM-001..004:** leads, pipeline status, tour booking, lead-to-member conversion.
- **REQ-PL-006:** deposits for contracts.
- **REQ-BL-001..015:** monthly invoices from memberships and booking charges, IDR invoices with PPN (rate and
  rounding to be specified), Stripe card payments, Xendit QRIS payments, webhooks with signature or
  callback-token verification and idempotency, dunning schedule, ledger, no card data stored.
- **REQ-CM-001..005:** events with RSVP, notice board, news, perks.
- **REQ-RP-001..004:** occupancy, revenue, active members, churn (definition to be specified).
- **Open decision for Pavel:** WhatsApp notifications in wave 1 (1b) or wave 2.

## 11. Non-functional (NFR) – increment 1a

- **REQ-NFR-001 Performance:** given Lighthouse "Slow 4G" throttling with a cold cache, when the
  discreet-channel page loads, then the message field accepts input within 3 seconds.
- **REQ-NFR-002 Accessibility:** given public, member and staff pages, when axe runs in CI, then there are
  zero WCAG 2.1 AA violations.
- **REQ-NFR-003 No leaks:** given any response, log line, URL, error or notification, when produced, then it
  contains no wellbeing content, contact detail, tracking code, token, secret, password or member personal
  data, except the content views allowed in 7.1. Access logs for `/r/**` and `/api/v1/requests/**` contain
  no IP address or user agent.
- **REQ-NFR-004 Web security baseline:** CSRF tokens on state-changing cookie requests; strict CSP without
  inline scripts; HSTS; `frame-ancestors 'none'`; `X-Content-Type-Options: nosniff`; output encoding
  everywhere; contact links limited to `https:`, `tel:`, `mailto:`; SQL only through parameterised
  queries; no third-party scripts, fonts or analytics.
- **REQ-NFR-005 Deployment:** the app starts with Docker Compose and only variables documented in
  `.env.example` (no real values); the container runs as non-root; CI fails on high or critical dependency
  or image findings and on dependency licences incompatible with AGPL-3.0; commits carry a DCO sign-off.
- **REQ-NFR-006 CSV safety:** every CSV export neutralises cells starting with `=`, `+`, `-` or `@`.
- **REQ-NFR-007 Incident support:** a platform admin can list, for a time range, the tenants and data
  categories touched, to support breach notification (GDPR 72 h, UU PDP 3×24 h). **(lawyer)**

## 12. Deliverables before the pilot (not code)

- DPIA for the wellbeing core and decision on a DPO. **(lawyer)**
- DPA template, list of sub-processors (hosting, email), hosting location and transfer assessment from
  Indonesia. **(lawyer)**
- Privacy notice and consent texts in `en` and `id`. **(lawyer)**
- Staff training material and quiz, reviewed by a qualified mental-health professional.
- Verified crisis lines and referral entries for the pilot location.

## 13. Precise rules (v3, from the second review round)

### 13.1 Wellbeing safety (mental-health-safety)
- **Every discreet-channel and status response page** (confirmation, every error including `422`, `429`,
  `404`, and the disabled-channel page) shows the emergency number and crisis-lines link as its first
  interactive element. The confirmation page also repeats the response window and the sentence that the
  form is not monitored around the clock and is not an emergency service.
- **Never auto-close unanswered requests silently.** `OPEN` and `ESCALATED` requests are not auto-closed.
  Only `IN_PROGRESS` requests with no activity for 14 days are auto-closed (claimer warned by email 3 days
  before). Unanswered requests keep escalating (WB-007) and are deleted 60 days after submission; the
  status page then answers `404` like any unknown code. A request closed without any staff reply shows the
  status text "We are sorry nobody replied. Please use the crisis lines or the referral page, and you are
  welcome to write again", with crisis lines and referral link.
- **Statistics:** every cell (monthly total, each hand-off count) with a value from 1 to 4 is shown as
  "fewer than 5"; if exactly one hand-off cell of a month is hidden, the smallest other non-zero cell is
  hidden too, so the hidden value cannot be derived from the total. Statistics are never shown per staff
  member.

### 13.2 Security (security-engineer)
- **Training records:** a user cannot record their own training (`403 SELF_TRAINING_NOT_ALLOWED`). When
  training is recorded, every other admin of the tenant gets an email.
- **REQ-PLT-010 Staff accounts and locations:** only `ADMIN` creates `STAFF` and `ADMIN` accounts, changes
  roles and assigns locations (a staff member can have several). Changes are audited (`ROLE_CHANGED`,
  `LOCATIONS_CHANGED`). When a claimer loses the role, the location or valid training, their claimed
  requests return to `ESCALATED` and the admins are notified.
- **Bot protection:** the discreet form has a hidden honeypot field and a minimum fill time of 3 seconds;
  failures answer the same as success but store nothing. A per-location cap of 30 submissions per hour
  stops further submissions (`429 RATE_LIMITED`) and emails the admins once per hour without content.
- **Disclosure consistency:** trained admins may claim `OPEN` requests. The discreet page and consent text
  therefore say "trained staff or a trained admin of this coworking".
- **Readiness:** the channel needs at least one trained `ADMIN` and one trained `STAFF` or second trained
  `ADMIN`. When readiness lapses (training expires, crisis lines deactivated), the channel switches to the
  disabled state automatically and the admins get an email.

### 13.3 Testability (business-analyst)
- **NFR-003 scope:** applies to logs, URLs, error responses and notifications. Responses may contain what
  the capability matrix allows the caller to see (tracking code once on submission, member data to staff,
  exports to admins, wellbeing content per 7.1).
- **Audit retention** runs under a separate database role `kawan_retention` that may delete audit rows
  older than 1 year; the application role `kawan_app` may only insert and select.
- **Audit actions added:** `BOOKING_REFUNDED`, `LOCATIONS_CHANGED`, `CHANNEL_DISABLED`.
- **Lockout for unknown emails:** failures for an unknown email are counted and locked exactly like a real
  account, so responses are identical.
- **Members:** the PLT-002 password policy applies to members. Expired or used links answer
  `410 LINK_INVALID`.
- **Field constraints:** email ≤ 254 characters, RFC 5322 basic syntax, stored lower-case; phone E.164
  (`+` and 8–15 digits); company ≤ 120; plan name 1–80; price 0–1,000,000,000 minor units; credits per
  period 0–1000.00; slug `^[a-z0-9-]{3,40}$`, duplicate answers `409 SLUG_TAKEN`; resource name 1–80,
  capacity 1–100, hourly price 0–100,000,000, credits per hour 0–100.00; WhatsApp number E.164; any
  violation answers `422 VALIDATION_FAILED` with the field names.
- **Search:** includes `ACTIVE` and `INACTIVE` members (with status), excludes erased members; sort uses
  the database collation `und-x-icu`.
- **Deactivation** date must be today (location time); a future date answers `422 VALIDATION_FAILED`.
  MB-006 measures inactivity from the deactivation date.
- **Import:** a row matches an existing member by external ID, otherwise by email. Matched with identical
  mapped fields gives `skip`; matched with differences gives `update`; no match gives `create`. Reject
  reasons: `IMPORT_CONFLICT`, `INVALID_EMAIL`, `MISSING_REQUIRED`, `DUPLICATE_IN_FILE`. A file over 5 MB or
  5,000 rows answers `413 FILE_TOO_LARGE`; non-UTF-8 answers `422 VALIDATION_FAILED`; confirming after
  1 hour answers `410 DRY_RUN_EXPIRED`. The generic format has a required column `adult_confirmed`
  (`yes`); other values reject the row with `MISSING_REQUIRED`.
- **Day pass:** a plan with access type `DAY_PASS` has period `DAY` and never renews. Two day passes for the
  same member and date answer `409 MEMBERSHIP_OVERLAP`. Assigning any plan to an inactive member answers
  `422 MEMBER_INACTIVE`.
- **End-date formulas:** `periodStart(start, n)` is the start of the n-th period after `start` (PL-003 clamp
  rule). Allowed end date: `endDate >= periodStart(start, minimumTerm) − 1 day` and
  `endDate >= today + noticeDays`. Example: start 1 Jan, 1-month minimum term, 0 notice: earliest end
  31 Jan. Start 31 Jan, 1 month: earliest end 27 Feb (period starts 28 Feb).
- **Booking price and charge:** `price = round_half_up(hourlyPrice × minutes / 60)`;
  `requiredCredits = ceil_to_0.01(creditsPerHour × minutes / 60)`; `used = min(balance, requiredCredits)`;
  `charge = round_half_up(price × (requiredCredits − used) / requiredCredits)` and `charge = price` when
  `requiredCredits = 0`. Example: 75,001 IDR per hour, 1 credit per hour, 45 minutes, balance 0.25:
  price 56,251; required 0.75; used 0.25; charge 37,501. Bookings in a future period use the future
  period's full plan credits minus credits already reserved by bookings in that period. Refunds return
  credits to the period of the booking.
- **Restricted members** get `403 MEMBER_RESTRICTED` on booking (checked after step 3 of BK-003, before
  step 4) and on check-in.
- **Month arithmetic** everywhere uses the PL-003 clamp rule. Completed months: first check-in 31 Jan,
  today 28 Feb gives 1 (because 31 Jan + 1 month clamps to 28 Feb). Training valid through the day before
  the same date 12 months later (recorded 15 Mar 2026, last valid day 14 Mar 2027). An entry is stale when
  `today >= verifiedOn + 6 months + 1 day`. Follow-up date must be in `[tomorrow, today + 21 days]`
  (inclusive), otherwise `422 VALIDATION_FAILED`.
- **Transitions (complete):** `OPEN → ESCALATED` (job), `OPEN|ESCALATED → IN_PROGRESS` (claim),
  `IN_PROGRESS → ESCALATED` (claimer loses access, 13.2), `IN_PROGRESS → CLOSED` (claimer, or job after
  14 days without activity). Activity = a reply, a follow-up message or a protocol step; the timer starts at
  the claim. Withdrawal deletes in any status. Anything else answers `409 INVALID_TRANSITION`. A follow-up
  or reply on a `CLOSED` request answers `409 INVALID_TRANSITION`.
- **Tracking-code rate limit:** per client key (as WB-001), across all locations.
- **Statistics math:** median of minutes to claim over claimed requests only, rounded half up to whole
  minutes; for an even count the mean of the two middle values, rounded half up. "Not claimed" is counted
  separately. Withdrawn requests are not counted. Figures combine live requests and the anonymous
  statistics kept after deletion, without double counting (one row per request).
- **Locale formats:** IDR `Rp 150.000` (`id`), `IDR 150,000` (`en`), `150 000 IDR` (`cs`, no-break space);
  dates `d MMM yyyy` in the language. `Accept-Language` is evaluated by q-value; the highest-q supported
  primary subtag wins; ties keep header order.
- **NFR-001:** Lighthouse "Slow 4G" mobile preset, cold cache, 5 runs, median Largest Contentful Paint
  ≤ 3.0 s and Total Blocking Time ≤ 200 ms.
- **NFR-004 headers:** `Content-Security-Policy: default-src 'self'; script-src 'self'; style-src 'self';
  img-src 'self' data:; frame-ancestors 'none'; form-action 'self'; base-uri 'none'`;
  `Strict-Transport-Security: max-age=31536000; includeSubDomains`.
- **NFR-005:** licence allowlist: Apache-2.0, MIT, BSD-2/3-Clause, EPL-2.0, LGPL-2.1+, MPL-2.0, AGPL-3.0,
  GPL-3.0 with classpath exception; scanners: OWASP Dependency-Check and Trivy.
- **NFR-006:** applies to the 1b CSV exports; a cell starting with `=`, `+`, `-`, `@`, tab or CR is
  prefixed with `'`. Not testable in 1a.
- **NFR-007:** given a time range, when a platform admin runs the incident report, then it lists tenant IDs
  and the categories touched from the audit log (`ACCOUNTS`, `MEMBERS`, `BOOKINGS`, `CHECKINS`,
  `WELLBEING_METADATA`, `WELLBEING_CONTENT`), never content.
- **Pre-pilot deliverable added:** professional and native-speaker review of all public wellbeing texts in
  `id` and `cs`.
