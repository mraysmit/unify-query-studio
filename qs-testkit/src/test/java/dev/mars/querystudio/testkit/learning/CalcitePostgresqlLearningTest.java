package dev.mars.querystudio.testkit.learning;

import org.apache.calcite.sql.SqlDialect;
import org.apache.calcite.sql.SqlKind;
import org.apache.calcite.sql.dialect.PostgresqlSqlDialect;
import org.apache.calcite.sql.validate.SqlConformance;
import org.apache.calcite.sql.validate.SqlDelegatingConformance;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What Calcite 1.42 does when it turns a query into PostgreSQL SQL, run against PostgreSQL 18. Each
 * test pins one behaviour the PostgreSQL dialect bundle relies on or corrects, as
 * {@link CalciteSqlGenerationLearningTest} does for SQLite.
 */
class CalcitePostgresqlLearningTest {

    static final SqlDialect STOCK = PostgresqlSqlDialect.DEFAULT;

    static final String SALES_BY_COUNTRY = """
            SELECT c."country", COUNT(o."order_id") AS "orders"
            FROM "public"."Customers" AS c INNER JOIN "public"."Orders" AS o ON c."customer_id" = o."customer_id"
            GROUP BY c."country" ORDER BY COUNT(o."order_id") DESC""";

    @Test
    void tablesInASubSchemaAreWrittenWithTheSchemaName() throws Exception {
        String sql = PostgresFixture.toSql("SELECT \"name\" FROM \"public\".\"Customers\"");
        assertThat(sql).isEqualTo("""
                SELECT "name"
                FROM "public"."Customers\"""");
        assertThat(PostgresFixture.run(sql)).hasSize(12);
    }

    @Test
    void stockPostgresqlDialectSortsAnAggregateByOrdinal() throws Exception {
        String sql = PostgresFixture.toSql(SALES_BY_COUNTRY);
        assertThat(sql).contains("ORDER BY 2 DESC");
        assertThat(PostgresFixture.run(sql).getFirst()).containsExactly("USA", 10L);
    }

    @Test
    void aPlainColumnIsSortedByName_evenWhenItIsNotSelected() throws Exception {
        String sql = PostgresFixture.toSql("""
                SELECT "name" FROM "public"."Customers" ORDER BY "city\"""");
        assertThat(sql).endsWith("FROM \"public\".\"Customers\"\nORDER BY \"city\"");
        assertThat(PostgresFixture.run(sql)).hasSize(12);
    }

    @Test
    void sortingOnAnAggregateThatIsNotSelected_pushesTheQueryIntoASubquery() throws Exception {
        String sql = PostgresFixture.toSql("""
                SELECT c."country"
                FROM "public"."Customers" AS c INNER JOIN "public"."Orders" AS o ON c."customer_id" = o."customer_id"
                GROUP BY c."country" ORDER BY COUNT(o."order_id") DESC""");
        assertThat(sql).contains("FROM (SELECT");
    }

    @Test
    void withTheDatabasesNullCollation_aPlainSortIsWrittenPlainly() throws Exception {
        assertThat(STOCK.getNullCollation().name()).isEqualTo("HIGH");
        assertThat(PostgresFixture.toSql("SELECT \"order_id\", \"total\" FROM \"public\".\"Orders\" ORDER BY \"total\" DESC"))
                .endsWith("ORDER BY \"total\" DESC");
    }

    @Test
    void ansiDateLiteralsAreWrittenAndRun() throws Exception {
        String sql = PostgresFixture.toSql("""
                SELECT "order_id" FROM "public"."Orders" WHERE "order_date" >= DATE '2026-11-01\'""");
        assertThat(sql).contains(">= DATE '2026-11-01'");
        assertThat(PostgresFixture.run(sql)).hasSize(12);
    }

    @Test
    void rightJoinIsKept() throws Exception {
        String sql = PostgresFixture.toSql("""
                SELECT c."name", o."order_id" FROM "public"."Orders" AS o
                RIGHT JOIN "public"."Customers" AS c ON c."customer_id" = o."customer_id\"""");
        assertThat(sql).contains("RIGHT JOIN");
        assertThat(PostgresFixture.run(sql)).hasSize(22);
    }

    @Test
    void stockPostgresqlDialectDeclaresOnlyCountSumMinMaxSupported_thoughPostgresqlHasTheRest() throws Exception {
        List<SqlKind> supported = List.of(SqlKind.COUNT, SqlKind.SUM, SqlKind.MIN, SqlKind.MAX, SqlKind.AVG,
                SqlKind.STDDEV_SAMP, SqlKind.VAR_SAMP, SqlKind.STDDEV_POP, SqlKind.VAR_POP).stream()
                .filter(STOCK::supportsAggregateFunction).toList();
        assertThat(supported).containsExactly(SqlKind.COUNT, SqlKind.SUM, SqlKind.MIN, SqlKind.MAX);
        assertThat(PostgresFixture.run("""
                SELECT AVG(total), STDDEV_SAMP(total), VAR_SAMP(total), STDDEV_POP(total), VAR_POP(total) FROM "Orders\""""))
                .singleElement().satisfies(row -> assertThat(row).doesNotContainNull());
    }

    @Test
    void theConformanceOverrideSortsAHiddenAggregateByExpression_withoutASubquery() throws Exception {
        SqlDialect byExpression = new PostgresqlSqlDialect(PostgresqlSqlDialect.DEFAULT_CONTEXT) {
            final SqlConformance c = new SqlDelegatingConformance(super.getConformance()) {
                @Override public boolean isSortByOrdinal() { return false; }
            };
            @Override public SqlConformance getConformance() { return c; }
        };
        String sql = Fixture.text(Fixture.toSql(PostgresFixture.rel("""
                SELECT c."country"
                FROM "public"."Customers" AS c INNER JOIN "public"."Orders" AS o ON c."customer_id" = o."customer_id"
                GROUP BY c."country" ORDER BY COUNT(o."order_id") DESC""" ), byExpression));
        assertThat(sql).doesNotContain("FROM (SELECT").endsWith("ORDER BY COUNT(\"Orders\".\"order_id\") DESC");
        assertThat(PostgresFixture.run(sql).getFirst()).containsExactly("USA");
    }

    @Test
    void averagesOfWholeNumbersComeBackAsFractions() throws Exception {
        assertThat(PostgresFixture.run("SELECT AVG(\"total\") FROM \"public\".\"Orders\"").getFirst().getFirst())
                .isInstanceOf(java.math.BigDecimal.class);
    }

    @Test
    void textComparisonAndLikeAreBothCaseSensitive() throws Exception {
        assertThat(PostgresFixture.run("SELECT 1 FROM \"Orders\" WHERE status = 'completed'")).isEmpty();
        assertThat(PostgresFixture.run("SELECT 1 FROM \"Customers\" WHERE name LIKE 'amelia%'")).isEmpty();
        assertThat(PostgresFixture.run("SELECT 1 FROM \"Customers\" WHERE name LIKE 'Amelia%'")).hasSize(1);
    }

    @Test
    void aFirstNRowsLimitIsWrittenAsFetch() throws Exception {
        String sql = PostgresFixture.toSql("""
                SELECT "order_id" FROM "public"."Orders" ORDER BY "order_id" FETCH NEXT 3 ROWS ONLY""");
        assertThat(sql).containsAnyOf("FETCH NEXT 3 ROWS ONLY", "LIMIT 3");
        assertThat(PostgresFixture.run(sql)).hasSize(3);
    }
}
