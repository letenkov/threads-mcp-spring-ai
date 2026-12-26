package ru.letenkov.threadsmcp;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.function.Supplier;

/** Reads the owning test's time on each call. Changing zones takes a snapshot. */
public final class TestClock extends Clock {
    private final Supplier<Instant> time;

    public TestClock(Supplier<Instant> time) {
        this.time = time;
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return Clock.fixed(instant(), zone);
    }

    @Override
    public Instant instant() {
        return time.get();
    }
}
