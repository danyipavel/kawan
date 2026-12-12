package app.kawan.platform.api;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;

/**
 * A location as other modules see it. {@code openingHours} has an entry for each open weekday; a missing weekday
 * is closed. Tokens are not part of it (see {@link LocationQuery} lookups by token).
 */
public record LocationInfo(UUID id, UUID tenantId, String name, String slug, String address, ZoneId timeZone,
                           String emergencyNumber, int responseWindowHours, Map<DayOfWeek, OpeningHours> openingHours) {

    public record OpeningHours(LocalTime open, LocalTime close) {}
}
