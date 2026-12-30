package io.gluonify.source.security;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * A stand-in for Charm on the loopback, so that Quarkus OIDC verifies tokens for real: the discovery document of the platform realm and of the realm of one
 * organization, each announcing its issuer under {@value #PUBLIC} whatever address it is read at (as Charm does), and the public key of a pair made at start.
 * Both realms publish the same key here (Charm gives each its own), so that only the issuer tells their tokens apart. Only the address of the server is
 * configured: every other OIDC property stays as {@code application.properties} writes it. A field of type {@link UnaryOperator} of the test receives the
 * signer (claims as JSON, compact token).
 *
 * @author David CABILLIC
 */
public class LocalCharm implements QuarkusTestResourceLifecycleManager {

    /** Charm's public address, not the one it is reached at. */
    static final String PUBLIC = "https://gluonify.example";

    /** The issuer the platform realm announces. */
    static final String ISSUER = PUBLIC + "/realms/gluonify";

    /** The issuer the realm of the organization acme announces. */
    static final String ORG_ISSUER = PUBLIC + "/realms/org-acme";

    private static final String KID = "local-test-key";

    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();

    private HttpServer server;

    private KeyPair keys;

    @Override
    public Map<String, String> start() {

        try {
            final KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            keys = generator.generateKeyPair();
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        final String address = "http://127.0.0.1:" + server.getAddress().getPort();
        for (final String issuer : List.of(ISSUER, ORG_ISSUER)) {
            final String realm = issuer.substring(PUBLIC.length());
            final String certs = realm + "/protocol/openid-connect/certs";
            server.createContext(realm + "/.well-known/openid-configuration",
                    x -> answer(x, "{\"issuer\":\"" + issuer + "\",\"jwks_uri\":\"" + address + certs + "\"}"));
            server.createContext(certs, x -> answer(x, jwks((RSAPublicKey) keys.getPublic())));
        }
        server.start();
        return Map.of("GLUONIFY_SERVICE_CHARM_URL", address);
    }

    @Override
    public void stop() {

        if (server != null) server.stop(0);
    }

    @Override
    public void inject(final TestInjector injector) {

        final UnaryOperator<String> signer = this::sign;
        injector.injectIntoFields(signer, new TestInjector.MatchesType(UnaryOperator.class));
    }

    private String sign(final String claims) {

        try {
            final String body = b64("{\"alg\":\"RS256\",\"typ\":\"JWT\",\"kid\":\"" + KID + "\"}") + "." + b64(claims);
            final Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(keys.getPrivate());
            signature.update(body.getBytes(StandardCharsets.US_ASCII));
            return body + "." + B64.encodeToString(signature.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String jwks(final RSAPublicKey key) {

        return "{\"keys\":[{\"kty\":\"RSA\",\"use\":\"sig\",\"alg\":\"RS256\",\"kid\":\"" + KID + "\",\"n\":\"" + unsigned(key.getModulus()) + "\",\"e\":\""
                + unsigned(key.getPublicExponent()) + "\"}]}";
    }

    private static String unsigned(final BigInteger value) {

        final byte[] bytes = value.toByteArray();
        final int sign = bytes[0] == 0 ? 1 : 0;
        return B64.encodeToString(Arrays.copyOfRange(bytes, sign, bytes.length));
    }

    private static String b64(final String text) {

        return B64.encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private static void answer(final HttpExchange exchange, final String json) throws IOException {

        final byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
