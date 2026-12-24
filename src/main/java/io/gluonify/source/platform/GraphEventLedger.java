package io.gluonify.source.platform;

import io.gluonify.source.notes.GdownException;
import io.gluonify.source.notes.GraphNoteStore;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/**
 * Ledger in Gdown, shared by all replicas. Each event is an {@code (:Event {id, state, receivedAt})} node protected by a UNIQUENESS CONSTRAINT: of several
 * concurrent {@code CREATE}s of the same id, exactly one succeeds and the others are refused by the database. An event received too long ago is taken again by
 * one statement that sets the new time only where the old one is still the one read: Gdown lets one of two simultaneous writes of a node through and runs the
 * other one again on the result, where it matches nothing. A node without a state was written by the first version of this class: its event is processed.
 * The constraint is created on first use ({@code IF NOT EXISTS}, idempotent; the account needs CONSTRAINT MANAGEMENT, see deploy/gdown-setup.cypher).
 *
 * @author David CABILLIC
 */
public class GraphEventLedger implements EventLedger {

    private static final String RECEIVED = "received";
    private static final String ID = "id";
    private static final String NOW = "now";
    private static final String ROWS = "rows";

    private final GraphNoteStore graph;
    private final Clock clock;
    private volatile boolean constraintReady;

    /**
     * @param graph Access to Gdown
     * @param clock Clock that dates the events
     */
    public GraphEventLedger(final GraphNoteStore graph, final Clock clock) {

        this.graph = graph;
        this.clock = clock;
    }

    @Override
    public Claim claim(final String eventId) {

        if (!constraintReady) {
            graph.run("CREATE CONSTRAINT event_id IF NOT EXISTS FOR (e:Event) REQUIRE e.id IS UNIQUE", Map.of());
            constraintReady = true;
        }
        final Instant now = clock.instant();
        if (created(eventId, now)) return Claim.PROCESS;
        final JsonNode event = graph.run("MATCH (e:Event {id: $id}) RETURN e.state, e.receivedAt", Map.of(ID, eventId)).path(ROWS).path(0);
        if (event.isMissingNode()) return Claim.IN_PROGRESS; // just created, and not yet visible on the member of Gdown that answers
        if (!RECEIVED.equals(event.path(0).asString(""))) return Claim.PROCESSED;
        final long before = event.path(1).asLong(0);
        return EventLedger.abandoned(Instant.ofEpochMilli(before), now) && takenOver(eventId, before, now) ? Claim.PROCESS : Claim.IN_PROGRESS;
    }

    @Override
    public void processed(final String eventId) {

        graph.run("MATCH (e:Event {id: $id}) SET e.state = 'processed'", Map.of(ID, eventId));
    }

    private boolean created(final String eventId, final Instant now) {

        try {
            graph.run("CREATE (:Event {id: $id, state: 'received', receivedAt: $now})", Map.of(ID, eventId, NOW, now.toEpochMilli()));
            return true;
        } catch (GdownException e) {
            if (e.constraintViolation()) return false;
            throw e;
        }
    }

    /** The compare-and-set, in one statement: false when another delivery took the event, or finished it, since it was read. */
    private boolean takenOver(final String eventId, final long before, final Instant now) {

        return !graph.run("MATCH (e:Event {id: $id}) WHERE e.state = 'received' AND e.receivedAt = $before SET e.receivedAt = $now RETURN e.id",
                Map.of(ID, eventId, "before", before, NOW, now.toEpochMilli())).path(ROWS).isEmpty();
    }
}
