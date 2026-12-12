package app.kawan.platform.users;

import app.kawan.shared.tenancy.PlatformTx;
import app.kawan.shared.tenancy.TenantTx;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/** Runs account work in the account's own scope: its tenant's TenantTx, or PlatformTx for a PLATFORM_ADMIN. */
@Component
public class AccountScope {
    private final TenantTx tenantTx;
    private final PlatformTx platformTx;

    public AccountScope(TenantTx tenantTx, PlatformTx platformTx) {
        this.tenantTx = tenantTx;
        this.platformTx = platformTx;
    }

    public <T> T call(UUID tenantId, Supplier<T> work) {
        return tenantId == null ? platformTx.call(work) : tenantTx.call(tenantId, work);
    }

    public void run(UUID tenantId, Runnable work) {
        call(tenantId, () -> { work.run(); return null; });
    }
}
