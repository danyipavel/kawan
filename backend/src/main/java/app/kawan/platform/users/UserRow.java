package app.kawan.platform.users;

import app.kawan.shared.security.Role;
import java.util.List;
import java.util.UUID;

/** A row of {@code app_user} as the platform code needs it. */
public record UserRow(UUID id, UUID tenantId, Role role, String email, String fullName, String language, String status,
                      String passwordHash, byte[] totpSecret, byte[] totpPendingSecret, boolean totpEnrolled,
                      List<String> recoveryCodeHashes, int sessionEpoch) {

    public boolean active() { return "ACTIVE".equals(status); }
}
