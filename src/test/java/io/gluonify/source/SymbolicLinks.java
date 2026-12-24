package io.gluonify.source;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Assumptions;

/**
 * Symbolic links for the tests: a link to itself is an entry that is there and cannot be examined. Unlike missing permissions, it stops root too.
 *
 * @author David CABILLIC
 */
public final class SymbolicLinks {

    private SymbolicLinks() {
    }

    /**
     * Skips the test where links are not available (some file systems, Windows without the privilege).
     *
     * @param dir Folder in which the test makes its links
     */
    public static void assumeAvailable(final Path dir) {

        try {
            Files.delete(Files.createSymbolicLink(dir.resolve("probe"), Path.of("target")));
        } catch (IOException | UnsupportedOperationException e) {
            Assumptions.abort("symbolic links are not available: " + e);
        }
    }
}
