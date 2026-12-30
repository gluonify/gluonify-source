package io.gluonify.source.security;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import java.util.Map;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/**
 * With the issuer the platform injects ({@code GLUONIFY_OIDC_ISSUER}), its value is the only issuer accepted, whatever Charm announces.
 *
 * @author David CABILLIC
 */
@QuarkusTest
@TestProfile(TokenIssuerSetTest.Injected.class)
class TokenIssuerSetTest {

    private static final String SET = "https://id.example/realms/org-acme";

    /** Injected by {@link LocalCharm}. */
    UnaryOperator<String> signer;

    /**
     * The realm and the issuer of the organization acme, as Higgs injects them.
     *
     * @author David CABILLIC
     */
    public static class Injected extends TokenIssuerTest.Default {

        @Override
        public Map<String, String> getConfigOverrides() {

            return Map.of(ENABLED, "true", "GLUONIFY_OIDC_REALM", "org-acme", "GLUONIFY_OIDC_ISSUER", SET);
        }
    }

    @Test
    void onlyTheIssuerThatIsSetIsAccepted() {

        assertEquals(200, TokenIssuerTest.status(signer.apply(TokenIssuerTest.claims(SET))));
        assertEquals(401, TokenIssuerTest.status(signer.apply(TokenIssuerTest.claims(LocalCharm.ORG_ISSUER))), "the one Charm announces");
    }
}
