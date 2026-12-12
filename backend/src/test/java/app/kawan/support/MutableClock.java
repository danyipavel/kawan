package app.kawan.support;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/** Test clock that can be moved forward. Always UTC. */
public class MutableClock extends Clock {
    public static final Instant BASE = Instant.parse("2026-12-14T02:00:00Z"); // Monday 10:00 Asia/Makassar
    private volatile Instant now = BASE;

    public void set(Instant instant) { this.now = instant; }
    public void advance(Duration d) { this.now = now.plus(d); }
    public void reset() { this.now = BASE; }

    @Override public ZoneId getZone() { return ZoneOffset.UTC; }
    @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
    @Override public Instant instant() { return now; }
}
