package io.gluonify.source.notes;

import java.util.Locale;

/**
 * Gdown refused a statement. The message carries the start of its answer (for the log, never for a client); decide on {@link #constraintViolation()}.
 *
 * @author David CABILLIC
 */
public class GdownException extends IllegalStateException {

    private static final long serialVersionUID = 1L;
    private static final String CONSTRAINT_VIOLATION = "Neo.ClientError.Schema.ConstraintValidationFailed";

    /** The {@code neo4j_code} of the answer; empty when it has none. */
    private final String code;

    /**
     * @param code    The {@code neo4j_code} of the answer, empty when it has none
     * @param message The status and the start of the answer
     */
    public GdownException(final String code, final String message) {

        super(message);
        this.code = code;
    }

    /**
     * Whether the statement would have broken a constraint (for example a second node with the same unique identifier). Gdown says so with a code since 1.0.0; the
     * answer of an earlier version has none, and only its text tells.
     *
     * @return True for a constraint violation
     */
    public boolean constraintViolation() {

        return code.isEmpty() ? getMessage().toLowerCase(Locale.ROOT).contains("constraint") : CONSTRAINT_VIOLATION.equals(code);
    }
}
