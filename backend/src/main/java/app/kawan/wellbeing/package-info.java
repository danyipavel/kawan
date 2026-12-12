/**
 * Wellbeing core (wave1.md section 7, REQ-PLT-008, 13.1-13.3): the anonymous discreet channel, tracking codes and the
 * status page, the staff queue with claim and protocol guide, crisis lines, referral map, statistics, channel
 * readiness and the background jobs (escalation, reminders, auto-close, retention, readiness lapse).
 *
 * <p>Safety rules kept everywhere in this package: every public page shows the emergency number and the crisis-lines
 * link as its first interactive element; unanswered requests are never closed silently; message texts, replies and
 * contact details are encrypted; tracking codes are stored only as HMAC and never put into URLs, logs or mails; no
 * IP address is stored or logged.
 */
package app.kawan.wellbeing;
