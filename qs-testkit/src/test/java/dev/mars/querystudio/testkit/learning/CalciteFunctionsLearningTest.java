package dev.mars.querystudio.testkit.learning;

import org.apache.calcite.sql.dialect.SqliteSqlDialect;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 6 spike: the functions Expression Builder can offer (checklist G27). Calcite's dialects do not
 * say which standard functions a database runs, so these tests find out: each candidate is compiled by
 * Calcite with the stock dialect and run on the database, and the ones that fail are pinned.
 */
class CalciteFunctionsLearningTest {

    /** Candidate standard functions by category, each as a call Calcite validates against Orders. */
    static final Map<String, String> CANDIDATES = new LinkedHashMap<>();

    static {
        // Text
        CANDIDATES.put("UPPER", "UPPER(\"status\")");
        CANDIDATES.put("LOWER", "LOWER(\"status\")");
        CANDIDATES.put("TRIM", "TRIM(\"status\")");
        CANDIDATES.put("SUBSTRING", "SUBSTRING(\"status\" FROM 1 FOR 3)");
        CANDIDATES.put("CHAR_LENGTH", "CHAR_LENGTH(\"status\")");
        CANDIDATES.put("POSITION", "POSITION('e' IN \"status\")");
        CANDIDATES.put("OVERLAY", "OVERLAY(\"status\" PLACING 'x' FROM 1 FOR 1)");
        CANDIDATES.put("||", "\"status\" || '!'");
        // Numbers
        CANDIDATES.put("ABS", "ABS(\"total\")");
        CANDIDATES.put("ROUND", "ROUND(\"total\" / 7.0, 2)");
        CANDIDATES.put("FLOOR", "FLOOR(\"total\" / 7.0)");
        CANDIDATES.put("CEIL", "CEIL(\"total\" / 7.0)");
        CANDIDATES.put("MOD", "MOD(\"total\", 7)");
        CANDIDATES.put("POWER", "POWER(\"total\", 2)");
        CANDIDATES.put("SQRT", "SQRT(\"total\")");
        CANDIDATES.put("EXP", "EXP(1)");
        CANDIDATES.put("LN", "LN(\"total\")");
        // Dates and times
        CANDIDATES.put("CURRENT_DATE", "CURRENT_DATE");
        CANDIDATES.put("CURRENT_TIMESTAMP", "CURRENT_TIMESTAMP");
        CANDIDATES.put("EXTRACT", "EXTRACT(YEAR FROM \"order_date\")");
        // Conversion and conditions
        CANDIDATES.put("CAST", "CAST(\"total\" AS VARCHAR)");
        CANDIDATES.put("CASE", "CASE WHEN \"total\" > 100 THEN 'big' ELSE 'small' END");
        CANDIDATES.put("COALESCE", "COALESCE(\"status\", 'none')");
        CANDIDATES.put("NULLIF", "NULLIF(\"status\", 'Completed')");
    }

    /** Pinned: what fails on SQLite with Calcite's stock dialect. */
    @Test
    void whichCandidatesRunOnSqlite() {
        TreeSet<String> failing = new TreeSet<>();
        CANDIDATES.forEach((name, call) -> {
            try {
                String sql = Fixture.text(Fixture.toSql(Fixture.rel("SELECT " + call + " AS \"v\" FROM \"Orders\""),
                        SqliteSqlDialect.DEFAULT));
                Fixture.run(sql);
            } catch (Exception e) {
                failing.add(name);
            }
        });
        // CAST writes VARCHAR's character set, which SQLite cannot parse; COALESCE on text is rewritten by
        // Calcite into a CASE with that CAST. SQLite has no EXTRACT and no OVERLAY syntax.
        assertThat(failing).containsExactly("CAST", "COALESCE", "EXTRACT", "OVERLAY");
    }

    /** Pinned: every candidate runs on PostgreSQL with Calcite's stock dialect. */
    @Test
    void whichCandidatesRunOnPostgresql() {
        TreeSet<String> failing = new TreeSet<>();
        CANDIDATES.forEach((name, call) -> {
            try {
                PostgresFixture.run(PostgresFixture.toSql("SELECT " + call + " AS \"v\" FROM \"public\".\"Orders\""));
            } catch (Exception e) {
                failing.add(name);
            }
        });
        assertThat(failing).isEqualTo(new TreeSet<>());
    }
}
