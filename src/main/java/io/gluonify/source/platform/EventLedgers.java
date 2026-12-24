package io.gluonify.source.platform;

import io.gluonify.source.SourceConfig;
import io.gluonify.source.notes.NoteStores;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import java.nio.file.Path;
import java.time.Clock;

/** Chooses the {@link EventLedger} according to {@code source.store}, like {@code NoteStores} (same storage, so same sharing between replicas). */
public class EventLedgers {
    @Produces
    @ApplicationScoped
    EventLedger eventLedger(final SourceConfig cfg) {
        final Clock clock = Clock.systemUTC();
        return switch (NoteStores.effectiveStore(cfg)) {
            case "files" -> new FileEventLedger(Path.of(cfg.files().dir()).resolveSibling("events"), clock);
            case "gdown" -> new GraphEventLedger(NoteStores.graph(cfg), clock);
            default -> new MemoryEventLedger(clock);
        };
    }
}
