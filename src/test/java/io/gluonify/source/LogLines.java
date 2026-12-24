package io.gluonify.source;

import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.jboss.logmanager.ExtLogRecord;

/**
 * Collects the log lines of a class, formatted, until it is closed; no line may carry the exception itself, whose stack trace would print its text.
 *
 * @author David CABILLIC
 */
public final class LogLines extends Handler implements AutoCloseable {

    private final Logger logger;
    private final List<String> lines = new CopyOnWriteArrayList<>();

    /** @param source Class whose log is collected */
    public LogLines(final Class<?> source) {

        logger = Logger.getLogger(source.getName());
        logger.addHandler(this);
    }

    /** The lines so far. */
    public List<String> lines() {

        return List.copyOf(lines);
    }

    @Override
    public void publish(final LogRecord logRecord) {

        assertNull(logRecord.getThrown());
        lines.add(ExtLogRecord.wrap(logRecord).getFormattedMessage());
    }

    @Override
    public void flush() {

        // nothing buffered
    }

    @Override
    public void close() {

        logger.removeHandler(this);
    }
}
