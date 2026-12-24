package dev.mars.querystudio.engine.design;

import dev.mars.querystudio.engine.catalog.CatalogReader;
import dev.mars.querystudio.engine.compiler.CompiledQuery;
import dev.mars.querystudio.engine.compiler.QueryCompiler;
import dev.mars.querystudio.engine.dialects.DialectSupport;
import dev.mars.querystudio.engine.execution.QueryRunner;
import dev.mars.querystudio.engine.execution.RunResult;
import dev.mars.querystudio.testkit.NorthstarDatabase;
import dev.mars.querystudio.testkit.NorthstarPostgres;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Assume;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.ShrinkingMode;
import net.jqwik.api.Tag;
import net.jqwik.api.lifecycle.AfterProperty;
import net.jqwik.api.lifecycle.AfterContainer;
import net.jqwik.api.lifecycle.BeforeContainer;
import net.jqwik.api.statistics.Statistics;
import org.apache.calcite.rel.RelFieldCollation.Direction;
import org.apache.calcite.sql.JoinType;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/**
 * Every combination of the grid's settings is validated against the SQL it gives: generated designs
 * ({@link NorthstarDesigns}: canvases of every shape, columns of every kind with every Total, sorts, Show, aliases and
 * criteria, and the query's properties) are compiled and run as Query Studio runs them, on SQLite and on PostgreSQL,
 * and the rows each run returns must be the rows the grid means ({@link GridMeaning}), worked out without the SQL.
 *
 * <p>Coverage checks make each setting's values come up, so a run that never tried one fails. When the property
 * fails, jqwik shrinks the design to the smallest that still fails and prints it with its SQL.
 */
class DesignMeaningProperties {

    static final DialectSupport SQLITE = DialectSupport.forId("sqlite");
    static final DialectSupport POSTGRESQL = DialectSupport.forId("postgresql");
    static final int MOST_ROWS = 1_000_000;

    static Path dir;
    static Connection sqlite;
    static QueryCompiler sqliteCompiler;
    static Connection postgresql;
    static QueryCompiler postgresqlCompiler;

    @BeforeContainer
    static void open() throws Exception {
        dir = Files.createTempDirectory("northstar-meaning");
        // Opened as Query Studio opens a database: read-only, and for SQLite with LIKE minding case (F6).
        sqlite = SQLITE.openReadOnly("jdbc:sqlite:" + NorthstarDatabase.create(dir.resolve("northstar.db")));
        sqliteCompiler = new QueryCompiler(CatalogReader.read(sqlite, SQLITE), SQLITE);
        postgresql = DriverManager.getConnection(NorthstarPostgres.create());
        postgresqlCompiler = new QueryCompiler(CatalogReader.read(postgresql, POSTGRESQL), POSTGRESQL);
    }

    @AfterContainer
    static void close() throws Exception {
        sqlite.close();
        postgresql.close();
        try (var files = Files.walk(dir)) {
            for (Path p : files.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    // The build replays a fixed set of designs (a fixed seed), so it is repeatable and unrelated work is never stopped by a
    // newly found edge case; fresh random designs are the hunt's work (below). The seeds are those of the hunt of 2026-12-14,
    // which found nothing in 20,000 designs each.
    @Property(tries = 1000, seed = "7475449400643581920")
    void theSqlEachGridGivesReturnsTheRowsTheGridMeans_onSqlite(@ForAll("designs") DesignView design) {
        cover(design);
        check(design, sqlite, sqliteCompiler, SQLITE);
    }

    @Property(tries = 400, seed = "5598188420756425769")
    void theSqlEachGridGivesReturnsTheRowsTheGridMeans_onPostgresql(@ForAll("designs") DesignView design) {
        cover(design);
        onPostgresql(design);
    }

    // ------------------------------------------------------------------ the hunt: mvn -pl qs-engine test -Phunt

    static final Hunt HUNT = new Hunt("The meaning hunt");

    /** Fresh random designs, many more than the build's, every failure kept and reported at the end (see {@link Hunt}). */
    @Property(tries = 20_000, shrinking = ShrinkingMode.OFF)
    @Tag("hunt")
    void hunt_onSqlite(@ForAll("designs") DesignView design) {
        HUNT.check("SQLite", design, () -> check(design, sqlite, sqliteCompiler, SQLITE));
    }

    @Property(tries = 20_000, shrinking = ShrinkingMode.OFF)
    @Tag("hunt")
    void hunt_onPostgresql(@ForAll("designs") DesignView design) {
        HUNT.check("PostgreSQL", design, () -> onPostgresql(design));
    }

    @AfterProperty
    void reportTheHunt() {
        HUNT.report();
    }

    // ------------------------------------------------------------------ what the properties found, each kept as an example

    /** F1: Unique Values, then Top Values as a percentage of the unique rows, as Access counts them. */
    @Example
    void topValuesAsAPercentageCountsTheUniqueRows_whenUniqueValuesIsOn() {
        DesignView design = new DesignView(List.of(new Source("OrderItems", List.of("OrderItems")),
                new Source("OrderItems_1", List.of("OrderItems"))), List.of(),
                List.of(GridColumn.field("OrderItems", "order_id")), false, true, null, false, new java.math.BigDecimal("25"));
        onBoth(design);
    }

    /** F2: criteria no row can meet return no rows, on PostgreSQL as on SQLite, rather than failing. */
    @Example
    void criteriaNoRowCanMeetReturnNoRows() {
        DesignView design = new DesignView(List.of(new Source("Orders", List.of("Orders")), new Source("OrderItems", List.of("OrderItems"))),
                List.of(), List.of(GridColumn.expression("AVG(\"Orders\".\"order_id\") + 1").total(Total.EXPRESSION)
                .criteria("BETWEEN 1 AND 0")), true, false, null);
        onBoth(design);
        DesignView details = DesignView.of(List.of(new Source("Orders", List.of("Orders"))), List.of(), List.of(
                GridColumn.expression("\"Orders\".\"total\" + 1").criteria("> 100 AND < 0")));
        onBoth(details);
    }

    /** F3: a calculated field taking whole numbers, such as SUBSTRING's, filters on PostgreSQL as on SQLite. */
    @Example
    void aCalculatedFieldOfSubstringFiltersOnBothDatabases() {
        DesignView design = DesignView.of(List.of(new Source("Customers", List.of("Customers"))), List.of(), List.of(
                GridColumn.field("Customers", "name"),
                GridColumn.expression("SUBSTRING(\"Customers\".\"name\" FROM 1 FOR 3)").criteria("'Ame'")));
        onBoth(design);
    }

    /**
     * F5: a crosstab on a yes/no field has columns named true and false; SQLite ignores those names inside a subquery,
     * as Top Values as a percentage writes one, and its outer query read them as the text 'true'.
     */
    @Example
    void aCrosstabsTrueAndFalseColumnsKeepTheirValues_underTopValuesAsAPercentage() {
        DesignView design = new DesignView(List.of(new Source("Products", List.of("Products"))), List.of(), List.of(
                GridColumn.field("Products", "category").crosstab(Crosstab.ROW_HEADING).sort(Direction.ASCENDING),
                GridColumn.field("Products", "in_stock").crosstab(Crosstab.COLUMN_HEADING),
                GridColumn.field("Products", "price").total(Total.aggregate(org.apache.calcite.sql.fun.SqlStdOperatorTable.SUM))
                        .crosstab(Crosstab.VALUE)),
                true, false, null, false, new java.math.BigDecimal("50"), false, true, List.of("TRUE", "FALSE"));
        onBoth(design);
    }

    /** F6 (decided 2026-12-14): LIKE minds case on SQLite as standard SQL and PostgreSQL do. */
    @Example
    void likeMindsCase_onSqliteAsOnPostgresql() {
        DesignView design = DesignView.of(List.of(new Source("Customers", List.of("Customers"))), List.of(), List.of(
                GridColumn.field("Customers", "name"), GridColumn.field("Customers", "email").criteria("LIKE 'A%'")));
        // The sample's emails are all lower case: with case minded, none begins with A.
        onBoth(design);
    }

    /**
     * F7: on SQLite, which has no VAR_SAMP or STDDEV_SAMP, their stand-in summed squares in floating point, so groups
     * whose variance is the same (here a third) came out a little apart, and sorted wrongly among themselves.
     */
    @Example
    void equalVariancesAreEqual_onSqliteAsOnPostgresql() {
        DesignView design = new DesignView(List.of(new Source("Orders", List.of("Orders")), new Source("Customers", List.of("Customers")),
                new Source("My OrderItems", List.of("OrderItems")), new Source("Orders_1", List.of("Orders"))), List.of(
                new JoinLine("Orders", "customer_id", "Customers", "customer_id", JoinType.INNER),
                new JoinLine("My OrderItems", "order_id", "Orders", "order_id", JoinType.INNER),
                new JoinLine("Orders", "order_id", "Orders_1", "order_id", JoinType.INNER)), List.of(
                GridColumn.field("Orders", "order_id").total(Total.aggregate(org.apache.calcite.sql.fun.SqlStdOperatorTable.VAR_SAMP))
                        .sort(Direction.ASCENDING),
                GridColumn.expression("\"Orders\".\"order_id\" - \"Orders\".\"order_id\" / 2").sort(Direction.ASCENDING)),
                true, false, null);
        onBoth(design);
        onBoth(new DesignView(design.sources(), design.joins(), List.of(
                GridColumn.field("Orders", "order_id").total(Total.aggregate(org.apache.calcite.sql.fun.SqlStdOperatorTable.STDDEV_SAMP))
                        .sort(Direction.ASCENDING),
                design.columns().get(1)), true, false, null));
    }

    /**
     * F8: the sample variance and deviation of a one-row group are NULL, but Calcite typed VAR_SAMP and STDDEV_SAMP of
     * a column that has no NULLs as never NULL, and so rewrote "IS NULL" on them as FALSE: no rows, where every group
     * of one row was meant.
     */
    @Example
    void aOneRowGroupsSampleVarianceAndDeviationAreNull_andCriteriaFindThem() {
        for (var function : List.of(org.apache.calcite.sql.fun.SqlStdOperatorTable.VAR_SAMP, org.apache.calcite.sql.fun.SqlStdOperatorTable.STDDEV_SAMP)) {
            onBoth(new DesignView(List.of(new Source("Customers", List.of("Customers"))), List.of(), List.of(
                    GridColumn.field("Customers", "customer_id").sort(Direction.ASCENDING),
                    GridColumn.field("Customers", "customer_id").total(Total.aggregate(function)).criteria("IS NULL")),
                    true, false, null));
        }
    }

    /**
     * F9: Unique Records over an outer join, with criteria no row can meet (country 'A' and country 'Seattle'): Calcite's
     * decorrelator failed an assertion on the EXISTS that Unique Records writes, so the grid gave no SQL at all.
     */
    @Example
    void uniqueRecordsWithCriteriaNoRowCanMeet_overAnOuterJoin_returnNoRows() {
        onBoth(new DesignView(List.of(new Source("Orders", List.of("Orders")), new Source("OrderItems", List.of("OrderItems")),
                new Source("Customers", List.of("Customers")), new Source("Customers_1", List.of("Customers"))), List.of(
                new JoinLine("Orders", "order_id", "OrderItems", "order_id", JoinType.LEFT),
                new JoinLine("Customers", "customer_id", "Orders", "customer_id", JoinType.INNER),
                new JoinLine("Customers", "email", "Customers_1", "email", JoinType.INNER)), List.of(
                GridColumn.field("Customers_1", "country").criteria("'A'"),
                GridColumn.field("Orders", "order_id").show(false),
                GridColumn.field("Customers_1", "country").criteria("'Seattle'"),
                GridColumn.field("Orders", "order_id").show(false),
                GridColumn.field("OrderItems", "item_id").show(false).criteria(">= 5", "> 1000000")),
                false, false, 10, false, null, true));
    }

    private static void onBoth(DesignView design) {
        check(design, sqlite, sqliteCompiler, SQLITE);
        onPostgresql(design);
    }

    /** On PostgreSQL the sample's tables are in the public schema. */
    private static void onPostgresql(DesignView design) {
        DesignView qualified = new DesignView(design.sources().stream()
                .map(s -> new Source(s.alias(), List.of("public", s.table().getLast()))).toList(), design.joins(),
                design.columns(), design.totals(), design.uniqueValues(), design.topValues(), design.outputAllFields(),
                design.topPercent(), design.uniqueRecords(), design.crosstab(), design.columnHeadings());
        check(qualified, postgresql, postgresqlCompiler, POSTGRESQL);
    }

    @Provide
    Arbitrary<DesignView> designs() {
        return NorthstarDesigns.designs();
    }

    private static void check(DesignView design, Connection connection, QueryCompiler compiler, DialectSupport dialect) {
        GridMeaning.Expected expected;
        try {
            // Each database sorts nulls its own way (F4, decided 2026-12-14): SQLite first when ascending, as Access does.
            expected = GridMeaning.rows(design, dialect == SQLITE);
        } catch (GridMeaning.TooLarge e) {
            Assume.that(false);
            return;
        }
        DesignCompiler.Result compiled = DesignCompiler.compile(design, compiler);
        CompiledQuery query = compiled.query().bind(GridMeaning.PARAMETER_INPUT);
        String where = "%nthe design: %s%nits SQL: %s%nas run: %s%n".formatted(design, compiled.canonicalSql(), query.targetSql());
        RunResult result;
        try {
            result = new QueryRunner(dialect).run(connection, query, MOST_ROWS, Duration.ofMinutes(1));
        } catch (RuntimeException e) {
            throw new AssertionError("the SQL does not run: " + e.getMessage() + where, e);
        }
        assertThat(result.columns()).as("the output columns" + where).hasSize(expected.aliases().size());
        for (int i = 0; i < expected.aliases().size(); i++) {
            if (expected.aliases().get(i) != null) {
                assertThat(result.columns().get(i).name()).as("column %d's name%s", i + 1, where).isEqualTo(expected.aliases().get(i));
            }
        }
        matches(expected, result.rows(), where);
    }

    /**
     * The rows, in order: block by block of the meaning's sort, each block's rows in any order; where Top Values cuts
     * into a block of rows sorting alike, any of them.
     */
    static void matches(GridMeaning.Expected expected, List<List<Object>> actualRows, String where) {
        List<List<String>> actual = actualRows.stream().map(r -> GridMeaning.normRow(r, expected.starWidth())).toList();
        int total = expected.rowCount();
        int n = expected.limit() == null ? total : Math.min(expected.limit(), total);
        if (actual.size() != n) {
            fail("%d rows, where the grid means %d%s%s", actual.size(), n, where, show(expected, actual));
        }
        int at = 0;
        for (List<List<Object>> block : expected.blocks()) {
            if (at == n) {
                break;
            }
            int k = Math.min(block.size(), n - at);
            Map<List<String>, Integer> want = counts(block.stream().map(r -> GridMeaning.normRow(r, expected.starWidth())).toList());
            Map<List<String>, Integer> got = counts(actual.subList(at, at + k));
            boolean ok = k == block.size() ? want.equals(got)
                    : got.entrySet().stream().allMatch(e -> want.getOrDefault(e.getKey(), 0) >= e.getValue());
            if (!ok) {
                fail("rows %d to %d are not the rows the grid means there%s%s", at + 1, at + k, where, show(expected, actual));
            }
            at += k;
        }
    }

    private static Map<List<String>, Integer> counts(List<List<String>> rows) {
        Map<List<String>, Integer> counts = new HashMap<>();
        rows.forEach(r -> counts.merge(r, 1, Integer::sum));
        return counts;
    }

    private static String show(GridMeaning.Expected expected, List<List<String>> actual) {
        StringBuilder s = new StringBuilder("meant (in blocks):\n");
        for (List<List<Object>> block : expected.blocks()) {
            block.forEach(r -> s.append("  ").append(GridMeaning.normRow(r, expected.starWidth())).append('\n'));
            s.append("  --\n");
        }
        s.append(expected.limit() == null ? "" : "  first " + expected.limit() + "\n").append("returned:\n");
        actual.forEach(r -> s.append("  ").append(r).append('\n'));
        return s.toString();
    }

    /** Each setting's values must come up: the label's case seen at least a few times in the run. */
    private static void cover(DesignView design) {
        List<GridColumn> columns = design.columns();
        seen("Totals", design.totals());
        seen("Crosstab", design.crosstab());
        seen("Unique Values", design.uniqueValues());
        seen("Unique Records", design.uniqueRecords());
        seen("Top Values as rows", design.topValues() != null);
        seen("Top Values as a percentage", design.topPercent() != null);
        seen("Output All Fields", design.outputAllFields());
        seen("an outer join", design.joins().stream().anyMatch(j -> j.type() != JoinType.INNER));
        seen("a source left unjoined", design.sources().size() > 1 && design.sources().stream()
                .anyMatch(s -> design.joins().stream().noneMatch(j -> j.touches(s.alias()))));
        seen("a second copy of a table", design.sources().stream().anyMatch(s -> s.alias().endsWith("_1")));
        seen("Table.*", columns.stream().anyMatch(GridColumn::allFields));
        seen("a calculated field", columns.stream().anyMatch(c -> c.expression() != null && !(c.total() instanceof Total.Expression)));
        seen("Total: Expression", columns.stream().anyMatch(c -> c.total() instanceof Total.Expression));
        seen("Total: Where", design.totals() && columns.stream().anyMatch(c -> c.total() instanceof Total.Where));
        seen("Total: Group By", design.totals() && columns.stream().anyMatch(c -> c.total() instanceof Total.GroupBy));
        for (String f : List.of("COUNT", "MIN", "MAX", "SUM", "AVG", "STDDEV_SAMP", "VAR_SAMP")) {
            seen("Total: " + f, columns.stream().anyMatch(c -> c.total() instanceof Total.Aggregate a
                    && a.function().getKind().name().equals(f)));
        }
        seen("Sort: Ascending", columns.stream().anyMatch(c -> c.sort() == Direction.ASCENDING));
        seen("Sort: Descending", columns.stream().anyMatch(c -> c.sort() == Direction.DESCENDING));
        seen("a sort on a hidden column", columns.stream().anyMatch(c -> c.sort() != null && !c.show()));
        seen("Show cleared", columns.stream().anyMatch(c -> !c.show()));
        seen("an alias", columns.stream().anyMatch(c -> c.alias() != null));
        seen("criteria", columns.stream().anyMatch(c -> c.criteria().stream().anyMatch(t -> !t.isBlank())));
        seen("criteria on two or more rows (OR)", columns.stream().mapToLong(c -> c.criteria().stream().filter(t -> !t.isBlank()).count()).sum() >= 2);
        seen("criteria on a totalled column (HAVING)", design.totals() && columns.stream().anyMatch(c -> !(c.total() instanceof Total.Where)
                && c.criteria().stream().anyMatch(t -> !t.isBlank())));
        seen("a named parameter", columns.stream().anyMatch(c -> c.criteria().stream().anyMatch(t -> t.contains(":"))));
        // Pairs of settings: each query property with Totals on and off, and with a sort.
        for (var entry : Map.of("Unique Values", design.uniqueValues(), "Top Values", design.topValues() != null || design.topPercent() != null,
                "an outer join", design.joins().stream().anyMatch(j -> j.type() != JoinType.INNER)).entrySet()) {
            seen(entry.getKey() + " with Totals", entry.getValue() && design.totals());
            seen(entry.getKey() + " without Totals", entry.getValue() && !design.totals());
            seen(entry.getKey() + " with a sort", entry.getValue() && columns.stream().anyMatch(c -> c.sort() != null));
        }
    }

    private static void seen(String label, boolean present) {
        Statistics.label(label).collect(present);
        Statistics.label(label).coverage(c -> c.check(true).count(n -> n >= 3));
    }
}
