package app.kawan.shared.security;

/** Roles of wave 1 (section 1). ANONYMOUS is the absence of a session. */
public enum Role {
    MEMBER, STAFF, ADMIN, PLATFORM_ADMIN;

    /** Roles that must enrol TOTP before doing anything else (REQ-PLT-002). */
    public boolean requiresTotp() { return this != MEMBER; }

    public String authority() { return "ROLE_" + name(); }
}
