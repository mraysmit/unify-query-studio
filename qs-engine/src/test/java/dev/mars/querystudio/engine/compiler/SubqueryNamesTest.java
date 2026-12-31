package dev.mars.querystudio.engine.compiler;

import dev.mars.querystudio.engine.dialects.DialectSupport;
import org.apache.calcite.sql.parser.SqlParser;
import org.junit.jupiter.api.Test;

import java.sql.DriverManager;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Exercise the SQLite rewrite with the names and values a caller actually reads. */
class SubqueryNamesTest {
    private static void checkRow(String sql, List<String> labels, List<Integer> values) throws Exception {
        var parsed = SqlParser.create(sql).parseQuery();
        var dialect = DialectSupport.forId("sqlite").sqlDialect();
        String rewritten = SubqueryNames.keep(parsed).toSqlString(dialect).getSql();
        try (var db = DriverManager.getConnection("jdbc:sqlite::memory:");
             var statement = db.createStatement();
             var rows = statement.executeQuery(rewritten)) {
            var metadata = rows.getMetaData();
            assertThat(metadata.getColumnCount()).isEqualTo(labels.size());
            assertThat(rows.next()).as(rewritten).isTrue();
            for (int i = 0; i < labels.size(); i++) {
                assertThat(metadata.getColumnLabel(i + 1)).isEqualTo(labels.get(i));
                assertThat(rows.getObject(i + 1)).as(rewritten).isEqualTo(values.get(i));
            }
            assertThat(rows.next()).isFalse();
        }
    }

    @Test
    void orderedSourcesKeepTheLabelsOfQualifiedFieldsAndExpressions() throws Exception {
        checkRow("""
                SELECT a."TrUe", a."n", b."m", a."false" + 1 AS "false"
                FROM (SELECT 7 AS "TrUe", 3 AS "false", 5 AS "n" ORDER BY 3) AS a
                CROSS JOIN (SELECT 9 AS "m") AS b
                WHERE a."TrUe" > 0 ORDER BY 1
                """, List.of("TrUe", "n", "m", "false"), List.of(7, 5, 9, 4));
    }

    @Test
    void caseGroupingAndHavingUseTheRenamedColumnWithinItsScope() throws Exception {
        checkRow("""
                SELECT CASE WHEN "true" > 0 THEN "false" ELSE 0 END AS "result",
                       (SELECT "true" FROM (SELECT 11 AS "true") AS i) AS "nested"
                FROM (SELECT 1 AS "true", 8 AS "false") AS d
                GROUP BY "true", "false" HAVING MAX("false") > 2
                """, List.of("result", "nested"), List.of(8, 11));
    }

    @Test
    void aCaseElseReadsTheRenamedColumnBesideAnUnaliasedExpression() throws Exception {
        checkRow("""
                SELECT CASE WHEN a."true" = 1 THEN 0 ELSE a."false" END AS "result"
                FROM (SELECT 2 AS "true", 3 + 4, 8 AS "false") AS a
                """, List.of("result"), List.of(8));
    }

    @Test
    void anUnaliasedUnionKeepsTheFirstArmsColumnName() throws Exception {
        checkRow("""
                SELECT "n" FROM (SELECT 3 AS "n" UNION ALL SELECT 4 AS "m")
                WHERE "n" = 4
                """, List.of("n"), List.of(4));
    }

    @Test
    void anOrderedUnionKeepsItsOwnOutputNames() throws Exception {
        checkRow("""
                SELECT u."n" FROM (SELECT 3 AS "n" UNION ALL SELECT 4 AS "n" ORDER BY 1) AS u
                WHERE u."n" = 4
                """, List.of("n"), List.of(4));
    }

    @Test
    void aJoinOnTwoRenamedColumnsStillMatchesTheRightRow() throws Exception {
        checkRow("""
                SELECT a."true", b."false" FROM (SELECT 5 AS "true") AS a
                JOIN (SELECT 5 AS "false") AS b ON a."true" = b."false"
                """, List.of("true", "false"), List.of(5, 5));
    }

    @Test
    void aGeneratedAliasCannotShadowAnExistingOutputColumn() throws Exception {
        checkRow("""
                SELECT a."true", a."true_" FROM (SELECT 5 AS "true", 9 AS "true_") AS a
                """, List.of("true", "true_"), List.of(5, 9));
    }
}
