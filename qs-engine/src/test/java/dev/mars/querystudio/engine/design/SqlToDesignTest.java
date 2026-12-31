package dev.mars.querystudio.engine.design;

import org.apache.calcite.rel.RelFieldCollation.Direction;
import org.apache.calcite.sql.JoinType;
import org.apache.calcite.sql.fun.SqlStdOperatorTable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.sql.DriverManager;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Edited SQL becomes a design view again when the designer can show it (as Access rebuilds Design
 * view from SQL), and stays SQL-only when it cannot.
 */
class SqlToDesignTest {

    static final Source CUSTOMERS = Source.of("Customers");
    static final Source ORDERS = Source.of("Orders");
    static final Source ITEMS = Source.of("OrderItems");
    static final JoinLine CUSTOMER_ORDERS = new JoinLine("Customers", "customer_id", "Orders", "customer_id", JoinType.INNER);

    static GridColumn field(String table, String field) {
        return GridColumn.field(table, field);
    }

    static DesignView design(String sql) {
        SqlToDesign.Result result = SqlToDesign.toDesign(sql);
        assertThat(result).as("expected a representable query: %s", result).isInstanceOf(SqlToDesign.Representable.class);
        return ((SqlToDesign.Representable) result).design();
    }

    static Stream<DesignView> designs() {
        return Stream.of(
                DesignView.of(List.of(), List.of(), List.of(GridColumn.expression("1 + 1").alias("mycol"), GridColumn.expression("'test'"))),
                DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), List.of(
                        field("Customers", "name").alias("customer"),
                        field("Customers", "city"),
                        field("Orders", "order_date").sort(Direction.DESCENDING),
                        field("Orders", "total").criteria(">= 100"),
                        field("Orders", "status").criteria("'Completed'"))),
                DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), List.of(
                        field("Customers", "country"),
                        field("Orders", "order_id").alias("orders").total(Total.aggregate(SqlStdOperatorTable.COUNT)),
                        field("Orders", "total").alias("revenue").total(Total.aggregate(SqlStdOperatorTable.SUM))
                                .sort(Direction.DESCENDING))).withTotals(true),
                DesignView.of(List.of(CUSTOMERS, ORDERS),
                        List.of(new JoinLine("Customers", "customer_id", "Orders", "customer_id", JoinType.LEFT)), List.of(
                                field("Customers", "name"),
                                field("Customers", "country"),
                                field("Orders", "order_id").show(false).criteria("IS NULL"))),
                DesignView.of(List.of(CUSTOMERS), List.of(), List.of(
                        field("Customers", "name"),
                        field("Customers", "country").criteria("'USA'", "'UK'"),
                        field("Customers", "city").criteria("'Seattle'"))),
                DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), List.of(
                        field("Customers", "country").criteria("<> 'Italy'"),
                        field("Orders", "total").total(Total.aggregate(SqlStdOperatorTable.SUM)).criteria("> 400")))
                        .withTotals(true),
                DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), List.of(
                        field("Customers", "country"),
                        field("Orders", "total").total(Total.aggregate(SqlStdOperatorTable.SUM)),
                        field("Orders", "status").total(Total.WHERE).show(false).criteria("'Completed'")))
                        .withTotals(true),
                DesignView.of(List.of(ORDERS), List.of(), List.of(
                        GridColumn.expression("\"Orders\".\"total\" * 2").alias("Doubled"),
                        GridColumn.expression("\"Orders\".\"total\" + 1"))),
                DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), List.of(
                        GridColumn.expression("UPPER(\"Customers\".\"name\") || ' (' || CHAR_LENGTH(\"Customers\".\"city\") || ')'")
                                .alias("Label"),
                        GridColumn.expression("\"Orders\".\"order_date\" > DATE '2026-11-01'").alias("Late"))),
                DesignView.of(List.of(CUSTOMERS), List.of(), List.of(field("Customers", "country")))
                        .withUniqueValues(true),
                DesignView.of(List.of(ORDERS), List.of(), List.of(GridColumn.allFields("Orders"))),
                DesignView.of(List.of(CUSTOMERS, ORDERS, ITEMS), List.of(
                        new JoinLine("Customers", "customer_id", "Orders", "customer_id", JoinType.LEFT),
                        new JoinLine("Orders", "order_id", "OrderItems", "order_id", JoinType.LEFT)), List.of(
                        field("Customers", "name"),
                        field("OrderItems", "quantity").criteria("BETWEEN 1 AND 5", "IS NULL"),
                        field("Orders", "status").criteria("IN ('Completed', 'Shipped')"),
                        field("Customers", "name").show(false).criteria("LIKE 'A%'"))),
                DesignView.of(List.of(ORDERS), List.of(), List.of(
                        field("Orders", "order_id"),
                        field("Orders", "total").sort(Direction.DESCENDING))).withTopValues(5),
                DesignView.of(List.of(ORDERS), List.of(), List.of(field("Orders", "order_id"))).withTopValues(2),
                // Top Values as a percentage (G30), with a sort and without one, and a fraction of a percent.
                DesignView.of(List.of(ORDERS), List.of(), List.of(field("Orders", "order_id"),
                        field("Orders", "total").sort(Direction.DESCENDING))).withTopPercent(new java.math.BigDecimal("25")),
                DesignView.of(List.of(ORDERS), List.of(), List.of(field("Orders", "order_id"))).withTopPercent(new java.math.BigDecimal("12.5")),
                DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), List.of(
                        field("Customers", "country").criteria("'USA'", "'UK'"),
                        field("Orders", "total").total(Total.aggregate(SqlStdOperatorTable.SUM)).criteria("> 100"),
                        field("Orders", "status").total(Total.WHERE).show(false).criteria("'Completed'", "'Shipped'")))
                        .withTotals(true),
                DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), List.of(
                        field("Customers", "country").criteria("", "'UK'"),
                        field("Orders", "total").total(Total.aggregate(SqlStdOperatorTable.SUM)),
                        field("Orders", "status").total(Total.WHERE).show(false).criteria("'Completed'")))
                        .withTotals(true),
                DesignView.of(List.of(ORDERS), List.of(), List.of(
                        field("Orders", "order_id"),
                        field("Orders", "order_date").criteria(">= DATE '2026-11-01'"),
                        field("Orders", "total").criteria("> 100 AND < 300"))),
                // Found by DesignRoundTripProperties: a cell with OR is one bracketed condition in the row.
                DesignView.of(List.of(ORDERS), List.of(), List.of(
                        field("Orders", "order_id").criteria("< 0 OR > 7.25"),
                        field("Orders", "total").criteria("> 1 AND < 5 OR > 10", "'x' OR 'y'"))),
                // ...and stays its own cell beside another cell on the same field in that row.
                DesignView.of(List.of(ORDERS), List.of(), List.of(
                        field("Orders", "order_id").criteria("< 0 OR > 5"),
                        field("Orders", "order_id").show(false).criteria("<> 3"),
                        field("Orders", "total").criteria("> 1"),
                        field("Orders", "total").show(false).criteria("< 2 OR > 9"))),
                // Found by DesignRoundTripProperties: a hidden Group By column keeps its place in GROUP BY.
                DesignView.of(List.of(CUSTOMERS), List.of(), List.of(
                        field("Customers", "name").show(false),
                        field("Customers", "customer_id"),
                        field("Customers", "city").show(false),
                        field("Customers", "country"))).withTotals(true),
                // Found by DesignRoundTripProperties: two cells on one field in a row read back as one cell.
                DesignView.of(List.of(CUSTOMERS), List.of(), List.of(
                        field("Customers", "name").criteria("'A'"),
                        field("Customers", "customer_id").criteria("> 0"),
                        field("Customers", "customer_id").criteria("> 0"))),
                // Found by DesignRoundTripProperties: a GROUP BY item that is not output goes where its
                // grid column was, so ORDER BY keeps its order too.
                DesignView.of(List.of(CUSTOMERS), List.of(), List.of(
                        field("Customers", "customer_id").total(Total.aggregate(SqlStdOperatorTable.COUNT))
                                .sort(Direction.ASCENDING),
                        field("Customers", "city").show(false).sort(Direction.ASCENDING))).withTotals(true),
                // Found by DesignRoundTripProperties: COUNT(*) is not a field of any one source.
                DesignView.of(List.of(CUSTOMERS), List.of(), List.of(
                        GridColumn.expression("COUNT(*)").total(Total.EXPRESSION))).withTotals(true),
                DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), List.of(
                        field("Customers", "country"),
                        GridColumn.expression("COUNT(*)").total(Total.EXPRESSION).criteria("> 1"))).withTotals(true),
                // Found by DesignRoundTripProperties: ExprN counts only the expressions output unnamed.
                DesignView.of(List.of(CUSTOMERS), List.of(), List.of(
                        GridColumn.expression("CHAR_LENGTH(\"Customers\".\"city\")").show(false).criteria("> 1"),
                        GridColumn.expression("\"Customers\".\"customer_id\" * 2").alias("Doubled"),
                        GridColumn.expression("UPPER(\"Customers\".\"name\")"))),
                // A renamed source (its Alias property, V24), named by a criterion and an expression.
                DesignView.of(List.of(new Source("Buyers", List.of("Customers")), ORDERS),
                        List.of(new JoinLine("Buyers", "customer_id", "Orders", "customer_id", JoinType.INNER)), List.of(
                        field("Buyers", "name").criteria("<> \"Buyers\".\"city\""),
                        GridColumn.expression("UPPER(\"Buyers\".\"name\")"))),
                // Unique Records (G36): one source shown, the others in EXISTS, with OR rows, a third source
                // and a sort.
                DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), List.of(
                        field("Customers", "country").sort(Direction.ASCENDING),
                        field("Orders", "total").show(false).criteria("> 100", "< 10"),
                        field("Customers", "city").show(false).criteria("'Paris'"))).withUniqueRecords(true),
                DesignView.of(List.of(CUSTOMERS, ORDERS, ITEMS), List.of(CUSTOMER_ORDERS,
                        new JoinLine("Orders", "order_id", "OrderItems", "order_id", JoinType.LEFT)), List.of(
                        GridColumn.allFields("Customers"),
                        field("OrderItems", "quantity").show(false).criteria("IS NULL"))).withUniqueRecords(true),
                // Crosstabs (G35): a row per country and a column per status; with a row total, a second row
                // heading, numbers as headings, Count, criteria on each kind of column and a column grouped but not shown.
                DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), List.of(
                        field("Customers", "country").crosstab(Crosstab.ROW_HEADING).sort(Direction.ASCENDING),
                        field("Orders", "status").crosstab(Crosstab.COLUMN_HEADING),
                        field("Orders", "total").total(Total.aggregate(SqlStdOperatorTable.SUM)).crosstab(Crosstab.VALUE)))
                        .withCrosstab(true).withColumnHeadings(List.of("'Completed'", "'Shipped'", "'It''s'")),
                DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), List.of(
                        field("Customers", "country").crosstab(Crosstab.ROW_HEADING).criteria("<> 'Italy'"),
                        field("Orders", "total").total(Total.aggregate(SqlStdOperatorTable.SUM)).alias("Total")
                                .crosstab(Crosstab.ROW_HEADING).sort(Direction.DESCENDING),
                        field("Customers", "city"),
                        field("Orders", "customer_id").crosstab(Crosstab.COLUMN_HEADING).criteria("< 5"),
                        field("Orders", "order_id").total(Total.aggregate(SqlStdOperatorTable.COUNT)).crosstab(Crosstab.VALUE),
                        field("Orders", "status").total(Total.WHERE).criteria("'Completed'")))
                        .withCrosstab(true).withColumnHeadings(List.of("1", "2", "-3", "4.5")),
                // Found by DesignRoundTripProperties: a crosstab whose only row heading is a total has no GROUP BY.
                DesignView.of(List.of(ORDERS), List.of(), List.of(
                        GridColumn.expression("SUM(\"Orders\".\"total\") * 2").total(Total.EXPRESSION).crosstab(Crosstab.ROW_HEADING),
                        field("Orders", "customer_id").crosstab(Crosstab.COLUMN_HEADING).criteria("> 0"),
                        field("Orders", "order_id").total(Total.aggregate(SqlStdOperatorTable.MIN)).crosstab(Crosstab.VALUE)))
                        .withCrosstab(true).withColumnHeadings(List.of("1")),
                // Found by DesignRoundTripProperties: the Column Heading's field is a Row Heading too, so it is grouped.
                DesignView.of(List.of(ORDERS), List.of(), List.of(
                        field("Orders", "order_id").alias("A4").crosstab(Crosstab.ROW_HEADING).sort(Direction.ASCENDING),
                        field("Orders", "order_id").crosstab(Crosstab.COLUMN_HEADING),
                        field("Orders", "order_date").total(Total.aggregate(SqlStdOperatorTable.COUNT)).crosstab(Crosstab.VALUE)))
                        .withCrosstab(true).withColumnHeadings(List.of("1", "-3")),

                // groups first.
                DesignView.of(List.of(CUSTOMERS, new Source("Customers_1", List.of("Customers"))), List.of(), List.of(
                        field("Customers_1", "customer_id").show(false),
                        field("Customers", "customer_id"),
                        field("Customers_1", "customer_id"))).withTotals(true));
    }

    @Test
    void sortingOnAnAggregateOutOfGridOrderKeepsTheAggregate() {
        DesignView d = design("""
                SELECT "Customers"."city", COUNT("Customers"."customer_id") FROM "Customers"
                GROUP BY "Customers"."city"
                ORDER BY COUNT("Customers"."customer_id"), "Customers"."city\"""");
        String sql = DesignToSql.toSql(d);
        assertThat(sql).contains("GROUP BY \"Customers\".\"city\"\n")
                .endsWith("ORDER BY COUNT(\"Customers\".\"customer_id\"), \"Customers\".\"city\"");
    }

    @Test
    void aSelectWithoutFromIsAGridWithNoSources() {
        DesignView d = design("SELECT \"test\" AS \"mycol\", 1 + 1");
        assertThat(d.sources()).isEmpty();
        assertThat(d.joins()).isEmpty();
        assertThat(d.columns()).extracting(GridColumn::expression).containsExactly("\"test\"", "1 + 1");
        assertThat(d.columns()).extracting(GridColumn::alias).containsExactly("mycol", null);
        assertThat(sqlOnly("SELECT *")).isEqualTo("SELECT * without a FROM clause can only be shown in SQL view.");
    }

    @ParameterizedTest
    @MethodSource("designs")
    void designSqlRoundTripsThroughTheDesignView(DesignView original) {
        String sql = DesignToSql.toSql(original);
        assertThat(DesignToSql.toSql(design(sql))).isEqualTo(sql);
    }

    @Test
    void handWrittenSqlGetsHiddenColumnsForItsCriteriaAndSorts_asAccessShowsThem() {
        DesignView d = design("""
                SELECT "Customers"."name" FROM "Customers"
                WHERE "Customers"."country" = 'UK' ORDER BY "Customers"."city\"""");
        assertThat(d.sources()).containsExactly(CUSTOMERS);
        assertThat(d.columns()).containsExactly(
                field("Customers", "name"),
                field("Customers", "country").show(false).criteria("'UK'"),
                field("Customers", "city").show(false).sort(Direction.ASCENDING));
    }

    @Test
    void criteriaBecomeCellTextWithTheirColumnLeftOut() {
        DesignView d = design("""
                SELECT "Orders"."order_id" FROM "Orders"
                WHERE "Orders"."total" > 100 AND "Orders"."total" < 300 AND "Orders"."status" IN ('A', 'B')
                AND "Orders"."order_date" >= DATE '2026-11-01' AND "Orders"."status" IS NOT NULL""");
        assertThat(d.columns()).extracting(GridColumn::field, c -> c.criteria())
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("order_id", List.of()),
                        org.assertj.core.groups.Tuple.tuple("total", List.of("> 100 AND < 300")),
                        org.assertj.core.groups.Tuple.tuple("status", List.of("IN ('A', 'B')")),
                        org.assertj.core.groups.Tuple.tuple("order_date", List.of(">= DATE '2026-11-01'")),
                        org.assertj.core.groups.Tuple.tuple("status", List.of("IS NOT NULL")));
    }

    @Test
    void predicatesKeepTheirOrder_soTheDesignWritesBackTheSameWhereClause() {
        String sql = """
                SELECT "Orders"."order_id"
                FROM "Orders"
                WHERE "Orders"."status" IN ('A', 'B') AND "Orders"."order_date" >= DATE '2026-11-01' AND "Orders"."status" IS NOT NULL""";
        assertThat(DesignToSql.toSql(design(sql))).isEqualTo(sql);
    }

    @Test
    void anUnqualifiedFieldBelongsToTheOnlySource() {
        DesignView d = design("SELECT \"name\" FROM \"Customers\"");
        assertThat(d.columns()).containsExactly(field("Customers", "name"));
    }

    @Test
    void aSecondCopyOfATableKeepsItsAlias() {
        DesignView d = design("""
                SELECT "Customers"."name", "Customers_1"."name" AS "other"
                FROM "Customers" INNER JOIN "Customers" AS "Customers_1" ON "Customers"."city" = "Customers_1"."city\"""");
        assertThat(d.sources()).containsExactly(CUSTOMERS, new Source("Customers_1", List.of("Customers")));
    }

    @Test
    void whereAndHavingRowsAreLaidOutIndependently_asAccessDoes() {
        DesignView d = design("""
                SELECT "Customers"."country", SUM("Orders"."total")
                FROM "Customers" INNER JOIN "Orders" ON "Customers"."customer_id" = "Orders"."customer_id"
                WHERE "Orders"."status" = 'Completed' OR "Orders"."status" = 'Shipped'
                GROUP BY "Customers"."country"
                HAVING "Customers"."country" = 'UK'""");
        assertThat(d.columns()).containsExactly(
                field("Customers", "country").criteria("'UK'"),
                field("Orders", "total").total(Total.aggregate(SqlStdOperatorTable.SUM)),
                field("Orders", "status").total(Total.WHERE).show(false).criteria("'Completed'", "'Shipped'"));
    }

    // ---------------- hand-written SQL: what the designer shows, and what it leaves to SQL view ----------------

    @Test
    void sqlTheDesignerCannotShowSaysWhy() {
        assertThat(sqlOnly("SELECT \"name\" FROM \"Customers\" WHERE \"name\" = ?")).contains(":name");
        assertThat(sqlOnly("VALUES (1)")).isEqualTo("Only SELECT queries can be shown in Design view.");
        assertThat(sqlOnly("SELECT \"name\" FROM \"Customers\" ORDER BY \"name\" FETCH NEXT 0 ROWS ONLY"))
                .isEqualTo("Top Values must be a whole number of rows to show this query in Design view.");
        assertThat(sqlOnly("SELECT \"name\" FROM \"Customers\" WINDOW \"w\" AS (ORDER BY \"name\")"))
                .isEqualTo("Window functions can only be shown in SQL view.");
        assertThat(sqlOnly("SELECT \"name\" FROM \"Customers\" ORDER BY \"name\" NULLS FIRST"))
                .isEqualTo("NULLS FIRST and NULLS LAST can only be shown in SQL view.");
        assertThat(sqlOnly("SELECT * FROM Customers ORDER BY city DESC NULLS LAST")).contains("NULLS LAST");
        assertThat(sqlOnly("SELECT * FROM Customers FETCH NEXT :limit ROWS ONLY")).contains("whole number");
    }

    @Test
    void onlyTopValuesOwnQualifyIsAPercentage_andNotWithATopValuesCountAsWell() {
        String percent = "SELECT \"Customers\".\"name\" FROM \"Customers\" QUALIFY (ROW_NUMBER() OVER (ORDER BY \"Customers\".\"name\") - 1) * 100"
                + " < COUNT(*) OVER () * %s ORDER BY \"Customers\".\"name\"";
        assertThat(design(percent.formatted("10")).topPercent()).isEqualByComparingTo("10");
        for (String other : List.of("0", "101", "\"Customers\".\"customer_id\"")) {
            assertThat(sqlOnly(percent.formatted(other))).contains("QUALIFY");
        }
        assertThat(sqlOnly(percent.formatted("10").replace(" < ", " > "))).contains("QUALIFY");
        assertThat(sqlOnly(percent.formatted("10").replace("* 10", "+ 10"))).contains("QUALIFY");
        assertThat(sqlOnly(percent.formatted("10") + " FETCH NEXT 3 ROWS ONLY")).contains("QUALIFY");
        assertThat(sqlOnly("SELECT * FROM Customers QUALIFY active")).contains("QUALIFY");
        assertThat(sqlOnly("SELECT DISTINCT * FROM Customers QUALIFY 1 < COUNT(*) OVER () * 10")).contains("QUALIFY");
    }

    @Test
    void joinsTheDesignerCannotDrawStaySqlOnly() {
        String from = "SELECT \"Customers\".\"name\" FROM \"Customers\" ";
        assertThat(sqlOnly(from + "INNER JOIN (\"Orders\" INNER JOIN \"OrderItems\" ON \"Orders\".\"order_id\" = \"OrderItems\".\"order_id\") "
                + "ON \"Customers\".\"customer_id\" = \"Orders\".\"customer_id\""))
                .isEqualTo("Nested joins on the right can only be shown in SQL view.");
        for (String join : List.of("NATURAL JOIN \"Orders\"", "INNER JOIN \"Orders\" USING (\"customer_id\")",
                "FULL JOIN \"Orders\" ON \"Customers\".\"customer_id\" = \"Orders\".\"customer_id\"",
                "INNER JOIN \"Orders\" ON \"Customers\".\"customer_id\" > \"Orders\".\"customer_id\"",
                "INNER JOIN Orders ON customer_id = Orders.customer_id",
                "INNER JOIN Orders ON Customers.customer_id = customer_id",
                "INNER JOIN \"Orders\" ON \"Customers\".\"customer_id\" = 3",
                "INNER JOIN \"Orders\" ON 3 = \"Orders\".\"customer_id\"")) {
            assertThat(sqlOnly(from + join)).as(join).startsWith("Query Studio can't represent the join expression");
        }
    }

    @Test
    void sourcesWithoutAJoinAreCrossJoined_andAnOuterJoinWrittenEitherWayRoundKeepsItsPreservedSource() {
        DesignView crossed = design("SELECT \"Customers\".\"name\" FROM \"Customers\", \"Orders\"");
        assertThat(crossed.sources()).containsExactly(CUSTOMERS, ORDERS);
        assertThat(crossed.joins()).isEmpty();
        // Customers is preserved however the ON condition is written; a line is LEFT when it preserves its left source.
        for (String on : List.of("\"Customers\".\"customer_id\" = \"Orders\".\"customer_id\"", "\"Orders\".\"customer_id\" = \"Customers\".\"customer_id\"")) {
            JoinLine left = design("SELECT \"Customers\".\"name\" FROM \"Customers\" LEFT JOIN \"Orders\" ON " + on).joins().getFirst();
            assertThat(left.type() == JoinType.LEFT ? left.leftSource() : left.rightSource()).as(on).isEqualTo("Customers");
            JoinLine right = design("SELECT \"Customers\".\"name\" FROM \"Customers\" RIGHT JOIN \"Orders\" ON " + on).joins().getFirst();
            assertThat(right.type() == JoinType.LEFT ? right.leftSource() : right.rightSource()).as(on).isEqualTo("Orders");
        }
    }

    @Test
    void aFieldNeedsItsTableWhenTheQueryHasSeveralSources() {
        assertThat(sqlOnly("SELECT \"name\" FROM \"Customers\", \"Orders\""))
                .isEqualTo("Qualify every field with its table name to show this query in Design view.");
    }

    @Test
    void anOutputNameThatIsTheDefaultIsNotKeptAsAnAlias() {
        assertThat(design("SELECT \"Customers\".\"name\" AS \"name\" FROM \"Customers\"").columns().getFirst().alias()).isNull();
        assertThat(design("SELECT SUM(\"Orders\".\"total\") AS \"SumOftotal\" FROM \"Orders\"").columns().getFirst().alias()).isNull();
        assertThat(design("SELECT \"Orders\".\"total\" * 2 AS \"Expr1\" FROM \"Orders\"").columns().getFirst().alias()).isNull();
        assertThat(design("SELECT \"Orders\".\"total\" * 2 AS \"Twice\" FROM \"Orders\"").columns().getFirst().alias()).isEqualTo("Twice");
    }

    @Test
    void anAggregateTheTotalRowCannotHoldIsAnExpression() {
        for (String aggregate : List.of("COUNT(DISTINCT \"Orders\".\"customer_id\")", "SUM(\"Orders\".\"total\" + 1)",
                "COUNT(\"Orders\".*)")) {
            GridColumn c = design("SELECT " + aggregate + " FROM \"Orders\"").columns().getFirst();
            assertThat(c.total()).as(aggregate).isEqualTo(Total.EXPRESSION);
            assertThat(c.expression()).isNotNull();
        }
    }

    @Test
    void anOrOnTheRightIsRowsOfItsOwn_unlessItIsOneFieldsCell() {
        DesignView rows = design("SELECT \"Customers\".\"name\" FROM \"Customers\" WHERE \"Customers\".\"city\" = 'Paris' "
                + "OR (\"Customers\".\"country\" = 'UK' OR \"Customers\".\"name\" = 'Ann')");
        // Name's condition goes on the name column already in the grid, in the third row, as Access places it.
        assertThat(rows.columns()).extracting(GridColumn::criteria).containsExactly(
                List.of("", "", "'Ann'"), List.of("'Paris'"), List.of("", "'UK'"));
        DesignView cell = design("SELECT \"Customers\".\"name\" FROM \"Customers\" WHERE \"Customers\".\"city\" = 'Paris' "
                + "OR (\"Customers\".\"country\" = 'UK' OR \"Customers\".\"country\" = 'USA')");
        assertThat(cell.columns().get(2).criteria()).containsExactly("", "'UK' OR 'USA'");
    }

    @Test
    void criteriaACellCannotHoldStaySqlOnly() {
        String from = "SELECT \"Customers\".\"name\" FROM \"Customers\" WHERE ";
        for (String where : List.of(
                "\"Customers\".\"active\"",
                "is_active()",
                "(\"Customers\".\"city\" = 'Paris' OR \"Customers\".\"country\" = 'UK') AND \"Customers\".\"name\" = 'Ann'",
                // An OR inside an AND inside one condition: a cell has no brackets to hold it.
                "\"Customers\".\"name\" = 'Ann' AND (\"Customers\".\"customer_id\" = 1 OR \"Customers\".\"customer_id\" > 2 "
                        + "AND (\"Customers\".\"customer_id\" < 5 OR \"Customers\".\"customer_id\" = 9))",
                "1 = \"Customers\".\"customer_id\"",
                "1 = 1",
                "\"Customers\".\"customer_id\" + 1 > 2 IS TRUE",
                "EXISTS (SELECT * FROM \"Orders\" WHERE \"Orders\".\"customer_id\" = 0) AND \"Customers\".\"customer_id\" > 0")) {
            assertThat(sqlOnly(from + where)).as(where).startsWith("The criteria");
        }
    }

    @Test
    void aSortOnAnOutputNameSortsThatColumn() {
        DesignView one = design("SELECT \"Customers\".\"name\" AS \"n\" FROM \"Customers\" ORDER BY \"n\" DESC");
        assertThat(one.columns()).containsExactly(field("Customers", "name").alias("n").sort(Direction.DESCENDING));
        DesignView two = design("SELECT \"Customers\".\"name\" AS \"n\", \"Orders\".\"total\" FROM \"Customers\" "
                + "INNER JOIN \"Orders\" ON \"Customers\".\"customer_id\" = \"Orders\".\"customer_id\" ORDER BY \"n\"");
        assertThat(two.columns().getFirst()).isEqualTo(field("Customers", "name").alias("n").sort(Direction.ASCENDING));
        assertThat(two.columns()).hasSize(2);
        // A shown field's own name is its output name too; out of grid order, a named column sorts by a hidden copy.
        assertThat(design("SELECT \"Customers\".\"name\", \"Orders\".\"total\" FROM \"Customers\" INNER JOIN \"Orders\" "
                + "ON \"Customers\".\"customer_id\" = \"Orders\".\"customer_id\" ORDER BY \"name\"").columns().getFirst().sort())
                .isEqualTo(Direction.ASCENDING);
        String outOfOrder = "SELECT \"Customers\".\"name\" AS \"n\", \"Customers\".\"city\" AS \"c\" FROM \"Customers\" ORDER BY \"c\", \"n\"";
        assertThat(design(outOfOrder).columns()).containsExactly(
                field("Customers", "name").alias("n"), field("Customers", "city").alias("c"),
                field("Customers", "city").show(false).sort(Direction.ASCENDING),
                field("Customers", "name").show(false).sort(Direction.ASCENDING));
        assertThat(DesignToSql.toSql(design(outOfOrder))).endsWith("ORDER BY \"Customers\".\"city\", \"Customers\".\"name\"");
    }

    @Test
    void aSortWithoutAnOutputNameUsesTheSourceEvenAfterAStarExpressionAndHiddenCriterion() {
        var d = design("SELECT *, 1 FROM Customers WHERE \"city\" = 'Paris' ORDER BY \"name\" DESC");
        assertThat(d.columns()).containsExactly(GridColumn.allFields("Customers"), GridColumn.expression("1"),
                field("Customers", "city").show(false).criteria("'Paris'"),
                field("Customers", "name").show(false).sort(Direction.DESCENDING));
    }

    @Test
    void sortingAndFilteringACrosstabTotalShareAHiddenColumnBesideTheValue() {
        var d = design("SELECT Orders.status, SUM(CASE WHEN Orders.city = 'Paris' THEN Orders.total END) AS \"Paris\" "
                + "FROM Orders GROUP BY Orders.status HAVING SUM(Orders.total) > 5 ORDER BY SUM(Orders.total)");
        assertThat(d.crosstab()).isTrue();
        assertThat(d.columns().get(2).crosstab()).isEqualTo(Crosstab.VALUE);
        assertThat(d.columns().get(2).sort()).isNull();
        assertThat(d.columns().get(3)).isEqualTo(field("Orders", "total").total(Total.aggregate(SqlStdOperatorTable.SUM))
                .show(false).criteria("> 5").sort(Direction.ASCENDING));
    }

    @Test
    void aCrosstabKeepsUnqualifiedExpressionsAndAnExtraGroupingKey() {
        var d = design("SELECT Orders.order_date, SUM(CASE WHEN status = 'Shipped' THEN total END) AS \"Shipped\" "
                + "FROM Orders GROUP BY Orders.order_date, status");
        assertThat(d.crosstab()).isTrue();
        assertThat(d.columnHeadings()).containsExactly("'Shipped'");
        assertThat(d.columns()).containsExactly(
                field("Orders", "order_date").crosstab(Crosstab.ROW_HEADING),
                GridColumn.expression("\"status\"").crosstab(Crosstab.COLUMN_HEADING),
                GridColumn.expression("\"total\"").total(Total.aggregate(SqlStdOperatorTable.SUM)).crosstab(Crosstab.VALUE),
                GridColumn.expression("\"status\"").show(false));
        assertThat(DesignToSql.toSql(d)).contains("GROUP BY \"Orders\".\"order_date\", \"status\"");
    }

    @Test
    void aConditionalSumWithElseZeroMustKeepItsFallbackInsteadOfBecomingACrosstab() {
        var d = design("SELECT Orders.order_date, SUM(CASE WHEN Orders.status = 'A' THEN Orders.total ELSE 0 END) AS \"A\" "
                + "FROM Orders GROUP BY Orders.order_date");
        assertThat(d.crosstab()).isFalse();
        assertThat(d.columns().getLast().total()).isEqualTo(Total.EXPRESSION);
        assertThat(DesignToSql.toSql(d)).contains("ELSE 0 END");
    }

    @Test
    void conditionalAggregatesOfOtherShapesAreExpressions_andACrosstabMayPivotOnExpressions() {
        String row = "SELECT \"Orders\".\"order_date\", ";
        String from = " FROM \"Orders\" GROUP BY \"Orders\".\"order_date\"";
        for (String pivots : List.of(
                // Two WHENs, a comparison other than =, a heading that is not a value, DISTINCT, or two shapes.
                "SUM(CASE WHEN \"Orders\".\"status\" = 'A' THEN \"Orders\".\"total\" WHEN \"Orders\".\"status\" = 'B' THEN 0 END) AS \"A\"",
                "SUM(CASE WHEN \"Orders\".\"status\" > 'A' THEN \"Orders\".\"total\" END) AS \"A\"",
                "SUM(CASE WHEN \"Orders\".\"status\" = \"Orders\".\"status\" THEN \"Orders\".\"total\" END) AS \"A\"",
                "COUNT(DISTINCT CASE WHEN \"Orders\".\"status\" = 'A' THEN \"Orders\".\"total\" END) AS \"A\"",
                "SUM(CASE WHEN \"Orders\".\"status\" = 'A' THEN \"Orders\".\"total\" END) AS \"A\", "
                        + "MAX(CASE WHEN \"Orders\".\"status\" = 'B' THEN \"Orders\".\"total\" END) AS \"B\"",
                "SUM(CASE WHEN \"Orders\".\"status\" = 'A' THEN \"Orders\".\"total\" END) AS \"A\", "
                        + "SUM(CASE WHEN \"Orders\".\"status\" = 'B' THEN \"Orders\".\"order_id\" END) AS \"B\"")) {
            assertThat(design(row + pivots + from).crosstab()).as(pivots).isFalse();
        }
        assertThat(design("SELECT SUM(CASE WHEN \"Orders\".\"status\" = 'A' THEN \"Orders\".\"total\" END) AS \"A\" FROM \"Orders\"").crosstab())
                .as("no row heading").isFalse();
        // Calcite reads a simple CASE as the searched one, so it is the same crosstab.
        assertThat(design(row + "SUM(CASE \"Orders\".\"status\" WHEN 'A' THEN \"Orders\".\"total\" END) AS \"A\"" + from).crosstab()).isTrue();
        // An explicit ELSE NULL is the same crosstab; heading and value may be expressions.
        DesignView d = design(row + "SUM(CASE WHEN UPPER(\"Orders\".\"status\") = 'A' THEN \"Orders\".\"total\" * 2 ELSE NULL END) AS \"A\"" + from);
        assertThat(d.crosstab()).isTrue();
        assertThat(d.columns()).containsExactly(
                field("Orders", "order_date").crosstab(Crosstab.ROW_HEADING),
                GridColumn.expression("UPPER(\"Orders\".\"status\")").crosstab(Crosstab.COLUMN_HEADING),
                GridColumn.expression("\"Orders\".\"total\" * 2").total(Total.aggregate(SqlStdOperatorTable.SUM)).crosstab(Crosstab.VALUE));
    }

    @Test
    void aWholeRowNullCheckCannotBecomeCriteriaOnTheAllFieldsColumn() {
        assertThat(sqlOnly("SELECT Orders.* FROM Orders WHERE Orders.* IS NOT NULL")).contains("criteria", "Design view");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT Orders.* FROM Orders ORDER BY Orders.* DESC",
            "SELECT Orders.order_id FROM Orders ORDER BY Orders.*",
            "SELECT COUNT(*) FROM Orders GROUP BY Orders.*",
            "SELECT Orders.* FROM Orders GROUP BY Orders.order_id",
            "SELECT *, COUNT(*) FROM Orders",
            "SELECT Orders.* FROM Orders JOIN Customers ON Orders.* = Customers.*",
            "SELECT Orders.order_id FROM Orders WHERE EXISTS (SELECT * FROM Customers WHERE Customers.* = Orders.*)",
            "SELECT Orders.order_id FROM Orders WHERE EXISTS (SELECT * FROM Customers WHERE Customers.customer_id = Orders.*)",
            "SELECT Orders.status, COUNT(CASE WHEN Orders.status = 'A' THEN Orders.* END) AS \"A\" "
                    + "FROM Orders GROUP BY Orders.status",
            "SELECT public.Orders.* FROM public.Orders"
    })
    void aWholeRowCannotBecomeAnIndividualGridFieldOrJoinEndpoint(String sql) {
        assertThat(sqlOnly(sql)).contains("SQL view");
    }

    @Test
    void aQuotedAsteriskColumnCannotExpandToAllFields() {
        assertThat(sqlOnly("SELECT Orders.\"*\" FROM Orders")).contains("SQL view");
    }

    @Test
    void aTableStarWithAnAliasStillAllowsAnOrdinaryHiddenSort() {
        var d = design("SELECT o.* FROM Orders AS o ORDER BY o.total DESC");
        assertThat(d.columns()).containsExactly(GridColumn.allFields("o"),
                field("o", "total").show(false).sort(Direction.DESCENDING));
        assertThat(design(DesignToSql.toSql(d))).isEqualTo(d);
    }

    @ParameterizedTest
    @ValueSource(strings = {"IN", "NOT IN"})
    void aMembershipSubqueryStaysSqlOnlyInsteadOfBeingReadAsAList(String operator) {
        assertThat(sqlOnly("SELECT Customers.name FROM Customers WHERE Customers.customer_id "
                + operator + " (SELECT Orders.customer_id FROM Orders)")).contains("SQL view");
    }

    @ParameterizedTest
    @ValueSource(strings = {"BETWEEN SYMMETRIC 10 AND 1", "NOT BETWEEN SYMMETRIC 10 AND 1"})
    void symmetricBoundsSurviveBothDirectionsOfConversion(String criterion) {
        var d = design("SELECT Orders.total FROM Orders WHERE Orders.total " + criterion);
        assertThat(d.columns()).containsExactly(field("Orders", "total").criteria(criterion));
        assertThat(design(DesignToSql.toSql(d))).isEqualTo(d);
    }

    @ParameterizedTest
    @ValueSource(strings = {"LIKE", "NOT LIKE"})
    void escapedWildcardsMatchTheSameRowsAfterConversion(String operator) throws Exception {
        String sql = "SELECT Orders.status FROM Orders WHERE Orders.status " + operator + " 'A!_%' ESCAPE '!'";
        String rewritten = DesignToSql.toSql(design(sql));
        try (var connection = DriverManager.getConnection("jdbc:sqlite::memory:");
             var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE Orders (status TEXT)");
            statement.execute("INSERT INTO Orders VALUES ('A_B'), ('A!B')");
            for (String query : List.of(sql, rewritten)) {
                try (var rows = statement.executeQuery(query)) {
                    assertThat(rows.next()).as(query).isTrue();
                    assertThat(rows.getString(1)).as(query).isEqualTo(operator.equals("LIKE") ? "A_B" : "A!B");
                    assertThat(rows.next()).isFalse();
                }
            }
        }
    }

    @Test
    void anUnknownQualifierInExistsCannotSupplyAJoinEndpoint() {
        var d = design("SELECT Customers.name FROM Customers WHERE EXISTS (SELECT * FROM Orders "
                + "WHERE Removed.customer_id = Customers.customer_id)");
        assertThat(d.joins()).isEmpty();
        assertThat(d.columns().getLast()).isEqualTo(field("Removed", "customer_id").show(false)
                .criteria("\"Customers\".\"customer_id\""));
    }

    @Test
    void existsOfAnyOtherShapeIsNotUniqueRecords() {
        String outer = "SELECT \"Customers\".\"name\" FROM \"Customers\" WHERE EXISTS (";
        for (String subquery : List.of(
                "SELECT DISTINCT * FROM \"Orders\")",
                "SELECT * FROM Orders HAVING COUNT(*) > 0)",
                "SELECT * FROM Orders QUALIFY ROW_NUMBER() OVER () = 1)",
                "SELECT 1 FROM Orders)",
                "SELECT * FROM \"Orders\" ORDER BY \"Orders\".\"total\")",
                "SELECT * FROM \"Orders\" FETCH NEXT 1 ROWS ONLY)",
                "SELECT * FROM \"Orders\" OFFSET 2 ROWS)",
                "SELECT * FROM \"Orders\" GROUP BY \"Orders\".\"status\" HAVING COUNT(*) > 1)",
                "SELECT \"Orders\".* FROM \"Orders\")",
                "SELECT *, 1 FROM \"Orders\")",
                "SELECT 1)")) {
            assertThat(SqlToDesign.toDesign(outer + subquery)).as(subquery).isInstanceOf(SqlToDesign.SqlOnly.class);
        }
        assertThat(SqlToDesign.toDesign("SELECT \"Customers\".\"name\" FROM \"Customers\" INNER JOIN \"Orders\" ON \"Customers\".\"customer_id\" = "
                + "\"Orders\".\"customer_id\" WHERE EXISTS (SELECT * FROM \"OrderItems\")")).isInstanceOf(SqlToDesign.SqlOnly.class);
        assertThat(SqlToDesign.toDesign("SELECT COUNT(*) FROM \"Customers\" WHERE EXISTS (SELECT * FROM \"Orders\")"))
                .isInstanceOf(SqlToDesign.SqlOnly.class);
    }

    @Test
    void topValuesMustFitInTheDesignsRowCount() {
        String query = "SELECT * FROM Customers FETCH NEXT %s ROWS ONLY";
        assertThat(design(query.formatted(Integer.MAX_VALUE)).topValues()).isEqualTo(Integer.MAX_VALUE);
        for (String limit : List.of("2147483648", "4294967297")) {
            assertThat(sqlOnly(query.formatted(limit))).contains("Top Values");
        }
    }

    @Test
    void uniqueRecordsKeepsExpressionsAsCriteriaEvenWhenTheyCompareTwoSources() {
        var d = design("SELECT Customers.city FROM Customers WHERE EXISTS (SELECT * FROM Orders WHERE "
                + "UPPER(Customers.city) = Orders.status AND Orders.total = Customers.customer_id)");
        assertThat(d.joins()).containsExactly(new JoinLine("Orders", "total", "Customers", "customer_id", JoinType.INNER));
        assertThat(d.columns().getLast()).isEqualTo(GridColumn.expression("UPPER(\"Customers\".\"city\")")
                .show(false).criteria("\"Orders\".\"status\""));
    }

    @Test
    void unqualifiedNamesInExistsStayCriteriaAndDoNotInventJoinLines() {
        var d = design("SELECT Customers.city FROM Customers WHERE EXISTS (SELECT * FROM Orders WHERE "
                + "total = Customers.customer_id AND Orders.customer_id = order_id)");
        assertThat(d.uniqueRecords()).isTrue();
        assertThat(d.joins()).isEmpty();
        assertThat(d.columns()).containsExactly(field("Customers", "city"),
                GridColumn.expression("\"total\"").show(false).criteria("\"Customers\".\"customer_id\""),
                field("Orders", "customer_id").show(false).criteria("\"order_id\""));
    }

    @Test
    void inUniqueRecordsOnlyEqualitiesBetweenTheShownSourceAndAnotherAreJoins() {
        DesignView d = design("SELECT \"Customers\".\"name\" FROM \"Customers\" WHERE EXISTS (SELECT * FROM \"Orders\", \"OrderItems\" WHERE "
                + "\"Customers\".\"customer_id\" = \"Customers\".\"customer_id\" AND \"Orders\".\"order_id\" = \"OrderItems\".\"order_id\" "
                + "AND \"Customers\".\"customer_id\" = 1 AND \"Customers\".\"city\" = \"Orders\".\"status\")");
        assertThat(d.uniqueRecords()).isTrue();
        assertThat(d.joins()).containsExactly(new JoinLine("Customers", "city", "Orders", "status", JoinType.INNER));
        assertThat(d.columns()).hasSize(4); // name, then a hidden column for each of the three other conditions
        assertThat(design("SELECT \"Customers\".\"name\" FROM \"Customers\" WHERE EXISTS (SELECT * FROM \"Orders\")").joins()).isEmpty();
    }

    // ---------------- SQL-only, as in Access ----------------

    static String sqlOnly(String sql) {
        SqlToDesign.Result result = SqlToDesign.toDesign(sql);
        assertThat(result).isInstanceOf(SqlToDesign.SqlOnly.class);
        return ((SqlToDesign.SqlOnly) result).reason();
    }

    @Test
    void unionsStaySqlOnly() {
        assertThat(sqlOnly("SELECT \"name\" FROM \"Customers\" UNION SELECT \"name\" FROM \"Products\""))
                .contains("UNION");
    }

    @Test
    void unequalJoinsStaySqlOnlyWithAccessWording() {
        assertThat(sqlOnly("""
                SELECT "Customers"."name" FROM "Customers"
                INNER JOIN "Orders" ON "Customers"."customer_id" < "Orders"."customer_id\""""))
                .startsWith("Query Studio can't represent the join expression")
                .endsWith("in Design view.");
    }

    @Test
    void subqueriesInFromAndWindowFunctionsStaySqlOnly() {
        sqlOnly("SELECT \"t\".\"name\" FROM (SELECT \"name\" FROM \"Customers\") AS \"t\"");
        assertThat(sqlOnly("SELECT * FROM TABLE(get_orders())")).contains("SQL view");
        sqlOnly("SELECT \"name\", RANK() OVER (ORDER BY \"name\") FROM \"Customers\"");
    }

    @Test
    void onlyTheQualifyThatTopValuesWritesBecomesAPercentage_anyOtherStaysSqlOnly() {
        sqlOnly("SELECT \"name\" FROM \"Customers\" QUALIFY ROW_NUMBER() OVER (ORDER BY \"name\") < 3");
        // The row numbers must follow the query's own sort.
        sqlOnly("SELECT \"name\" FROM \"Customers\" QUALIFY (ROW_NUMBER() OVER (ORDER BY \"city\") - 1) * 100 < COUNT(*) OVER () * 10 ORDER BY \"name\"");
        sqlOnly("SELECT \"name\" FROM \"Customers\" QUALIFY (ROW_NUMBER() OVER () - 1) * 100 < COUNT(*) OVER () * 250");
    }

    @Test
    void anExistsOnTheOtherSourcesIsUniqueRecords_itsEqualitiesWithTheShownSourceJoins() {
        DesignView d = design("""
                SELECT "Customers"."name" FROM "Customers"
                WHERE EXISTS (SELECT * FROM "Orders" WHERE "Orders"."customer_id" = "Customers"."customer_id" AND "Orders"."status" = 'Open')""");
        assertThat(d.uniqueRecords()).isTrue();
        assertThat(d.sources()).containsExactly(CUSTOMERS, ORDERS);
        assertThat(d.joins()).containsExactly(new JoinLine("Orders", "customer_id", "Customers", "customer_id", JoinType.INNER));
        assertThat(d.columns()).containsExactly(field("Customers", "name"),
                field("Orders", "status").show(false).criteria("'Open'"));
    }

    @Test
    void aConditionalAggregatePerHeadingReadsBackAsACrosstab() {
        DesignView d = design("""
                SELECT "Customers"."country", SUM(CASE WHEN "Orders"."status" = 'Completed' THEN "Orders"."total" END) AS "Completed",
                SUM(CASE WHEN "Orders"."status" = 'Shipped' THEN "Orders"."total" END) AS "Shipped"
                FROM "Customers" INNER JOIN "Orders" ON "Customers"."customer_id" = "Orders"."customer_id"
                GROUP BY "Customers"."country\"""");
        assertThat(d.crosstab()).isTrue();
        assertThat(d.totals()).isTrue();
        assertThat(d.columnHeadings()).containsExactly("'Completed'", "'Shipped'");
        assertThat(d.columns()).containsExactly(
                field("Customers", "country").crosstab(Crosstab.ROW_HEADING),
                field("Orders", "status").crosstab(Crosstab.COLUMN_HEADING),
                field("Orders", "total").total(Total.aggregate(SqlStdOperatorTable.SUM)).crosstab(Crosstab.VALUE));
    }

    @Test
    void conditionalAggregatesThatAreNotOneHeadingsValuesStayExpressionsOfATotalsQuery() {
        // Named otherwise than its heading, with an ELSE, or on another heading: each is an expression.
        for (String pivots : List.of(
                "SUM(CASE WHEN \"Orders\".\"status\" = 'Completed' THEN \"Orders\".\"total\" END) AS \"Done\"",
                "SUM(CASE WHEN \"Orders\".\"status\" = 'Completed' THEN \"Orders\".\"total\" ELSE 0 END) AS \"Completed\"",
                "SUM(CASE WHEN \"Orders\".\"status\" = 'Completed' THEN \"Orders\".\"total\" END) AS \"Completed\", "
                        + "SUM(CASE WHEN \"Orders\".\"customer_id\" = 1 THEN \"Orders\".\"total\" END) AS \"1\"")) {
            DesignView d = design("SELECT \"Orders\".\"order_date\", " + pivots + " FROM \"Orders\" GROUP BY \"Orders\".\"order_date\"");
            assertThat(d.crosstab()).as(pivots).isFalse();
            assertThat(d.totals()).isTrue();
            assertThat(d.columns().get(1).total()).isEqualTo(Total.EXPRESSION);
        }
    }

    @Test
    void otherSubqueriesInWhereStaySqlOnly() {
        sqlOnly("SELECT \"name\" FROM \"Customers\" WHERE EXISTS (SELECT \"order_id\" FROM \"Orders\")");
        sqlOnly("SELECT DISTINCT \"Customers\".\"name\" FROM \"Customers\" WHERE EXISTS (SELECT * FROM \"Orders\")");
        sqlOnly("SELECT \"Customers\".\"name\" FROM \"Customers\" WHERE EXISTS (SELECT * FROM \"Orders\" GROUP BY \"Orders\".\"status\")");
        sqlOnly("SELECT \"Customers\".\"name\" FROM \"Customers\" WHERE EXISTS (SELECT * FROM \"Customers\")");
    }

    @Test
    void fetchBecomesTopValues_butAnOffsetStaysSqlOnly() {
        assertThat(design("SELECT \"name\" FROM \"Customers\" ORDER BY \"name\" FETCH NEXT 4 ROWS ONLY").topValues())
                .isEqualTo(4);
        assertThat(sqlOnly("SELECT \"name\" FROM \"Customers\" ORDER BY \"name\" OFFSET 2 ROWS FETCH NEXT 4 ROWS ONLY"))
                .contains("OFFSET");
    }

    @Test
    void sqlThatDoesNotParseIsReportedNotGuessed() {
        assertThat(SqlToDesign.toDesign("SELECT FROM")).isInstanceOf(SqlToDesign.SqlOnly.class);
    }

    @Test
    void aBareAsteriskIsATableStarColumnForEachSource_inFromOrder_whereItStands() {
        String sql = """
                SELECT "Orders"."order_id", *, "Orders"."total" * 2 AS "doubled"
                FROM "Customers" INNER JOIN "Orders" ON "Customers"."customer_id" = "Orders"."customer_id"
                WHERE "Orders"."total" >= 100""";
        DesignView d = design(sql);
        assertThat(d.outputAllFields()).isFalse();
        assertThat(d.columns()).containsExactly(
                field("Orders", "order_id"),
                GridColumn.allFields("Customers"),
                GridColumn.allFields("Orders"),
                GridColumn.expression("\"Orders\".\"total\" * 2").alias("doubled"),
                field("Orders", "total").show(false).criteria(">= 100"));
        String written = DesignToSql.toSql(d);
        assertThat(DesignToSql.toSql(design(written))).isEqualTo(written);
    }

    @Test
    void selectStarFromOneTableIsThatTablesStarColumn() {
        assertThat(design("SELECT * FROM \"Customers\"").columns()).containsExactly(GridColumn.allFields("Customers"));
    }

    @Test
    void namedParametersComeBackIntoTheirCells() {
        String sql = """
                SELECT "Orders"."order_id"
                FROM "Orders"
                WHERE "Orders"."total" >= :MinTotal AND "Orders"."status" = :Status""";
        DesignView d = design(sql);
        assertThat(d.columns()).containsExactly(
                field("Orders", "order_id"),
                field("Orders", "total").show(false).criteria(">= :MinTotal"),
                field("Orders", "status").show(false).criteria(":Status"));
        String written = DesignToSql.toSql(d);
        assertThat(DesignToSql.toSql(design(written))).isEqualTo(written);
        assertThat(written).contains(":MinTotal").contains(":Status");
    }
}
