package app.kawan.platform.api;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Read access to locations for the modules. Tenant-scoped methods run in (or join) a {@link
 * app.kawan.shared.tenancy.TenantTx} of the given tenant; {@code public*} methods resolve a public token or slug
 * across tenants (privileged path) for anonymous pages and must only be used for that.
 */
public interface LocationQuery {
    Optional<LocationInfo> find(UUID tenantId, UUID locationId);

    List<LocationInfo> list(UUID tenantId);

    /** The location of the tenant with this check-in token (CI-001); empty for unknown or other tenants' tokens. */
    Optional<LocationInfo> findByCheckinToken(UUID tenantId, String checkinToken);

    /** Anonymous discreet channel: the location of a discreet-channel token, in any tenant. */
    Optional<LocationInfo> publicByDiscreetToken(String discreetToken);

    /** Anonymous public pages: the location of a slug, in any tenant. */
    Optional<LocationInfo> publicBySlug(String slug);
}
