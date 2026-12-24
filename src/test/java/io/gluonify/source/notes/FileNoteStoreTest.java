package io.gluonify.source.notes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** File-based storage (the /distributed/std one): new files, chronological order, tolerance to unreadable files, safe identifiers. */
class FileNoteStoreTest {
    private static final String ID = "1234567890123-00000000-0000-0000-0000-000000000000";

    @TempDir
    Path dir;

    @Test
    void creerListerLireSupprimer() throws Exception {
        FileNoteStore s = new FileNoteStore(dir.resolve("notes"));
        Note a = s.create(new NewNote("A", "premier"), "ada");
        Thread.sleep(3);
        Note b = s.create(new NewNote("B", null), "bob");
        assertEquals(List.of(b.id(), a.id()), s.list().stream().map(Note::id).toList(), "most recent first");
        assertEquals("premier", s.get(a.id()).orElseThrow().body());
        assertEquals("", s.get(b.id()).orElseThrow().body(), "a missing body becomes empty");
        assertTrue(s.delete(a.id()));
        assertFalse(s.delete(a.id()));
        assertEquals(1, s.list().size());
    }

    @Test
    void uneAutreReplicaVoitLesNotes() {
        // two instances on the same folder = two replicas of the application on /distributed/std
        Path notes = dir.resolve("partage");
        FileNoteStore r1 = new FileNoteStore(notes), r2 = new FileNoteStore(notes);
        Note n = r1.create(new NewNote("vue partout", "x"), "ada");
        assertEquals(n.id(), r2.list().get(0).id());
        assertTrue(r2.delete(n.id()));
        assertTrue(r1.list().isEmpty());
    }

    @Test
    void chaqueNoteEstUnNouveauFichierJamaisRenomme() throws Exception {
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
    void unFichierIllisibleOuPartielEstIgnore() throws Exception {
        FileNoteStore s = new FileNoteStore(dir);
        Note ok = s.create(new NewNote("bonne", "x"), "ada");
        Files.writeString(dir.resolve("9999999999999-00000000-0000-0000-0000-000000000000.json"), "{pas du json");
        Files.writeString(dir.resolve("9999999999998-00000000-0000-0000-0000-000000000001.json"), "{\"id\":\"a\"}");
        assertEquals(List.of(ok.id()), s.list().stream().map(Note::id).toList());
    }

    @Test
    void unIdentifiantNEstJamaisUnChemin() throws Exception {
        FileNoteStore s = new FileNoteStore(dir.resolve("notes"));
        Files.writeString(dir.resolve("secret.json"), "{}");
        for (String evil : new String[] {"../secret", "..%2Fsecret", "/etc/passwd", "", "x", "0000000000000-../../secret"}) {
            assertTrue(s.get(evil).isEmpty(), evil);
            assertFalse(s.delete(evil), evil);
        }
        assertTrue(Files.exists(dir.resolve("secret.json")));
    }

    @Test
    void pretSiLeDossierEstUtilisable() throws Exception {
        assertTrue(new FileNoteStore(dir.resolve("a/b/c")).ready(), "the folder is created");
        Path file = dir.resolve("fichier");
        Files.writeString(file, "x");
        assertFalse(new FileNoteStore(file.resolve("sous")).ready(), "under a file: impossible");
    }

    @Test
    void aNoteThatIsNotTextIsIgnored() throws Exception {
        final FileNoteStore s = new FileNoteStore(dir);
        Files.write(dir.resolve(ID + ".json"), new byte[] {(byte) 0xC3, 0x28}); // not UTF-8: corrupt, which is not a disk that does not answer
        assertTrue(s.get(ID).isEmpty());
        assertTrue(s.list().isEmpty());
    }

    @Test
    void aNoteThatCannotBeReadIsNeitherUnknownNorLeftOut() throws Exception {
        final FileNoteStore s = new FileNoteStore(dir);
        assertTrue(s.get(ID).isEmpty(), "no such file: unknown");
        Files.createDirectory(dir.resolve(ID + ".json")); // the simplest entry whose reading fails with an I/O error
        assertThrows(UncheckedIOException.class, () -> s.get(ID));
        assertThrows(UncheckedIOException.class, s::list);
    }

    @Test
    void aFolderThatCannotBeExaminedIsNotAnEmptyList() throws Exception {
        final Path loop = dir.resolve("loop");
        Files.createSymbolicLink(loop, loop.getFileName()); // a link to itself: unlike missing permissions, it stops root too
        final FileNoteStore s = new FileNoteStore(loop);
        assertThrows(UncheckedIOException.class, s::list);
    }
}
