package io.gluonify.source.platform;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.HexFormat;

/**
 * Ledger in {@code /distributed/std}, shared by all replicas. Every state is ONE NEW file, written directly under its final name with an exclusive create
 * ({@code CREATE_NEW}): exactly one caller wins among the replicas of a node. <b>Between two nodes</b> the folder has no such exclusion: a new file is sent about
 * 1 s after it is written and seen up to 3 s later, so two replicas on two nodes that receive the same event within those seconds can both process it. Nothing is
 * lost, but use {@link GraphEventLedger} when this must not happen. Nothing relies on a folder listing (it can lag by ~3 s on another replica), and a file is never rewritten nor
 * renamed. With {@code h} = {@code sha256(eventId)}:
 * <ul>
 *   <li>{@code h.1.received}, then {@code h.2.received}...: the event was received, then taken again; the file holds the time. Number n + 1 is created only once
 *       number n is too old, so creating it is the compare-and-set of the take-over;</li>
 *   <li>{@code h.evt}: the event was processed. It is also the only file that the first version of this class wrote, whose events are therefore processed.</li>
 * </ul>
 *
 * @author David CABILLIC
 */
public class FileEventLedger implements EventLedger {

    private final Path dir;
    private final Clock clock;

    /**
     * @param dir   Folder of the ledger, created on first use
     * @param clock Clock that dates the events
     */
    public FileEventLedger(final Path dir, final Clock clock) {

        this.dir = dir;
        this.clock = clock;
    }

    @Override
    public Claim claim(final String eventId) {

        final Path done = done(eventId);
        try {
            Files.createDirectories(dir);
            if (exists(done)) return Claim.PROCESSED;
            final Instant now = clock.instant();
            int number = 1;
            while (!create(received(eventId, number), now.toString())) {
                if (!EventLedger.abandoned(receivedAt(received(eventId, number)), now)) return Claim.IN_PROGRESS;
                number++;
            }
            // looked at again: the previous delivery may have finished between the first look and the take-over
            return exists(done) ? Claim.PROCESSED : Claim.PROCESS;
        } catch (IOException e) {
            throw new UncheckedIOException("cannot record the event in " + dir, e);
        }
    }

    @Override
    public void processed(final String eventId) {

        try {
            create(done(eventId), eventId); // already there: processed twice, which changes nothing
        } catch (IOException e) {
            throw new UncheckedIOException("cannot record the end of the processing in " + dir, e);
        }
    }

    // hashed: the identifier comes from the network and is never a file name
    private Path done(final String eventId) {

        return dir.resolve(sha256(eventId) + ".evt");
    }

    private Path received(final String eventId, final int number) {

        return dir.resolve(sha256(eventId) + "." + number + ".received");
    }

    /**
     * Not {@code Files.exists}: it also says false when the disk does not answer, and an event already processed would be processed again. Only "no such file" is an
     * absence; any other failure goes up, the webhook answers 503 and Photon comes back.
     */
    private static boolean exists(final Path file) throws IOException {

        try {
            Files.readAttributes(file, BasicFileAttributes.class);
            return true;
        } catch (NoSuchFileException _) {
            return false;
        }
    }

    /** Creates the file: true for the ONE caller, on any replica, that creates it. */
    private static boolean create(final Path file, final String text) throws IOException {

        try {
            Files.writeString(file, text, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            return true;
        } catch (FileAlreadyExistsException _) {
            return false;
        }
    }

    /**
     * The time in the file; the file's own time when it was created and not (yet) written (another replica is writing it, or stopped just before), or when what it
     * holds is damaged: that is not a disk that does not answer, and it must not block the event for ever.
     */
    private static Instant receivedAt(final Path file) throws IOException {

        try {
            return Instant.parse(Files.readString(file, StandardCharsets.UTF_8));
        } catch (DateTimeParseException | CharacterCodingException _) {
            return Files.getLastModifiedTime(file).toInstant();
        }
    }

    static String sha256(final String s) {
        return digest("SHA-256", s);
    }

    /** Hex digest of the text; the algorithm is a parameter so that the (never expected) missing algorithm is tested. */
    static String digest(final String algorithm, final String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance(algorithm).digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
