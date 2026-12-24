package dev.mars.querystudio.engine.design;

import java.util.stream.Collectors;
import org.apache.calcite.sql.parser.SqlParser;
import org.apache.calcite.sql.parser.SqlParseException;
import dev.mars.querystudio.engine.compiler.QueryCompiler;
import org.apache.calcite.rel.RelFieldCollation.Direction;
import org.apache.calcite.sql.SqlCall;
import org.apache.calcite.sql.SqlIdentifier;
import org.apache.calcite.sql.SqlKind;
import org.apache.calcite.sql.SqlNode;
import org.apache.calcite.sql.SqlLiteral;
import org.apache.calcite.sql.SqlNodeList;
import org.apache.calcite.sql.SqlSelect;
import org.apache.calcite.sql.SqlSelectKeyword;
import org.apache.calcite.sql.dialect.CalciteSqlDialect;
import org.apache.calcite.sql.fun.SqlStdOperatorTable;
import org.apache.calcite.sql.parser.SqlParserPos;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Builds the canonical query (a Calcite {@link SqlSelect}) from the design view, following the
 * rules of the Access query designer's grid (docs/access-reference.md). Cells hold standard SQL
 * ({@link CellSql}).
 * <ul>
 *   <li>shown columns become the select list, in grid order; output names default to Access's
 *       {@code SumOfField} for aggregates and {@code Expr1}, {@code Expr2}… for calculated fields;</li>
 *   <li>criteria are ANDed across a row and the rows are ORed; with Totals on, criteria on a Where
 *       column go to WHERE and all others to HAVING;</li>
 *   <li>Group By columns form GROUP BY; sorted columns form ORDER BY, left to right.</li>
 * </ul>
 */
public final class DesignToSql {

    private static final SqlParserPos POS = SqlParserPos.ZERO;

    private DesignToSql() {
    }

    public static SqlSelect toSelect(DesignView design) {
        List<GridColumn> columns = design.columns();
        List<SqlNode> values = new ArrayList<>();
        /** Each column's expression before its total: a crosstab's Value is totalled per column heading. */
        List<SqlNode> totalled = new ArrayList<>();
        List<String> names = new ArrayList<>();
        int unnamedExpressions = 0;
        Pivot pivot = design.crosstab() ? pivot(design) : null;

        for (int i = 0; i < columns.size(); i++) {
            GridColumn c = columns.get(i);
            check(design, c, i);
            SqlNode expression;
            String name = c.alias();
            if (c.expression() != null) {
                try {
                    expression = CellSql.expression(c.expression(), line(design, i, null));
                } catch (CriteriaException e) {
                    throw DesignException.inCell(e, i, null);
                }
                if (name == null && output(design, c)) {
                    // Only output names appear in the SQL, so only shown expressions are numbered.
                    name = "Expr" + (++unnamedExpressions);
                }
            } else if (c.allFields()) {
                expression = SqlIdentifier.star(List.of(c.table(), ""), POS, List.of(POS, POS));
            } else {
                expression = new SqlIdentifier(List.of(c.table(), c.field()), POS);
            }
            totalled.add(expression);
            if (design.totals() && c.total() instanceof Total.Aggregate aggregate) {
                expression = aggregate.function().createCall(POS, expression);
                if (name == null) {
                    name = aggregate.accessName() + "Of" + c.field();
                }
            }
            values.add(expression);
            names.add(name);
        }

        SqlNodeList select = new SqlNodeList(POS);
        if (design.outputAllFields()) {
            if (design.totals()) {
                throw new DesignException("Output All Fields can't be used in a totals query; add the fields "
                        + "to the grid instead.", null);
            }
            // Each source's star, not a bare *: SQL view reads a bare * as these same Table.* columns,
            // so writing them keeps the round trip exact.
            for (Source source : design.sources()) {
                select.add(SqlIdentifier.star(List.of(source.alias(), ""), POS, List.of(POS, POS)));
            }
        }
        for (int i = 0; i < columns.size(); i++) {
            if (output(design, columns.get(i))) {
                select.add(names.get(i) == null ? values.get(i)
                        : SqlStdOperatorTable.AS.createCall(POS, values.get(i), new SqlIdentifier(names.get(i), POS)));
            }
        }
        if (pivot != null) {
            org.apache.calcite.sql.SqlAggFunction aggregate = ((Total.Aggregate) columns.get(pivot.value()).total()).function();
            for (String text : design.columnHeadings()) {
                Heading heading = heading(text);
                SqlNode when = SqlStdOperatorTable.EQUALS.createCall(POS, values.get(pivot.heading()), heading.value());
                SqlNode cell = new org.apache.calcite.sql.fun.SqlCase(POS, null, SqlNodeList.of(when),
                        SqlNodeList.of(totalled.get(pivot.value())), null);
                select.add(SqlStdOperatorTable.AS.createCall(POS, aggregate.createCall(POS, cell), new SqlIdentifier(heading.name(), POS)));
            }
        }

        Criteria criteria = criteria(design, values);

        SqlNodeList groupBy = null;
        if (design.totals()) {
            Set<String> seen = new LinkedHashSet<>();
            groupBy = new SqlNodeList(POS);
            for (int i = 0; i < columns.size(); i++) {
                // A crosstab's Column Heading makes columns, not groups.
                if (columns.get(i).total() instanceof Total.GroupBy && columns.get(i).crosstab() != Crosstab.COLUMN_HEADING
                        && seen.add(values.get(i).toString())) {
                    groupBy.add(values.get(i));
                }
            }
            if (groupBy.isEmpty()) {
                groupBy = null;
            }
        }

        SqlNodeList orderBy = new SqlNodeList(POS);
        for (int i = 0; i < columns.size(); i++) {
            Direction sort = columns.get(i).sort();
            if (sort != null) {
                orderBy.add(sort == Direction.DESCENDING ? SqlStdOperatorTable.DESC.createCall(POS, values.get(i)) : values.get(i));
            }
        }

        SqlNodeList keywords = design.uniqueValues()
                ? SqlNodeList.of(SqlSelectKeyword.DISTINCT.symbol(POS)) : SqlNodeList.EMPTY;
        // With no field lists the query has no FROM: SELECT 1 + 1 AS "mycol".
        SqlNode from = design.sources().isEmpty() ? null : JoinTree.from(design.sources(), design.joins());
        SqlNode where = criteria.where();
        if (design.uniqueRecords() && design.sources().size() > 1) {
            String shown = shownSource(design);
            if (shown != null) {
                from = JoinTree.from(design.sources().stream().filter(s -> s.alias().equals(shown)).toList(), List.of());
                where = exists(design, shown, where);
            }
        }
        return new SqlSelect(POS, keywords, select, from, where, groupBy, criteria.having(), null,
                design.topPercent() == null ? null : topPercent(orderBy, design.uniqueValues() ? select : null, design.topPercent()),
                orderBy.isEmpty() ? null : orderBy, null,
                design.topValues() == null ? null : SqlLiteral.createExactNumeric(design.topValues().toString(), POS), null);
    }

    /**
     * Top Values as a percentage (decided after a phase 6 spike): the first ceil(rows × p / 100) rows in sort
     * order are those whose row number, counted from 0, times 100 is less than the row count times p. The
     * integer comparison needs no CEIL, which SQLite only has with its math functions. Calcite writes the
     * QUALIFY as a subquery for databases without it.
     *
     * <p>With Unique Values the rows counted are the unique ones, as Access counts them; but QUALIFY comes before
     * DISTINCT in SQL. So each row is numbered by its rank among the unique rows, in sort order and then by every output
     * field ({@code DENSE_RANK}: duplicates share a rank, and are kept or left out together), and the unique rows are
     * counted as the ranks up plus the ranks down, less one.
     *
     * @param orderBy the query's own sort, which the row numbers follow (empty: the rows' order is arbitrary)
     * @param unique  the select list, when Unique Values is on; null otherwise
     * @throws DesignException where the unique rows can't be ranked: a table's fields output all at once
     */
    public static SqlNode topPercent(SqlNodeList orderBy, SqlNodeList unique, java.math.BigDecimal percent) {
        String sort = orderBy.stream().map(CellSql::text).collect(Collectors.joining(", "));
        String sql;
        if (unique == null) {
            sql = "(ROW_NUMBER() OVER (" + (sort.isEmpty() ? "" : "ORDER BY " + sort) + ") - 1) * 100 < COUNT(*) OVER () * ";
        } else {
            List<String> up = new ArrayList<>(orderBy.stream().map(CellSql::text).toList());
            List<String> down = new ArrayList<>(orderBy.stream().map(k -> k.getKind() == SqlKind.DESCENDING
                    ? CellSql.text(((SqlCall) k).operand(0)) : CellSql.text(k) + " DESC").toList());
            for (SqlNode item : unique) {
                SqlNode field = item.getKind() == SqlKind.AS ? ((SqlCall) item).operand(0) : item;
                if (field instanceof SqlIdentifier id && id.isStar()) {
                    throw new DesignException("Top Values as a percentage of unique rows needs each output field in its own "
                            + "column, not Table.* or Output All Fields.", null);
                }
                up.add(CellSql.text(field));
                down.add(CellSql.text(field) + " DESC");
            }
            String rank = "DENSE_RANK() OVER (ORDER BY " + String.join(", ", up) + ")";
            sql = "(" + rank + " - 1) * 100 < (" + rank + " + DENSE_RANK() OVER (ORDER BY " + String.join(", ", down) + ") - 1) * ";
        }
        try {
            return SqlParser.create(sql + percent.toPlainString(), QueryCompiler.CANONICAL).parseExpression();
        } catch (SqlParseException e) {
            throw new IllegalStateException("Top Values' own SQL must parse", e);
        }
    }

    /**
     * The one source Unique Records returns rows of: the source of every shown or sorted field (null if there is none).
     * Refused, with the reason, where Unique Records can't be written as an {@code EXISTS}.
     */
    private static String shownSource(DesignView design) {
        if (design.totals()) {
            throw new DesignException("Unique Records can't be used in a totals query.", null);
        }
        if (design.outputAllFields()) {
            throw new DesignException("Unique Records can't be used with Output All Fields, which outputs the fields of "
                    + "every source.", null);
        }
        java.util.TreeSet<String> shown = new java.util.TreeSet<>();
        for (int i = 0; i < design.columns().size(); i++) {
            GridColumn c = design.columns().get(i);
            if (!c.show() && c.sort() == null) {
                continue;
            }
            if (c.expression() != null) {
                throw new DesignException("Unique Records needs every shown or sorted column to be a field, not an expression.", i);
            }
            shown.add(c.table());
        }
        if (shown.size() > 1) {
            List<String> names = List.copyOf(shown);
            throw new DesignException("Unique Records needs every shown or sorted field to come from one source; this query "
                    + "has fields from " + String.join(", ", names.subList(0, names.size() - 1)) + " and " + names.getLast() + ".",
                    null);
        }
        return shown.isEmpty() ? null : shown.getFirst();
    }

    /**
     * Unique Records' WHERE (decided after a phase 6 spike): {@code EXISTS} of the other sources, joined among themselves,
     * with the shown source's joins to them as equalities and then the criteria. Each row of the shown source comes
     * once, as with Access's {@code DISTINCTROW}.
     */
    private static SqlNode exists(DesignView design, String shown, SqlNode criteria) {
        List<SqlNode> conditions = new ArrayList<>();
        List<JoinLine> among = new ArrayList<>();
        for (JoinLine line : design.joins()) {
            if (!line.touches(shown)) {
                among.add(line);
            } else if (line.outer()) {
                throw new DesignException("Unique Records needs the joins to " + shown + " to be inner joins.", null);
            } else {
                conditions.add(SqlStdOperatorTable.EQUALS.createCall(POS,
                        new SqlIdentifier(List.of(line.leftSource(), line.leftColumn()), POS),
                        new SqlIdentifier(List.of(line.rightSource(), line.rightColumn()), POS)));
            }
        }
        if (criteria != null) {
            conjuncts(criteria, conditions);
        }
        List<Source> others = design.sources().stream().filter(s -> !s.alias().equals(shown)).toList();
        SqlSelect subquery = new SqlSelect(POS, SqlNodeList.EMPTY, SqlNodeList.of(SqlIdentifier.star(POS)),
                JoinTree.from(others, among), conditions.isEmpty() ? null : and(conditions), null, null, null, null, null,
                null, null, null);
        return SqlStdOperatorTable.EXISTS.createCall(POS, subquery);
    }

    /**
     * The line a cell is parsed on in {@link #toSelect}: each Field cell and criteria cell has a line
     * of its own, so a validation error in the assembled query says which cell it is in, and its
     * column says where in that cell ({@link CellSql#range}).
     *
     * @param row the criteria row, or null for the Field cell
     */
    public static int line(DesignView design, int column, Integer row) {
        int rows = design.columns().stream().mapToInt(c -> c.criteria().size()).max().orElse(0);
        return 1 + column * (rows + 1) + (row == null ? 0 : row + 1);
    }

    /** The canonical SQL text, in Calcite's own dialect. */
    public static String toSql(DesignView design) {
        return toSelect(design).toSqlString(c -> c.withDialect(CalciteSqlDialect.DEFAULT).withClauseStartsLine(true)).getSql()
                .replace("\r\n", "\n").strip();
    }

    /** Whether a column is output: shown, or in a crosstab a Row Heading. */
    private static boolean output(DesignView design, GridColumn c) {
        return design.crosstab() ? c.crosstab() == Crosstab.ROW_HEADING : c.show();
    }

    /** A crosstab's Column Heading and Value columns. */
    private record Pivot(int heading, int value) {
    }

    /** A crosstab's parts, as Access requires them, with the reason when one is missing or wrong. */
    private static Pivot pivot(DesignView design) {
        List<GridColumn> columns = design.columns();
        int rows = 0;
        List<Integer> headings = new ArrayList<>();
        List<Integer> values = new ArrayList<>();
        for (int i = 0; i < columns.size(); i++) {
            Crosstab role = columns.get(i).crosstab();
            if (role == Crosstab.ROW_HEADING) rows++;
            if (role == Crosstab.COLUMN_HEADING) headings.add(i);
            if (role == Crosstab.VALUE) values.add(i);
        }
        if (rows == 0 || headings.size() != 1 || values.size() != 1) {
            throw new DesignException("A crosstab needs at least one Row Heading, one Column Heading and one Value.", null);
        }
        int h = headings.getFirst();
        int v = values.getFirst();
        if (!(columns.get(v).total() instanceof Total.Aggregate)) {
            throw new DesignException("A crosstab's Value must be a total such as Sum or Count.", v);
        }
        if (!(columns.get(h).total() instanceof Total.GroupBy)) {
            throw new DesignException("A crosstab's Column Heading must be Group By.", h);
        }
        if (columns.get(v).criteria().stream().anyMatch(cell -> cell != null && !cell.isBlank())) {
            throw new DesignException("A crosstab's Value can't have criteria.", v);
        }
        for (int i : List.of(h, v)) {
            if (columns.get(i).sort() != null) {
                throw new DesignException("A crosstab is sorted by its row headings; Column Headings sets the order of its columns.", i);
            }
        }
        if (design.columnHeadings().isEmpty()) {
            throw new DesignException("A crosstab needs its Column Headings: the values of its Column Heading to show, such as "
                    + "'Shipped' or 3.", null);
        }
        return new Pivot(h, v);
    }

    /** A column heading: its value in SQL, and the name of its column, which is that value as text. */
    public record Heading(SqlNode value, String name) {
    }

    /**
     * One of the Column Headings, a SQL literal ({@code 'Shipped'}, {@code 3}, {@code -1.5}, {@code DATE '2026-11-01'});
     * its column is named by its value, as in Access.
     */
    public static Heading heading(String text) {
        SqlNode node;
        try {
            node = SqlParser.create(text, QueryCompiler.CANONICAL).parseExpression();
        } catch (SqlParseException e) {
            node = null;
        }
        String name = node == null ? null : headingName(node);
        if (name == null) {
            throw new DesignException("A column heading is a value, such as 'Shipped' or 3; " + text + " is not.", null);
        }
        return new Heading(node, name);
    }

    /** The column name of a heading value, or null if the node is not a literal heading. */
    public static String headingName(SqlNode node) {
        if (node.getKind() == SqlKind.MINUS_PREFIX && ((SqlCall) node).operand(0) instanceof org.apache.calcite.sql.SqlNumericLiteral n) {
            return "-" + n.toValue();
        }
        if (node instanceof org.apache.calcite.sql.SqlCharStringLiteral text) {
            return text.getValueAs(String.class);
        }
        if (node instanceof SqlLiteral literal && literal.getTypeName() != org.apache.calcite.sql.type.SqlTypeName.NULL) {
            return literal.toValue();
        }
        return null;
    }

    private static void check(DesignView design, GridColumn c, int index) {
        if (design.totals() && c.total() instanceof Total.Where && (design.crosstab() ? c.crosstab() != null : c.show())) {
            throw new DesignException("Query Studio can't display the field for which you entered Where in the Total row.", index);
        }
        if (c.allFields()) {
            if (c.sort() != null) {
                throw new DesignException("You can't sort on the asterisk (*). Add the field you want to sort on to the grid "
                        + "and clear its Show check box.", index);
            }
            if (c.criteria().stream().anyMatch(s -> s != null && !s.isBlank())) {
                throw new DesignException("You can't specify criteria for the asterisk (*). Add the field to the grid "
                        + "and clear its Show check box.", index);
            }
            if (design.totals()) {
                throw new DesignException("You can't calculate totals on the asterisk (*).", index);
            }
        }
    }

    private record Criteria(SqlNode where, SqlNode having) {
    }

    /**
     * Criteria rows: AND across a row, OR between rows; WHERE or HAVING per Access's Total rules.
     * As in Access, WHERE and HAVING are built independently: the Where cells of each row are OR-ed
     * into WHERE and the grouped cells into HAVING, so a row's two halves are not kept together.
     */
    private static Criteria criteria(DesignView design, List<SqlNode> values) {
        List<GridColumn> columns = design.columns();
        int rows = columns.stream().mapToInt(c -> c.criteria().size()).max().orElse(0);
        List<SqlNode> whereRows = new ArrayList<>();
        List<SqlNode> havingRows = new ArrayList<>();
        for (int r = 0; r < rows; r++) {
            List<SqlNode> where = new ArrayList<>();
            List<SqlNode> having = new ArrayList<>();
            for (int i = 0; i < columns.size(); i++) {
                GridColumn c = columns.get(i);
                String cell = r < c.criteria().size() ? c.criteria().get(r) : null;
                SqlNode predicate;
                try {
                    predicate = CellSql.predicate(cell, values.get(i), line(design, i, r));
                } catch (CriteriaException e) {
                    throw DesignException.inCell(e, i, r);
                }
                if (predicate == null) {
                    continue;
                }
                // A crosstab's Column Heading is not grouped: its criteria choose rows.
                boolean toWhere = !design.totals() || c.total() instanceof Total.Where || design.crosstab() && c.crosstab() == Crosstab.COLUMN_HEADING;
                conjuncts(predicate, toWhere ? where : having);
            }
            if (!where.isEmpty()) whereRows.add(and(where));
            if (!having.isEmpty()) havingRows.add(and(having));
        }
        return new Criteria(or(whereRows), or(havingRows));
    }

    /**
     * A cell's AND joins the row's chain directly ({@code a AND b AND c}, not {@code a AND (b AND c)}),
     * so the SQL is the same however the conditions were split into cells; a cell's OR stays bracketed.
     */
    private static void conjuncts(SqlNode predicate, List<SqlNode> row) {
        if (predicate.getKind() == SqlKind.AND) {
            ((SqlCall) predicate).getOperandList().forEach(operand -> conjuncts(operand, row));
        } else {
            row.add(predicate);
        }
    }

    private static SqlNode and(List<SqlNode> nodes) {
        SqlNode result = nodes.getFirst();
        for (int i = 1; i < nodes.size(); i++) {
            result = SqlStdOperatorTable.AND.createCall(POS, result, nodes.get(i));
        }
        return result;
    }

    private static SqlNode or(List<SqlNode> nodes) {
        if (nodes.isEmpty()) {
            return null;
        }
        SqlNode result = nodes.getFirst();
        for (int i = 1; i < nodes.size(); i++) {
            result = SqlStdOperatorTable.OR.createCall(POS, result, nodes.get(i));
        }
        return result;
    }
}
