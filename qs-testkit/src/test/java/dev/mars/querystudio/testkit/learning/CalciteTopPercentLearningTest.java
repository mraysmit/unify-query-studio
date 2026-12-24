package dev.mars.querystudio.testkit.learning;

import org.apache.calcite.sql.dialect.SqliteSqlDialect;
import org.apache.calcite.sql.parser.SqlParseException;
import org.apache.calcite.tools.Planner;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Phase 6 spike: Top Values as a percentage (checklist G30). Calcite has no {@code FETCH … PERCENT};
 * these tests pin what it does have, and that the form chosen runs on SQLite and PostgreSQL and returns
 * the first ceil(n × p / 100) rows in sort order.
 */
class CalciteTopPercentLearningTest {

    /** The 20 orders by total, highest first; ties broken by order number so the order is complete. */
    static final String ORDER = "ORDER BY \"total\" DESC, \"order_id\"";

    @Test
    void theParserHasNoFetchPercent() throws Exception {
        Planner p = Fixture.planner(org.apache.calcite.plan.Contexts.empty());
        assertThatThrownBy(() -> p.parse("SELECT \"order_id\" FROM \"Orders\" FETCH NEXT 25 PERCENT ROWS ONLY"))
                .isInstanceOf(SqlParseException.class);
    }

    /**
     * QUALIFY keeps the canonical SQL flat: the share is a condition on two window functions, and the
     * designer can recognise it. Integer arithmetic gives the ceiling without CEIL, which SQLite only has
     * when built with its math functions: row ≤ ceil(n × p / 100) exactly when (row − 1) × 100 < n × p.
     */
    static String qualify(int percent) {
        return "SELECT \"order_id\", \"total\" FROM \"Orders\" "
                + "QUALIFY (ROW_NUMBER() OVER (" + ORDER + ") - 1) * 100 < COUNT(*) OVER () * " + percent + " "
                + ORDER;
    }

    @Test
    void qualifyParsesValidatesAndIsWrittenAsASubqueryForSqlite() throws Exception {
        String sql = Fixture.text(Fixture.toSql(Fixture.rel(qualify(25)), SqliteSqlDialect.DEFAULT));
        assertThat(sql).doesNotContain("QUALIFY").contains("AS \"QualifyExpression\"")
                .contains("ROW_NUMBER() OVER (ORDER BY").contains("COUNT(*) OVER (RANGE BETWEEN UNBOUNDED PRECEDING AND UNBOUNDED FOLLOWING)")
                .contains("WHERE \"QualifyExpression\"");
    }

    @Test
    void qualifyReturnsTheCeilingShareOnSqlite() throws Exception {
        // 20 orders: 25% is 5 rows, 12% is 2.4 so 3 rows, 1% is 0.2 so 1 row, 100% all 20.
        assertThat(rowsOnSqlite(25)).hasSize(5);
        assertThat(rowsOnSqlite(12)).hasSize(3);
        assertThat(rowsOnSqlite(1)).hasSize(1);
        assertThat(rowsOnSqlite(100)).hasSize(20);
        assertThat(rowsOnSqlite(25)).isEqualTo(Fixture.run("SELECT \"order_id\", \"total\" FROM \"Orders\" " + ORDER + " LIMIT 5"));
    }

    @Test
    void qualifyReturnsTheCeilingShareOnPostgresql() throws Exception {
        String sql = PostgresFixture.toSql(qualify(12).replace("\"Orders\"", "\"public\".\"Orders\""));
        assertThat(sql).doesNotContain("QUALIFY");
        assertThat(PostgresFixture.run(sql)).hasSize(3);
    }

    @Test
    void qualifyWorksOverATotalsQuery() throws Exception {
        // Top 50% of the 5 countries by number of orders: 3 groups.
        String sql = "SELECT c.\"country\", COUNT(*) AS \"orders\" FROM \"Customers\" AS c "
                + "INNER JOIN \"Orders\" AS o ON c.\"customer_id\" = o.\"customer_id\" GROUP BY c.\"country\" "
                + "QUALIFY (ROW_NUMBER() OVER (ORDER BY COUNT(*) DESC, c.\"country\") - 1) * 100 < COUNT(*) OVER () * 50 "
                + "ORDER BY COUNT(*) DESC, c.\"country\"";
        List<List<Object>> all = Fixture.run("SELECT c.\"country\", COUNT(*) FROM \"Customers\" AS c "
                + "INNER JOIN \"Orders\" AS o ON c.\"customer_id\" = o.\"customer_id\" GROUP BY c.\"country\"");
        String target = Fixture.text(Fixture.toSql(Fixture.rel(sql), SqliteSqlDialect.DEFAULT));
        assertThat(Fixture.run(target)).hasSize((all.size() * 50 + 99) / 100);
    }

    private static List<List<Object>> rowsOnSqlite(int percent) throws Exception {
        return Fixture.run(Fixture.text(Fixture.toSql(Fixture.rel(qualify(percent)), SqliteSqlDialect.DEFAULT)));
    }
}
