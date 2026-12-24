package io.gluonify.source.platform;

import tools.jackson.databind.JsonNode;

/**
 * What your application does with an event that Photon delivers. <b>It must bear to be done twice</b>: an event whose processing was interrupted, failed half-way
 * or finished without its end being recorded is processed again, from the start. Make it idempotent by the event's identifier: write your result under it, in
 * one transaction, so that the second time finds the first. With Gdown
 * (and a uniqueness constraint on {@code Order.eventId}: the two can overlap when the first one is slow):
 * <pre>{@code
 * MERGE (o:Order {eventId: $eventId}) SET o.total = $total      // twice: one order, the same total
 * CREATE (:Order {total: $total})                               // twice: two orders
 * SET account.balance = account.balance + $total                // twice: counted twice
 * }</pre>
 * Pass the identifier on to what you call as well (an idempotency key), when it accepts one. Work longer than Photon waits does not belong here: store the
 * event in your own storage, and do the work from there.
 *
 * @author David CABILLIC
 */
@FunctionalInterface
public interface EventProcessing {

    /**
     * Processes an event, within the 30 s that Photon waits for the answer. An exception means "not processed": Photon delivers the event again.
     *
     * @param eventId   Identifier of the event, the same at every delivery: the key of your idempotence
     * @param webhookId Photon's webhook that received the message, null when the header is missing
     * @param event     The message, already converted to JSON by Photon
     */
    void process(String eventId, String webhookId, JsonNode event);
}
