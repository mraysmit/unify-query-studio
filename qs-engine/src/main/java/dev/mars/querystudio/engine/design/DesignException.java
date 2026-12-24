package dev.mars.querystudio.engine.design;

/**
 * The design cannot become valid SQL. It names the design element at fault so the designer can mark
 * it: a grid column ({@link #column()}, 0-based) or one of its criteria cells (with
 * {@link #criteriaRow()}, 0-based), a source by alias ({@link #source()}), or a join line by its
 * position in the design ({@link #join()}). All are null for the design as a whole. A cell that
 * cannot be read also names the characters at fault ({@link #range()}).
 */
public final class DesignException extends RuntimeException {

    private final Integer column;
    private final Integer criteriaRow;
    private final String source;
    private final Integer join;
    private final CellRange range;

    private DesignException(String message, Integer column, Integer criteriaRow, String source, Integer join,
                            CellRange range, Throwable cause) {
        super(message, cause);
        this.column = column;
        this.criteriaRow = criteriaRow;
        this.source = source;
        this.join = join;
        this.range = range;
    }

    private DesignException(String message, Integer column, Integer criteriaRow, String source, Integer join,
                            Throwable cause) {
        this(message, column, criteriaRow, source, join, null, cause);
    }

    /** A Field cell ({@code row} null) or criteria cell that cannot be read, with the characters at fault. */
    public static DesignException inCell(CriteriaException e, int column, Integer row) {
        return inCell(e.getMessage(), column, row, e.range(), e);
    }

    /** A Field cell ({@code row} null) or criteria cell at fault; {@code range} may be null. */
    public static DesignException inCell(String message, int column, Integer row, CellRange range, Throwable cause) {
        return new DesignException(message, column, row, null, null, range, cause);
    }

    public DesignException(String message, Integer column, Integer criteriaRow, Throwable cause) {
        this(message, column, criteriaRow, null, null, cause);
    }

    public DesignException(String message, Integer column) {
        this(message, column, null, null);
    }

    public static DesignException atSource(String message, String alias, Throwable cause) {
        return new DesignException(message, null, null, alias, null, cause);
    }

    public static DesignException atJoin(String message, int join, Throwable cause) {
        return new DesignException(message, null, null, null, join, cause);
    }

    public Integer column() {
        return column;
    }

    public Integer criteriaRow() {
        return criteriaRow;
    }

    public String source() {
        return source;
    }

    public Integer join() {
        return join;
    }

    /** The characters at fault in the cell's text, or null. */
    public CellRange range() {
        return range;
    }
}
