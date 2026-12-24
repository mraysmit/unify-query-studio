package dev.mars.querystudio.testkit.learning;

import org.apache.calcite.sql.dialect.SqliteSqlDialect;
import org.apache.calcite.sql.parser.SqlParseException;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Phase 6 spike: crosstab queries (checklist G35). Standard SQL has no crosstab; Access's
 * {@code TRANSFORM … PIVOT} is Access SQL. These tests pin what Calcite does with the standard form, one
 * conditional aggregate per column heading, and that it runs on SQLite and PostgreSQL with the same cells
 * as pivoting a plain totals query by hand.
 */
class CalciteCrosstabLearningTest {

    /** Total of orders by country (row heading) and status (column heading), with the headings fixed. */
    static final String CROSSTAB = "SELECT c.\"country\", "
            + "SUM(CASE WHEN o.\"status\" = 'Cancelled' THEN o.\"total\" END) AS \"Cancelled\", "
            + "SUM(CASE WHEN o.\"status\" = 'Completed' THEN o.\"total\" END) AS \"Completed\", "
            + "SUM(CASE WHEN o.\"status\" = 'Processing' THEN o.\"total\" END) AS \"Processing\", "
            + "SUM(CASE WHEN o.\"status\" = 'Shipped' THEN o.\"total\" END) AS \"Shipped\" "
            + "FROM \"Customers\" AS c INNER JOIN \"Orders\" AS o ON c.\"customer_id\" = o.\"customer_id\" "
            + "GROUP BY c.\"country\" ORDER BY c.\"country\"";

    @Test
    void calciteHasNoPivotInItsStandardParser_butKeepsConditionalAggregatesAsCase() throws Exception {
        assertThatThrownBy(() -> Fixture.planner(org.apache.calcite.plan.Contexts.empty())
                .parse("TRANSFORM SUM(\"total\") SELECT \"customer_id\" FROM \"Orders\" GROUP BY \"customer_id\" PIVOT \"status\""))
                .isInstanceOf(SqlParseException.class);
        String sql = Fixture.text(Fixture.toSql(Fixture.rel(CROSSTAB), SqliteSqlDialect.DEFAULT));
        // Without planner rules, SqlToRel does not turn SUM(CASE …) into SUM(…) FILTER (WHERE …).
        assertThat(sql).contains("SUM(CASE WHEN").doesNotContain("FILTER");
    }

    @Test
    void theCellsMatchAPivotedTotalsQueryOnSqlite() throws Exception {
        List<List<Object>> crosstab = Fixture.run(Fixture.text(Fixture.toSql(Fixture.rel(CROSSTAB), SqliteSqlDialect.DEFAULT)));
        assertThat(crosstab).isEqualTo(pivot(Fixture.run("SELECT c.\"country\", o.\"status\", SUM(o.\"total\") "
                + "FROM \"Customers\" AS c INNER JOIN \"Orders\" AS o ON c.\"customer_id\" = o.\"customer_id\" "
                + "GROUP BY c.\"country\", o.\"status\" ORDER BY c.\"country\"")));
    }

    @Test
    void theCellsMatchAPivotedTotalsQueryOnPostgresql() throws Exception {
        String sql = PostgresFixture.toSql(CROSSTAB.replace("\"Customers\"", "\"public\".\"Customers\"")
                .replace("\"Orders\"", "\"public\".\"Orders\""));
        assertThat(sql).contains("SUM(CASE WHEN");
        List<List<Object>> crosstab = PostgresFixture.run(sql);
        assertThat(numbers(crosstab)).isEqualTo(numbers(pivot(PostgresFixture.run("SELECT c.\"country\", o.\"status\", SUM(o.\"total\") "
                + "FROM \"public\".\"Customers\" AS c INNER JOIN \"public\".\"Orders\" AS o ON c.\"customer_id\" = o.\"customer_id\" "
                + "GROUP BY c.\"country\", o.\"status\" ORDER BY c.\"country\""))));
    }

    /** Without Column Headings, the headings are the column heading's distinct values, sorted. */
    @Test
    void theHeadingsComeFromOneDistinctQuery() throws Exception {
        assertThat(Fixture.run("SELECT DISTINCT \"status\" FROM \"Orders\" ORDER BY \"status\""))
                .extracting(r -> r.get(0)).containsExactly("Cancelled", "Completed", "Processing", "Shipped");
    }

    /** A heading that is a number or a date is still a column name: Calcite quotes it as an identifier. */
    @Test
    void aHeadingThatIsNotANameIsAQuotedColumnName() throws Exception {
        String sql = "SELECT \"status\", COUNT(CASE WHEN \"customer_id\" = 1 THEN 1 END) AS \"1\" "
                + "FROM \"Orders\" GROUP BY \"status\"";
        assertThat(Fixture.text(Fixture.toSql(Fixture.rel(sql), SqliteSqlDialect.DEFAULT))).contains("AS \"1\"");
    }

    /** Count gives 0 where Access's crosstab leaves the cell empty; Sum gives NULL, as Access does. */
    @Test
    void countGivesZeroForAnEmptyCell_sumGivesNull() throws Exception {
        List<List<Object>> rows = Fixture.run("SELECT COUNT(CASE WHEN \"status\" = 'none' THEN 1 END), "
                + "SUM(CASE WHEN \"status\" = 'none' THEN \"total\" END) FROM \"Orders\"");
        assertThat(rows.get(0)).containsExactly(0, null);
    }

    private static List<List<Object>> pivot(List<List<Object>> grouped) {
        List<String> headings = List.of("Cancelled", "Completed", "Processing", "Shipped");
        Map<Object, Object[]> byRow = new LinkedHashMap<>();
        for (List<Object> r : grouped) {
            Object[] cells = byRow.computeIfAbsent(r.get(0), k -> new Object[headings.size()]);
            cells[headings.indexOf((String) r.get(1))] = r.get(2);
        }
        return byRow.entrySet().stream().sorted(Map.Entry.comparingByKey((a, b) -> ((String) a).compareTo((String) b)))
                .map(e -> {
                    List<Object> row = new java.util.ArrayList<>();
                    row.add(e.getKey());
                    row.addAll(java.util.Arrays.asList(e.getValue()));
                    return row;
                }).toList();
    }

    /** PostgreSQL and SQLite return different number classes for SUM; compare the values. */
    private static List<List<String>> numbers(List<List<Object>> rows) {
        return rows.stream().map(r -> r.stream().map(v -> v == null ? null : v instanceof Number n
                ? new java.math.BigDecimal(n.toString()).stripTrailingZeros().toPlainString() : v.toString()).toList()).toList();
    }
}
