package io.gluonify.source;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A local server that answers every connection with the text given, then says nothing more and keeps the connection open: headers followed by a body that
 * never ends, an answer that is not HTTP...
 *
 * @author David CABILLIC
 */
public final class RawServer implements AutoCloseable {

    /** Headers that announce 100 bytes, followed by one: the rest of the body never comes. */
    public static final String STALLED = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 100\r\n\r\n{";

    private final ServerSocket listener;
    private final List<Socket> open = new CopyOnWriteArrayList<>();

    /** @param answer what every connection receives, byte for byte */
    public RawServer(final String answer) throws IOException {

        listener = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        Thread.ofVirtual().start(() -> serve(answer.getBytes(StandardCharsets.UTF_8)));
    }

    /** @param body the body of a complete 200 answer */
    public static String ok(final String body) {

        return "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + body.getBytes(StandardCharsets.UTF_8).length + "\r\n\r\n" + body;
    }

    /** The address of the server, without a trailing slash. */
    public String url() {

        return "http://127.0.0.1:" + listener.getLocalPort();
    }

    private void serve(final byte[] answer) {

        try {
            while (true) {
                final Socket s = listener.accept();
                open.add(s);
                if (s.getInputStream().read(new byte[8192]) < 0) continue; // the client left without asking anything
                s.getOutputStream().write(answer);
                s.getOutputStream().flush();
            }
        } catch (IOException _) {
            // closed by the test, or by a client that read enough
        }
    }

    @Override
    public void close() {

        try {
            listener.close();
            for (final Socket s : open) s.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
