package io.gluonify.source.notes;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.jboss.logging.Logger;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Notes in {@code /distributed/std}: durable files, SHARED by all replicas of the application on all nodes (data on the storage nodes,
 * in two copies). The folder exists because the application was deployed with {@code "distributed": ["std"]}.
 *
 * <p><b>The rules of the distributed file system</b> (the ones that were costly to discover; they explain the shape of this class):
 * <ol>
 *   <li><b>Never rewrite a file nor rename a folder that was just written.</b> So we only write NEW files, directly under their final name
 *       (this is why a note is immutable); deleting a file is allowed.</li>
 *   <li><b>A folder listing can lag by about 3 seconds</b> on another replica: a note created on replica A can take a few seconds to
 *       show up on replica B. Do not build logic that assumes otherwise (the client refreshes its list).</li>
 *   <li>A file becomes visible <b>when it is closed</b>: a reader never sees a half-written file, but it still tolerates a missing, partial or corrupt file (ignored here).
 *       <b>A disk that does not answer is not a missing file</b>: any other I/O error goes up (500), never "no note" nor a shorter list.
 *       One case needs patience: a note deleted on ANOTHER node is still listed for about 3 seconds (rule 2), and reading it may fail with any I/O error. So we look
 *       again before we answer: by then a deleted note has left the listing, a disk that fails still fails.</li>
 *   <li>No locks between nodes without {@code distributedLocks}: none is needed here, each note has its own unique file (UUID).</li>
 * </ol>
 * File names start with the creation time (milliseconds, 13 digits): alphabetical order is chronological order, and the last 200 are read.
 */
public class FileNoteStore implements NoteStore {
    private static final int LIMIT = 200;
    private static final String JSON = ".json";
    /** Four looks again, one second apart: longer than the 3 seconds or so during which the shared folder still lists a note deleted on another node. */
    static final int LOOKS_AGAIN = 4;
    private static final Duration BETWEEN_LOOKS = Duration.ofSeconds(1);
    private static final Logger LOG = Logger.getLogger(FileNoteStore.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final Path dir;

    public FileNoteStore(final Path dir) {
        this.dir = dir;
    }

    @Override
    public String kind() {
        return "files";
    }

    @Override
    public Note create(final NewNote in, final String author) {
        Instant now = Instant.now();
        String id = String.format("%013d-%s", now.toEpochMilli(), UUID.randomUUID());
        Note n = new Note(id, in.title(), in.body() == null ? "" : in.body(), now, author);
        try {
            Files.createDirectories(dir);
            // directly under the final name, never "write a .tmp then rename" (see rule 1)
            Files.writeString(file(id), MAPPER.writeValueAsString(n), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write the note in " + dir, e);
        }
        return n;
    }

    @Override
    public List<Note> list() {
        final Map<Path, Optional<Note>> known = new HashMap<>(); // a note never changes: read once, however many times we look
        return lookAgain(() -> {
            final List<Note> out = new ArrayList<>();
            for (final Path p : files()) {
                if (out.size() == LIMIT) break;
                known.computeIfAbsent(p, this::read).ifPresent(out::add);
            }
            return out;
        });
    }

    @Override
    public Optional<Note> get(final String id) {
        if (!safe(id)) return Optional.empty();
        final Path file = file(id);
        return lookAgain(() -> {
            try {
                return read(file);
            } catch (UnreadableNoteException e) {
                if (files().contains(file)) throw e;
                return Optional.empty(); // no longer listed: deleted
            }
        });
    }

    @Override
    public boolean delete(final String id) {
        if (!safe(id)) return false;
        try {
            return Files.deleteIfExists(file(id));
        } catch (IOException e) {
            throw new UncheckedIOException("cannot delete", e);
        }
    }

    @Override
    public boolean ready() {
        try {
            Files.createDirectories(dir);
            return Files.isWritable(dir); // createDirectories fails when the path exists and is not a folder
        } catch (IOException _) {
            return false;
        }
    }

    /** An identifier is never a path: no "..", no "/" (protects against access to another file). */
    static boolean safe(final String id) {
        return id != null && id.matches("\\d{13}-[0-9a-fA-F-]{36}");
    }

    private Path file(final String id) {
        return dir.resolve(id + JSON);
    }

    /** The files of the notes, most recent first. */
    private List<Path> files() {
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(p -> p.getFileName().toString().endsWith(JSON)).sorted(Comparator.reverseOrder()).toList();
        } catch (NoSuchFileException _) {
            return List.of(); // no folder yet: no note was ever created. Not Files.isDirectory, which also says false when the disk does not answer
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + dir, e);
        }
    }

    private Optional<Note> read(final Path p) {
        try {
            JsonNode j = MAPPER.readTree(content(p));
            return Optional.of(new Note(j.get("id").asString(), j.get("title").asString(), j.path("body").asString(""), Instant.parse(j.get("createdAt").asString()), j.path("author").asString("")));
        } catch (NoSuchFileException | CharacterCodingException | RuntimeException _) {
            return Optional.empty(); // missing, partial or corrupt: ignored (rule 3)
        } catch (IOException e) {
            throw new UnreadableNoteException(p, e); // deleted on another node, or a disk that does not answer: see lookAgain
        }
    }

    /** Looks until every note can be read or has left the listing; after the last look, an unreadable note is an error, never "no note" (rule 3). */
    private <T> T lookAgain(final Supplier<T> look) {
        for (int left = LOOKS_AGAIN; left > 0; left--) {
            try {
                return look.get();
            } catch (UnreadableNoteException _) {
                pause();
            }
        }
        try {
            return look.get();
        } catch (UnreadableNoteException e) {
            throw reported(e);
        }
    }

    private static UnreadableNoteException reported(final UnreadableNoteException e) {
        final String message = e.getMessage();
        final String kind = e.getCause().getClass().getName();
        LOG.warnf("%s: still listed and unreadable after %d looks again (%s)", message, LOOKS_AGAIN, kind);
        return e;
    }

    /** The text of a file. A test replaces it, to be a disk that does not answer. */
    protected String content(final Path file) throws IOException {
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    /** Waits before another look. A test replaces it, so as not to wait. */
    protected void pause() {
        sleep(BETWEEN_LOOKS);
    }

    /** An interrupted thread does not wait: the looks left follow one another at once. */
    static void sleep(final Duration time) {
        try {
            Thread.sleep(time);
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        }
    }

    /** A note that is there, or was a moment ago, and cannot be read. */
    private static final class UnreadableNoteException extends UncheckedIOException {
        private static final long serialVersionUID = 1L;

        UnreadableNoteException(final Path file, final IOException cause) {
            super("cannot read the note " + file.getFileName().toString().replace(JSON, ""), cause);
        }
    }
}
