package io.gluonify.source.platform;

import io.gluonify.source.SourceConfig;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import org.jboss.logging.Logger;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Webhook receiver for <b>Photon</b> (Gluonify's API gateway). Photon receives your partners' messages (signature verified, XML/SOAP/form converted to
 * JSON), then DELIVERS them to this address. The delivery contract is simple and must be respected:
 * <ol>
 *   <li><b>A 2XX code acknowledges</b>: Photon considers the message delivered. Any other code (or a failure) makes it <b>replay</b> according to the webhook policy;</li>
 *   <li>so <b>answer quickly</b> (within the 30 s that Photon waits) and <b>be idempotent</b>: "at least once" means the same message can arrive twice
 *       (a lost acknowledgement, a leader failover). The {@code X-Gluonify-Event-Id} header is the deduplication key; {@code X-Gluonify-Delivery-Attempt} counts the attempts;</li>
 *   <li>so <b>never acknowledge an event that is not processed</b>: the ledger records it as received, then as processed, and only the second is a duplicate
 *       (see {@link EventLedger});</li>
 *   <li>Photon does not send a Charm token: protect this entry point with a key that you configure in the webhook target
 *       ({@code "headers": {"X-Api-Key": "..."}}) and here ({@code source.webhook.key}, coming from the vault). Without a configured key, the receiver is closed (404).</li>
 * </ol>
 * This example just counts the received events (visible in /api/platform); write your own processing in {@link SampleEventProcessing}.
 *
 * @author David CABILLIC
 */
@Path("/hooks/events")
@Tag(name = "Webhooks")
public class WebhookResource {
    private static final String ERROR = "error";
    private static final String STATUS = "status";
    private static final String EVENT_ID = "eventId";
    private static final Logger LOG = Logger.getLogger(WebhookResource.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final SourceConfig config;
    private final EventLedger ledger; // shared by all replicas (memory / distributed files / Gdown, according to source.store)
    private final EventProcessing processing;

    private final AtomicLong accepted = new AtomicLong();
    private final AtomicLong duplicates = new AtomicLong();

    /**
     * @param config     Configuration (the key of the receiver)
     * @param ledger     What became of each event
     * @param processing What the application does with an event
     */
    @Inject
    public WebhookResource(final SourceConfig config, final EventLedger ledger, final EventProcessing processing) {
        this.config = config;
        this.ledger = ledger;
        this.processing = processing;
    }

    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(summary = "Receives a delivery from Photon (acknowledges with 200 once processed; idempotent on X-Gluonify-Event-Id; 503 while another delivery processes the event)")
    public Response receive(@HeaderParam("X-Api-Key") final String key, @HeaderParam("X-Gluonify-Event-Id") final String eventId, @HeaderParam("X-Gluonify-Webhook-Id") final String webhook,
            @HeaderParam("X-Gluonify-Delivery-Attempt") final String attempt, final String body) {
        String expected = config.webhook().key().orElse("");
        if (expected.isBlank()) return Response.status(404).build(); // receiver closed as long as no key is configured
        if (key == null || !MessageDigest.isEqual(key.getBytes(StandardCharsets.UTF_8), expected.getBytes(StandardCharsets.UTF_8))) return Response.status(401).entity(Map.of(ERROR, "invalid key")).build();
        if (eventId == null || eventId.isBlank()) return Response.status(400).entity(Map.of(ERROR, "missing X-Gluonify-Event-Id")).build();
        JsonNode json;
        try {
            json = MAPPER.readTree(body);
        } catch (RuntimeException _) {
            // an unreadable body will not fix itself by replaying: 4XX (Photon will replay it according to its policy, then dead-letter it)
            return Response.status(400).entity(Map.of(ERROR, "unreadable JSON")).build();
        }
        final EventLedger.Claim claim;
        try {
            claim = ledger.claim(eventId); // atomic across replicas
        } catch (RuntimeException e) {
            // perhaps recorded all the same (only the answer was lost): then a later delivery takes it again
            return failure(503, "event not recorded", eventId, e);
        }
        return switch (claim) {
            case PROCESSED -> {
                duplicates.incrementAndGet();
                yield Response.ok(Map.of(STATUS, "duplicate", EVENT_ID, eventId)).build(); // we still acknowledge (2XX), without redoing the work
            }
            // not a 2XX: if the delivery that is processing it dies, Photon must come back. No Retry-After: Photon follows the webhook's "retry" policy only
            case IN_PROGRESS -> Response.status(503).entity(Map.of(ERROR, "event being processed by another delivery")).build();
            case PROCESS -> process(eventId, webhook, attempt, json);
        };
    }

    private Response process(final String eventId, final String webhook, final String attempt, final JsonNode json) {
        try {
            processing.process(eventId, webhook, json);
        } catch (RuntimeException e) {
            return failure(500, "processing failed", eventId, e); // stays "received": taken again by the first delivery after EventLedger.TAKE_OVER_AFTER
        }
        accepted.incrementAndGet();
        try {
            ledger.processed(eventId);
        } catch (RuntimeException e) {
            // the work is done: acknowledged, so that Photon does not have it done again
            LOG.warnf("event %s processed, but its end was not recorded: %s", eventId, e.getClass().getName());
        }
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put(STATUS, "accepted");
        out.put(EVENT_ID, eventId);
        out.put("webhook", webhook);
        out.put("attempt", attempt);
        out.put("fields", json.size());
        return Response.ok(out).build();
    }

    /** An answer that Photon retries; the exception's text can quote an address or data: neither the client nor the log receives it. */
    private static Response failure(final int status, final String error, final String eventId, final RuntimeException e) {
        LOG.errorf("event %s: %s: %s", eventId, error, e.getClass().getName());
        return Response.status(status).entity(Map.of(ERROR, error)).build();
    }

    /** For /api/platform. */
    public Map<String, Long> counters() {
        return Map.of("accepted", accepted.get(), "duplicates", duplicates.get());
    }
}
