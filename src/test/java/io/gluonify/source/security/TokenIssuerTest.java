package io.gluonify.source.security;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/**
 * Started without {@code GLUONIFY_SOURCE_OIDC_ISSUER} nor {@code GLUONIFY_OIDC_ISSUER}, the application compares a token's issuer with the one Charm announces in
 * its discovery document (owner's decision of 2026-12-30: no service accepts any issuer). Signatures are verified for real, against {@link LocalCharm}.
 *
 * @author David CABILLIC
 */
@QuarkusTest
@TestProfile(TokenIssuerTest.Default.class)
class TokenIssuerTest {

    /** Injected by {@link LocalCharm}. */
    UnaryOperator<String> signer;

    /**
     * The configuration of this repository, OIDC on, with a sign-in client but no issuer.
     *
     * @author David CABILLIC
     */
    public static class Default implements QuarkusTestProfile {

        /** Read at build time, so given here and not by {@link LocalCharm}; the tests have it off otherwise. */
        static final String ENABLED = "quarkus.oidc.enabled";

        @Override
        public Map<String, String> getConfigOverrides() {

            return Map.of(ENABLED, "true", "GLUONIFY_SOURCE_OIDC_CLIENT_ID", "source-ui");
        }

        @Override
        public List<TestResourceEntry> testResources() {

            return List.of(new TestResourceEntry(LocalCharm.class));
        }
    }

    /** A token good in everything but, perhaps, its issuer ({@code null}: no {@code iss} claim). */
    static String claims(final String issuer) {

        final long now = Instant.now().getEpochSecond();
        return "{" + (issuer == null ? "" : "\"iss\":\"" + issuer + "\",") + "\"sub\":\"ada\",\"aud\":\"gluonify-source\",\"roles\":[\"source:read\"],\"iat\":"
                + now + ",\"exp\":" + (now + 300) + "}";
    }

    static int status(final String token) {

        return given().auth().oauth2(token).when().get("/api/notes").statusCode();
    }

    @Test
    void aTokenOfTheIssuerCharmAnnouncesIsAccepted() {

        assertEquals(200, status(signer.apply(claims(LocalCharm.ISSUER))));
    }

    @Test
    void aTokenSignedWithTheSameKeyForAnotherIssuerIsRefused() {

        assertEquals(401, status(signer.apply(claims(LocalCharm.ORG_ISSUER))), "another realm");
        assertEquals(401, status(signer.apply(claims("https://other.example/realms/gluonify"))), "another address");
        assertEquals(401, status(signer.apply(claims("any"))), "the former default is a name like another");
    }

    @Test
    void aTokenWithoutIssuerIsRefused() {

        assertEquals(401, status(signer.apply(claims(null))));
    }

    @Test
    void aTokenOfTheRightIssuerWithAWrongSignatureIsRefused() {

        final String good = signer.apply(claims(LocalCharm.ISSUER));
        final String other = signer.apply(claims("https://other.example"));
        assertEquals(401, status(good.substring(0, good.lastIndexOf('.')) + other.substring(other.lastIndexOf('.'))));
    }

    @Test
    void theInterfaceGetsNoEndpointMadeFromAMissingIssuer() {

        given().when().get("/api/auth-config").then().statusCode(200)
                .body("signInRequired", is(true)).body("clientId", nullValue()).body("authorizationUrl", nullValue());
    }
}
