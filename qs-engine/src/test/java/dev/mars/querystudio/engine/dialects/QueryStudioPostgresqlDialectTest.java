package dev.mars.querystudio.engine.dialects;

import org.apache.calcite.config.NullCollation;
import org.apache.calcite.sql.SqlDialect;
import org.apache.calcite.sql.SqlKind;
import org.apache.calcite.sql.SqlLiteral;
import org.apache.calcite.sql.SqlNode;
import org.apache.calcite.sql.dialect.PostgresqlSqlDialect;
import org.apache.calcite.sql.parser.SqlParserPos;
import org.apache.calcite.util.DateString;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Corrections to Calcite's PostgresqlSqlDialect found in phase 5 (CalcitePostgresqlLearningTest). */
class QueryStudioPostgresqlDialectTest {

    final SqlDialect dialect = QueryStudioPostgresqlDialect.INSTANCE;

    @Test
    void isCalcitesPostgresqlDialect() {
        assertThat(dialect).isInstanceOf(PostgresqlSqlDialect.class);
    }

    @Test
    void sortsByExpressionNotOrdinal() {
        // Ordinal ORDER BY forces a subquery when sorting on a hidden aggregate, as on SQLite.
        assertThat(PostgresqlSqlDialect.DEFAULT.getConformance().isSortByOrdinal()).isTrue();
        assertThat(dialect.getConformance().isSortByOrdinal()).isFalse();
    }

    @Test
    void declaresTheAggregatesPostgresqlHas_soTheCompilerRewritesNone() {
        for (SqlKind kind : List.of(SqlKind.COUNT, SqlKind.SUM, SqlKind.MIN, SqlKind.MAX, SqlKind.AVG,
                SqlKind.STDDEV_SAMP, SqlKind.VAR_SAMP, SqlKind.STDDEV_POP, SqlKind.VAR_POP)) {
            assertThat(dialect.supportsAggregateFunction(kind)).as(kind.name()).isTrue();
        }
    }

    @Test
    void writesValuesWithoutAnAlias_soAQueryWithoutFromHasNone() {
        assertThat(PostgresqlSqlDialect.DEFAULT.supportsAliasedValues()).isTrue();
        assertThat(dialect.supportsAliasedValues()).isFalse();
    }

    @Test
    void nullsSortHighAsInPostgresql() {
        assertThat(dialect.getNullCollation()).isEqualTo(NullCollation.HIGH);
    }

    @Test
    void writesStandardDateLiterals_whichPostgresqlAccepts() {
        SqlNode date = SqlLiteral.createDate(new DateString("2026-11-01"), SqlParserPos.ZERO);
        assertThat(date.toSqlString(c -> c.withDialect(dialect)).getSql()).isEqualTo("DATE '2026-11-01'");
    }
}
