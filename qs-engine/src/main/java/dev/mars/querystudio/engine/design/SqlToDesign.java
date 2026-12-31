package dev.mars.querystudio.engine.design;

import dev.mars.querystudio.engine.compiler.NamedParameters;
import dev.mars.querystudio.engine.compiler.ParameterException;

import org.apache.calcite.avatica.util.Casing;
import org.apache.calcite.avatica.util.Quoting;
import org.apache.calcite.rel.RelFieldCollation.Direction;
import org.apache.calcite.sql.JoinConditionType;
import org.apache.calcite.sql.JoinType;
import org.apache.calcite.sql.SqlBasicCall;
import org.apache.calcite.sql.SqlCall;
import org.apache.calcite.sql.SqlIdentifier;
import org.apache.calcite.sql.SqlJoin;
import org.apache.calcite.sql.SqlKind;
import org.apache.calcite.sql.SqlNode;
import org.apache.calcite.sql.SqlNodeList;
import org.apache.calcite.sql.SqlNumericLiteral;
import org.apache.calcite.sql.SqlOrderBy;
import org.apache.calcite.sql.SqlSelect;
import org.apache.calcite.sql.dialect.CalciteSqlDialect;
import org.apache.calcite.sql.fun.SqlBetweenOperator;
import org.apache.calcite.sql.fun.SqlLikeOperator;
import org.apache.calcite.sql.fun.SqlStdOperatorTable;
import org.apache.calcite.sql.parser.SqlParseException;
import org.apache.calcite.sql.parser.SqlParser;
import org.apache.calcite.sql.parser.SqlParserPos;
import org.apache.calcite.sql.util.SqlBasicVisitor;
import org.apache.calcite.sql.SqlAggFunction;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Rebuilds the design view from canonical SQL, as Access rebuilds Design view from a query's SQL.
 * Criteria and sorts on fields not in the select list get hidden columns, as Access shows them.
 * SQL the designer cannot show (unions, unequal joins, derived tables, window functions) stays
 * SQL-only, with the reason.
 *
 * <p>Predicates are assigned to grid columns left to right, so a design turned into SQL and back
 * produces the same SQL.
 */
public final class SqlToDesign {

    /** The outcome: a design view, or the reason the query can only be shown as SQL. */
    public sealed interface Result permits Representable, SqlOnly {
    }

    public record Representable(DesignView design) implements Result {
    }

    public record SqlOnly(String reason) implements Result {
    }

    private static final SqlParser.Config CANONICAL = SqlParser.config()
            .withQuoting(Quoting.DOUBLE_QUOTE)
            .withUnquotedCasing(Casing.UNCHANGED)
            .withQuotedCasing(Casing.UNCHANGED)
            .withCaseSensitive(true);

    private static final Map<String, SqlAggFunction> AGGREGATES = Map.of(
            "SUM", SqlStdOperatorTable.SUM, "AVG", SqlStdOperatorTable.AVG, "MIN", SqlStdOperatorTable.MIN,
            "MAX", SqlStdOperatorTable.MAX, "COUNT", SqlStdOperatorTable.COUNT,
            "STDDEV_SAMP", SqlStdOperatorTable.STDDEV_SAMP, "VAR_SAMP", SqlStdOperatorTable.VAR_SAMP);

    private static final EnumSet<SqlKind> SET_OPERATIONS = EnumSet.of(SqlKind.UNION, SqlKind.INTERSECT, SqlKind.EXCEPT);

    private SqlToDesign() {
    }

    public static Result toDesign(String sql) {
        SqlNode node;
        try {
            NamedParameters.Marked marked = NamedParameters.mark(sql);
            node = marked.named(SqlParser.create(marked.sql(), CANONICAL).parseQuery());
        } catch (SqlParseException e) {
            return new SqlOnly(e.getMessage().lines().findFirst().orElse("The SQL cannot be read."));
        } catch (ParameterException e) {
            return new SqlOnly(e.getMessage());
        }
        try {
            return new Representable(new Builder().build(node));
        } catch (NotRepresentable e) {
            return new SqlOnly(e.getMessage());
        }
    }

    private static final class NotRepresentable extends RuntimeException {
        NotRepresentable(String reason) {
            super(reason);
        }
    }

    /** One design under construction. */
    private static final class Builder {
        private final List<Source> sources = new ArrayList<>();
        private final List<JoinLine> joins = new ArrayList<>();
        private final List<GridColumn> columns = new ArrayList<>();
        /** Each column's SQL value (field, aggregate or expression), as text, for matching. */
        private final List<String> values = new ArrayList<>();
        private final Map<Integer, TreeMap<Integer, String>> cells = new HashMap<>();
        private boolean totals;
        private int expressionNames;

        /**
         * The percentage of Top Values' QUALIFY, if the clause is exactly what {@link DesignToSql#topPercent} writes for
         * the query's own sort (and, with DISTINCT, its select list); null for any other.
         */
        private static java.math.BigDecimal topPercent(SqlNode qualify, SqlNodeList orderList, SqlNodeList unique) {
            if (qualify instanceof SqlBasicCall less && less.getKind() == SqlKind.LESS_THAN
                    && less.operand(1) instanceof SqlBasicCall times && times.getKind() == SqlKind.TIMES
                    && times.operand(1) instanceof SqlNumericLiteral n) {
                java.math.BigDecimal p = n.bigDecimalValue();
                if (p != null && p.signum() > 0 && p.compareTo(java.math.BigDecimal.valueOf(100)) <= 0
                        && same(() -> DesignToSql.topPercent(orderList, unique, p), qualify)) {
                    return p;
                }
            }
            return null;
        }

        /** Whether the clause is the one written: false where none would be written for this query. */
        private static boolean same(java.util.function.Supplier<SqlNode> written, SqlNode clause) {
            try {
                return written.get().equalsDeep(clause, org.apache.calcite.util.Litmus.IGNORE);
            } catch (DesignException e) {
                return false;
            }
        }

        DesignView build(SqlNode node) {
            SqlNodeList orderList = null;
            SqlNode offset = null;
            SqlNode fetch = null;
            if (node instanceof SqlOrderBy orderBy) {
                orderList = orderBy.orderList;
                offset = orderBy.offset;
                fetch = orderBy.fetch;
                node = orderBy.query;
            }
            if (SET_OPERATIONS.contains(node.getKind())) {
                throw new NotRepresentable(node.getKind() + " queries can only be shown in SQL view.");
            }
            if (!(node instanceof SqlSelect select)) {
                throw new NotRepresentable("Only SELECT queries can be shown in Design view.");
            }
            if (orderList == null) {
                orderList = select.getOrderList();
                offset = select.getOffset();
                fetch = select.getFetch();
            }
            if (offset != null) {
                throw new NotRepresentable("OFFSET can only be shown in SQL view.");
            }
            Integer topValues = null;
            if (fetch != null) {
                if (!(fetch instanceof SqlNumericLiteral n) || !n.isInteger() || n.bigDecimalValue().signum() < 1) {
                    throw new NotRepresentable("Top Values must be a whole number of rows to show this query in Design view.");
                }
                if (n.bigDecimalValue().compareTo(java.math.BigDecimal.valueOf(Integer.MAX_VALUE)) > 0) {
                    throw new NotRepresentable("Top Values cannot exceed " + Integer.MAX_VALUE + " rows in Design view.");
                }
                topValues = n.intValue(true);
            }
            java.math.BigDecimal topPercent = null;
            if (select.getQualify() != null) {
                topPercent = topPercent(select.getQualify(), orderList == null ? SqlNodeList.EMPTY : orderList,
                        select.isDistinct() ? select.getSelectList() : null);
                if (topPercent == null || topValues != null) {
                    throw new NotRepresentable("A QUALIFY clause can only be shown in SQL view, unless it is Top Values as a percentage.");
                }
            }
            if (select.getWindowList() != null && !select.getWindowList().isEmpty()) {
                throw new NotRepresentable("Window functions can only be shown in SQL view.");
            }
            rejectWindows(select.getSelectList());
            SqlSelect uniqueRecords = uniqueRecordsSubquery(select);
            if (select.getFrom() != null) { // without FROM, a grid with no field lists
                from(select.getFrom());
            }
            totals = select.getGroup() != null || select.getHaving() != null
                    || select.getSelectList().stream().anyMatch(Builder::containsAggregate);

            int pivots = pivotStart(select);
            List<SqlNode> items = select.getSelectList().getList();
            for (SqlNode item : pivots < 0 ? items : items.subList(0, pivots)) {
                selectItem(item);
                if (pivots >= 0) {
                    columns.set(columns.size() - 1, columns.getLast().crosstab(Crosstab.ROW_HEADING));
                }
            }
            List<String> headings = pivots < 0 ? List.of() : pivot(items.subList(pivots, items.size()));
            if (select.getGroup() != null) {
                groupBy(select.getGroup());
            }
            // Unique Records' other sources join after the select list, which shows only the one source.
            List<List<SqlNode>> whereRows = rows(uniqueRecords == null ? select.getWhere() : uniqueRecords(uniqueRecords));
            List<List<SqlNode>> havingRows = rows(select.getHaving());
            // As Access lays them out: WHERE's rows and HAVING's rows each start at the first criteria row.
            criteria(whereRows, true);
            criteria(havingRows, false);
            if (orderList != null) {
                sorts(orderList);
            }

            List<GridColumn> withCriteria = new ArrayList<>();
            for (int i = 0; i < columns.size(); i++) {
                TreeMap<Integer, String> rows = cells.get(i);
                if (rows == null) {
                    withCriteria.add(columns.get(i));
                    continue;
                }
                String[] cellsInOrder = new String[rows.lastKey() + 1];
                for (int r = 0; r < cellsInOrder.length; r++) {
                    cellsInOrder[r] = rows.getOrDefault(r, "");
                }
                withCriteria.add(columns.get(i).criteria(cellsInOrder));
            }
            return new DesignView(sources, joins, withCriteria, totals, select.isDistinct(), topValues, false, topPercent,
                    uniqueRecords != null, pivots >= 0, headings);
        }

        // ---------------------------------------------------------------- Crosstab

        /** One crosstab column: {@code AGG(CASE WHEN heading = value THEN total END) AS "value"}. */
        private record PivotItem(String aggregate, SqlNode heading, SqlNode value, SqlNode total) {
        }

        /**
         * Where a crosstab's columns start in the select list, as {@link DesignToSql} writes them: after at least one row
         * heading, every item is a conditional aggregate of one heading and total, named by its heading value. -1 for any
         * other query, whose conditional aggregates are expressions. A crosstab's row headings may all be totals, leaving
         * nothing to group by.
         */
        private static int pivotStart(SqlSelect select) {
            List<SqlNode> items = select.getSelectList().getList();
            int start = items.size();
            while (start > 0 && pivotItem(items.get(start - 1)) != null) {
                start--;
            }
            if (start == 0 || start == items.size()) {
                return -1;
            }
            PivotItem first = pivotItem(items.get(start));
            for (SqlNode item : items.subList(start, items.size())) {
                PivotItem p = pivotItem(item);
                if (!p.aggregate().equals(first.aggregate()) || !text(p.heading()).equals(text(first.heading()))
                        || !text(p.total()).equals(text(first.total()))) {
                    return -1;
                }
            }
            return start;
        }

        private static PivotItem pivotItem(SqlNode item) {
            if (item.getKind() != SqlKind.AS || !(((SqlCall) item).operand(0) instanceof SqlBasicCall call)
                    || call.operandCount() != 1 || call.getFunctionQuantifier() != null
                    || !AGGREGATES.containsKey(call.getOperator().getName().toUpperCase(Locale.ROOT))
                    || !(call.operand(0) instanceof org.apache.calcite.sql.fun.SqlCase kase) || kase.getValueOperand() != null
                    || kase.getWhenOperands().size() != 1
                    || kase.getElseOperand() != null && !org.apache.calcite.sql.SqlUtil.isNullLiteral(kase.getElseOperand(), false)
                    || kase.getWhenOperands().get(0).getKind() != SqlKind.EQUALS) {
                return null;
            }
            SqlCall when = (SqlCall) kase.getWhenOperands().get(0);
            String name = DesignToSql.headingName(when.operand(1));
            if (name == null || !name.equals(((SqlIdentifier) ((SqlCall) item).operand(1)).getSimple())) {
                return null;
            }
            return new PivotItem(call.getOperator().getName().toUpperCase(Locale.ROOT), when.operand(0), when.operand(1),
                    kase.getThenOperands().get(0));
        }

        /** Adds the Column Heading and Value columns of a crosstab's columns, and returns its Column Headings. */
        private List<String> pivot(List<SqlNode> items) {
            PivotItem first = pivotItem(items.getFirst());
            SqlNode heading = qualify(first.heading());
            columns.add((heading instanceof SqlIdentifier id && id.names.size() == 2 ? GridColumn.field(id.names.get(0), id.names.get(1))
                    : GridColumn.expression(CellSql.text(heading))).crosstab(Crosstab.COLUMN_HEADING));
            values.add(text(heading));
            SqlNode total = qualify(first.total());
            SqlAggFunction aggregate = AGGREGATES.get(first.aggregate());
            columns.add((total instanceof SqlIdentifier id && id.names.size() == 2 ? GridColumn.field(id.names.get(0), id.names.get(1))
                    : GridColumn.expression(CellSql.text(total))).total(Total.aggregate(aggregate)).crosstab(Crosstab.VALUE));
            values.add(text(aggregate.createCall(SqlParserPos.ZERO, total)));
            return items.stream().map(item -> CellSql.text(pivotItem(item).value())).toList();
        }

        // ---------------------------------------------------------------- Unique Records

        /**
         * The subquery of the {@code EXISTS} that {@link DesignToSql} writes for Unique Records: the query's one source,
         * not distinct and not totalled, filtered only by {@code EXISTS (SELECT * FROM …)} of a plain subquery; null for
         * any other query.
         */
        private static SqlSelect uniqueRecordsSubquery(SqlSelect select) {
            if (select.getFrom() instanceof SqlJoin || select.isDistinct() || select.getGroup() != null
                    || select.getHaving() != null || select.getSelectList().stream().anyMatch(Builder::containsAggregate)
                    || !(select.getWhere() instanceof SqlCall exists) || exists.getKind() != SqlKind.EXISTS
                    || !(exists.operand(0) instanceof SqlSelect subquery)) {
                return null;
            }
            boolean plain = !subquery.isDistinct() && subquery.getGroup() == null && subquery.getHaving() == null
                    && subquery.getOrderList() == null && subquery.getFetch() == null && subquery.getOffset() == null
                    && subquery.getQualify() == null && subquery.getFrom() != null
                    && subquery.getSelectList().size() == 1 && subquery.getSelectList().get(0) instanceof SqlIdentifier star
                    && star.isStar() && star.names.size() == 1;
            return plain ? subquery : null;
        }

        /**
         * Adds the subquery's sources, and its equalities between the shown source and them as inner joins; the rest of
         * its condition, the criteria, is returned.
         */
        private SqlNode uniqueRecords(SqlSelect subquery) {
            String shown = sources.getFirst().alias();
            from(subquery.getFrom());
            List<String> others = sources.stream().skip(1).map(Source::alias).toList();
            if (others.contains(shown)) {
                throw new NotRepresentable("A source in EXISTS named " + shown + ", as the query's own source is, "
                        + "can only be shown in SQL view.");
            }
            List<SqlNode> criteria = new ArrayList<>();
            for (SqlNode condition : subquery.getWhere() == null ? List.<SqlNode>of() : conjuncts(subquery.getWhere())) {
                if (condition.getKind() == SqlKind.EQUALS
                        && ((SqlCall) condition).operand(0) instanceof SqlIdentifier a && a.names.size() == 2
                        && ((SqlCall) condition).operand(1) instanceof SqlIdentifier b && b.names.size() == 2
                        && (a.names.getFirst().equals(shown) ? others.contains(b.names.getFirst())
                            : b.names.getFirst().equals(shown) && others.contains(a.names.getFirst()))) {
                    addJoin(a, b, JoinType.INNER);
                } else {
                    criteria.add(condition);
                }
            }
            SqlNode result = criteria.isEmpty() ? null : criteria.getFirst();
            for (SqlNode condition : criteria.subList(Math.min(1, criteria.size()), criteria.size())) {
                result = SqlStdOperatorTable.AND.createCall(SqlParserPos.ZERO, result, condition);
            }
            return result;
        }

        // ---------------------------------------------------------------- FROM

        private void from(SqlNode node) {
            switch (node) {
                case SqlJoin join -> join(join);
                case SqlIdentifier id -> sources.add(new Source(id.names.getLast(), id.names));
                case SqlBasicCall as when as.getKind() == SqlKind.AS && as.operand(0) instanceof SqlIdentifier table ->
                        sources.add(new Source(((SqlIdentifier) as.operand(1)).getSimple(), table.names));
                default -> throw new NotRepresentable("Subqueries in FROM can only be shown in SQL view.");
            }
        }

        private void join(SqlJoin join) {
            from(join.getLeft());
            if (join.getRight() instanceof SqlJoin) {
                throw new NotRepresentable("Nested joins on the right can only be shown in SQL view.");
            }
            from(join.getRight());
            String right = sources.getLast().alias();
            JoinType type = join.getJoinType();
            if (type == JoinType.CROSS || type == JoinType.COMMA) {
                return;
            }
            if (join.isNatural() || join.getConditionType() != JoinConditionType.ON
                    || !(type == JoinType.INNER || type == JoinType.LEFT || type == JoinType.RIGHT)) {
                throw new NotRepresentable("Query Studio can't represent the join expression " + text(join) + " in Design view.");
            }
            for (SqlNode equality : conjuncts(join.getCondition())) {
                if (equality.getKind() != SqlKind.EQUALS
                        || !(((SqlCall) equality).operand(0) instanceof SqlIdentifier a && a.names.size() == 2)
                        || !(((SqlCall) equality).operand(1) instanceof SqlIdentifier b && b.names.size() == 2)) {
                    throw new NotRepresentable("Query Studio can't represent the join expression "
                            + text(join.getCondition()) + " in Design view.");
                }
                JoinType lineType = type == JoinType.INNER ? JoinType.INNER
                        // The joined (right) source is null-supplying for LEFT, preserved for RIGHT.
                        : (type == JoinType.LEFT) == !a.names.getFirst().equals(right) ? JoinType.LEFT : JoinType.RIGHT;
                addJoin(a, b, lineType);
            }
        }

        private void addJoin(SqlIdentifier a, SqlIdentifier b, JoinType type) {
            requireField(a);
            requireField(b);
            joins.add(new JoinLine(a.names.getFirst(), a.names.getLast(), b.names.getFirst(), b.names.getLast(), type));
        }

        // ---------------------------------------------------------------- SELECT

        private void selectItem(SqlNode item) {
            if (item instanceof SqlIdentifier star && star.isStar()) {
                if (sources.isEmpty()) {
                    throw new NotRepresentable("SELECT * without a FROM clause can only be shown in SQL view.");
                }
                if (totals) {
                    throw new NotRepresentable("Selecting all fields in a totals query is only possible in SQL view.");
                }
                if (star.names.size() == 2) {
                    columns.add(GridColumn.allFields(star.names.getFirst()));
                    values.add(text(star));
                    return;
                }
                if (star.names.size() > 2) {
                    throw new NotRepresentable("Use a table alias to show " + text(star) + " in Design view, or use SQL view.");
                }
                // A bare * is every field of every source, in FROM order: a Table.* column for each.
                for (Source source : sources) {
                    columns.add(GridColumn.allFields(source.alias()));
                    values.add(text(SqlIdentifier.star(List.of(source.alias(), ""), SqlParserPos.ZERO,
                            List.of(SqlParserPos.ZERO, SqlParserPos.ZERO))));
                }
                return;
            }
            SqlNode expression = item;
            String name = null;
            if (item.getKind() == SqlKind.AS) {
                expression = ((SqlCall) item).operand(0);
                name = ((SqlIdentifier) ((SqlCall) item).operand(1)).getSimple();
            }
            expression = qualify(expression);
            GridColumn column = column(expression, name);
            columns.add(column);
            values.add(text(expression));
        }

        /** The grid column showing {@code expression}, named {@code name} (null for the default). */
        private GridColumn column(SqlNode expression, String name) {
            if (expression instanceof SqlIdentifier id && id.names.size() == 2) {
                GridColumn c = GridColumn.field(id.names.get(0), id.names.get(1));
                return name == null || name.equals(id.names.get(1)) ? c : c.alias(name);
            }
            SqlAggFunction aggregate = aggregateOfField(expression);
            if (aggregate != null) {
                SqlIdentifier field = (SqlIdentifier) ((SqlCall) expression).operand(0);
                Total.Aggregate total = (Total.Aggregate) Total.aggregate(aggregate);
                GridColumn c = GridColumn.field(field.names.get(0), field.names.get(1)).total(total);
                return name == null || name.equals(total.accessName() + "Of" + field.names.get(1)) ? c : c.alias(name);
            }
            // ExprN numbers the expressions output without a name of their own, as DesignToSql does.
            GridColumn c = GridColumn.expression(CellSql.text(expression));
            if (name == null || name.equals("Expr" + (expressionNames + 1))) {
                expressionNames++;
            } else {
                c = c.alias(name);
            }
            return totals && containsAggregate(expression) ? c.total(Total.EXPRESSION) : c;
        }

        /** Calcite represents a wildcard with an empty last name. The grid reserves "*" for all fields. */
        private static void requireField(SqlIdentifier id) {
            if (id.isStar() || id.names.getLast().equals("*")) {
                throw new NotRepresentable("Using " + text(id) + " as an individual field requires SQL view.");
            }
        }

        private SqlNode qualify(SqlNode node) {
            if (node instanceof SqlIdentifier id) {
                requireField(id);
            }
            if (sources.isEmpty()) {
                return node; // without FROM there is no source to name: names stay as written
            }
            if (node instanceof SqlIdentifier id && id.isSimple() && id.isComponentQuoted(0)) {
                return new SqlIdentifier(List.of(onlySource(), id.getSimple()), SqlParserPos.ZERO);
            }
            // A subquery has sources of its own; its names are left as written.
            if (node instanceof SqlCall call && !node.getKind().belongsTo(SqlKind.QUERY)) {
                List<SqlNode> operands = call.getOperandList();
                for (int i = 0; i < operands.size(); i++) {
                    // COUNT(*) counts rows; its * belongs to no source.
                    if (operands.get(i) != null && !(operands.get(i) instanceof SqlIdentifier id && id.isStar())) {
                        call.setOperand(i, qualify(operands.get(i)));
                    }
                }
            }
            return node;
        }

        private String onlySource() {
            if (sources.size() != 1) {
                throw new NotRepresentable("Qualify every field with its table name to show this query in Design view.");
            }
            return sources.getFirst().alias();
        }

        private static SqlAggFunction aggregateOfField(SqlNode node) {
            if (node instanceof SqlBasicCall call && call.operandCount() == 1 && call.getFunctionQuantifier() == null
                    && call.operand(0) instanceof SqlIdentifier field && field.names.size() == 2 && !field.isStar()) {
                return AGGREGATES.get(call.getOperator().getName().toUpperCase(Locale.ROOT));
            }
            return null;
        }

        private static boolean containsAggregate(SqlNode node) {
            boolean[] found = {false};
            node.accept(new SqlBasicVisitor<Void>() {
                @Override
                public Void visit(SqlCall call) {
                    if (AGGREGATES.containsKey(call.getOperator().getName().toUpperCase(Locale.ROOT))) {
                        found[0] = true;
                    }
                    return super.visit(call);
                }
            });
            return found[0];
        }

        private static void rejectWindows(SqlNodeList list) {
            list.accept(new SqlBasicVisitor<Void>() {
                @Override
                public Void visit(SqlCall call) {
                    if (call.getKind() == SqlKind.OVER) {
                        throw new NotRepresentable("Window functions can only be shown in SQL view.");
                    }
                    return super.visit(call);
                }
            });
        }

        // ---------------------------------------------------------------- criteria

        /** OR of ANDs: each disjunct is a criteria row, each conjunct a predicate. */
        private static List<List<SqlNode>> rows(SqlNode condition) {
            List<List<SqlNode>> rows = new ArrayList<>();
            if (condition != null) {
                for (SqlNode row : rowDisjuncts(condition)) {
                    rows.add(conjuncts(row));
                }
            }
            return rows;
        }

        /**
         * The rows of an OR. The designer chains rows to the left ({@code (r1 OR r2) OR r3}, written
         * without brackets), so a bracketed OR on the right is one row holding a cell with OR, when
         * its conditions share one target; otherwise its disjuncts are rows too.
         */
        private static List<SqlNode> rowDisjuncts(SqlNode node) {
            List<SqlNode> out = new ArrayList<>();
            if (node.getKind() != SqlKind.OR) {
                out.add(node);
                return out;
            }
            List<SqlNode> operands = ((SqlCall) node).getOperandList();
            out.addAll(rowDisjuncts(operands.getFirst()));
            for (SqlNode right : operands.subList(1, operands.size())) {
                if (right.getKind() == SqlKind.OR && !oneTarget(right)) {
                    out.addAll(disjuncts(right));
                } else {
                    out.add(right);
                }
            }
            return out;
        }

        private static boolean oneTarget(SqlNode or) {
            try {
                criterion(or);
                return true;
            } catch (NotRepresentable e) {
                return false;
            }
        }

        private void criteria(List<List<SqlNode>> rows, boolean where) {
            for (int r = 0; r < rows.size(); r++) {
                int last = -1;
                boolean lastHasOr = false;
                for (SqlNode predicate : rows.get(r)) {
                    Criterion c = criterion(qualify(predicate));
                    // Cells on one column in a row are joined with AND; a cell with OR would then mean
                    // something else, so it keeps a column of its own.
                    int index = place(c.target(), where, r, last, !c.hasOr() && !lastHasOr);
                    TreeMap<Integer, String> rowsOfColumn = cells.computeIfAbsent(index, k -> new TreeMap<>());
                    rowsOfColumn.merge(r, c.cell(), (a, b) -> a + " AND " + b);
                    last = index;
                    lastHasOr = c.hasOr();
                }
            }
        }

        /** The column a predicate's target belongs to: an existing one to the right, else a new hidden one. */
        private int place(SqlNode target, boolean where, int row, int last, boolean joinLast) {
            String value = text(target);
            for (int i = Math.max(last, 0); i < columns.size(); i++) {
                GridColumn c = columns.get(i);
                boolean free = !cells.containsKey(i) || !cells.get(i).containsKey(row) || (i == last && joinLast);
                boolean kind = !totals || (where == c.total() instanceof Total.Where);
                if (free && kind && values.get(i).equals(value) && !c.allFields() && !pivoting(c)) {
                    return i;
                }
            }
            return addHidden(target, hiddenTotal(target, where));
        }

        /** The Total row of a hidden column for {@code target}: Where, its aggregate, Expression or Group By. */
        private Total hiddenTotal(SqlNode target, boolean where) {
            return !totals ? Total.GROUP_BY
                    : where ? Total.WHERE
                    : aggregateOfField(target) != null ? Total.aggregate(aggregateOfField(target))
                    : containsAggregate(target) ? Total.EXPRESSION : Total.GROUP_BY;
        }

        /**
         * GROUP BY items become hidden Group By columns where the grid would not write them in the same
         * order: the grid groups by each Group By column's first copy, left to right, so each item's
         * first column must come before the next item's. Working from the last item, an item that is
         * missing or comes too late gets a hidden copy just before the next item's column (last if
         * there is none). Nothing has criteria or a sort yet, so inserting a column moves nothing else.
         */
        private void groupBy(SqlNodeList group) {
            List<SqlNode> items = group.stream().map(this::qualify).toList();
            int limit = columns.size();
            for (SqlNode item : items.reversed()) {
                int first = groupColumn(item);
                if (first >= 0 && first < limit) {
                    limit = first;
                    continue;
                }
                columns.add(limit, hidden(item, Total.GROUP_BY));
                values.add(limit, text(item));
            }
        }

        private int groupColumn(SqlNode item) {
            return indexOf(text(item), c -> !(c.total() instanceof Total.Aggregate) && !pivoting(c));
        }

        private int addHidden(SqlNode target, Total total) {
            columns.add(hidden(target, total));
            values.add(text(target));
            return columns.size() - 1;
        }

        private static GridColumn hidden(SqlNode target, Total total) {
            GridColumn c;
            if (target instanceof SqlIdentifier id && id.names.size() == 2) {
                c = GridColumn.field(id.names.get(0), id.names.get(1));
            } else if (aggregateOfField(target) != null) {
                SqlIdentifier field = (SqlIdentifier) ((SqlCall) target).operand(0);
                c = GridColumn.field(field.names.get(0), field.names.get(1));
            } else {
                c = GridColumn.expression(CellSql.text(target));
            }
            return c.total(total).show(false);
        }

        /** @param hasOr the cell joins conditions with OR at its top level */
        private record Criterion(SqlNode target, String cell, boolean hasOr) {

            Criterion(SqlNode target, String cell) {
                this(target, cell, false);
            }
        }

        /**
         * A predicate as its target and the criteria cell for it, with the target left out. A bracketed
         * OR of conditions on one target is one cell, as Access shows it ({@code < 0 OR > 100}); its
         * disjuncts may be ANDs, which bind tighter in the cell as in SQL. An OR inside an AND cannot be
         * written in a cell, which has no brackets.
         */
        private static Criterion criterion(SqlNode predicate) {
            if (predicate.getKind() == SqlKind.OR || predicate.getKind() == SqlKind.AND) {
                boolean or = predicate.getKind() == SqlKind.OR;
                SqlNode target = null;
                List<String> parts = new ArrayList<>();
                for (SqlNode part : or ? disjuncts(predicate) : conjuncts(predicate)) {
                    if (!or && part.getKind() == SqlKind.OR) {
                        throw new NotRepresentable("The criteria " + text(predicate) + " cannot be shown in Design view.");
                    }
                    Criterion c = criterion(part);
                    if (target != null && !text(target).equals(text(c.target()))) {
                        throw new NotRepresentable("The criteria " + text(predicate) + " cannot be shown in Design view.");
                    }
                    target = c.target();
                    parts.add(c.cell());
                }
                return new Criterion(target, String.join(or ? " OR " : " AND ", parts), or);
            }
            if (!(predicate instanceof SqlCall call)) {
                throw new NotRepresentable("The criteria " + text(predicate) + " cannot be shown in Design view.");
            }
            SqlNode target = call.operandCount() > 0 ? call.operand(0) : null;
            if (target == null || target instanceof org.apache.calcite.sql.SqlLiteral
                    || target instanceof SqlIdentifier id && id.isStar()) {
                throw new NotRepresentable("The criteria " + text(predicate) + " cannot be shown in Design view.");
            }
            String cell = switch (call.getKind()) {
                case EQUALS -> CellSql.text(call.operand(1));
                case NOT_EQUALS, LESS_THAN, LESS_THAN_OR_EQUAL, GREATER_THAN, GREATER_THAN_OR_EQUAL ->
                        call.getOperator().getName() + " " + CellSql.text(call.operand(1));
                case IN, NOT_IN -> {
                    if (!(call.operand(1) instanceof SqlNodeList list)) {
                        throw new NotRepresentable("An IN or NOT IN subquery can only be shown in SQL view.");
                    }
                    yield (call.getKind() == SqlKind.NOT_IN ? "NOT IN (" : "IN (")
                            + String.join(", ", list.stream().map(CellSql::text).toList()) + ")";
                }
                case BETWEEN -> {
                    var between = (SqlBetweenOperator) call.getOperator();
                    yield (between.isNegated() ? "NOT BETWEEN " : "BETWEEN ")
                            + (between.flag == SqlBetweenOperator.Flag.SYMMETRIC ? "SYMMETRIC " : "")
                            + CellSql.text(call.operand(1)) + " AND " + CellSql.text(call.operand(2));
                }
                case LIKE -> (((SqlLikeOperator) call.getOperator()).isNegated() ? "NOT LIKE " : "LIKE ")
                        + CellSql.text(call.operand(1))
                        + (call.operandCount() == 3 ? " ESCAPE " + CellSql.text(call.operand(2)) : "");
                case IS_NULL -> "IS NULL";
                case IS_NOT_NULL -> "IS NOT NULL";
                default -> throw new NotRepresentable("The criteria " + text(predicate) + " cannot be shown in Design view.");
            };
            return new Criterion(target, cell);
        }

        // ---------------------------------------------------------------- ORDER BY

        private void sorts(SqlNodeList orderList) {
            int last = -1;
            List<Integer> placed = new ArrayList<>();
            List<Direction> directions = new ArrayList<>();
            List<SqlNode> keys = new ArrayList<>();
            /** The column a key names by its output name, as standard SQL resolves an ORDER BY name first; -1 for none. */
            List<Integer> named = new ArrayList<>();
            boolean inOrder = true;
            for (SqlNode item : orderList) {
                Direction direction = Direction.ASCENDING;
                SqlNode key = item;
                if (item.getKind() == SqlKind.DESCENDING) {
                    direction = Direction.DESCENDING;
                    key = ((SqlCall) item).operand(0);
                }
                if (key.getKind() == SqlKind.NULLS_FIRST || key.getKind() == SqlKind.NULLS_LAST) {
                    throw new NotRepresentable("NULLS FIRST and NULLS LAST can only be shown in SQL view.");
                }
                int index = key instanceof SqlIdentifier id && id.isSimple() ? indexOfName(id.getSimple()) : -1;
                named.add(index);
                if (index < 0) {
                    key = qualify(key);
                    index = indexOf(text(key), c -> !pivoting(c));
                }
                if (index <= last) {
                    inOrder = false;
                }
                last = Math.max(last, index);
                placed.add(index);
                directions.add(direction);
                keys.add(key);
            }
            for (int k = 0; k < keys.size(); k++) {
                int index = inOrder ? placed.get(k) : -1;
                if (index < 0 && named.get(k) >= 0) {
                    GridColumn n = columns.get(named.get(k));
                    columns.add(new GridColumn(n.table(), n.field(), n.expression(), null, n.total(), null, false, List.of()));
                    values.add(values.get(named.get(k)));
                    index = columns.size() - 1;
                } else if (index < 0) {
                    index = addHidden(keys.get(k), hiddenTotal(keys.get(k), false));
                }
                columns.set(index, columns.get(index).sort(directions.get(k)));
            }
        }

        /**
         * A crosstab's Column Heading or Value column: it makes the crosstab's columns, so a GROUP BY item, a sort or a
         * criterion on the same expression belongs to a column of its own.
         */
        private static boolean pivoting(GridColumn c) {
            return c.crosstab() == Crosstab.COLUMN_HEADING || c.crosstab() == Crosstab.VALUE;
        }

        private int indexOf(String value, java.util.function.Predicate<GridColumn> accept) {
            for (int i = 0; i < columns.size(); i++) {
                if (values.get(i).equals(value) && accept.test(columns.get(i))) {
                    return i;
                }
            }
            return -1;
        }

        /** The output column with this name: its alias, or a shown field's own name. -1 for none. */
        private int indexOfName(String name) {
            for (int i = 0; i < columns.size(); i++) {
                GridColumn c = columns.get(i);
                String output = c.alias() != null ? c.alias() : c.expression() == null && c.show() && !c.allFields() ? c.field() : null;
                if (name.equals(output)) {
                    return i;
                }
            }
            return -1;
        }

        // ---------------------------------------------------------------- helpers

        private static List<SqlNode> conjuncts(SqlNode node) {
            return flatten(node, SqlKind.AND);
        }

        private static List<SqlNode> disjuncts(SqlNode node) {
            return flatten(node, SqlKind.OR);
        }

        private static List<SqlNode> flatten(SqlNode node, SqlKind kind) {
            List<SqlNode> out = new ArrayList<>();
            if (node.getKind() == kind) {
                for (SqlNode operand : ((SqlCall) node).getOperandList()) {
                    out.addAll(flatten(operand, kind));
                }
            } else {
                out.add(node);
            }
            return out;
        }

        private static String text(SqlNode node) {
            return node.toSqlString(c -> c.withDialect(CalciteSqlDialect.DEFAULT)).getSql()
                    .replaceAll("\\s+", " ");
        }
    }
}
