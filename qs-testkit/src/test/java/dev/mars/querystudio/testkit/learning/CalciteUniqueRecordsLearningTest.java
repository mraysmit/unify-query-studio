package dev.mars.querystudio.testkit.learning;

import org.apache.calcite.sql.dialect.SqliteSqlDialect;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 6 spike: Unique Records (checklist G36). Access's {@code DISTINCTROW} returns each row of the
 * source whose fields are shown once, however many rows of the other sources match it; it is Jet-only.
 * The standard form tried here moves the other sources into a correlated EXISTS, so they filter without
 * multiplying rows. These tests pin what Calcite writes for it and that it returns the same rows as
 * Access's definition: the distinct source rows, identified by the source's key.
 */
class CalciteUniqueRecordsLearningTest {

    /** Customers with an order over 100, shown fields from Customers only, as Unique Records needs. */
    static final String EXISTS = "SELECT c.\"name\", c.\"country\" FROM \"Customers\" AS c "
            + "WHERE EXISTS (SELECT 1 FROM \"Orders\" AS o WHERE o.\"customer_id\" = c.\"customer_id\" AND o.\"total\" > 100) "
            + "ORDER BY c.\"name\"";

    /** The join Access would run, with a customer once per matching order. */
    static final String JOINED = "SELECT c.\"customer_id\", c.\"name\", c.\"country\" FROM \"Customers\" AS c "
            + "INNER JOIN \"Orders\" AS o ON o.\"customer_id\" = c.\"customer_id\" WHERE o.\"total\" > 100";

    @Test
    void theJoinRepeatsCustomers_theExistsFormGivesEachOnce() throws Exception {
        List<List<Object>> joined = Fixture.run(JOINED);
        long distinctKeys = joined.stream().map(r -> r.get(0)).distinct().count();
        assertThat(joined.size()).isGreaterThan((int) distinctKeys);

        String sql = Fixture.text(Fixture.toSql(Fixture.rel(EXISTS), SqliteSqlDialect.DEFAULT));
        List<List<Object>> unique = Fixture.run(sql);
        assertThat(unique).hasSize((int) distinctKeys);
        assertThat(unique).isEqualTo(Fixture.run("SELECT \"name\", \"country\" FROM \"Customers\" WHERE \"customer_id\" IN "
                + "(SELECT \"customer_id\" FROM \"Orders\" WHERE \"total\" > 100) ORDER BY \"name\""));
    }

    /** Through the Planner, Calcite keeps the correlated EXISTS as written: no join, no aggregate. */
    @Test
    void calciteWritesTheCorrelatedExistsAsWritten() throws Exception {
        String sql = Fixture.text(Fixture.toSql(Fixture.rel(EXISTS), SqliteSqlDialect.DEFAULT));
        assertThat(sql).contains("WHERE EXISTS (SELECT *").contains("= \"Customers\".\"customer_id\"")
                .doesNotContain("JOIN").doesNotContain("GROUP BY");
    }

    /** Unlike SELECT DISTINCT, two customers with the same name and country stay two rows. */
    @Test
    void sourceRowsWithTheSameShownValuesAreNotMerged() throws Exception {
        String sameCountry = "SELECT c.\"country\" FROM \"Customers\" AS c WHERE EXISTS (SELECT 1 FROM \"Orders\" AS o "
                + "WHERE o.\"customer_id\" = c.\"customer_id\")";
        List<List<Object>> rows = Fixture.run(Fixture.text(Fixture.toSql(Fixture.rel(sameCountry), SqliteSqlDialect.DEFAULT)));
        assertThat(rows.size()).isGreaterThan((int) rows.stream().distinct().count());
    }

    @Test
    void theExistsFormRunsOnPostgresql() throws Exception {
        String sql = PostgresFixture.toSql(EXISTS.replace("\"Customers\"", "\"public\".\"Customers\"")
                .replace("\"Orders\"", "\"public\".\"Orders\""));
        assertThat(PostgresFixture.run(sql)).hasSize((int) Fixture.run(JOINED).stream().map(r -> r.get(0)).distinct().count());
    }
}
