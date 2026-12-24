package io.gluonify.source.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.sun.net.httpserver.HttpServer;
import io.gluonify.source.SymbolicLinks;
import io.gluonify.source.notes.GraphNoteStore;
import io.gluonify.source.platform.EventLedger.Claim;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.MissingNode;

/**
 * The two states of an event, "received" then "processed", in the three ledgers: what a second delivery is told, and who takes an abandoned event again.
 *
 * @author David CABILLIC
 */
class EventLedgerStatesTest {

    private static final String EVENT = "evt-1";
    private static final int CALLERS = 16;

    @TempDir
    Path dir;

    private final SetClock clock = new SetClock();

    /** Two replicas on the same storage; the memory has only one. */
    private List<EventLedger> replicas(final String store) {

        return switch (store) {
            case "memory" -> Collections.nCopies(2, new MemoryEventLedger(clock));
            case "files" -> List.of(new FileEventLedger(dir, clock), new FileEventLedger(dir, clock));
            default -> {
                final var graph = new FakeEventGraph();
                yield List.of(new GraphEventLedger(graph, clock), new GraphEventLedger(graph, clock));
            }
        };
    }

    /** What each of several simultaneous callers is told, spread over the replicas. */
    private static List<Claim> together(final List<EventLedger> replicas, final String event, final int callers) throws Exception {

        final var start = new CountDownLatch(1);
        final List<Claim> told = new ArrayList<>();
        try (var threads = Executors.newFixedThreadPool(callers)) {
            final List<Future<Claim>> answers = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                final EventLedger replica = replicas.get(i % replicas.size());
                answers.add(threads.submit(() -> {
                    start.await();
                    return replica.claim(event);
                }));
            }
            start.countDown();
            for (final Future<Claim> answer : answers) told.add(answer.get(60, TimeUnit.SECONDS));
        }
        return told;
    }

    private static void assertOneProcesses(final List<Claim> told) {

        assertEquals(1, Collections.frequency(told, Claim.PROCESS), told::toString);
        assertEquals(told.size() - 1, Collections.frequency(told, Claim.IN_PROGRESS), told::toString);
    }

    @ParameterizedTest
    @ValueSource(strings = {"memory", "files", "graph"})
    void anEventReceivedAndNotProcessedIsNotADuplicate(final String store) {

        final var replicas = replicas(store);
        assertEquals(Claim.PROCESS, replicas.getFirst().claim(EVENT));
        assertEquals(Claim.IN_PROGRESS, replicas.getLast().claim(EVENT));
        clock.advance(EventLedger.TAKE_OVER_AFTER.minusMillis(1));
        assertEquals(Claim.IN_PROGRESS, replicas.getLast().claim(EVENT), "1 ms too early");
        clock.advance(Duration.ofMillis(1));
        assertEquals(Claim.PROCESS, replicas.getLast().claim(EVENT));
        assertEquals(Claim.IN_PROGRESS, replicas.getFirst().claim(EVENT), "the delay starts again at the take-over");
    }

    @ParameterizedTest
    @ValueSource(strings = {"memory", "files", "graph"})
    void aProcessedEventStaysADuplicate(final String store) {

        final var replicas = replicas(store);
        replicas.getFirst().claim(EVENT);
        replicas.getFirst().processed(EVENT);
        assertEquals(Claim.PROCESSED, replicas.getLast().claim(EVENT));
        replicas.getLast().processed(EVENT);
        clock.advance(Duration.ofDays(30));
        assertEquals(Claim.PROCESSED, replicas.getLast().claim(EVENT));
        assertEquals(Claim.PROCESS, replicas.getLast().claim("evt-2"), "another event is independent");
    }

    @ParameterizedTest
    @ValueSource(strings = {"memory", "files", "graph"})
    void oneOfSeveralSimultaneousDeliveriesProcesses(final String store) throws Exception {

        final var replicas = replicas(store);
        for (int i = 0; i < 20; i++) {
            assertOneProcesses(together(replicas, "new-" + i, CALLERS));
            // received in the past, then taken again at the current time: a file seen before its content is written has that time
            final String abandoned = "abandoned-" + i;
            clock.advance(EventLedger.TAKE_OVER_AFTER.negated());
            replicas.getFirst().claim(abandoned);
            clock.advance(EventLedger.TAKE_OVER_AFTER);
            assertOneProcesses(together(replicas, abandoned, CALLERS));
        }
    }

    @Test
    void twoReplicasThatReadTheSameAbandonedEventDoNotBothTakeIt() throws Exception {

        final var bothRead = new CyclicBarrier(2);
        final var graph = new FakeEventGraph() {
            @Override
            void read() {

                try {
                    bothRead.await(60, TimeUnit.SECONDS);
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            }
        };
        final List<EventLedger> replicas = List.of(new GraphEventLedger(graph, clock), new GraphEventLedger(graph, clock));
        replicas.getFirst().claim(EVENT);
        clock.advance(EventLedger.TAKE_OVER_AFTER);
        assertOneProcesses(together(replicas, EVENT, 2));
    }

    @Test
    void anEventOfTheFirstVersionIsProcessed() throws Exception {

        final var graph = new FakeEventGraph();
        graph.addWithoutState(EVENT);
        assertEquals(Claim.PROCESSED, new GraphEventLedger(graph, clock).claim(EVENT));
        Files.writeString(dir.resolve(FileEventLedger.sha256(EVENT) + ".evt"), EVENT);
        assertEquals(Claim.PROCESSED, new FileEventLedger(dir, clock).claim(EVENT));
    }

    @Test
    void anEventNotYetVisibleInTheGraphIsInProgress() {

        final var graph = new FakeEventGraph() {
            @Override
            public JsonNode run(final String statement, final Map<String, Object> parameters) {

                final JsonNode answer = super.run(statement, parameters);
                return statement.contains("RETURN e.state") ? MissingNode.getInstance() : answer;
            }
        };
        final var ledger = new GraphEventLedger(graph, clock);
        ledger.claim(EVENT);
        assertEquals(Claim.IN_PROGRESS, ledger.claim(EVENT));
    }

    @Test
    void aFileCreatedAndNotWrittenIsDatedByTheFileSystem() throws Exception {

        final Path empty = Files.createFile(dir.resolve(FileEventLedger.sha256(EVENT) + ".1.received"));
        final var ledger = new FileEventLedger(dir, clock);
        Files.setLastModifiedTime(empty, FileTime.from(clock.instant()));
        assertEquals(Claim.IN_PROGRESS, ledger.claim(EVENT), "another replica is writing it");
        Files.setLastModifiedTime(empty, FileTime.from(clock.instant().minus(EventLedger.TAKE_OVER_AFTER)));
        assertEquals(Claim.PROCESS, ledger.claim(EVENT), "the replica stopped before writing it");
    }

    @Test
    void aDamagedTimeIsReplacedByTheOneOfTheFileSystem() throws Exception {

        final Path damaged = Files.write(dir.resolve(FileEventLedger.sha256(EVENT) + ".1.received"), new byte[] {(byte) 0xC3, 0x28}); // not UTF-8
        final var ledger = new FileEventLedger(dir, clock);
        Files.setLastModifiedTime(damaged, FileTime.from(clock.instant()));
        assertEquals(Claim.IN_PROGRESS, ledger.claim(EVENT));
        Files.setLastModifiedTime(damaged, FileTime.from(clock.instant().minus(EventLedger.TAKE_OVER_AFTER)));
        assertEquals(Claim.PROCESS, ledger.claim(EVENT), "damaged is not unreadable: the event is not blocked for ever");
    }

    @Test
    void anEventFinishedDuringTheTakeOverIsNotProcessedAgain() {

        final var first = new FileEventLedger(dir, clock);
        first.claim(EVENT);
        clock.advance(EventLedger.TAKE_OVER_AFTER);
        assertEquals(Claim.PROCESSED, new FileEventLedger(dir, clockThatFirst(() -> first.processed(EVENT))).claim(EVENT));
    }

    /** The ledger reads the time once, after its first look at the end of the processing: this clock does something at that moment. */
    private Clock clockThatFirst(final Runnable action) {

        return new Clock() {
            @Override
            public Instant instant() {

                action.run();
                return clock.instant();
            }

            @Override
            public ZoneId getZone() {

                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(final ZoneId zone) {

                throw new UnsupportedOperationException();
            }
        };
    }

    /** The end of the processing is there and cannot be examined: a link to itself. */
    private void makeTheEndUnreadable() {

        final Path end = dir.resolve(FileEventLedger.sha256(EVENT) + ".evt");
        try {
            Files.createSymbolicLink(end, end.getFileName());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void anEndThatCannotBeExaminedIsNotAnEventToProcess() {

        SymbolicLinks.assumeAvailable(dir);
        final var ledger = new FileEventLedger(dir, clock);
        ledger.claim(EVENT);
        makeTheEndUnreadable();
        clock.advance(EventLedger.TAKE_OVER_AFTER);
        assertThrows(UncheckedIOException.class, () -> ledger.claim(EVENT), "perhaps processed: processing it again is not safe");
    }

    @Test
    void anEndThatCannotBeExaminedAfterTheTakeOverIsNotAnEventToProcess() {

        SymbolicLinks.assumeAvailable(dir);
        new FileEventLedger(dir, clock).claim(EVENT);
        clock.advance(EventLedger.TAKE_OVER_AFTER);
        final var ledger = new FileEventLedger(dir, clockThatFirst(this::makeTheEndUnreadable));
        assertThrows(UncheckedIOException.class, () -> ledger.claim(EVENT), "the second look counts as much as the first");
    }

    @Test
    void theEndOfAProcessingThatCannotBeWrittenIsAnError() {

        final var ledger = new FileEventLedger(dir.resolve("missing"), clock);
        assertThrows(UncheckedIOException.class, () -> ledger.processed(EVENT));
    }

    /** What the ledger says when Gdown refuses to create the event with this answer. */
    private Claim claimRefusedWith(final int status, final String refusal) throws Exception {

        final HttpServer gdown = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        gdown.createContext("/", ex -> {
            final boolean create = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8).contains("CREATE (:Event");
            final byte[] b = (create ? refusal : "{\"rows\":[[null,null]]}").getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(create ? status : 200, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        gdown.start();
        try {
            return new GraphEventLedger(new GraphNoteStore("http://127.0.0.1:" + gdown.getAddress().getPort(), "source", "notes", "none"), clock).claim(EVENT);
        } finally {
            gdown.stop(0);
        }
    }

    /** The answers of Gdown 1.2.0-SNAPSHOT (a805d31b, {@code QueryResource.error} and {@code GqlError}); the code is in every version since 1.0.0. */
    @Test
    void theCodeOfGdownDecidesWhatADuplicateIs() throws Exception {

        assertEquals(Claim.PROCESSED, claimRefusedWith(400, """
                {"error":"Node(3) would break rule `event_id`","code":"QueryError","gql_status":"G2000","status_description":"error: graph type violation",\
                "neo4j_code":"Neo.ClientError.Schema.ConstraintValidationFailed","diagnostic_record":{"OPERATION":""}}"""));
        final String other = """
                {"error":"No time left while checking the constraint `event_id`","code":"QueryError","gql_status":"42000",\
                "neo4j_code":"Neo.ClientError.Transaction.TransactionTimedOut"}""";
        assertThrows(IllegalStateException.class, () -> claimRefusedWith(400, other), "the word constraint in the text is not enough");
    }

    @Test
    void aRefusalThatIsNotJsonIsNotADuplicate() {

        assertThrows(IllegalStateException.class, () -> claimRefusedWith(502, "<html>Bad Gateway</html>"));
    }
}
