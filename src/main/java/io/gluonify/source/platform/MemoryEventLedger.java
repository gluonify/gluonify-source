package io.gluonify.source.platform;

import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory ledger: correct for a single instance only (storage mode {@code memory}), and forgotten when it stops.
 *
 * @author David CABILLIC
 */
public class MemoryEventLedger implements EventLedger {

    private static final int MAX_REMEMBERED = 10_000;

    private final ConcurrentHashMap<String, Mark> marks = new ConcurrentHashMap<>();
    private final Clock clock;

    /** What is known of an event: when it was received (or taken again), and whether it was processed. */
    private record Mark(Instant receivedAt, boolean processed) {}

    /** @param clock Clock that dates the events */
    public MemoryEventLedger(final Clock clock) {

        this.clock = clock;
    }

    @Override
    public Claim claim(final String eventId) {

        final Instant now = clock.instant();
        // bounded memory: only the events being processed are kept
        if (marks.size() > MAX_REMEMBERED) marks.values().removeIf(m -> m.processed() || EventLedger.abandoned(m.receivedAt(), now));
        final Mark mine = new Mark(now, false);
        // atomic: of several simultaneous callers, one replaces the mark and the others find it replaced
        final Mark mark = marks.compute(eventId, (_, known) -> known == null || !known.processed() && EventLedger.abandoned(known.receivedAt(), now) ? mine : known);
        if (mark == mine) return Claim.PROCESS;
        return mark.processed() ? Claim.PROCESSED : Claim.IN_PROGRESS;
    }

    @Override
    public void processed(final String eventId) {

        marks.put(eventId, new Mark(clock.instant(), true));
    }
}
