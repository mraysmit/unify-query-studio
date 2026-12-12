package com.unify.querystudio.design;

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
 */
public record DesignView(List<Source> sources, List<JoinLine> joins, List<GridColumn> columns,
                         boolean totals, boolean uniqueValues, Integer topValues, boolean outputAllFields,
                         java.math.BigDecimal topPercent) {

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
        sources = List.copyOf(sources);
        joins = List.copyOf(joins);
        columns = List.copyOf(columns);
    }

    public static DesignView of(List<Source> sources, List<JoinLine> joins, List<GridColumn> columns) {
        return new DesignView(sources, joins, columns, false, false, null);
    }

    public DesignView withTotals(boolean totals) {
        return new DesignView(sources, joins, columns, totals, uniqueValues, topValues, outputAllFields, topPercent);
    }

    public DesignView withUniqueValues(boolean uniqueValues) {
        return new DesignView(sources, joins, columns, totals, uniqueValues, topValues, outputAllFields, topPercent);
    }

    /** Top Values as a number of rows; it replaces a percentage. */
    public DesignView withTopValues(Integer topValues) {
        return new DesignView(sources, joins, columns, totals, uniqueValues, topValues, outputAllFields, null);
    }

    /** Top Values as a percentage; it replaces a number of rows. */
    public DesignView withTopPercent(java.math.BigDecimal topPercent) {
        return new DesignView(sources, joins, columns, totals, uniqueValues, null, outputAllFields, topPercent);
    }

    public DesignView withOutputAllFields(boolean outputAllFields) {
        return new DesignView(sources, joins, columns, totals, uniqueValues, topValues, outputAllFields, topPercent);
    }
}
