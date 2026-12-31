package io.gluonify.source;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Stream;
import org.jboss.logmanager.ExtLogRecord;

/**
 * Lowers the whole log to DEBUG until it is closed, and keeps what every category writes: the line and the stack of its exception, which holds the messages of the
 * exception and of its causes. A category with a level of its own in {@code application.properties} keeps it. For the tests that check what must never be written.
 *
 * @author David CABILLIC
 */
public final class LogCapture extends Handler implements AutoCloseable {

    private record Entry(String category, Level level, String text) {}

    private final List<Entry> entries = new CopyOnWriteArrayList<>();

    private final Logger root = Logger.getLogger("");

    /** The level to give back at the close. */
    private final Level before = root.getLevel();

    /** Starts listening. */
    public LogCapture() {

        root.addHandler(this);
        root.setLevel(Level.FINE);
    }

    /**
     * The categories that wrote one of the values.
     *
     * @param values What must not be written
     * @return the names of the categories, sorted, each once
     */
    public List<String> categoriesWriting(final String... values) {

        return entries.stream().filter(e -> Stream.of(values).anyMatch(e.text()::contains)).map(Entry::category).distinct().sorted().toList();
    }

    /** Whether something was written at DEBUG: otherwise the capture proves nothing. */
    public boolean isAtDebug() {

        return entries.stream().anyMatch(e -> e.level().intValue() == Level.FINE.intValue());
    }

    @Override
    public void publish(final LogRecord logRecord) {

        final StringWriter text = new StringWriter();
        text.append(ExtLogRecord.wrap(logRecord).getFormattedMessage());
        if (logRecord.getThrown() != null) logRecord.getThrown().printStackTrace(new PrintWriter(text, true));
        entries.add(new Entry(logRecord.getLoggerName(), logRecord.getLevel(), text.toString()));
    }

    @Override
    public void flush() {

        // nothing buffered
    }

    @Override
    public void close() {

        root.removeHandler(this);
        root.setLevel(before);
    }
}
