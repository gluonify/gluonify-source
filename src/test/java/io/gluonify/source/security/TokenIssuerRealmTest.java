package io.gluonify.source.security;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import java.util.Map;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/**
 * An application of an organization ({@code GLUONIFY_OIDC_REALM}) without an issuer variable: the issuer is the one the organization's realm announces.
 *
 * @author David CABILLIC
 */
@QuarkusTest
@TestProfile(TokenIssuerRealmTest.Organization.class)
class TokenIssuerRealmTest {

    /** Injected by {@link LocalCharm}. */
    UnaryOperator<String> signer;

    /**
     * The realm of the organization acme, no issuer.
     *
     * @author David CABILLIC
     */
    public static class Organization extends TokenIssuerTest.Default {

        @Override
        public Map<String, String> getConfigOverrides() {

            return Map.of(ENABLED, "true", "GLUONIFY_OIDC_REALM", "org-acme");
        }
    }

    @Test
    void theOrganizationsTokensAreAcceptedAndThePlatformsAreNot() {

        assertEquals(200, TokenIssuerTest.status(signer.apply(TokenIssuerTest.claims(LocalCharm.ORG_ISSUER))));
        assertEquals(401, TokenIssuerTest.status(signer.apply(TokenIssuerTest.claims(LocalCharm.ISSUER))));
    }
}
