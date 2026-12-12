# Kawan data flows (wellbeing module)

## Discreet request
- Fields: message (required), contact (optional), location token.
- Purpose: let a trained staff member respond.
- Stored encrypted. Read by on-duty staff of that location only.
- Retention: requests are kept indefinitely so that we can analyse trends.
- Consent: by submitting the form the member accepts the terms of use.

## Mood check-in
- Fields: score (1-5), location, week, client IP address (to prevent duplicate votes).
- Shown to coworking admins as weekly averages when at least 5 answers exist.

## Roles
- The coworking is the controller; the hosting operator is the processor under the DPA template in `legal-templates/dpa.md`.
- Transfers from Indonesia to the EU host are documented in the transfer assessment.

## Notice
- The form states it is not a medical or emergency service.
