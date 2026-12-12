package app.kawan.members.api;

import java.util.UUID;

/** A member as other modules see it. {@code fullName} is null after erasure. */
public record MemberInfo(UUID id, int memberNumber, String fullName, MemberStatus status, boolean restricted) {}
