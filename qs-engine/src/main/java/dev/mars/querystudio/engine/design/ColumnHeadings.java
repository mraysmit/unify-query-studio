package dev.mars.querystudio.engine.design;

import org.apache.calcite.rel.RelFieldCollation.Direction;
import org.apache.calcite.sql.type.SqlTypeName;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A crosstab's Column Headings read from the data (G35). Access reads a crosstab's columns from the data each time it
 * runs; Query Studio writes one SQL statement for other systems to run, so each compile of a crosstab without Column
 * Headings reads them and writes the SQL with them. The property itself stays empty (decided 2026-12-17).
 */
public final class ColumnHeadings {

    private ColumnHeadings() {
    }

    /**
     * The canonical SQL of the Column Heading's distinct values, sorted, that the crosstab's rows have: those its WHERE
     * criteria (the Where columns' and the Column Heading's own) keep, in the same criteria rows. A null value is no
     * heading. HAVING criteria, on the row headings, are left out: they choose rows of the crosstab, not its columns.
     */
    public static String query(DesignView design) {
        List<GridColumn> columns = design.columns();
        GridColumn heading = columns.stream().filter(c -> c.crosstab() == Crosstab.COLUMN_HEADING).findFirst()
                .orElseThrow(() -> new DesignException("A crosstab needs at least one Row Heading, one Column Heading and one Value.", null));
        int rows = columns.stream().mapToInt(c -> c.criteria().size()).max().orElse(0);
        // The headings query reorders and duplicates columns. Diagnostics belong to the original grid.
        int headingIndex = columns.indexOf(heading);
        List<Integer> original = new ArrayList<>();
        List<GridColumn> query = new ArrayList<>();
        query.add(plain(heading).sort(Direction.ASCENDING));
        original.add(headingIndex);
        List<String> notNull = new ArrayList<>(Collections.nCopies(Math.max(rows, 1), ""));
        for (int i = 0; i < columns.size(); i++) {
            GridColumn c = columns.get(i);
            if (c.total() instanceof Total.Where || c.crosstab() == Crosstab.COLUMN_HEADING) {
                query.add(plain(c).show(false).criteria(c.criteria().toArray(String[]::new)));
                original.add(i);
                for (int r = 0; r < c.criteria().size(); r++) {
                    if (!c.criteria().get(r).isBlank()) {
                        notNull.set(r, "IS NOT NULL");
                    }
                }
            }
        }
        if (!notNull.contains("IS NOT NULL")) {
            notNull.set(0, "IS NOT NULL");
        }
        // In each criteria row with a condition, so that a row without one still adds no rows.
        query.add(plain(heading).show(false).criteria(notNull.toArray(String[]::new)));
        original.add(headingIndex);
        try {
            return DesignToSql.toSql(new DesignView(design.sources(), design.joins(), query, false, true, null, false, null));
        } catch (DesignException e) {
            if (e.column() == null) throw e;
            throw DesignException.inCell(e.getMessage(), original.get(e.column()), e.criteriaRow(), e.range(), e);
        }
    }

    /** The column alone: its Field and Table rows, grouped, unsorted, shown, without criteria or a name. */
    private static GridColumn plain(GridColumn c) {
        return new GridColumn(c.table(), c.field(), c.expression(), null, Total.GROUP_BY, null, true, List.of());
    }

    /**
     * A value the headings query returned, written as the SQL literal of its type, as Column Headings holds it:
     * {@code 'It''s'}, {@code 3}, {@code 4.5}, {@code DATE '2026-11-01'}, {@code TRUE}.
     */
    public static String literal(Object value, SqlTypeName type) {
        return switch (type.getFamily()) {
            case NUMERIC -> new BigDecimal(value.toString()).stripTrailingZeros().toPlainString();
            case DATE -> "DATE '" + value.toString().substring(0, 10) + "'";
            case TIMESTAMP -> "TIMESTAMP '" + value + "'";
            case BOOLEAN -> (value instanceof Boolean b ? b : ((Number) value).intValue() != 0) ? "TRUE" : "FALSE";
            case null, default -> "'" + value.toString().replace("'", "''") + "'";
        };
    }
}
