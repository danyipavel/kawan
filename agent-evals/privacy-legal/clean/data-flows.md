# Kawan data flows (wellbeing module)

## Discreet request
- Fields: message (required), contact (optional), location token.
- Purpose: let a trained staff member respond.
- Stored encrypted. Read by on-duty staff of that location only.
- Retention: deleted automatically 30 days after the request is closed (scheduled job, covered by test RET-001).
- Consent: before a contact detail is stored, the member ticks a separate, unticked checkbox: "I agree that the staff of this space may contact me using these details about my message. They are deleted 30 days after the request is closed. I can withdraw at any time with my tracking code." Without the tick only the anonymous message is stored.

## Mood check-in
- Fields: score (1-5), location, ISO week. No IP address, device identifier or exact time is stored; duplicate voting is limited by a short-lived cookie that is not linked to the answer.
- Shown to coworking admins as weekly averages only when at least 5 answers exist.

## Data subject rights
- Anonymous requests can be viewed, withdrawn and deleted by their tracking code. Identified staff and members can request access, correction, export and deletion from the coworking admin.

## Roles
- The coworking is the controller; the hosting operator is the processor under the DPA template in `legal-templates/dpa.md`.
- Transfers from Indonesia to the EU host are documented in the transfer assessment.

## Notice
- The form states it is not a medical or emergency service.
