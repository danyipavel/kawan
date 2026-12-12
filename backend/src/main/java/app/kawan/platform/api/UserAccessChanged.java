package app.kawan.platform.api;

import java.util.UUID;

/**
 * Published (after commit) when an admin changes a user's role or locations (REQ-PLT-010). The wellbeing module
 * listens to return the user's claimed requests to ESCALATED when the user lost access. Training expiry is not an
 * event: check it in a job with {@link TrainingQuery}.
 */
public record UserAccessChanged(UUID tenantId, UUID userId) {}
