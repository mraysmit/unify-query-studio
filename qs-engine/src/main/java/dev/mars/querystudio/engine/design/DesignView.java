package dev.mars.querystudio.engine.design;

import java.util.List;

/**
 * The design view: what the canvas and grid hold. It is derived from and turned back into canonical
 * SQL; it is never stored or compiled directly.
 *
 * @param totals       the toolbar's Totals toggle (shows the Total row)
 * @param uniqueValues the Unique Values property (SELECT DISTINCT)
 * @param topValues    the Top Values property: return the first n rows in sort order
 *                     ({@code FETCH NEXT n ROWS ONLY}); null for All
 * @param outputAllFields the Output All Fields property: every field of every source is output
 *                     ({@code SELECT *}), before the grid's shown fields
 * @param topPercent   the Top Values property as a percentage: the first ceil(rows × p / 100) rows in sort
 *                     order, more than 0 and at most 100; null unless Top Values is a percentage
 * @param uniqueRecords the Unique Records property: each row of the one source the shown fields come from,
 *                     once, the other sources only filtering (a correlated {@code EXISTS}, not Access's
 *                     {@code DISTINCTROW}); with one source it changes nothing, as in Access
 * @param crosstab     a crosstab query: a totals query whose grid columns have Crosstab roles ({@link Crosstab})
 * @param columnHeadings the Column Headings property: the column heading's values a crosstab shows, in order, each a
 *                     SQL literal ({@code 'Shipped'}, {@code 3})
 */
public record DesignView(List<Source> sources, List<JoinLine> joins, List<GridColumn> columns,
                         boolean totals, boolean uniqueValues, Integer topValues, boolean outputAllFields,
                         java.math.BigDecimal topPercent, boolean uniqueRecords, boolean crosstab,
                         List<String> columnHeadings) {

    public DesignView(List<Source> sources, List<JoinLine> joins, List<GridColumn> columns,
                      boolean totals, boolean uniqueValues, Integer topValues, boolean outputAllFields,
                      java.math.BigDecimal topPercent, boolean uniqueRecords) {
        this(sources, joins, columns, totals, uniqueValues, topValues, outputAllFields, topPercent, uniqueRecords, false, List.of());
    }

    public DesignView(List<Source> sources, List<JoinLine> joins, List<GridColumn> columns,
                      boolean totals, boolean uniqueValues, Integer topValues, boolean outputAllFields,
                      java.math.BigDecimal topPercent) {
        this(sources, joins, columns, totals, uniqueValues, topValues, outputAllFields, topPercent, false);
    }

    public DesignView(List<Source> sources, List<JoinLine> joins, List<GridColumn> columns,
                      boolean totals, boolean uniqueValues, Integer topValues, boolean outputAllFields) {
        this(sources, joins, columns, totals, uniqueValues, topValues, outputAllFields, null);
    }

    public DesignView(List<Source> sources, List<JoinLine> joins, List<GridColumn> columns,
                      boolean totals, boolean uniqueValues, Integer topValues) {
        this(sources, joins, columns, totals, uniqueValues, topValues, false);
    }

    public DesignView {
        if (topValues != null && topValues < 1) {
            throw new IllegalArgumentException("Top Values must be a whole number greater than 0, or All.");
        }
        if (topPercent != null && (topPercent.signum() <= 0 || topPercent.compareTo(java.math.BigDecimal.valueOf(100)) > 0)) {
            throw new IllegalArgumentException("Top Values as a percentage must be more than 0 and at most 100.");
        }
        if (topValues != null && topPercent != null) {
            throw new IllegalArgumentException("Top Values is a number of rows or a percentage, not both.");
        }
        if (uniqueValues && uniqueRecords) {
            throw new IllegalArgumentException("Unique Values and Unique Records can't both be Yes.");
        }
        if (crosstab && !totals) {
            throw new IllegalArgumentException("A crosstab is a totals query.");
        }
        columnHeadings = columnHeadings == null ? List.of() : List.copyOf(columnHeadings);
        sources = List.copyOf(sources);
        joins = List.copyOf(joins);
        columns = List.copyOf(columns);
    }

    public static DesignView of(List<Source> sources, List<JoinLine> joins, List<GridColumn> columns) {
        return new DesignView(sources, joins, columns, false, false, null);
    }

    /** Totals; turning it off ends a crosstab, which is a totals query. */
    public DesignView withTotals(boolean totals) {
        return new DesignView(sources, joins, columns, totals, uniqueValues, topValues, outputAllFields, topPercent, uniqueRecords,
                crosstab && totals, columnHeadings);
    }

    /** A crosstab query, as Access's Crosstab button makes one: it turns Totals on, and off again leaves a totals query. */
    public DesignView withCrosstab(boolean crosstab) {
        return new DesignView(sources, joins, columns, totals || crosstab, uniqueValues, topValues, outputAllFields, topPercent,
                uniqueRecords, crosstab, columnHeadings);
    }

    public DesignView withColumnHeadings(List<String> columnHeadings) {
        return new DesignView(sources, joins, columns, totals, uniqueValues, topValues, outputAllFields, topPercent, uniqueRecords,
                crosstab, columnHeadings);
    }

    /** Unique Values; setting it clears Unique Records, as in Access. */
    public DesignView withUniqueValues(boolean uniqueValues) {
        return new DesignView(sources, joins, columns, totals, uniqueValues, topValues, outputAllFields, topPercent,
                uniqueRecords && !uniqueValues, crosstab, columnHeadings);
    }

    /** Unique Records; setting it clears Unique Values, as in Access. */
    public DesignView withUniqueRecords(boolean uniqueRecords) {
        return new DesignView(sources, joins, columns, totals, uniqueValues && !uniqueRecords, topValues, outputAllFields,
                topPercent, uniqueRecords, crosstab, columnHeadings);
    }

    /** Top Values as a number of rows; it replaces a percentage. */
    public DesignView withTopValues(Integer topValues) {
        return new DesignView(sources, joins, columns, totals, uniqueValues, topValues, outputAllFields, null, uniqueRecords, crosstab, columnHeadings);
    }

    /** Top Values as a percentage; it replaces a number of rows. */
    public DesignView withTopPercent(java.math.BigDecimal topPercent) {
        return new DesignView(sources, joins, columns, totals, uniqueValues, null, outputAllFields, topPercent, uniqueRecords, crosstab, columnHeadings);
    }

    public DesignView withOutputAllFields(boolean outputAllFields) {
        return new DesignView(sources, joins, columns, totals, uniqueValues, topValues, outputAllFields, topPercent, uniqueRecords, crosstab, columnHeadings);
    }
}
