package io.gluonify.source.notes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.gluonify.source.LogLines;
import io.gluonify.source.SymbolicLinks;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** File-based storage (the /distributed/std one): new files, chronological order, tolerance to unreadable files, safe identifiers. */
class FileNoteStoreTest {
    private static final String ID = "1234567890123-00000000-0000-0000-0000-000000000000";

    @TempDir
    Path dir;

    @Test
    void createListReadDelete() throws Exception {
        FileNoteStore s = new FileNoteStore(dir.resolve("notes"));
        Note a = s.create(new NewNote("A", "first"), "ada");
        Thread.sleep(3);
        Note b = s.create(new NewNote("B", null), "bob");
        assertEquals(List.of(b.id(), a.id()), s.list().stream().map(Note::id).toList(), "most recent first");
        assertEquals("first", s.get(a.id()).orElseThrow().body());
        assertEquals("", s.get(b.id()).orElseThrow().body(), "a missing body becomes empty");
        assertTrue(s.delete(a.id()));
        assertFalse(s.delete(a.id()));
        assertEquals(1, s.list().size());
    }

    @Test
    void anotherReplicaSeesTheNotes() {
        // two instances on the same folder = two replicas of the application on /distributed/std
        Path notes = dir.resolve("shared");
        FileNoteStore r1 = new FileNoteStore(notes), r2 = new FileNoteStore(notes);
        Note n = r1.create(new NewNote("seen everywhere", "x"), "ada");
        assertEquals(n.id(), r2.list().get(0).id());
        assertTrue(r2.delete(n.id()));
        assertTrue(r1.list().isEmpty());
    }

    @Test
    void everyNoteIsANewFileNeverRenamed() throws Exception {
        FileNoteStore s = new FileNoteStore(dir);
        s.create(new NewNote("A", "x"), "ada");
        s.create(new NewNote("B", "y"), "ada");
        try (var files = Files.list(dir)) {
            List<String> names = files.map(p -> p.getFileName().toString()).toList();
            assertEquals(2, names.size());
            assertTrue(names.stream().allMatch(n -> n.matches("[0-9]{13}-[0-9a-f-]{36}\\.json")), names.toString());
            assertTrue(names.stream().noneMatch(n -> n.contains("tmp") || n.startsWith(".")), "no temporary file to rename");
        }
    }

    @Test
    void aPartialOrCorruptFileIsIgnored() throws Exception {
        FileNoteStore s = new FileNoteStore(dir);
        Note ok = s.create(new NewNote("good", "x"), "ada");
        Files.writeString(dir.resolve("9999999999999-00000000-0000-0000-0000-000000000000.json"), "{not json");
        Files.writeString(dir.resolve("9999999999998-00000000-0000-0000-0000-000000000001.json"), "{\"id\":\"a\"}");
        assertEquals(List.of(ok.id()), s.list().stream().map(Note::id).toList());
    }

    @Test
    void anIdentifierIsNeverAPath() throws Exception {
        FileNoteStore s = new FileNoteStore(dir.resolve("notes"));
        Files.writeString(dir.resolve("secret.json"), "{}");
        for (String evil : new String[] {"../secret", "..%2Fsecret", "/etc/passwd", "", "x", "0000000000000-../../secret"}) {
            assertTrue(s.get(evil).isEmpty(), evil);
            assertFalse(s.delete(evil), evil);
        }
        assertTrue(Files.exists(dir.resolve("secret.json")));
    }

    @Test
    void readyWhenTheFolderIsUsable() throws Exception {
        assertTrue(new FileNoteStore(dir.resolve("a/b/c")).ready(), "the folder is created");
        Path file = dir.resolve("file");
        Files.writeString(file, "x");
        assertFalse(new FileNoteStore(file.resolve("under")).ready(), "under a file: impossible");
    }

    @Test
    void aNoteThatIsNotTextIsIgnored() throws Exception {
        final FileNoteStore s = new FileNoteStore(dir);
        Files.write(dir.resolve(ID + ".json"), new byte[] {(byte) 0xC3, 0x28}); // not UTF-8: corrupt, which is not a disk that does not answer
        assertTrue(s.get(ID).isEmpty());
        assertTrue(s.list().isEmpty());
    }

    /** The shared folder of a node: the reads of the note {@link #ID} fail with an I/O error, and something happens at a given pause. */
    private final class SharedFolder extends FileNoteStore {
        private final int when;
        private final Runnable change;
        private final List<Path> reads = new ArrayList<>();
        private boolean failing = true;
        private boolean recovers;
        private int pauses;

        SharedFolder(final int when, final Runnable change) {
            super(dir);
            this.when = when;
            this.change = change;
        }

        @Override
        protected String content(final Path file) throws IOException {
            reads.add(file);
            if (failing && file.equals(note())) throw new IOException("Input/output error"); // at the read, after an open that succeeded
            return super.content(file);
        }

        @Override
        protected void pause() {
            pauses++;
            if (pauses == when) change.run();
            if (recovers) failing = false;
        }
    }

    private Path note() {
        return dir.resolve(ID + ".json");
    }

    private void writeNote() throws IOException {
        Files.writeString(note(), "{\"id\":\"" + ID + "\",\"title\":\"t\",\"createdAt\":\"2026-10-05T10:00:00Z\"}");
    }

    private void deleteNote() {
        try {
            Files.delete(note());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<String> ids(final FileNoteStore s) {
        return s.list().stream().map(Note::id).toList();
    }

    @Test
    void aNoteDeletedOnAnotherNodeIsLeftOutOnceItIsNoLongerListed() throws Exception {
        writeNote();
        final SharedFolder s = new SharedFolder(2, this::deleteNote);
        final Note newer = s.create(new NewNote("A", "x"), "ada");
        assertEquals(List.of(newer.id()), ids(s));
        assertEquals(2, s.pauses);
        assertEquals(List.of(dir.resolve(newer.id() + ".json"), note(), note()), s.reads, "the other notes are read once");
    }

    @Test
    void theLastLookCountsLikeTheOthers() throws Exception {
        writeNote();
        final SharedFolder s = new SharedFolder(FileNoteStore.LOOKS_AGAIN, this::deleteNote);
        try (LogLines log = new LogLines(FileNoteStore.class)) {
            assertEquals(List.of(), ids(s), "it left the listing during the last pause");
            assertEquals(FileNoteStore.LOOKS_AGAIN, s.pauses);
            assertEquals(List.of(), log.lines(), "nothing is wrong with the storage");
        }
    }

    @Test
    void aNoteDeletedOnAnotherNodeIsUnknownOnceItIsNoLongerListed() throws Exception {
        writeNote();
        final SharedFolder s = new SharedFolder(2, this::deleteNote);
        assertTrue(s.get(ID).isEmpty(), "its reads still fail: only the listing says that it is gone");
        assertEquals(2, s.pauses);
    }

    @Test
    void aNoteThatCanBeReadAgainIsGiven() throws Exception {
        writeNote();
        final SharedFolder s = new SharedFolder(1, () -> { });
        s.recovers = true;
        assertEquals(ID, s.get(ID).orElseThrow().id());
        assertEquals(List.of(ID), ids(s));
        assertEquals(1, s.pauses);
    }

    @Test
    void aNoteThatCannotBeReadIsNeitherUnknownNorLeftOut() throws Exception {
        writeNote();
        final SharedFolder s = new SharedFolder(0, () -> { });
        try (LogLines log = new LogLines(FileNoteStore.class)) {
            assertThrows(UncheckedIOException.class, s::list);
            assertEquals(FileNoteStore.LOOKS_AGAIN, s.pauses);
            assertThrows(UncheckedIOException.class, () -> s.get(ID));
            assertEquals(2 * FileNoteStore.LOOKS_AGAIN, s.pauses);
            assertEquals(2, log.lines().stream().filter(l -> l.startsWith("cannot read the note " + ID + ": still listed")).count(), "one line for each answer");
        }
    }

    @Test
    void aNoteGoneBetweenTheListingAndTheOpenIsLeftOutAtOnce() throws Exception {
        SymbolicLinks.assumeAvailable(dir);
        Files.createSymbolicLink(note(), Path.of("nowhere")); // listed, and its open says "no such file"
        final SharedFolder s = new SharedFolder(0, () -> { });
        s.failing = false;
        assertEquals(List.of(), ids(s));
        assertEquals(0, s.pauses);
    }

    @Test
    void anInterruptedThreadDoesNotWait() throws Exception {
        FileNoteStore.sleep(Duration.ZERO);
        assertFalse(Thread.currentThread().isInterrupted());
        Files.createDirectory(note()); // an entry whose reading fails
        final FileNoteStore s = new FileNoteStore(dir); // the real pause
        Thread.currentThread().interrupt();
        try {
            assertThrows(UncheckedIOException.class, () -> s.get(ID));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void aFolderThatCannotBeExaminedIsNotAnEmptyList() throws Exception {
        SymbolicLinks.assumeAvailable(dir);
        final Path loop = dir.resolve("loop");
        Files.createSymbolicLink(loop, loop.getFileName()); // a link to itself
        final FileNoteStore s = new FileNoteStore(loop);
        assertThrows(UncheckedIOException.class, s::list);
    }
}
