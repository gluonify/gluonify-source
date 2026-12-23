package io.gluonify.source.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import io.gluonify.plasma.services.GluonifyServicesException;
import io.gluonify.source.RawServer;
import io.gluonify.source.TestConfig;
import io.gluonify.source.documents.Documents;
import io.gluonify.source.notes.GraphNoteStore;
import io.gluonify.source.notes.MemoryNoteStore;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.jboss.logmanager.ExtLogRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The platform page and the service-to-service call without the container; the ledgers' selection and limits. */
class PlatformEdgesTest {
    @TempDir
    Path dir;

    private static PlatformResource resource(final Map<String, String> config, final Documents documents, final Map<String, String> env) {
        final var cfg = TestConfig.of(config);
        return new PlatformResource(cfg, new MemoryNoteStore(), new WebhookResource(cfg, new MemoryEventLedger()), documents, () -> env);
    }

    private static Documents documents(final boolean fails) {
        return new Documents(null) {
            @Override
            public boolean enabled() {
                if (fails) throw new GluonifyServicesException("no cluster");
                return true;
            }
        };
    }

    @Test
    void theInfoPageAnswersWhenTheDocumentsCheckFails() {
        final var info = resource(Map.of("webhook.key", "  "), documents(true), Map.of("GLUONIFY_SERVICE_X_Y", "ignored", "GLUONIFY_SERVICE_PHOTON_URL", "http://p", "OTHER_URL", "o")).info();
        assertEquals(false, info.get("documents"));
        assertEquals(false, info.get("webhookOpen"), "a blank key keeps the receiver closed");
        assertEquals(Map.of("photon", "http://p"), info.get("services"), "only GLUONIFY_SERVICE_*_URL variables are services");
        assertEquals(true, resource(Map.of("webhook.key", "k"), documents(false), Map.of()).info().get("documents"));
    }

    @Test
    void pingReturnsTheStatusOfTheOtherApplication() throws Exception {
        final HttpServer other = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        other.createContext("/q/health/ready", ex -> {
            ex.sendResponseHeaders(204, -1);
            ex.close();
        });
        other.start();
        try {
            final var r = resource(Map.of(), documents(false), Map.of("GLUONIFY_SERVICE_MY_APP_URL", "http://127.0.0.1:" + other.getAddress().getPort()));
            assertEquals(Map.of("app", "my-app", "status", 204), r.ping("my-app").getEntity());
            assertEquals(200, r.ping("my-app").getStatus(), "the HTTP client is created once and reused");
        } finally {
            other.stop(0);
        }
    }

    @Test
    void anInterruptedPingIs504AndKeepsTheInterruptFlag() {
        Thread.currentThread().interrupt();
        try {
            assertEquals(504, resource(Map.of(), documents(false), Map.of("GLUONIFY_SERVICE_APP_URL", "http://127.0.0.1:1")).ping("app").getStatus());
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void theLedgerFollowsTheStore() {
        final var producer = new EventLedgers();
        assertInstanceOf(MemoryEventLedger.class, producer.eventLedger(TestConfig.of(Map.of("store", "memory"))));
        assertInstanceOf(FileEventLedger.class, producer.eventLedger(TestConfig.of(Map.of("store", "files", "files.dir", dir.resolve("notes").toString()))));
        assertInstanceOf(GraphEventLedger.class, producer.eventLedger(TestConfig.of(Map.of("store", "gdown", "graph.url", "http://g", "graph.user", "u", "graph.password", "p"))));
    }

    @Test
    void theFileLedgerFailsWhenItsFolderCannotBeCreated() throws Exception {
        final Path file = java.nio.file.Files.writeString(dir.resolve("file"), "x");
        assertThrows(java.io.UncheckedIOException.class, () -> new FileEventLedger(file.resolve("events")).firstSeen("e"));
    }

    @Test
    void anUnknownDigestAlgorithmIsAnError() {
        assertEquals(64, FileEventLedger.digest("SHA-256", "x").length());
        assertThrows(IllegalStateException.class, () -> FileEventLedger.digest("NOPE-1", "x"));
    }

    @Test
    void theMemoryLedgerForgetsEverythingBeyondItsBound() {
        final var ledger = new MemoryEventLedger();
        for (int i = 0; i <= 10_001; i++) assertTrue(ledger.firstSeen("e" + i));
        assertTrue(ledger.firstSeen("e0"), "the bounded memory was cleared");
        assertFalse(ledger.firstSeen("e0"));
    }

    @Test
    void aGraphFailureWithoutMessageIsNotADuplicate() {
        final var graph = new GraphNoteStore("http://g", "source", "u", "p") {
            @Override
            public tools.jackson.databind.JsonNode run(final String statement, final Map<String, Object> parameters) {
                if (statement.startsWith("CREATE (:Event")) throw new IllegalStateException();
                return null;
            }
        };
        assertThrows(IllegalStateException.class, () -> new GraphEventLedger(graph).firstSeen("e"));
    }

    @Test
    void aBlankEventIdIsRefusedWithoutTouchingTheLedger() {
        final var hook = new WebhookResource(TestConfig.of(Map.of("webhook.key", "k")), id -> {
            throw new AssertionError("the ledger must not be called");
        });
        assertEquals(400, hook.receive("k", "  ", "w", "1", "{}").getStatus());
    }

    /** The answer of a ping to an application at this address. */
    private static jakarta.ws.rs.core.Response ping(final String url) {
        return resource(Map.of(), documents(false), Map.of("GLUONIFY_SERVICE_APP_URL", url)).ping("app");
    }

    @Test
    void aPingWhoseBodyStallsFailsLikeAnUnreachableApplication() throws Exception {
        try (RawServer other = new RawServer(RawServer.STALLED)) {
            // the deadline of a ping is 5 s: the margin is for a slow machine
            final var answer = assertTimeoutPreemptively(Duration.ofSeconds(30), () -> ping(other.url()));
            assertEquals(502, answer.getStatus());
            assertEquals(Map.of("error", "application unreachable: no complete answer in time"), answer.getEntity());
        }
    }

    @Test
    void aPingAnswerLargerThanAHealthDocumentIsNotReadWhole() throws Exception {
        try (RawServer other = new RawServer(RawServer.ok("x".repeat(65_537)))) {
            assertEquals(502, ping(other.url()).getStatus());
        }
        try (RawServer other = new RawServer(RawServer.ok("x".repeat(65_536)))) {
            assertEquals(200, ping(other.url()).getStatus(), "64 KiB are accepted");
        }
    }

    @Test
    void aFailedPingTellsTheClientNeitherTheExceptionNorAnAddress() throws Exception {
        final Map<String, String> expected = Map.of("error", "application unreachable: the connection or the exchange failed");
        assertEquals(expected, ping("http://127.0.0.1:1").getEntity());
        final Records log = new Records();
        final Logger logger = Logger.getLogger(PlatformResource.class.getName());
        logger.addHandler(log);
        try (RawServer other = new RawServer("made-up-token at 10.200.0.4\r\n\r\n")) { // the JDK's exception quotes this line
            final var answer = ping(other.url());
            assertEquals(502, answer.getStatus());
            assertEquals(expected, answer.getEntity());
        } finally {
            logger.removeHandler(log);
        }
        assertEquals(1, log.lines.size(), "the failure is logged once");
        assertTrue(log.lines.getFirst().startsWith("ping of the application app failed: java."), log.lines.getFirst());
        assertFalse(log.lines.getFirst().contains("made-up-token"), "the log names the exception's class, not its text");
    }

    @Test
    void theRefusalsOfThePlatformAndOfTheWebhookAreInEnglish() {
        assertEquals(Map.of("error", "invalid application name"), resource(Map.of(), documents(false), Map.of()).ping("Not.Valid").getEntity());
        final var hook = new WebhookResource(TestConfig.of(Map.of("webhook.key", "k")), new MemoryEventLedger());
        assertEquals(Map.of("error", "missing X-Gluonify-Event-Id"), hook.receive("k", null, "w", "1", "{}").getEntity());
        assertEquals(Map.of("error", "unreadable JSON"), hook.receive("k", "e", "w", "1", "{").getEntity());
    }

    /** Collects the log lines, formatted; a record never carries the exception itself, whose stack trace would print its text. */
    private static final class Records extends Handler {
        private final List<String> lines = new CopyOnWriteArrayList<>();

        @Override
        public void publish(final LogRecord logRecord) {
            assertNull(logRecord.getThrown());
            lines.add(ExtLogRecord.wrap(logRecord).getFormattedMessage());
        }

        @Override
        public void flush() {
            // nothing buffered
        }

        @Override
        public void close() {
            // nothing to release
        }
    }
}
