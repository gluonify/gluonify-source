package io.gluonify.source.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.gluonify.source.LogCapture;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/**
 * With the whole log at DEBUG, no category writes any part of a bearer token: a JWT whose signature is wrong, one for another audience, one with a damaged part, a
 * bearer that is not a JWT (the OIDC server advertises introspection here) and one that is accepted. The tokens are verified for real, against {@link LocalCharm}.
 *
 * @author David CABILLIC
 */
@QuarkusTest
@TestProfile(RefusedTokenDebugLogTest.WithIntrospection.class)
class RefusedTokenDebugLogTest {

    /** Made up; not a JWT. */
    private static final String OPAQUE = "Zq7Marker-Xw9Rest-0123456789";

    /** Made up; a subject, looked for in the decoded claims. */
    private static final String SUBJECT = "Zq7Subject";

    /** Injected by {@link LocalCharm}. */
    UnaryOperator<String> signer;

    @TestHTTPResource("/api/notes")
    URI notes;

    /**
     * The configuration of {@link TokenIssuerTest}, with an OIDC server that also offers introspection and the client id Quarkus needs to ask for it (this repository
     * sets none: such a bearer is then refused before any request).
     *
     * @author David CABILLIC
     */
    public static class WithIntrospection extends TokenIssuerTest.Default {

        @Override
        public Map<String, String> getConfigOverrides() {

            return Map.of(ENABLED, "true", "quarkus.oidc.client-id", "gluonify-source");
        }

        @Override
        public List<TestResourceEntry> testResources() {

            return List.of(new TestResourceEntry(LocalCharm.class, Map.of(LocalCharm.INTROSPECTION, "true")));
        }
    }

    /** Good in everything. */
    private static String claims() {

        return TokenIssuerTest.claims(LocalCharm.ISSUER).replace("\"ada\"", "\"" + SUBJECT + "\"");
    }

    /** The client of the JDK, because the one of RestAssured writes its own requests in the log. */
    private int status(final String token) throws IOException, InterruptedException {

        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(HttpRequest.newBuilder(notes).header("Authorization", "Bearer " + token).build(), HttpResponse.BodyHandlers.discarding()).statusCode();
        }
    }

    private void answeredInSilence(final int expected, final String token) throws IOException, InterruptedException {

        try (LogCapture log = new LogCapture()) {
            assertEquals(expected, status(token));

            assertTrue(log.isAtDebug());
            assertEquals(List.of(), log.categoriesWriting(token.split("[.]")), "categories that write a part of the token");
            assertEquals(List.of(), log.categoriesWriting(SUBJECT), "categories that write the decoded claims");
        }
    }

    @Test
    void aTokenWhoseSignatureIsWrong() throws Exception {

        final String good = signer.apply(claims());
        final String other = signer.apply(TokenIssuerTest.claims(LocalCharm.ORG_ISSUER));
        answeredInSilence(401, good.substring(0, good.lastIndexOf('.')) + other.substring(other.lastIndexOf('.')));
    }

    @Test
    void aTokenForAnotherAudience() throws Exception {

        answeredInSilence(401, signer.apply(claims().replace("gluonify-source", "gluonify-other")));
    }

    @Test
    void aTokenWhosePayloadIsNotBase64() throws Exception {

        answeredInSilence(401, signer.apply(claims()).replaceFirst("[.]", ".*"));
    }

    @Test
    void aTokenWhosePayloadIsNotJson() throws Exception {

        answeredInSilence(401, signer.apply(claims().replace("}", "")));
    }

    @Test
    void aTokenWhoseSignatureIsCut() throws Exception {

        final String good = signer.apply(claims());
        answeredInSilence(401, good.substring(0, good.length() - 4));
    }

    @Test
    void aBearerThatIsNotAJwt() throws Exception {

        answeredInSilence(401, OPAQUE);
    }

    @Test
    void anAcceptedToken() throws Exception {

        answeredInSilence(200, signer.apply(claims()));
    }
}
