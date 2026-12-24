package io.gluonify.source.platform;

import jakarta.enterprise.context.ApplicationScoped;
import tools.jackson.databind.JsonNode;

/**
 * The processing of this example: nothing, the receiver only counts the events (visible in /api/platform). Write yours here.
 *
 * @author David CABILLIC
 */
@ApplicationScoped
public class SampleEventProcessing implements EventProcessing {

    @Override
    public void process(final String eventId, final String webhookId, final JsonNode event) {

        // HERE: your processing. It can run twice for the same event: see EventProcessing for how to make that harmless
    }
}
