package dev.mars.querystudio.engine.design;

import dev.mars.querystudio.engine.catalog.CatalogReader;
import dev.mars.querystudio.engine.compiler.BoundValue;
import dev.mars.querystudio.engine.compiler.CompiledQuery;
import dev.mars.querystudio.engine.compiler.QueryCompiler;
import dev.mars.querystudio.engine.dialects.DialectSupport;
import dev.mars.querystudio.testkit.NorthstarDatabase;
import org.apache.calcite.rel.RelFieldCollation.Direction;
import org.apache.calcite.sql.JoinType;
import org.apache.calcite.sql.SqlAggFunction;
import org.apache.calcite.sql.fun.SqlStdOperatorTable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The design view (canvas and grid) becomes canonical Calcite SQL following Access's rules, and that
 * SQL compiles and returns the expected rows from SQLite.
 */
class DesignToSqlTest {

    @TempDir
    static Path dir;
    static Path db;
    static final DialectSupport SQLITE = DialectSupport.forId("sqlite");
    static QueryCompiler compiler;

    @BeforeAll
    static void setUp() throws Exception {
        db = NorthstarDatabase.create(dir.resolve("northstar.db"));
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db)) {
            compiler = new QueryCompiler(CatalogReader.read(c, SQLITE), SQLITE);
        }
    }

    static List<List<Object>> run(String canonicalSql) throws Exception {
        CompiledQuery q = compiler.compile(canonicalSql);
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db);
             PreparedStatement ps = c.prepareStatement(q.targetSql())) {
            for (int i = 0; i < q.parameters().size(); i++) {
                BoundValue p = q.parameters().get(i);
                SQLITE.binder().bind(ps, i + 1, p.value(), p.type());
            }
            List<List<Object>> rows = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                int n = rs.getMetaData().getColumnCount();
                while (rs.next()) {
                    List<Object> row = new ArrayList<>();
                    for (int i = 1; i <= n; i++) row.add(rs.getObject(i));
                    rows.add(row);
                }
            }
            return rows;
        }
    }

    static final Source CUSTOMERS = Source.of("Customers");
    static final Source ORDERS = Source.of("Orders");
    static final JoinLine CUSTOMER_ORDERS = new JoinLine("Customers", "customer_id", "Orders", "customer_id", JoinType.INNER);

    static GridColumn field(String table, String field) {
        return GridColumn.field(table, field);
    }

    static String oneLine(String sql) {
        return sql.replaceAll("\\s+", " ").strip();
    }

    // ---------------- the prototype's starter queries ----------------

    @Test
    void aCommentBetweenBoundsDoesNotChangeWhichOrdersMatch() throws Exception {
        var grid = DesignView.of(List.of(ORDERS), List.of(), List.of(field("Orders", "order_id"),
                field("Orders", "total").criteria(">= 100 -- include the lower bound\n AND < 300")));
        var expected = run("SELECT \"order_id\", \"total\" FROM \"Orders\" WHERE \"total\" >= 100 AND \"total\" < 300");
        assertThat(run(DesignToSql.toSql(grid))).isNotEmpty().containsExactlyInAnyOrderElementsOf(expected);
    }

    @Test
    void completedOrders() throws Exception {
        DesignView design = DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), List.of(
                field("Customers", "name").alias("customer"),
                field("Customers", "city"),
                field("Orders", "order_date").sort(Direction.DESCENDING),
                field("Orders", "total").criteria(">= 100"),
                field("Orders", "status").criteria("'Completed'")));
        String sql = DesignToSql.toSql(design);
        assertThat(oneLine(sql)).isEqualTo(oneLine("""
                SELECT "Customers"."name" AS "customer", "Customers"."city", "Orders"."order_date", "Orders"."total", "Orders"."status"
                FROM "Customers" INNER JOIN "Orders" ON "Customers"."customer_id" = "Orders"."customer_id"
                WHERE "Orders"."total" >= 100 AND "Orders"."status" = 'Completed'
                ORDER BY "Orders"."order_date" DESC"""));
        assertThat(run(sql)).hasSize(10);
    }

    @Test
    void salesByCountry() throws Exception {
        DesignView design = DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), List.of(
                        field("Customers", "country"),
                        field("Orders", "order_id").alias("orders").total(Total.aggregate(SqlStdOperatorTable.COUNT)),
                        field("Orders", "total").alias("revenue").total(Total.aggregate(SqlStdOperatorTable.SUM))
                                .sort(Direction.DESCENDING)))
                .withTotals(true);
        String sql = DesignToSql.toSql(design);
        assertThat(oneLine(sql)).isEqualTo(oneLine("""
                SELECT "Customers"."country", COUNT("Orders"."order_id") AS "orders", SUM("Orders"."total") AS "revenue"
                FROM "Customers" INNER JOIN "Orders" ON "Customers"."customer_id" = "Orders"."customer_id"
                GROUP BY "Customers"."country"
                ORDER BY SUM("Orders"."total") DESC"""));
        assertThat(run(sql)).extracting(r -> r.getFirst()).containsExactly("USA", "UK", "South Korea", "France", "Italy");
    }

    @Test
    void customersWithoutOrders() throws Exception {
        DesignView design = DesignView.of(List.of(CUSTOMERS, ORDERS),
                List.of(new JoinLine("Customers", "customer_id", "Orders", "customer_id", JoinType.LEFT)), List.of(
                        field("Customers", "name"),
                        field("Customers", "country"),
                        field("Orders", "order_id").show(false).criteria("IS NULL")));
        String sql = DesignToSql.toSql(design);
        assertThat(oneLine(sql)).isEqualTo(oneLine("""
                SELECT "Customers"."name", "Customers"."country"
                FROM "Customers" LEFT JOIN "Orders" ON "Customers"."customer_id" = "Orders"."customer_id"
                WHERE "Orders"."order_id" IS NULL"""));
        assertThat(run(sql)).containsExactlyInAnyOrder(List.of("Emma Wilson", "Canada"), List.of("Leo Nakamura", "Japan"));
    }

    // ---------------- the designer's rules (from the Access query designer) ----------------

    @Test
    void criteriaRowsAreAndedAcrossAndOredBetween() throws Exception {
        DesignView design = DesignView.of(List.of(CUSTOMERS), List.of(), List.of(
                field("Customers", "name"),
                field("Customers", "country").criteria("'USA'", "'UK'"),
                field("Customers", "city").criteria("'Seattle'")));
        String sql = DesignToSql.toSql(design);
        assertThat(oneLine(sql)).endsWith(
                "WHERE \"Customers\".\"country\" = 'USA' AND \"Customers\".\"city\" = 'Seattle' OR \"Customers\".\"country\" = 'UK'");
        assertThat(run(sql)).hasSize(1 + 3);
    }

    @Test
    void aCellsAndConditionsJoinTheRowWithoutBrackets_butItsOrIsBracketed() {
        DesignView design = DesignView.of(List.of(ORDERS), List.of(), List.of(
                field("Orders", "status").criteria("'Completed'"),
                field("Orders", "total").criteria("> 100 AND < 300"),
                field("Orders", "order_id").criteria("< 3 OR > 10")));
        assertThat(oneLine(DesignToSql.toSql(design))).endsWith("WHERE \"Orders\".\"status\" = 'Completed'"
                + " AND \"Orders\".\"total\" > 100 AND \"Orders\".\"total\" < 300"
                + " AND (\"Orders\".\"order_id\" < 3 OR \"Orders\".\"order_id\" > 10)");
    }

    @Test
    void criteriaUnderAGroupByColumnGoToHaving_asInAccess() {
        DesignView design = DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), List.of(
                        field("Customers", "country").criteria("<> 'Italy'"),
                        field("Orders", "total").total(Total.aggregate(SqlStdOperatorTable.SUM)).criteria("> 400")))
                .withTotals(true);
        assertThat(oneLine(DesignToSql.toSql(design))).endsWith(
                "GROUP BY \"Customers\".\"country\" HAVING \"Customers\".\"country\" <> 'Italy' AND SUM(\"Orders\".\"total\") > 400");
    }

    @Test
    void aWhereTotalFiltersRowsBeforeGrouping() throws Exception {
        DesignView design = DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), List.of(
                        field("Customers", "country"),
                        field("Orders", "total").total(Total.aggregate(SqlStdOperatorTable.SUM)),
                        field("Orders", "status").total(Total.WHERE).show(false).criteria("'Completed'")))
                .withTotals(true);
        String sql = DesignToSql.toSql(design);
        assertThat(oneLine(sql)).contains("WHERE \"Orders\".\"status\" = 'Completed' GROUP BY \"Customers\".\"country\"");
        assertThat(oneLine(sql)).doesNotContain("\"status\" ,").doesNotContain("GROUP BY \"Customers\".\"country\", \"Orders\".\"status\"");
        assertThat(run(sql)).isNotEmpty();
    }

    @Test
    void aWhereColumnCannotBeShown_asInAccess() {
        DesignView design = DesignView.of(List.of(ORDERS), List.of(), List.of(
                        field("Orders", "status").total(Total.WHERE).criteria("'Completed'")))
                .withTotals(true);
        assertThatThrownBy(() -> DesignToSql.toSql(design))
                .isInstanceOf(DesignException.class)
                .hasMessage("Query Studio can't display the field for which you entered Where in the Total row.");
    }

    @Test
    void defaultOutputNamesFollowAccess() {
        DesignView design = DesignView.of(List.of(ORDERS), List.of(), List.of(
                        field("Orders", "status"),
                        field("Orders", "total").total(Total.aggregate(SqlStdOperatorTable.SUM)),
                        field("Orders", "order_id").total(Total.aggregate(SqlStdOperatorTable.COUNT))))
                .withTotals(true);
        assertThat(oneLine(DesignToSql.toSql(design))).startsWith(
                "SELECT \"Orders\".\"status\", SUM(\"Orders\".\"total\") AS \"SumOftotal\", COUNT(\"Orders\".\"order_id\") AS \"CountOforder_id\"");
    }

    @Test
    void calculatedFieldsAreStandardSqlNamedByTheirAliasOrExprN() throws Exception {
        DesignView design = DesignView.of(List.of(ORDERS), List.of(), List.of(
                GridColumn.expression("\"Orders\".\"total\" * 2").alias("Doubled"),
                GridColumn.expression("\"Orders\".\"total\" + 1"),
                GridColumn.expression("\"Orders\".\"total\" + 2")));
        String sql = DesignToSql.toSql(design);
        assertThat(oneLine(sql)).startsWith(
                "SELECT \"Orders\".\"total\" * 2 AS \"Doubled\", \"Orders\".\"total\" + 1 AS \"Expr1\", \"Orders\".\"total\" + 2 AS \"Expr2\"");
        assertThat(compiler.compile(sql).columns()).extracting(c -> c.name()).containsExactly("Doubled", "Expr1", "Expr2");
    }

    @Test
    void uniqueValuesIsSelectDistinct() throws Exception {
        DesignView design = DesignView.of(List.of(CUSTOMERS), List.of(), List.of(field("Customers", "country")))
                .withUniqueValues(true);
        String sql = DesignToSql.toSql(design);
        assertThat(oneLine(sql)).startsWith("SELECT DISTINCT \"Customers\".\"country\"");
        assertThat(run(sql)).hasSize(7);
    }

    @Test
    void aGridWithNoSourcesIsASelectWithoutFrom() throws Exception {
        // "mycol: test" typed with no tables on the canvas.
        DesignView named = DesignView.of(List.of(), List.of(), List.of(GridColumn.expression("test").alias("mycol")));
        assertThat(oneLine(DesignToSql.toSql(named))).isEqualTo("SELECT \"test\" AS \"mycol\"");
        DesignView sum = DesignView.of(List.of(), List.of(), List.of(GridColumn.expression("1 + 1").alias("mycol"),
                GridColumn.expression("'test'")));
        assertThat(oneLine(DesignToSql.toSql(sum))).isEqualTo("SELECT 1 + 1 AS \"mycol\", 'test' AS \"Expr1\"");
        assertThat(run(DesignToSql.toSql(sum))).containsExactly(List.of(2, "test"));
    }

    @Test
    void theAsteriskSelectsEveryFieldAndRefusesSortCriteriaAndTotals() throws Exception {
        DesignView all = DesignView.of(List.of(ORDERS), List.of(), List.of(GridColumn.allFields("Orders")));
        assertThat(oneLine(DesignToSql.toSql(all))).isEqualTo("SELECT \"Orders\".* FROM \"Orders\"");
        assertThat(run(DesignToSql.toSql(all)).getFirst()).hasSize(5);

        DesignView sorted = DesignView.of(List.of(ORDERS), List.of(), List.of(GridColumn.allFields("Orders").sort(Direction.ASCENDING)));
        assertThatThrownBy(() -> DesignToSql.toSql(sorted)).isInstanceOf(DesignException.class).hasMessageContaining("asterisk");
        DesignView criteria = DesignView.of(List.of(ORDERS), List.of(), List.of(GridColumn.allFields("Orders").criteria("", "> 1")));
        assertThatThrownBy(() -> DesignToSql.toSql(criteria)).isInstanceOf(DesignException.class)
                .hasMessage("You can't specify criteria for the asterisk (*). Add the field to the grid and clear its Show check box.");
        // Blank cells are no criteria.
        assertThat(DesignToSql.toSql(DesignView.of(List.of(ORDERS), List.of(), List.of(GridColumn.allFields("Orders").criteria(" ")))))
                .isEqualTo(DesignToSql.toSql(all));
        DesignView totalled = DesignView.of(List.of(ORDERS), List.of(), List.of(GridColumn.allFields("Orders"))).withTotals(true);
        assertThatThrownBy(() -> DesignToSql.toSql(totalled)).isInstanceOf(DesignException.class)
                .hasMessage("You can't calculate totals on the asterisk (*).");
    }

    @Test
    void aBadCriteriaCellIsReportedAgainstItsCell() {
        DesignView design = DesignView.of(List.of(ORDERS), List.of(), List.of(
                field("Orders", "order_id"),
                field("Orders", "status").criteria("'Completed'", "'unclosed")));
        assertThatThrownBy(() -> DesignToSql.toSql(design))
                .isInstanceOfSatisfying(DesignException.class, e -> {
                    assertThat(e.column()).isEqualTo(1);
                    assertThat(e.criteriaRow()).isEqualTo(1);
                    assertThat(e).hasMessageContaining("quote");
                    assertThat(e.range()).isEqualTo(new CellRange(0, "'unclosed".length()));
                });
    }

    @Test
    void aBadFieldCellIsReportedAgainstItsColumn_withTheCharactersAtFault() {
        DesignView design = DesignView.of(List.of(ORDERS), List.of(), List.of(
                field("Orders", "order_id"),
                GridColumn.expression("\"Orders\".\"total\" * * 2")));
        assertThatThrownBy(() -> DesignToSql.toSql(design))
                .isInstanceOfSatisfying(DesignException.class, e -> {
                    assertThat(e.column()).isEqualTo(1);
                    assertThat(e.criteriaRow()).isNull();
                    assertThat(e.range()).isEqualTo(new CellRange(17, 20));
                });
    }

    // ---------------- Top Values ----------------

    @Test
    void topValuesBecomeAFetchOfExactlyNRows() throws Exception {
        DesignView design = DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), List.of(
                        field("Customers", "country"),
                        field("Orders", "order_id").alias("orders").total(Total.aggregate(SqlStdOperatorTable.COUNT))
                                .sort(Direction.DESCENDING)))
                .withTotals(true).withTopValues(3);
        String sql = DesignToSql.toSql(design);
        assertThat(sql).endsWith("ORDER BY COUNT(\"Orders\".\"order_id\") DESC\nFETCH NEXT 3 ROWS ONLY");
        assertThat(run(sql)).hasSize(3);
    }

    @Test
    void topValuesAreAPositiveWholeNumber() {
        DesignView design = DesignView.of(List.of(CUSTOMERS), List.of(), List.of(field("Customers", "name")));
        assertThatThrownBy(() -> design.withTopValues(0)).isInstanceOf(IllegalArgumentException.class);
        assertThat(design.withTopValues(5).withTopValues(null).topValues()).isNull();
    }

    @Test
    void aTopValuesPercentageIsAQualifyOnTheRowNumberInSortOrder_roundedUp() throws Exception {
        DesignView design = DesignView.of(List.of(ORDERS), List.of(), List.of(
                        field("Orders", "order_id").sort(Direction.ASCENDING), field("Orders", "total").sort(Direction.DESCENDING)))
                .withTopPercent(new java.math.BigDecimal("12"));
        String sql = DesignToSql.toSql(design);
        assertThat(sql).contains("QUALIFY ((ROW_NUMBER() OVER (ORDER BY \"Orders\".\"order_id\", \"Orders\".\"total\" DESC)) - 1) * 100"
                + " < (COUNT(*) OVER ()) * 12");
        assertThat(sql).endsWith("ORDER BY \"Orders\".\"order_id\", \"Orders\".\"total\" DESC");
        assertThat(run(sql)).hasSize(3); // 12% of 20 orders is 2.4: three rows
    }

    @Test
    void withUniqueValues_aTopValuesPercentageCountsTheUniqueRows_whichDenseRankNumbers() throws Exception {
        // QUALIFY comes before DISTINCT in SQL, so the row numbers count the unique rows: each row's rank among them,
        // and their number, the ranks up plus the ranks down, less one.
        DesignView design = DesignView.of(List.of(ORDERS), List.of(), List.of(field("Orders", "status").sort(Direction.DESCENDING)))
                .withUniqueValues(true).withTopPercent(new java.math.BigDecimal("50"));
        String sql = DesignToSql.toSql(design);
        assertThat(sql).contains("QUALIFY ((DENSE_RANK() OVER (ORDER BY \"Orders\".\"status\" DESC, \"Orders\".\"status\")) - 1) * 100"
                + " < ((DENSE_RANK() OVER (ORDER BY \"Orders\".\"status\" DESC, \"Orders\".\"status\"))"
                + " + (DENSE_RANK() OVER (ORDER BY \"Orders\".\"status\", \"Orders\".\"status\" DESC)) - 1) * 50");
        long statuses = run("SELECT DISTINCT \"status\" FROM \"Orders\"").size();
        assertThat(run(sql)).hasSize((int) Math.ceil(statuses * 50 / 100.0));
        // A table's fields all at once can't be ranked, so that is refused, saying why.
        DesignView star = DesignView.of(List.of(ORDERS), List.of(), List.of(GridColumn.allFields("Orders")))
                .withUniqueValues(true).withTopPercent(new java.math.BigDecimal("50"));
        assertThatThrownBy(() -> DesignToSql.toSql(star)).isInstanceOf(DesignException.class)
                .hasMessage("Top Values as a percentage of unique rows needs each output field in its own column, not Table.* "
                        + "or Output All Fields.");
        assertThatThrownBy(() -> DesignToSql.toSql(DesignView.of(List.of(ORDERS), List.of(), List.of(field("Orders", "status")))
                .withOutputAllFields(true).withUniqueValues(true).withTopPercent(java.math.BigDecimal.TEN)))
                .isInstanceOf(DesignException.class);
    }

    @Test
    void aTopValuesPercentageIsMoreThanNothingAndAtMostAll_andNotATopValuesCountAsWell() {
        DesignView design = DesignView.of(List.of(CUSTOMERS), List.of(), List.of(field("Customers", "name")));
        assertThatThrownBy(() -> design.withTopPercent(java.math.BigDecimal.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> design.withTopPercent(new java.math.BigDecimal("100.5"))).isInstanceOf(IllegalArgumentException.class);
        assertThat(design.withTopValues(5).withTopPercent(java.math.BigDecimal.TEN).topValues()).isNull();
        assertThat(design.withTopPercent(java.math.BigDecimal.TEN).withTopValues(5).topPercent()).isNull();
    }

    // ---------------- Unique Records (G36) ----------------

    @Test
    void uniqueRecordsReturnsEachRowOfTheShownSourceOnce_theOtherSourcesFilteringInAnExists() throws Exception {
        DesignView design = DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), List.of(
                        field("Customers", "country").sort(Direction.ASCENDING),
                        field("Orders", "total").show(false).criteria("> 100")))
                .withUniqueRecords(true);
        String sql = DesignToSql.toSql(design);
        assertThat(oneLine(sql)).isEqualTo(oneLine("""
                SELECT "Customers"."country"
                FROM "Customers"
                WHERE EXISTS (SELECT * FROM "Orders" WHERE "Customers"."customer_id" = "Orders"."customer_id" AND "Orders"."total" > 100)
                ORDER BY "Customers"."country\""""));
        int customers = run("""
                SELECT DISTINCT "Customers"."customer_id" FROM "Customers"
                INNER JOIN "Orders" ON "Customers"."customer_id" = "Orders"."customer_id" WHERE "Orders"."total" > 100""").size();
        int countries = run(DesignToSql.toSql(design.withUniqueValues(true))).size();
        assertThat(run(sql)).hasSize(customers);
        assertThat(customers).as("one row per customer, not per country").isGreaterThan(countries);
    }

    @Test
    void uniqueRecordsKeepsOrRowsTogether_andJoinsAmongTheOtherSourcesInsideTheExists() throws Exception {
        DesignView design = DesignView.of(List.of(CUSTOMERS, ORDERS, Source.of("OrderItems")), List.of(CUSTOMER_ORDERS,
                        new JoinLine("Orders", "order_id", "OrderItems", "order_id", JoinType.INNER)), List.of(
                        field("Customers", "name"),
                        field("OrderItems", "quantity").show(false).criteria("> 4", "< 0")))
                .withUniqueRecords(true);
        String sql = DesignToSql.toSql(design);
        assertThat(oneLine(sql)).isEqualTo(oneLine("""
                SELECT "Customers"."name"
                FROM "Customers"
                WHERE EXISTS (SELECT * FROM "OrderItems" INNER JOIN "Orders" ON "Orders"."order_id" = "OrderItems"."order_id"
                WHERE "Customers"."customer_id" = "Orders"."customer_id" AND ("OrderItems"."quantity" > 4 OR "OrderItems"."quantity" < 0))"""));
        assertThat(run(sql)).hasSize(run("""
                SELECT DISTINCT "Customers"."customer_id" FROM "Customers"
                INNER JOIN "Orders" ON "Customers"."customer_id" = "Orders"."customer_id"
                INNER JOIN "OrderItems" ON "Orders"."order_id" = "OrderItems"."order_id"
                WHERE "OrderItems"."quantity" > 4 OR "OrderItems"."quantity" < 0""").size());
    }

    @Test
    void uniqueRecordsOverASourceWithNoJoinOrCriteria_onlyNeedsItToHaveARow() {
        DesignView design = DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(), List.of(field("Customers", "name"))).withUniqueRecords(true);
        assertThat(oneLine(DesignToSql.toSql(design))).isEqualTo("SELECT \"Customers\".\"name\" FROM \"Customers\" WHERE EXISTS (SELECT * FROM \"Orders\")");
        // With nothing shown or sorted there is no source to return rows of: the query is written as it stands.
        DesignView hidden = DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), List.of(field("Customers", "name").show(false)));
        assertThat(DesignToSql.toSql(hidden.withUniqueRecords(true))).isEqualTo(DesignToSql.toSql(hidden));
    }

    @Test
    void uniqueRecordsWithOneSourceChangesNothing_asInAccess() {
        DesignView design = DesignView.of(List.of(CUSTOMERS), List.of(), List.of(field("Customers", "country")));
        assertThat(DesignToSql.toSql(design.withUniqueRecords(true))).isEqualTo(DesignToSql.toSql(design));
    }

    @Test
    void uniqueRecordsAndUniqueValuesClearEachOther() {
        DesignView design = DesignView.of(List.of(CUSTOMERS), List.of(), List.of(field("Customers", "name")));
        assertThat(design.withUniqueValues(true).withUniqueRecords(true).uniqueValues()).isFalse();
        assertThat(design.withUniqueRecords(true).withUniqueValues(true).uniqueRecords()).isFalse();
        assertThat(design.withUniqueRecords(true).withUniqueValues(false).uniqueRecords()).isTrue();
        assertThatThrownBy(() -> new DesignView(List.of(CUSTOMERS), List.of(), List.of(), false, true, null, false, null, true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void uniqueRecordsIsRefusedWhereItCannotBeWritten_withTheReason() {
        DesignView fromBoth = DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), List.of(
                field("Customers", "name"), field("Orders", "total"))).withUniqueRecords(true);
        assertThatThrownBy(() -> DesignToSql.toSql(fromBoth)).isInstanceOf(DesignException.class)
                .hasMessage("Unique Records needs every shown or sorted field to come from one source; "
                        + "this query has fields from Customers and Orders.");
        DesignView sortedByOther = DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), List.of(
                field("Customers", "name"), field("Orders", "total").show(false).sort(Direction.ASCENDING))).withUniqueRecords(true);
        assertThatThrownBy(() -> DesignToSql.toSql(sortedByOther)).isInstanceOf(DesignException.class)
                .hasMessageContaining("this query has fields from Customers and Orders.");
        DesignView expression = DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), List.of(
                GridColumn.expression("UPPER(\"Customers\".\"name\")"))).withUniqueRecords(true);
        assertThatThrownBy(() -> DesignToSql.toSql(expression)).isInstanceOf(DesignException.class)
                .hasMessage("Unique Records needs every shown or sorted column to be a field, not an expression.")
                .extracting(e -> ((DesignException) e).column()).isEqualTo(0);
        DesignView outer = DesignView.of(List.of(CUSTOMERS, ORDERS),
                List.of(new JoinLine("Customers", "customer_id", "Orders", "customer_id", JoinType.LEFT)),
                List.of(field("Customers", "name"))).withUniqueRecords(true);
        assertThatThrownBy(() -> DesignToSql.toSql(outer)).isInstanceOf(DesignException.class)
                .hasMessage("Unique Records needs the joins to Customers to be inner joins.");
        DesignView totals = DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS),
                List.of(field("Customers", "name"))).withTotals(true).withUniqueRecords(true);
        assertThatThrownBy(() -> DesignToSql.toSql(totals)).isInstanceOf(DesignException.class)
                .hasMessage("Unique Records can't be used in a totals query.");
        DesignView allFields = DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS),
                List.of(field("Customers", "name"))).withOutputAllFields(true).withUniqueRecords(true);
        assertThatThrownBy(() -> DesignToSql.toSql(allFields)).isInstanceOf(DesignException.class)
                .hasMessage("Unique Records can't be used with Output All Fields, which outputs the fields of every source.");
    }

    // ---------------- Crosstab (G35) ----------------

    static final SqlAggFunction SUM = SqlStdOperatorTable.SUM;

    /** The design a crosstab of order totals: a row per country, a column per status. */
    static DesignView totalsByCountryAndStatus(String... headings) {
        return DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), List.of(
                        field("Customers", "country").crosstab(Crosstab.ROW_HEADING).sort(Direction.ASCENDING),
                        field("Orders", "status").crosstab(Crosstab.COLUMN_HEADING),
                        field("Orders", "total").total(Total.aggregate(SUM)).crosstab(Crosstab.VALUE)))
                .withCrosstab(true).withColumnHeadings(List.of(headings));
    }

    @Test
    void aCrosstabIsAConditionalAggregatePerColumnHeading_groupedByTheRowHeadings() throws Exception {
        DesignView design = totalsByCountryAndStatus("'Completed'", "'Shipped'");
        assertThat(design.totals()).as("a crosstab is a totals query").isTrue();
        String sql = DesignToSql.toSql(design);
        assertThat(oneLine(sql)).isEqualTo(oneLine("""
                SELECT "Customers"."country",
                SUM(CASE WHEN "Orders"."status" = 'Completed' THEN "Orders"."total" END) AS "Completed",
                SUM(CASE WHEN "Orders"."status" = 'Shipped' THEN "Orders"."total" END) AS "Shipped"
                FROM "Customers" INNER JOIN "Orders" ON "Customers"."customer_id" = "Orders"."customer_id"
                GROUP BY "Customers"."country"
                ORDER BY "Customers"."country\""""));
        // Each cell is the totals query's figure for its row and column heading, or empty where it has none.
        Map<String, Map<String, Object>> pivot = new java.util.TreeMap<>();
        for (List<Object> r : run("""
                SELECT "Customers"."country", "Orders"."status", SUM("Orders"."total") FROM "Customers"
                INNER JOIN "Orders" ON "Customers"."customer_id" = "Orders"."customer_id"
                GROUP BY "Customers"."country", "Orders"."status\"""")) {
            pivot.computeIfAbsent((String) r.get(0), k -> new java.util.HashMap<>()).put((String) r.get(1), r.get(2));
        }
        List<List<Object>> expected = new ArrayList<>();
        pivot.forEach((country, cells) -> expected.add(java.util.Arrays.asList(country,
                number(cells.get("Completed")), number(cells.get("Shipped")))));
        assertThat(run(sql).stream().map(r -> java.util.Arrays.asList(r.get(0), number(r.get(1)), number(r.get(2)))).toList())
                .isEqualTo(expected);
    }

    static Double number(Object value) {
        return value == null ? null : ((Number) value).doubleValue();
    }

    @Test
    void aCrosstabCountsZeroWhereItHasNoRows_andTakesNumbersAsHeadings() throws Exception {
        DesignView design = DesignView.of(List.of(ORDERS), List.of(), List.of(
                        field("Orders", "status").crosstab(Crosstab.ROW_HEADING),
                        field("Orders", "customer_id").crosstab(Crosstab.COLUMN_HEADING),
                        field("Orders", "order_id").total(Total.aggregate(SqlStdOperatorTable.COUNT)).crosstab(Crosstab.VALUE)))
                .withCrosstab(true).withColumnHeadings(List.of("1", "999"));
        String sql = DesignToSql.toSql(design);
        assertThat(sql).contains("COUNT(CASE WHEN \"Orders\".\"customer_id\" = 999 THEN \"Orders\".\"order_id\" END) AS \"999\"");
        assertThat(run(sql)).isNotEmpty().allSatisfy(r -> assertThat(((Number) r.get(2)).intValue()).isZero());
    }

    @Test
    void criteriaOnTheColumnHeadingFilterRows_andOtherGroupByColumnsStillGroup() {
        DesignView design = DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), List.of(
                        field("Customers", "country").crosstab(Crosstab.ROW_HEADING),
                        field("Customers", "city"),
                        field("Orders", "status").crosstab(Crosstab.COLUMN_HEADING).criteria("<> 'Cancelled'"),
                        field("Orders", "total").total(Total.aggregate(SUM)).crosstab(Crosstab.VALUE),
                        field("Orders", "order_date").total(Total.WHERE).show(false).criteria(">= DATE '2026-01-01'")))
                .withCrosstab(true).withColumnHeadings(List.of("'Completed'"));
        assertThat(oneLine(DesignToSql.toSql(design))).isEqualTo(oneLine("""
                SELECT "Customers"."country", SUM(CASE WHEN "Orders"."status" = 'Completed' THEN "Orders"."total" END) AS "Completed"
                FROM "Customers" INNER JOIN "Orders" ON "Customers"."customer_id" = "Orders"."customer_id"
                WHERE "Orders"."status" <> 'Cancelled' AND "Orders"."order_date" >= DATE '2026-01-01'
                GROUP BY "Customers"."country", "Customers"."city\""""));
    }

    @Test
    void aNegativeHeadingIsNamedByItsValue_howeverItIsWritten() {
        assertThat(DesignToSql.heading("-3").name()).isEqualTo("-3");
        assertThat(DesignToSql.heading("-(3)").name()).isEqualTo("-3");
        assertThat(DesignToSql.heading("- 2.5").name()).isEqualTo("-2.5");
    }

    @Test
    void crosstabIsATotalsQuery_andTurningTotalsOffEndsIt() {
        DesignView design = totalsByCountryAndStatus("'Completed'");
        assertThat(design.withTotals(false).crosstab()).isFalse();
        assertThat(design.withCrosstab(false).totals()).isTrue();
        assertThatThrownBy(() -> new DesignView(design.sources(), design.joins(), design.columns(), false, false, null, false,
                null, false, true, List.of())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aCrosstabSaysWhatItIsMissingOrHasWrong() {
        GridColumn row = field("Customers", "country").crosstab(Crosstab.ROW_HEADING);
        GridColumn heading = field("Orders", "status").crosstab(Crosstab.COLUMN_HEADING);
        GridColumn value = field("Orders", "total").total(Total.aggregate(SUM)).crosstab(Crosstab.VALUE);
        String parts = "A crosstab needs at least one Row Heading, one Column Heading and one Value.";
        assertThat(refusal(List.of(row, value), "'A'")).isEqualTo(parts);
        assertThat(refusal(List.of(heading, value), "'A'")).isEqualTo(parts);
        assertThat(refusal(List.of(row, heading, heading, value), "'A'")).isEqualTo(parts);
        assertThat(refusal(List.of(row, heading), "'A'")).isEqualTo(parts);
        assertThat(refusal(List.of(row, heading, value.total(Total.GROUP_BY)), "'A'"))
                .isEqualTo("A crosstab's Value must be a total such as Sum or Count.");
        assertThat(refusal(List.of(row, heading.total(Total.aggregate(SUM)), value), "'A'"))
                .isEqualTo("A crosstab's Column Heading must be Group By.");
        assertThat(refusal(List.of(row, heading, value.criteria("> 1")), "'A'"))
                .isEqualTo("A crosstab's Value can't have criteria.");
        assertThat(refusal(List.of(row, heading.sort(Direction.ASCENDING), value), "'A'"))
                .isEqualTo("A crosstab is sorted by its row headings; Column Headings sets the order of its columns.");
        assertThat(refusal(List.of(row, heading, value, field("Orders", "order_date").total(Total.WHERE).crosstab(Crosstab.ROW_HEADING)), "'A'"))
                .isEqualTo("Query Studio can't display the field for which you entered Where in the Total row.");
        assertThat(refusal(List.of(row, heading, value)))
                .isEqualTo("A crosstab needs its Column Headings: the values of its Column Heading to show, such as 'Shipped' or 3.");
        assertThat(refusal(List.of(row, heading, value), "'A'", "\"Orders\".\"status\""))
                .isEqualTo("A column heading is a value, such as 'Shipped' or 3; \"Orders\".\"status\" is not.");
        assertThat(refusal(List.of(row, heading, value), "'Open")).isEqualTo("A column heading is a value, such as 'Shipped' or 3; 'Open is not.");
        assertThat(refusal(List.of(row, heading, value), "NULL")).isEqualTo("A column heading is a value, such as 'Shipped' or 3; NULL is not.");
        assertThat(refusal(List.of(row, heading, value), "-\"x\"")).isEqualTo("A column heading is a value, such as 'Shipped' or 3; -\"x\" is not.");
        // A blank criteria cell on the Value is no criterion.
        assertThat(DesignToSql.toSql(DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), List.of(row, heading, value.criteria(" ")))
                .withCrosstab(true).withColumnHeadings(List.of("'A'")))).contains("AS \"A\"");
    }

    static String refusal(List<GridColumn> columns, String... headings) {
        DesignView design = DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), columns)
                .withCrosstab(true).withColumnHeadings(List.of(headings));
        try {
            DesignToSql.toSql(design);
            throw new AssertionError("expected a refusal");
        } catch (DesignException e) {
            return e.getMessage();
        }
    }

    // ---------------- criteria rows mixing Where and grouped columns ----------------

    /**
     * As Access does (Microsoft Q&A 5230684): Where cells go to WHERE and grouped cells to HAVING,
     * each OR-ed across the rows on its own, so the rows are not paired. Access gives no warning.
     */
    @Test
    void mixedCriteriaRowsSplitIntoWhereAndHavingIndependently_asAccessDoes() throws Exception {
        DesignView design = DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), List.of(
                        field("Customers", "country").criteria("'USA'", "'UK'"),
                        field("Orders", "total").alias("revenue").total(Total.aggregate(SqlStdOperatorTable.SUM)),
                        field("Orders", "status").total(Total.WHERE).show(false).criteria("'Completed'", "'Shipped'")))
                .withTotals(true);
        String sql = oneLine(DesignToSql.toSql(design));
        assertThat(sql).contains("WHERE \"Orders\".\"status\" = 'Completed' OR \"Orders\".\"status\" = 'Shipped' GROUP BY")
                .endsWith("HAVING \"Customers\".\"country\" = 'USA' OR \"Customers\".\"country\" = 'UK'");
        assertThat(run(sql)).containsExactlyInAnyOrderElementsOf(run("""
                SELECT "Customers"."country", SUM("Orders"."total") AS "revenue"
                FROM "Customers" INNER JOIN "Orders" ON "Customers"."customer_id" = "Orders"."customer_id"
                WHERE "Orders"."status" IN ('Completed', 'Shipped') AND "Customers"."country" IN ('USA', 'UK')
                GROUP BY "Customers"."country\""""));
    }

    @Test
    void aRowWithOnlyGroupedCriteriaAddsNothingToWhere() {
        DesignView design = DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), List.of(
                        field("Customers", "country").criteria("", "'UK'"),
                        field("Orders", "total").total(Total.aggregate(SqlStdOperatorTable.SUM)),
                        field("Orders", "status").total(Total.WHERE).show(false).criteria("'Completed'")))
                .withTotals(true);
        assertThat(oneLine(DesignToSql.toSql(design)))
                .contains("WHERE \"Orders\".\"status\" = 'Completed' GROUP BY")
                .endsWith("HAVING \"Customers\".\"country\" = 'UK'");
    }

    @Test
    void outputAllFieldsSelectsEachSourcesStar_thenTheShownGridFields() throws Exception {
        DesignView design = DesignView.of(List.of(CUSTOMERS, ORDERS),
                List.of(new JoinLine("Customers", "customer_id", "Orders", "customer_id", JoinType.INNER)),
                List.of(field("Orders", "total").show(false).criteria(">= 100").sort(Direction.DESCENDING),
                        GridColumn.expression("\"Orders\".\"total\" * 2").alias("doubled")))
                .withOutputAllFields(true);
        String sql = DesignToSql.toSql(design);
        // Each source's star rather than a bare *, which reads back as these same grid columns.
        assertThat(oneLine(sql)).startsWith("SELECT \"Customers\".*, \"Orders\".*, \"Orders\".\"total\" * 2 AS \"doubled\" FROM");
        assertThat(run(sql).getFirst()).hasSize(5 + 5 + 1);
    }

    @Test
    void outputAllFieldsCannotBeUsedInATotalsQuery() {
        DesignView design = DesignView.of(List.of(ORDERS), List.of(), List.of(field("Orders", "status")))
                .withTotals(true).withOutputAllFields(true);
        assertThatThrownBy(() -> DesignToSql.toSql(design)).isInstanceOf(DesignException.class)
                .hasMessageContaining("Output All Fields");
    }

    @Test
    void criteriaCellsTakeNamedParameters_whichTheCompilerTypesAndKeeps() {
        DesignView design = DesignView.of(List.of(ORDERS), List.of(), List.of(
                field("Orders", "order_id"),
                field("Orders", "total").criteria(">= :MinTotal"),
                field("Orders", "status").criteria(":Status"),
                field("Orders", "order_date").show(false).criteria("BETWEEN :From AND :To")));
        String sql = DesignToSql.toSql(design);
        assertThat(oneLine(sql)).contains("\"Orders\".\"total\" >= :MinTotal AND \"Orders\".\"status\" = :Status")
                .contains("BETWEEN ASYMMETRIC :From AND :To");
        assertThat(compiler.compile(sql).queryParameters()).extracting(p -> p.name())
                .containsExactly("MinTotal", "Status", "From", "To");
    }

    @Test
    void aBareQuestionMarkInACellIsReportedOnTheCell() {
        DesignView design = DesignView.of(List.of(ORDERS), List.of(), List.of(field("Orders", "total").criteria(">= ?")));
        assertThatThrownBy(() -> DesignToSql.toSql(design)).isInstanceOfSatisfying(DesignException.class, e -> {
            assertThat(e.column()).isEqualTo(0);
            assertThat(e.criteriaRow()).isEqualTo(0);
            assertThat(e.getMessage()).contains(":name");
        });
    }
}
