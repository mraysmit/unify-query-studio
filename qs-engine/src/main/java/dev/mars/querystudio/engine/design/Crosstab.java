package dev.mars.querystudio.engine.design;

/**
 * A grid column's Crosstab row, in a crosstab query (Access's crosstab query type). A column without one is
 * {@code (not shown)}: it still groups or filters, but is not output.
 */
public enum Crosstab {
    /** Output down the left, one row per value; grouped, or a total such as a row's Sum. */
    ROW_HEADING,
    /** Its values become the columns, those the design's Column Headings name, in that order. */
    COLUMN_HEADING,
    /** The total shown where a row heading meets a column heading. */
    VALUE
}
