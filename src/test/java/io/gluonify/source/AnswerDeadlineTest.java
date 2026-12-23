package io.gluonify.source;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** The deadline covers the whole answer, and a failure keeps the type {@link HttpClient#send} gives it. */
class AnswerDeadlineTest {

    private static HttpRequest.Builder request(final RawServer server) {

        return HttpRequest.newBuilder(URI.create(server.url()));
    }

    @Test
    void aCompleteAnswerIsReturned() throws Exception {

        try (RawServer server = new RawServer(RawServer.ok("hello")); HttpClient client = HttpClient.newHttpClient()) {
            assertEquals("hello", AnswerDeadline.send(client, request(server).timeout(Duration.ofSeconds(30)).build(), HttpResponse.BodyHandlers.ofString()).body());
        }
    }

    @Test
    void aBodyThatStallsEndsAtTheTimeoutOfTheRequest() throws Exception {

        try (RawServer server = new RawServer(RawServer.STALLED); HttpClient client = HttpClient.newHttpClient()) {
            final HttpRequest request = request(server).timeout(Duration.ofMillis(300)).build();
            assertTimeoutPreemptively(Duration.ofSeconds(30),
                    () -> assertThrows(HttpTimeoutException.class, () -> AnswerDeadline.send(client, request, HttpResponse.BodyHandlers.ofString())));
        }
    }

    @Test
    void aFailureThatIsNotAnInputOutputErrorKeepsItsCause() throws Exception {

        try (RawServer server = new RawServer(RawServer.ok("hello")); HttpClient client = HttpClient.newHttpClient()) {
            final HttpRequest request = request(server).timeout(Duration.ofSeconds(30)).build();
            final HttpResponse.BodyHandler<String> broken = _ -> {
                throw new IllegalStateException("broken handler");
            };
            final IOException e = assertThrows(IOException.class, () -> AnswerDeadline.send(client, request, broken));
            assertInstanceOf(IllegalStateException.class, e.getCause());
        }
    }

    @Test
    void aRequestWithoutATimeoutIsRefused() throws Exception {

        try (RawServer server = new RawServer(RawServer.STALLED); HttpClient client = HttpClient.newHttpClient()) {
            final HttpRequest request = request(server).build();
            final HttpResponse.BodyHandler<String> text = HttpResponse.BodyHandlers.ofString();
            assertThrows(IllegalArgumentException.class, () -> AnswerDeadline.send(client, request, text));
        }
    }
}
