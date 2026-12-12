# Kawan API contract – increment 1a

Version 1, 2026-12-12. The validation tests are written against this contract before the implementation.
All JSON endpoints are under `/api/v1`. Sessions are cookie based (`KAWAN_SESSION`). State-changing
cookie requests need the CSRF token (`X-XSRF-TOKEN` header from the `XSRF-TOKEN` cookie); the anonymous
discreet-channel endpoints under `/api/v1/requests/**` and `/r/**` do not use sessions and are exempt.
Errors follow wave1.md section 1 (`code`, `title`, `correlationId`, `fields`).

Times: booking inputs are local date-times `2026-12-14T10:00` in the location zone; outputs add `startUtc`.
Dates are `yyyy-MM-dd`. Money is an integer `amountMinor` plus `currency`. Credits are decimals with two
places as strings, for example `"2.00"`.

## Bootstrap

On first start the app creates a `PLATFORM_ADMIN` from `KAWAN_BOOTSTRAP_ADMIN_EMAIL` and
`KAWAN_BOOTSTRAP_ADMIN_PASSWORD` if no platform admin exists. Tests use the same mechanism.

## Auth

| Method and path | Body | Success |
| --- | --- | --- |
| `POST /auth/login` | `{email, password, totp?}` | `200 {userId, role, totpEnrolled}`; session cookie |
| `POST /auth/totp/enrol` | – | `200 {secret}` (Base32) |
| `POST /auth/totp/confirm` | `{code}` | `200 {recoveryCodes: [10 strings]}` |
| `POST /auth/logout` | – | `204` |
| `GET /auth/me` | – | `200 {userId, role, tenantId, locationIds, language}` |
| `POST /auth/invitations/accept` | `{token, password}` | `204` |
| `POST /auth/password-reset` | `{email}` | `202` (always) |
| `POST /auth/password-reset/confirm` | `{token, password}` | `204` |
| `POST /admin/users/{id}/totp-reset` | – | `204` |

Invitation and reset tokens are delivered by email (the test mail outbox exposes them).

## Platform

| `POST /platform/tenants` | `{name, country, adminEmail, adminName}` | `201 {tenantId, adminUserId}` |
| `GET /platform/incidents?from&to` | – | `200 [{tenantId, categories:[...]}]` |

## Admin: locations, staff, training

| Method and path | Body | Success |
| --- | --- | --- |
| `POST /admin/locations` | `{name, slug, address, timeZone, emergencyNumber, responseWindowHours, openingHours: {MONDAY: {open:"08:00", close:"20:00"}, ...}}` | `201 {id, slug, checkinToken, discreetToken}` |
| `PUT /admin/locations/{id}` | same | `200` |
| `POST /admin/locations/{id}/rotate-token` | `{kind: "CHECKIN" \| "DISCREET"}` | `200 {token}` |
| `POST /admin/users` | `{email, fullName, role: "STAFF" \| "ADMIN", locationIds}` | `201 {userId}`; invitation email |
| `PUT /admin/users/{id}` | `{role, locationIds}` | `200` |
| `POST /admin/users/{id}/training` | `{trainedOn, trainer, quizPassed}` | `201` |
| `POST /admin/locations/{id}/crisis-lines` | `{name, contact, languages, hours, verifiedOn, active}` | `201 {id}` |
| `GET /admin/locations/{id}/crisis-lines` | – | `200 [{..., flags: ["NEEDS_REVERIFICATION"]}]` |
| `POST /admin/locations/{id}/wellbeing/enable` | – | `204` |
| `POST /admin/locations/{id}/wellbeing/disable` | – | `204` |
| `POST /admin/locations/{id}/referrals` | `{name, type, languages, costRange, contact, licenceType, verifiedOn, providerAgreed}` | `201 {id}` |
| `PUT /admin/referrals/{id}`, `DELETE /admin/referrals/{id}` | | `200`, `204` |
| `GET /admin/locations/{id}/referrals` | – | `200 [{..., flags}]` |
| `PUT /admin/privacy-notice` | `{en, id}` | `200` |
| `GET /admin/wellbeing/stats?locationId` | – | `200 {months: [{month:"2026-12", requests, medianMinutesToClaim, notClaimed, handOff: {TYPE: value}}]}`; hidden values are the string `"fewer than 5"` |

## Members, plans, memberships

| Method and path | Body | Success |
| --- | --- | --- |
| `POST /staff/members` | `{fullName, email, phone?, company?, adultConfirmed}` | `201 {id, memberNumber, status}`; invitation email |
| `GET /staff/members?q&page&size` | – | `200 {items:[...], page, size, total}` |
| `GET /staff/members/{id}` | – | `200 {..., status, monthsOfStay \| null}` |
| `PUT /staff/members/{id}` | `{fullName, email, phone, company}` | `200` |
| `POST /staff/members/{id}/deactivate` | `{date}` | `200` |
| `GET /admin/members/{id}/export` | – | `200` JSON download |
| `POST /admin/members/{id}/erase` | – | `204` |
| `POST /admin/imports` | multipart `file`, `format=GENERIC` | `200 {dryRunId, rows:[{line, action, reason?}]}` |
| `POST /admin/imports/{dryRunId}/confirm` | – | `200 {created, updated, skipped, rejected}` |
| `POST /admin/plans` | `{name, priceMinor, currency, period, creditsPerPeriod, accessType, minimumTermPeriods?, noticeDays?}` | `201 {id}` |
| `PUT /admin/plans/{id}` | same | `200` |
| `POST /staff/members/{id}/memberships` | `{planId, startDate}` | `201 {id, status}` |
| `GET /staff/members/{id}/memberships` | – | `200 [{id, status, creditBalance, priceMinor}]` |
| `POST /staff/memberships/{id}/cancel` | `{endDate}` | `200` |

## Bookings and check-in

| Method and path | Body | Success |
| --- | --- | --- |
| `POST /admin/locations/{id}/resources` | `{name, kind, capacity, hourlyPriceMinor, currency, creditsPerHour}` | `201 {id}` |
| `POST /bookings` | `{resourceId, start, end, memberId?}` (`memberId` required for staff) | `201 {id, status, creditsUsed, chargeMinor}` |
| `POST /bookings/{id}/cancel` | `{refund?}` | `200 {status, creditsReturned, chargeMinor}` |
| `GET /bookings/{id}` | – | `200` |
| `POST /checkin/{checkinToken}` | – (member session) | `200 {checkinId, at}` |
| `GET /staff/locations/{id}/presence` | – | `200 [{memberId, fullName, at}]` |

## Wellbeing – public (no session)

| Method and path | Body | Success |
| --- | --- | --- |
| `GET /l/{slug}/crisis` | – | HTML |
| `GET /l/{slug}/referrals` | – | HTML |
| `GET /r/{discreetToken}` | – | HTML form |
| `POST /api/v1/requests` | `{discreetToken, message, contact?: {whatsapp?, email?}, consent, website: "", renderedAt}` | `201 {trackingCode}` |
| `POST /api/v1/requests/status` | `{trackingCode}` | `200 {status, statusText, replies:[{at, text}], crisis: {...}}` |
| `POST /api/v1/requests/follow-up` | `{trackingCode, message}` | `201` |
| `POST /api/v1/requests/withdraw` | `{trackingCode}` | `204` |

`renderedAt` is the epoch-millisecond value the form page embeds; submissions less than 3 seconds after it,
or with a non-empty `website`, return `201` with a well-formed but unusable code and store nothing.

## Wellbeing – staff

| Method and path | Body | Success |
| --- | --- | --- |
| `GET /staff/wellbeing/queue` | – | `200 [{id, locationId, status, ageMinutes, deadline, claimedBy}]` |
| `POST /staff/wellbeing/requests/{id}/claim` | – | `200 {status}` |
| `GET /staff/wellbeing/requests/{id}` | – | `200 {id, status, messages:[{from, at, text}], contact?, steps, guide, roleBoundaryReminder}` |
| `POST /staff/wellbeing/requests/{id}/replies` | `{text}` | `201` |
| `POST /staff/wellbeing/requests/{id}/steps` | `{step, handOffType?, followUpDate?}` | `200` |
| `POST /staff/wellbeing/requests/{id}/close` | – | `200` |
| `POST /staff/wellbeing/requests/{id}/acute-danger` | – | `200 {emergencyNumber, crisisLines, instruction}` |
