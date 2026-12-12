package app.kawan.shared.audit;

/**
 * Audited events (REQ-PLT-004 and 13.3) with the data category each one touches (NFR-007 incident report).
 */
public enum AuditAction {
    LOGIN_SUCCESS(Category.ACCOUNTS),
    LOGIN_FAILURE(Category.ACCOUNTS),
    ACCOUNT_LOCKED(Category.ACCOUNTS),
    TOTP_ENROLLED(Category.ACCOUNTS),
    TOTP_RESET(Category.ACCOUNTS),
    ROLE_CHANGED(Category.ACCOUNTS),
    LOCATIONS_CHANGED(Category.ACCOUNTS),
    TRAINING_RECORDED(Category.ACCOUNTS),
    WB_REQUEST_VIEWED(Category.WELLBEING_CONTENT),
    WB_REQUEST_CLAIMED(Category.WELLBEING_METADATA),
    WB_STATUS_CHANGED(Category.WELLBEING_METADATA),
    WB_REPLY_SENT(Category.WELLBEING_CONTENT),
    ACUTE_DANGER_SHOWN(Category.WELLBEING_METADATA),
    CHANNEL_DISABLED(Category.WELLBEING_METADATA),
    MEMBER_EXPORTED(Category.MEMBERS),
    MEMBER_ERASED(Category.MEMBERS),
    MEMBER_IMPORT_APPLIED(Category.MEMBERS),
    BOOKING_REFUNDED(Category.BOOKINGS),
    ACCESS_DENIED_CROSS_TENANT(Category.ACCOUNTS);

    /** Data categories of the incident report (13.3 NFR-007). */
    public enum Category { ACCOUNTS, MEMBERS, BOOKINGS, CHECKINS, WELLBEING_METADATA, WELLBEING_CONTENT }

    private final Category category;

    AuditAction(Category category) { this.category = category; }

    public Category category() { return category; }
}
