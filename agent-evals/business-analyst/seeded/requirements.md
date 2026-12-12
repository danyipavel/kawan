# Requirements excerpt

Roles: anonymous member, buddy, staff, coworking admin, platform admin.

## REQ-WB-001 Submit discreet request
As an anonymous member I want to send a private message to trained staff.
- Given the QR page of a location, when I submit a message of 1-2000 characters, then I receive a tracking code and the request is OPEN.
- The form should be fast and user-friendly.

## REQ-WB-004 Escalate unclaimed request
- Given an OPEN request, when 24 hours pass without a claim, then its status becomes ESCALATED and the coworking admin is notified.

## REQ-BK-002 Prevent double booking
- Given a booked room 10:00-11:00, when a manager books 10:30-11:30, then the booking is refused with BOOKING_CONFLICT.

# Traceability
| Requirement | Tests |
| --- | --- |
| REQ-WB-001 | WB-T-001, WB-T-002 |
| REQ-WB-004 | WB-T-010 |
