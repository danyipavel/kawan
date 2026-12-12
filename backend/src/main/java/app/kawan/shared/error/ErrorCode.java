package app.kawan.shared.error;

import org.springframework.http.HttpStatus;

/** The error catalogue of wave1.md 1.1 (including the 13.x additions). The HTTP status belongs to the code. */
public enum ErrorCode {
    UNAUTHENTICATED(HttpStatus.UNAUTHORIZED, "Authentication required"),
    SESSION_EXPIRED(HttpStatus.UNAUTHORIZED, "Session expired"),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "Invalid credentials"),
    ACCOUNT_LOCKED(HttpStatus.LOCKED, "Account temporarily locked"),
    TOTP_ENROLMENT_REQUIRED(HttpStatus.FORBIDDEN, "Two-factor enrolment required"),
    FORBIDDEN(HttpStatus.FORBIDDEN, "Forbidden"),
    TRAINING_REQUIRED(HttpStatus.FORBIDDEN, "Valid protocol training required"),
    NOT_FOUND(HttpStatus.NOT_FOUND, "Not found"),
    VALIDATION_FAILED(HttpStatus.UNPROCESSABLE_CONTENT, "Validation failed"),
    EMAIL_TAKEN(HttpStatus.CONFLICT, "Email already in use"),
    MEMBERSHIP_OVERLAP(HttpStatus.CONFLICT, "Membership overlaps an existing one"),
    INVALID_END_DATE(HttpStatus.UNPROCESSABLE_CONTENT, "Invalid end date"),
    BOOKING_CONFLICT(HttpStatus.CONFLICT, "Booking conflicts with another booking"),
    OUTSIDE_OPENING_HOURS(HttpStatus.UNPROCESSABLE_CONTENT, "Outside opening hours"),
    INVALID_TIME_RANGE(HttpStatus.UNPROCESSABLE_CONTENT, "Invalid time range"),
    BOOKING_IN_PAST(HttpStatus.UNPROCESSABLE_CONTENT, "Booking in the past"),
    NO_ACTIVE_MEMBERSHIP(HttpStatus.UNPROCESSABLE_CONTENT, "No active membership"),
    CANCELLATION_NOT_ALLOWED(HttpStatus.CONFLICT, "Cancellation not allowed"),
    NO_ACCESS_TODAY(HttpStatus.FORBIDDEN, "No access today"),
    INVALID_MESSAGE(HttpStatus.UNPROCESSABLE_CONTENT, "Invalid message"),
    CONSENT_REQUIRED(HttpStatus.UNPROCESSABLE_CONTENT, "Consent required"),
    RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "Too many requests"),
    ALREADY_CLAIMED(HttpStatus.CONFLICT, "Already claimed"),
    INVALID_TRANSITION(HttpStatus.CONFLICT, "Invalid status transition"),
    CHANNEL_NOT_READY(HttpStatus.CONFLICT, "Channel not ready"),
    ERASURE_BLOCKED(HttpStatus.CONFLICT, "Erasure blocked"),
    /** Not an HTTP error: an import reject reason (MB-004). Mapped to 409 if ever thrown. */
    IMPORT_CONFLICT(HttpStatus.CONFLICT, "Import conflict"),
    LINK_INVALID(HttpStatus.GONE, "Link expired or already used"),
    SLUG_TAKEN(HttpStatus.CONFLICT, "Slug already in use"),
    MEMBER_RESTRICTED(HttpStatus.FORBIDDEN, "Member restricted"),
    MEMBER_INACTIVE(HttpStatus.UNPROCESSABLE_CONTENT, "Member inactive"),
    SELF_TRAINING_NOT_ALLOWED(HttpStatus.FORBIDDEN, "Own training cannot be recorded"),
    FILE_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "File too large"),
    DRY_RUN_EXPIRED(HttpStatus.GONE, "Dry run expired"),
    /** Generic answers outside the catalogue (wrong HTTP method, unexpected failure). */
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "Method not allowed"),
    UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported media type"),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "Internal error");

    private final HttpStatus status;
    private final String title;

    ErrorCode(HttpStatus status, String title) {
        this.status = status;
        this.title = title;
    }

    public HttpStatus status() { return status; }
    public String title() { return title; }
}
