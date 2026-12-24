package io.gluonify.source.platform;

import java.time.Duration;
import java.time.Instant;

/**
 * Remembers what became of each {@code X-Gluonify-Event-Id}, so that the webhook receiver is idempotent <b>across all replicas</b> (Photon's load balancing can
 * deliver the same event to any instance) <b>and loses nothing</b>: an event is first "received", then "processed", and only a processed event is a duplicate.
 * An event left "received" (the instance stopped, the processing failed, the storage's answer was lost) is taken again after {@link #TAKE_OVER_AFTER}.
 * One implementation per storage mode (see {@link EventLedgers}).
 *
 * @author David CABILLIC
 */
public interface EventLedger {

    /**
     * Age from which a "received" event is no longer being processed by anybody. It must exceed the longest processing, or a second delivery starts it again while
     * the first one still works. Photon waits 30 s for an answer, and the ledger's own two writes take 10 s each at most: 50 s, and 10 s for the replicas' clocks.
     * Raise it if your processing can take longer than Photon waits.
     */
    Duration TAKE_OVER_AFTER = Duration.ofSeconds(60);

    /** What a delivery must do with its event. */
    enum Claim {

        /** Process it: this delivery is the only one that was told so. */
        PROCESS,

        /** Nothing yet: another delivery received it less than {@link #TAKE_OVER_AFTER} ago and is probably processing it. Do not acknowledge. */
        IN_PROGRESS,

        /** Nothing: it was processed. Acknowledge. */
        PROCESSED
    }

    /**
     * Atomically records the event as received, or takes it again when it was received too long ago: of several simultaneous callers, on any replica, exactly
     * one is told {@link Claim#PROCESS} (with files, exactly one per node within a few seconds: see {@link FileEventLedger}).
     *
     * @param eventId Identifier of the event
     * @return What the caller must do
     */
    Claim claim(String eventId);

    /**
     * Records that the event was processed: every later {@link #claim} answers {@link Claim#PROCESSED}.
     *
     * @param eventId Identifier of the event
     */
    void processed(String eventId);

    /**
     * Whether an event received at this time, and not processed, may be taken again.
     *
     * @param receivedAt When it was received
     * @param now        The current time
     * @return True from {@link #TAKE_OVER_AFTER} on
     */
    static boolean abandoned(final Instant receivedAt, final Instant now) {

        return !now.isBefore(receivedAt.plus(TAKE_OVER_AFTER));
    }
}
