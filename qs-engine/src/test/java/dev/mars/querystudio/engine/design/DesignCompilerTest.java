package dev.mars.querystudio.engine.design;

import dev.mars.querystudio.engine.catalog.CatalogReader;
import dev.mars.querystudio.engine.compiler.CompilationException;
import dev.mars.querystudio.engine.compiler.QueryCompiler;
import dev.mars.querystudio.engine.dialects.DialectSupport;
import dev.mars.querystudio.testkit.NorthstarDatabase;
import org.apache.calcite.rel.RelFieldCollation.Direction;
import org.apache.calcite.sql.JoinType;
import org.apache.calcite.sql.fun.SqlStdOperatorTable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * Compiling a design reports a validation error against the design element it came from (a
 * source, a join line, a grid column or a criteria cell), not as a position in SQL the user never
 * typed.
 */
class DesignCompilerTest {

    @TempDir
    static Path dir;
    static final DialectSupport SQLITE = DialectSupport.forId("sqlite");
    static QueryCompiler compiler;

    @BeforeAll
    static void setUp() throws Exception {
        Path db = NorthstarDatabase.create(dir.resolve("northstar.db"));
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db)) {
            compiler = new QueryCompiler(CatalogReader.read(c, SQLITE), SQLITE);
        }
    }

    static final List<Source> SOURCES = List.of(Source.of("Customers"), Source.of("Orders"));
    static final JoinLine CUSTOMER_ORDERS = new JoinLine("Customers", "customer_id", "Orders", "customer_id", JoinType.INNER);

    static DesignView design(GridColumn... columns) {
        return DesignView.of(SOURCES, List.of(CUSTOMER_ORDERS), List.of(columns));
    }

    static DesignException error(DesignView design) {
        return catchThrowableOfType(DesignException.class, () -> DesignCompiler.compile(design, compiler));
    }

    @Test
    void aValidDesignGivesItsCanonicalSqlAndTheCompiledQuery() {
        DesignCompiler.Result r = DesignCompiler.compile(design(GridColumn.field("Orders", "total").criteria(">= 100")), compiler);
        assertThat(r.canonicalSql()).contains("\"Orders\".\"total\" >= 100");
        assertThat(r.query().sql()).contains("WHERE \"Orders\".\"total\" >= 100");
    }

    @Test
    void anUnknownFieldIsReportedOnItsColumn() {
        DesignException e = error(design(GridColumn.field("Customers", "name"), GridColumn.field("Orders", "nope")));
        assertThat(e.column()).isEqualTo(1);
        assertThat(e.criteriaRow()).isNull();
        assertThat(e.getMessage()).contains("nope");
    }

    @Test
    void aBadExpressionIsReportedOnItsColumn() {
        DesignException e = error(design(GridColumn.field("Customers", "name"), GridColumn.expression("NO_SUCH_FUNCTION(\"Orders\".\"total\")")));
        assertThat(e.column()).isEqualTo(1);
        assertThat(e.getMessage()).containsIgnoringCase("NO_SUCH_FUNCTION");
        assertThat(e.range()).isEqualTo(new CellRange(0, "NO_SUCH_FUNCTION(\"Orders\".\"total\")".length()));
    }

    @Test
    void aGridWithNoSourcesCompilesWithoutFrom_andAFieldItNamesIsReportedOnItsColumn() {
        // "mycol: test" typed with no tables on the canvas: SELECT "test" AS "mycol", where no table has a field test.
        DesignException e = error(DesignView.of(List.of(), List.of(), List.of(GridColumn.expression("test").alias("mycol"))));
        assertThat(e).isNotNull();
        assertThat(e.column()).isEqualTo(0);
        assertThat(e.getMessage()).contains("test");
        DesignCompiler.Result r = DesignCompiler.compile(
                DesignView.of(List.of(), List.of(), List.of(GridColumn.expression("1 + 1").alias("mycol"))), compiler);
        assertThat(r.canonicalSql()).isEqualTo("SELECT 1 + 1 AS \"mycol\"");
        assertThat(r.query().columns()).extracting(c -> c.name()).containsExactly("mycol");
    }

    @Test
    void aBadCriteriaCellIsReportedOnThatCell() {
        DesignException e = error(design(GridColumn.field("Customers", "name"),
                GridColumn.field("Orders", "status").criteria("'Completed'", "= \"Orders\".\"nope\"")));
        assertThat(e.column()).isEqualTo(1);
        assertThat(e.criteriaRow()).isEqualTo(1);
        assertThat(e.getMessage()).contains("nope");
        assertThat(e.range()).as("the unknown name, past the implied column").isEqualTo(new CellRange(11, 17));
    }

    @Test
    void aBadCellInATotalsQueryNamesItsCharacters_whereverItIsInTheGrid() {
        DesignException e = error(design(GridColumn.field("Customers", "country"),
                GridColumn.expression("UPPER(\"Customers\".\"city\")").total(Total.GROUP_BY),
                GridColumn.field("Orders", "total").total(Total.aggregate(SqlStdOperatorTable.SUM))
                        .criteria("", "", "> 10 AND < \"Orders\".\"nope\"")).withTotals(true));
        assertThat(e.column()).isEqualTo(2);
        assertThat(e.criteriaRow()).isEqualTo(2);
        assertThat(e.range()).isEqualTo(new CellRange(20, 26));
    }

    @Test
    void aBadWhereCellInATotalsQueryPointsToTheFilterBeforeGrouping() {
        var e = error(design(GridColumn.field("Customers", "country"),
                GridColumn.field("Orders", "total").total(Total.aggregate(SqlStdOperatorTable.SUM)),
                GridColumn.field("Orders", "status").show(false).total(Total.WHERE)
                        .criteria("", "= \"Orders\".\"nope\"")).withTotals(true));
        assertThat(e.column()).isEqualTo(2);
        assertThat(e.criteriaRow()).isEqualTo(1);
        assertThat(e.range()).isEqualTo(new CellRange(11, 17));
        assertThat(e.getMessage()).contains("nope");
    }

    @Test
    void aFieldThatIsNotTypedSqlHasNoRange_itsWholeCellIsAtFault() {
        DesignException e = error(design(GridColumn.field("Customers", "name"), GridColumn.field("Orders", "nope")));
        assertThat(e.range()).isNull();
    }

    @Test
    void aJoinOnAnUnknownFieldIsReportedOnItsLine() {
        DesignView d = DesignView.of(List.of(Source.of("Customers"), Source.of("Orders"), Source.of("OrderItems")),
                List.of(CUSTOMER_ORDERS, new JoinLine("Orders", "order_id", "OrderItems", "nope", JoinType.INNER)),
                List.of(GridColumn.field("Customers", "name")));
        DesignException e = error(d);
        assertThat(e.join()).isEqualTo(1);
        assertThat(e.column()).isNull();
        assertThat(e.getMessage()).contains("nope");
    }

    @Test
    void anUnknownTableIsReportedOnItsSource() {
        DesignView d = DesignView.of(List.of(Source.of("Customers"), Source.of("Nope")), List.of(),
                List.of(GridColumn.field("Customers", "name")));
        DesignException e = error(d);
        assertThat(e.source()).isEqualTo("Nope");
        assertThat(e.getMessage()).contains("Nope");
    }

    @Test
    void anUngroupedFieldInATotalsQueryIsReportedOnItsColumn() {
        DesignView d = design(GridColumn.field("Customers", "country"), GridColumn.field("Orders", "total").total(Total.EXPRESSION),
                GridColumn.field("Orders", "order_id").total(Total.aggregate(SqlStdOperatorTable.COUNT))).withTotals(true);
        DesignException e = error(d);
        assertThat(e.column()).isEqualTo(1);
    }

    @Test
    void ambiguousOuterJoinsAreReportedOnTheSourceWhereTheyMeet_inAccessWords() {
        // Customers -> Orders (outer) then Orders = OrderItems (inner): Access's ambiguous case.
        DesignView d = DesignView.of(List.of(Source.of("Customers"), Source.of("Orders"), Source.of("OrderItems")),
                List.of(new JoinLine("Customers", "customer_id", "Orders", "customer_id", JoinType.LEFT),
                        new JoinLine("Orders", "order_id", "OrderItems", "order_id", JoinType.INNER)),
                List.of(GridColumn.field("Customers", "name")));
        DesignException e = error(d);
        assertThat(e.getMessage()).isEqualTo(AmbiguousJoinException.ACCESS_MESSAGE);
        assertThat(e.source()).isEqualTo("Orders");
    }

    @Test
    void anErrorNoSingleElementCausesIsReportedOnTheWholeQuery() {
        // Unique Values with a sort on a hidden field: each element is fine alone.
        DesignView d = design(GridColumn.field("Customers", "name"),
                GridColumn.field("Orders", "total").show(false).sort(Direction.DESCENDING)).withUniqueValues(true);
        assertThatThrownBy(() -> DesignCompiler.compile(d, compiler)).isInstanceOf(CompilationException.class);
    }

    @Test
    void aJoinBetweenFieldsOfDifferentTypesIsRefusedOnItsLine() {
        DesignView d = DesignView.of(SOURCES, List.of(new JoinLine("Customers", "name", "Orders", "customer_id", JoinType.INNER)),
                List.of(GridColumn.field("Customers", "name")));
        DesignException e = error(d);
        assertThat(e.join()).isEqualTo(0);
        assertThat(e.getMessage()).startsWith("Type mismatch in expression.").contains("Customers.name", "Orders.customer_id");
    }

    @Test
    void sumAvgStDevAndVarAreRefusedOnFieldsThatAreNotNumbers() {
        for (var function : List.of(SqlStdOperatorTable.SUM, SqlStdOperatorTable.AVG, SqlStdOperatorTable.STDDEV_SAMP,
                SqlStdOperatorTable.VAR_SAMP)) {
            DesignException e = error(design(GridColumn.field("Customers", "country"),
                    GridColumn.field("Orders", "status").total(Total.aggregate(function))).withTotals(true));
            assertThat(e.column()).isEqualTo(1);
            assertThat(e.getMessage()).contains("number").contains("status");
        }
    }

    @Test
    void sumOfATextExpressionNamesTheExpressionAndItsType() {
        String expression = "UPPER(\"Orders\".\"status\")";
        var e = error(design(GridColumn.field("Customers", "country"),
                GridColumn.expression(expression).total(Total.aggregate(SqlStdOperatorTable.SUM))).withTotals(true));
        assertThat(e.column()).isEqualTo(1);
        assertThat(e.getMessage()).contains("Sum", expression, "VARCHAR");
    }

    @Test
    void aViewWithUndeclaredColumnTypesCanJoinEitherWayAndBeSummed() throws Exception {
        try (var c = DriverManager.getConnection("jdbc:sqlite::memory:"); var statement = c.createStatement()) {
            statement.execute("CREATE TABLE Orders (id INTEGER PRIMARY KEY, amount INTEGER)");
            statement.execute("INSERT INTO Orders VALUES (1, 12), (2, 5)");
            statement.execute("CREATE VIEW Doubled AS SELECT id + 0 AS order_id, amount * 2 AS cost FROM Orders");
            var local = new QueryCompiler(CatalogReader.read(c, SQLITE), SQLITE);
            var sources = List.of(Source.of("Orders"), Source.of("Doubled"));
            var cost = GridColumn.field("Doubled", "cost").total(Total.aggregate(SqlStdOperatorTable.SUM));
            for (var join : List.of(new JoinLine("Orders", "id", "Doubled", "order_id", JoinType.INNER),
                    new JoinLine("Doubled", "order_id", "Orders", "id", JoinType.INNER))) {
                var view = DesignView.of(sources, List.of(join), List.of(cost)).withTotals(true);
                var compiled = DesignCompiler.compile(view, local);
                try (var rows = statement.executeQuery(compiled.query().sql())) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getInt(1)).isEqualTo(34);
                    assertThat(rows.next()).isFalse();
                }
            }
        }
    }

    @Test
    void minMaxAndCountWorkOnAnyField() {
        for (var function : List.of(SqlStdOperatorTable.MIN, SqlStdOperatorTable.MAX, SqlStdOperatorTable.COUNT)) {
            DesignCompiler.compile(design(GridColumn.field("Customers", "country"),
                    GridColumn.field("Orders", "status").total(Total.aggregate(function))).withTotals(true), compiler);
        }
    }

    @Test
    void anAggregateOfANumberExpressionIsFine() {
        DesignCompiler.compile(design(GridColumn.field("Customers", "country"),
                GridColumn.expression("\"Orders\".\"total\" * 2").alias("doubled").total(Total.aggregate(SqlStdOperatorTable.SUM)))
                .withTotals(true), compiler);
    }
}
