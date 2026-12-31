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
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * A stand-in for Charm on the loopback, so that Quarkus OIDC verifies tokens for real: the discovery document of the platform realm and of the realm of one
 * organization, each announcing its issuer under {@value #PUBLIC} whatever address it is read at (as Charm does), and the public key of a P-256 pair made at start: tokens are signed ES256, the only algorithm of Charm.
 * Both realms publish the same key here (Charm gives each its own), so that only the issuer tells their tokens apart. Only the address of the server is
 * configured: every other OIDC property stays as {@code application.properties} writes it. A field of type {@link UnaryOperator} of the test receives the
 * signer (claims as JSON, compact token). With the argument {@value #INTROSPECTION}, both realms also advertise an introspection that knows no token.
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

    /** Argument of the resource, {@code true} or absent. */
    static final String INTROSPECTION = "introspection";

    private static final int COORDINATE_BYTES = 32;

    private static final String KID = "local-test-key";

    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();

    private HttpServer server;

    private KeyPair keys;

    private boolean introspection;

    @Override
    public void init(final Map<String, String> args) {

        introspection = Boolean.parseBoolean(args.get(INTROSPECTION));
    }

    @Override
    public Map<String, String> start() {

        try {
            final KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec("secp256r1"));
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
            final String introspect = realm + "/introspect";
            final String advertised = introspection ? ",\"introspection_endpoint\":\"" + address + introspect + "\"" : "";
            server.createContext(realm + "/.well-known/openid-configuration",
                    x -> answer(x, "{\"issuer\":\"" + issuer + "\",\"jwks_uri\":\"" + address + certs + "\"" + advertised + "}"));
            server.createContext(introspect, x -> answer(x, "{\"active\":false}"));
            server.createContext(certs, x -> answer(x, jwks((ECPublicKey) keys.getPublic())));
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
            final String body = b64("{\"alg\":\"ES256\",\"typ\":\"JWT\",\"kid\":\"" + KID + "\"}") + "." + b64(claims);
            final Signature signature = Signature.getInstance("SHA256withECDSAinP1363Format");
            signature.initSign(keys.getPrivate());
            signature.update(body.getBytes(StandardCharsets.US_ASCII));
            return body + "." + B64.encodeToString(signature.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String jwks(final ECPublicKey key) {

        return "{\"keys\":[{\"kty\":\"EC\",\"crv\":\"P-256\",\"use\":\"sig\",\"alg\":\"ES256\",\"kid\":\"" + KID + "\",\"x\":\"" + coordinate(key.getW().getAffineX())
                + "\",\"y\":\"" + coordinate(key.getW().getAffineY()) + "\"}]}";
    }

    /** A coordinate on 32 bytes, as RFC 7518 wants it: without the sign byte, with its leading zeros. */
    private static String coordinate(final BigInteger value) {

        final byte[] bytes = value.toByteArray();
        final byte[] padded = new byte[COORDINATE_BYTES];
        final int length = Math.min(bytes.length, COORDINATE_BYTES);
        System.arraycopy(bytes, bytes.length - length, padded, COORDINATE_BYTES - length, length);
        return B64.encodeToString(padded);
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
