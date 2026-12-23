package io.gluonify.source;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * A deadline on a whole HTTP answer: use it for every call to another service. The JDK's {@link HttpRequest#timeout()} ends with the headers: a server that
 * sends them, then stalls or trickles its body, would hold the caller for ever with {@link HttpClient#send}. Bound the size of the body as well, with
 * {@link HttpResponse.BodyHandlers#limiting}.
 *
 * @author David CABILLIC
 */
public final class AnswerDeadline {

    private AnswerDeadline() {

        // static methods only
    }

    /**
     * Like {@link HttpClient#send}, the request's timeout covering the body as well; past it, the exchange is cancelled and its connection closed.
     *
     * @param client  Client
     * @param request Request, with a timeout
     * @param handler Handler that reads the body whole ({@code ofString}, {@code discarding}...), never one that gives a stream
     * @param <T>     Type of the body
     * @return The answer
     * @throws IOException          When the request fails, or the answer is not complete in time ({@link HttpTimeoutException})
     * @throws InterruptedException When interrupted while waiting: the exchange is cancelled
     */
    public static <T> HttpResponse<T> send(final HttpClient client, final HttpRequest request, final HttpResponse.BodyHandler<T> handler)
            throws IOException, InterruptedException {

        final long limit = request.timeout().orElseThrow(() -> new IllegalArgumentException("a request without a timeout")).toMillis();
        final CompletableFuture<HttpResponse<T>> answer = client.sendAsync(request, handler);
        try {
            return answer.get(limit, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            final HttpTimeoutException late = new HttpTimeoutException("no complete answer in time");
            late.initCause(e);
            throw late;
        } catch (ExecutionException e) {
            throw e.getCause() instanceof final IOException io ? io : new IOException("the exchange failed", e.getCause());
        } finally {
            answer.cancel(true); // without effect on a finished exchange
        }
    }
}
