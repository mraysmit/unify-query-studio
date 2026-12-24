package dev.mars.querystudio.engine.design;

/**
 * A grid cell that cannot be read; the message is shown against the cell, and {@link #range()}, when
 * known, names the characters at fault.
 */
public final class CriteriaException extends RuntimeException {

    private final CellRange range;

    public CriteriaException(String message) {
        this(message, null, null);
    }

    public CriteriaException(String message, Throwable cause) {
        this(message, null, cause);
    }

    public CriteriaException(String message, CellRange range, Throwable cause) {
        super(message, cause);
        this.range = range;
    }

    /** The characters at fault in the cell's text, or null when the cell as a whole is at fault. */
    public CellRange range() {
        return range;
    }
}
