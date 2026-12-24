package io.gluonify.source.platform;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A clock that only the test moves. It starts at the current time, to agree with the times that the file system gives to the files.
 *
 * @author David CABILLIC
 */
final class SetClock extends Clock {

    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.now().truncatedTo(ChronoUnit.MILLIS));

    void advance(final Duration by) {

        now.updateAndGet(t -> t.plus(by));
    }

    @Override
    public Instant instant() {

        return now.get();
    }

    @Override
    public ZoneId getZone() {

        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(final ZoneId zone) {

        throw new UnsupportedOperationException("not needed: only instants are read");
    }
}
