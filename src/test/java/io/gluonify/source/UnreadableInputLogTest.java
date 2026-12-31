package io.gluonify.source;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A request that cannot be read may hold a secret, and the message of the JSON parser quotes the word it stops at: with the whole log at DEBUG, no category writes any
 * part of it. The same for the key of a webhook.
 *
 * @author David CABILLIC
 */
@QuarkusTest
@TestProfile(UnreadableInputLogTest.WithWebhook.class)
@TestSecurity(user = "ada", roles = {"source:read", "source:write"})
class UnreadableInputLogTest {

    private static final String FIRST_HALF = "Zq7Marker";

    private static final String SECOND_HALF = "Xw9Rest";

    /** Made up; the parser stops at the hyphen, so both halves are looked for. */
    private static final String VALUE = FIRST_HALF + "-" + SECOND_HALF;

    private static final String WEBHOOK_KEY = "photon-test-value";

    private static final String EVENTS = "hooks/events";

    private static final String INVOICE = "api/documents/invoice";

    @TestHTTPResource("/")
    URI application;

    /**
     * The webhook receiver open.
     *
     * @author David CABILLIC
     */
    public static class WithWebhook implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {

            return Map.of("source.webhook.key", WEBHOOK_KEY);
        }
    }

    /** The client of the JDK, because the one of RestAssured writes its own requests in the log. */
    private String refusedInSilence(final int expected, final String path, final String key, final String body) throws IOException, InterruptedException {

        try (LogCapture log = new LogCapture(); HttpClient client = HttpClient.newHttpClient()) {
            final HttpResponse<String> answer = client.send(HttpRequest.newBuilder(application.resolve(path)).header("Content-Type", "application/json")
                    .header("X-Api-Key", key).header("X-Gluonify-Event-Id", "evt-unreadable").POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());

            assertEquals(expected, answer.statusCode());
            assertTrue(log.isAtDebug());
            assertEquals(List.of(), log.categoriesWriting(FIRST_HALF, SECOND_HALF, WEBHOOK_KEY), "categories that write a part of the request");
            return answer.body();
        }
    }

    private static void quotesNothing(final String answer) {

        assertFalse(answer.contains(FIRST_HALF) || answer.contains(SECOND_HALF), "the answer quotes the request");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"title\":" + VALUE + "}", "{\"title\":{\"" + VALUE + "\":1}}", VALUE})
    void aNote(final String body) throws Exception {

        quotesNothing(refusedInSilence(400, "api/notes", WEBHOOK_KEY, body));
    }

    @Test
    void anInvoice() throws Exception {

        quotesNothing(refusedInSilence(400, INVOICE, WEBHOOK_KEY, "{\"number\":" + VALUE + "}"));
    }

    /** Quarkus names the field and repeats its value in the answer in development and in tests, never in production: only the log is looked at. */
    @ParameterizedTest
    @ValueSource(strings = {"{\"date\":\"" + VALUE + "\"}", "{\"lines\":[{\"quantity\":\"" + VALUE + "\"}]}"})
    void anInvoiceWithAValueOfTheWrongType(final String body) throws Exception {

        refusedInSilence(400, INVOICE, WEBHOOK_KEY, body);
    }

    @Test
    void anEvent() throws Exception {

        quotesNothing(refusedInSilence(400, EVENTS, WEBHOOK_KEY, "{\"order\":" + VALUE + "}"));
    }

    @Test
    void theWrongKeyOfAnEvent() throws Exception {

        quotesNothing(refusedInSilence(401, EVENTS, VALUE, "{}"));
    }
}
