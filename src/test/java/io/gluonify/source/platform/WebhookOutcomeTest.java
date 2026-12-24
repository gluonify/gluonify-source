package io.gluonify.source.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.gluonify.source.LogLines;
import io.gluonify.source.TestConfig;
import jakarta.ws.rs.core.Response;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

/**
 * No event is lost: what Photon is answered, delivery after delivery, when the recording or the processing of an event fails.
 *
 * @author David CABILLIC
 */
class WebhookOutcomeTest {

    private static final String EVENT = "evt-1";
    private static final Map<String, String> IN_PROGRESS = Map.of("error", "event being processed by another delivery");

    private final SetClock clock = new SetClock();
    private final MemoryEventLedger ledger = new MemoryEventLedger(clock);
    private final List<String> processed = new CopyOnWriteArrayList<>();

    private static WebhookResource hook(final EventLedger ledger, final EventProcessing processing) {

        return new WebhookResource(TestConfig.of(Map.of("webhook.key", "k")), ledger, processing);
    }

    private static Response deliver(final WebhookResource hook) {

        return hook.receive("k", EVENT, "orders", "1", "{\"total\":3}");
    }

    private static void assertAnswer(final int status, final Map<String, String> body, final Response answer) {

        assertEquals(status, answer.getStatus());
        assertEquals(body, answer.getEntity());
        assertNull(answer.getHeaderString("Retry-After"), "Photon does not read it");
    }

    private static void assertDuplicate(final Response answer) {

        assertAnswer(200, Map.of("status", "duplicate", "eventId", EVENT), answer);
    }

    /** The ledger of the test, whose answer is lost after each write of the kind that fails. */
    private EventLedger losing(final AtomicBoolean claims, final AtomicBoolean ends) {

        return new EventLedger() {
            @Override
            public Claim claim(final String eventId) {

                final Claim claim = ledger.claim(eventId);
                if (claims.get()) throw new IllegalStateException("made-up-address timed out");
                return claim;
            }

            @Override
            public void processed(final String eventId) {

                if (ends.get()) throw new IllegalStateException("made-up-address timed out");
                ledger.processed(eventId);
            }
        };
    }

    @Test
    void anEventRecordedWhoseAnswerWasLostIsProcessedLater() {

        final var lost = new AtomicBoolean(true);
        final var hook = hook(losing(lost, new AtomicBoolean()), (id, webhook, event) -> processed.add(id));
        try (LogLines log = new LogLines(WebhookResource.class)) {
            assertAnswer(503, Map.of("error", "event not recorded"), deliver(hook));
            assertEquals(List.of("event evt-1: event not recorded: java.lang.IllegalStateException"), log.lines());
        }
        lost.set(false);
        assertAnswer(503, IN_PROGRESS, deliver(hook));
        assertEquals(List.of(), processed);
        clock.advance(EventLedger.TAKE_OVER_AFTER);
        assertEquals(200, deliver(hook).getStatus());
        assertEquals(List.of(EVENT), processed, "the event is not lost");
        assertDuplicate(deliver(hook));
        assertEquals(List.of(EVENT), processed);
        assertEquals(Map.of("accepted", 1L, "duplicates", 1L), hook.counters());
    }

    @Test
    void anEventWhoseProcessingFailsIsProcessedAgain() {

        final var fails = new AtomicBoolean(true);
        final var hook = hook(ledger, (id, webhook, event) -> {
            processed.add(id + " " + webhook + " " + event);
            if (fails.get()) throw new IllegalArgumentException("made-up-data of the customer");
        });
        try (LogLines log = new LogLines(WebhookResource.class)) {
            assertAnswer(500, Map.of("error", "processing failed"), deliver(hook));
            assertEquals(1, log.lines().size());
            assertTrue(log.lines().getFirst().endsWith("java.lang.IllegalArgumentException"), log.lines().getFirst());
            assertFalse(log.lines().getFirst().contains("made-up-data"), "the log names the exception's class, not its text");
        }
        assertEquals(Map.of("accepted", 0L, "duplicates", 0L), hook.counters());
        fails.set(false);
        assertAnswer(503, IN_PROGRESS, deliver(hook));
        clock.advance(EventLedger.TAKE_OVER_AFTER);
        assertEquals(Map.of("status", "accepted", "eventId", EVENT, "webhook", "orders", "attempt", "1", "fields", 1), deliver(hook).getEntity());
        assertEquals(List.of("evt-1 orders {\"total\":3}", "evt-1 orders {\"total\":3}"), processed);
        assertDuplicate(deliver(hook));
    }

    @Test
    void aSecondDeliveryIsNotAcknowledgedWhileTheFirstOneProcesses() throws Exception {

        final var started = new CountDownLatch(1);
        final var finish = new CountDownLatch(1);
        final var hook = hook(ledger, (id, webhook, event) -> {
            processed.add(id);
            started.countDown();
            try {
                assertTrue(finish.await(60, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        });
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            final var first = threads.submit(() -> deliver(hook));
            try {
                assertTrue(started.await(60, TimeUnit.SECONDS));
                assertAnswer(503, IN_PROGRESS, deliver(hook));
            } finally {
                finish.countDown();
            }
            assertEquals(200, first.get(60, TimeUnit.SECONDS).getStatus());
        }
        assertDuplicate(deliver(hook));
        assertEquals(List.of(EVENT), processed);
    }

    @Test
    void anEventProcessedWhoseEndIsNotRecordedIsAcknowledged() {

        final var lost = new AtomicBoolean(true);
        final var hook = hook(losing(new AtomicBoolean(), lost), (id, webhook, event) -> processed.add(id));
        try (LogLines log = new LogLines(WebhookResource.class)) {
            assertEquals(200, deliver(hook).getStatus(), "the work is done: Photon must not have it done again");
            assertEquals(List.of("event evt-1 processed, but its end was not recorded: java.lang.IllegalStateException"), log.lines());
        }
        lost.set(false);
        assertAnswer(503, IN_PROGRESS, deliver(hook));
        clock.advance(EventLedger.TAKE_OVER_AFTER);
        assertEquals(200, deliver(hook).getStatus());
        assertEquals(List.of(EVENT, EVENT), processed, "the acknowledgement was lost too: processed twice, never lost");
    }

    @Test
    void theProcessingOfTheExampleAcceptsEverything() {

        final var hook = hook(ledger, new SampleEventProcessing());
        assertEquals(200, deliver(hook).getStatus());
        assertDuplicate(deliver(hook));
    }
}
