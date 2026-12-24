package io.gluonify.source.notes;

import io.gluonify.plasma.services.GluonifyTls;
import io.gluonify.source.AnswerDeadline;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Notes in <b>Gdown</b>, the platform's graph database, through its HTTP API: {@code POST <url>/db/<base>/query} with {@code {"statement": "...", "parameters": {...}}}
 * and basic authentication (a local Gdown account, see the README: creating the database and the account). Response: {@code {"columns": [...], "rows": [[...], ...]}}.
 *
 * <p>Gdown's address is not hard-coded: the platform provides it through {@code GLUONIFY_SERVICE_GDOWN_URL} if the application is deployed with {@code "uses": ["gdown"]}.
 * The password comes from the vault ({@code APP_GLUONIFY_GDOWN_PASSWORD}), never from the Git repository.
 * On a cluster whose components serve TLS that address is {@code https://} with a certificate of the cluster's internal authority: the client comes from the
 * SDK ({@link GluonifyTls}: the system's roots plus {@code GLUONIFY_CA_FILE}), a plain JDK client would refuse it (PKIX).
 *
 * <p>Two native-image pitfalls, already avoided here: the {@link HttpClient} is created on first use (not in a static field: its state would be frozen at compile time),
 * and the JSON is read as a tree ({@link JsonNode}), with no class to register for reflection.
 */
public class GraphNoteStore implements NoteStore {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    /** Largest answer read. The largest one here is the list: 200 notes of 4,120 characters, six bytes each at worst in JSON, about 5 MB. Raise it with your own data. */
    private static final long MAX_ANSWER_BYTES = 8 * 1024 * 1024L;
    /** How much of an error of Gdown goes into the message of the exception. */
    private static final int MAX_ERROR_CHARS = 500;

    private final String url;
    private final String database;
    private final String auth;
    private final AtomicReference<HttpClient> http = new AtomicReference<>();
    private final Supplier<HttpClient> clients;

    public GraphNoteStore(final String url, final String database, final String user, final String password) {
        this(url, database, user, password, () -> GluonifyTls.httpClient(Duration.ofSeconds(5), HttpClient.Redirect.NEVER));
    }

    /** For tests: {@code clients} builds the HTTP client on first use (an environment other than the process's). */
    GraphNoteStore(final String url, final String database, final String user, final String password, final Supplier<HttpClient> clients) {
        this.clients = clients;
        this.url = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
        this.database = database;
        this.auth = "Basic " + Base64.getEncoder().encodeToString((user + ":" + password).getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public String kind() {
        return "gdown";
    }

    @Override
    public Note create(final NewNote in, final String author) {
        Note n = new Note(UUID.randomUUID().toString(), in.title(), in.body() == null ? "" : in.body(), Instant.now(), author);
        query("CREATE (:Note {id: $id, title: $title, body: $body, createdAt: $createdAt, author: $author})",
                Map.of("id", n.id(), "title", n.title(), "body", n.body(), "createdAt", n.createdAt().toString(), "author", author == null ? "" : author));
        return n;
    }

    @Override
    public List<Note> list() {
        return notes(query("MATCH (n:Note) RETURN n.id, n.title, n.body, n.createdAt, n.author ORDER BY n.createdAt DESC LIMIT 200", Map.of()));
    }

    @Override
    public Optional<Note> get(final String id) {
        return notes(query("MATCH (n:Note {id: $id}) RETURN n.id, n.title, n.body, n.createdAt, n.author", Map.of("id", id))).stream().findFirst();
    }

    @Override
    public boolean delete(final String id) {
        JsonNode r = query("MATCH (n:Note {id: $id}) DELETE n", Map.of("id", id));
        return r.path("stats").path("nodesDeleted").asInt(0) > 0;
    }

    @Override
    public boolean ready() {
        try {
            query("RETURN 1", Map.of());
            return true;
        } catch (RuntimeException _) {
            return false;
        }
    }

    private static List<Note> notes(final JsonNode result) {
        List<Note> out = new ArrayList<>();
        for (JsonNode row : result.path("rows")) {
            out.add(new Note(row.get(0).asString(), row.get(1).asString(), row.get(2).asString(""), Instant.parse(row.get(3).asString()), row.get(4).asString("")));
        }
        return out;
    }

    /** Runs a parameterised statement (used by other graph-backed components, e.g. the webhook ledger); fails with {@link GdownException} when Gdown refuses it, with IllegalStateException when it does not answer. */
    public JsonNode run(final String statement, final Map<String, Object> parameters) {
        return query(statement, parameters);
    }

    private JsonNode query(final String statement, final Map<String, Object> parameters) {
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("statement", statement);
            body.put("parameters", parameters);
            HttpRequest req = HttpRequest.newBuilder(URI.create(url + "/db/" + database + "/query")).timeout(Duration.ofSeconds(10))
                    .header("Authorization", auth).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(body), StandardCharsets.UTF_8)).build();
            // 10 s for the whole answer, body included (the JDK's own timeout ends with the headers)
            HttpResponse<String> r = AnswerDeadline.send(client(), req, HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofString(), MAX_ANSWER_BYTES));
            if (r.statusCode() / 100 != 2) throw new GdownException(neo4jCode(r.body()), "Gdown: HTTP " + r.statusCode() + " " + excerpt(r.body()));
            return MAPPER.readTree(r.body());
        } catch (IOException e) {
            throw new IllegalStateException("Gdown unreachable: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", e);
        }
    }

    /** The code of an error ({@code Neo.ClientError.Schema.ConstraintValidationFailed}...), read in the whole answer; empty when it has none. */
    private static String neo4jCode(final String error) {
        try {
            return MAPPER.readTree(error).path("neo4j_code").asString("");
        } catch (JacksonException _) {
            return ""; // not JSON: something between the application and Gdown answered
        }
    }

    /** The start of an error, on one line: the exception ends in the log. The start is kept because {@link GdownException} recognises in it a refusal without a code. */
    private static String excerpt(final String error) {
        return error.substring(0, Math.min(error.length(), MAX_ERROR_CHARS)).replaceAll("[\\p{C}\\p{Zl}\\p{Zp}]", " ");
    }

    private HttpClient client() {
        HttpClient h = http.get();
        if (h == null) {
            h = clients.get(); // created on first use (native)
            http.set(h);
        }
        return h;
    }
}
