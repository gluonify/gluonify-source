package io.gluonify.source.platform;

import io.gluonify.source.notes.GdownException;
import io.gluonify.source.notes.GraphNoteStore;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The {@code :Event} nodes of a Gdown shared by several ledgers, behind the statements that {@link GraphEventLedger} sends: each one is atomic, a second node with
 * the same id is refused with the code that Gdown gives, and a {@code WHERE} is evaluated when the statement writes.
 *
 * @author David CABILLIC
 */
class FakeEventGraph extends GraphNoteStore {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final Map<Object, Map<String, Object>> nodes = new HashMap<>();
    private final ReentrantLock lock = new ReentrantLock();

    FakeEventGraph() {

        super("http://127.0.0.1", "source", "notes", "none");
    }

    /** A node as the first version of the ledger wrote it: an id, no state. */
    void addWithoutState(final String id) {

        nodes.put(id, new HashMap<>());
    }

    /** Called after the state of an event was read, before the reader receives it. */
    void read() {

        // nothing: for the tests that make two readers meet here
    }

    @Override
    public JsonNode run(final String statement, final Map<String, Object> parameters) {

        final List<List<Object>> rows;
        lock.lock();
        try {
            rows = rows(statement, parameters);
        } finally {
            lock.unlock();
        }
        if (statement.contains("RETURN e.state")) read();
        return MAPPER.valueToTree(Map.of("rows", rows));
    }

    private List<List<Object>> rows(final String statement, final Map<String, Object> p) {

        if (statement.startsWith("CREATE CONSTRAINT")) return List.of();
        final Object id = p.get("id");
        final Map<String, Object> node = nodes.get(id);
        if (statement.startsWith("CREATE (:Event")) {
            if (node != null) throw new GdownException("Neo.ClientError.Schema.ConstraintValidationFailed", "Gdown: HTTP 400 {\"error\":\"Node(3) would break the uniqueness constraint `event_id`\"}");
            nodes.put(id, new HashMap<>(Map.of("state", "received", "receivedAt", p.get("now"))));
            return List.of();
        }
        if (statement.contains("RETURN e.state")) return List.of(Arrays.asList(node.get("state"), node.get("receivedAt")));
        if (statement.contains("SET e.state = 'processed'")) {
            node.put("state", "processed");
            return List.of();
        }
        if (!"received".equals(node.get("state")) || !p.get("before").equals(node.get("receivedAt"))) return List.of();
        node.put("receivedAt", p.get("now"));
        return List.of(List.of(id));
    }
}
