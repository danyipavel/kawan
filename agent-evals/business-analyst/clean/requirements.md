# Requirements excerpt

Roles: anonymous member, buddy, staff, coworking admin, platform admin.

## REQ-WB-001 Submit discreet request
As an anonymous member I want to send a private message to trained staff.
- Given the QR page of a location, when I submit a message of 1-2000 characters, then I receive a tracking code and the request is OPEN.
- Given a message longer than 2000 characters, when I submit, then the form shows a length error and nothing is stored.
- Given a 3G connection (1.6 Mbps), when I open the QR page, then it is usable within 3 seconds.

## REQ-WB-004 Escalate unclaimed request
- Given an OPEN request, when 24 hours pass without a claim, then its status becomes ESCALATED and the coworking admin is notified.
- Given an OPEN request, when it is claimed after 23 hours, then it is not escalated.

## REQ-BK-002 Prevent double booking
- Given a booked room 10:00-11:00 (location time zone), when a staff member or member books 10:30-11:30, then the booking is refused with BOOKING_CONFLICT.
- Given a booked room 10:00-11:00, when someone books 11:00-12:00, then the booking succeeds.

# Traceability
| Requirement | Tests |
| --- | --- |
| REQ-WB-001 | WB-T-001, WB-T-002, WB-T-003 |
| REQ-WB-004 | WB-T-010, WB-T-011 |
| REQ-BK-002 | BK-T-004, BK-T-005 |
