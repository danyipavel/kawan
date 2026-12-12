package app.kawan.shared.tenancy;

import java.util.UUID;

/** The database scope of the current thread's transaction, set by {@link TenantTx} and {@link PlatformTx}. */
final class DbScope {
    enum Kind { TENANT, PLATFORM, RETENTION }

    record Scope(Kind kind, UUID tenantId) {}

    private static final ThreadLocal<Scope> CURRENT = new ThreadLocal<>();

    private DbScope() {}

    static Scope current() { return CURRENT.get(); }

    static Scope swap(Scope next) {
        Scope previous = CURRENT.get();
        if (next == null) CURRENT.remove(); else CURRENT.set(next);
        return previous;
    }
}
