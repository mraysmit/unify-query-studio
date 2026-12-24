package dev.mars.querystudio.engine.compiler;

import dev.mars.querystudio.engine.catalog.CatalogReader;
import dev.mars.querystudio.engine.dialects.DialectSupport;
import dev.mars.querystudio.engine.dialects.Functions;
import dev.mars.querystudio.testkit.NorthstarDatabase;
import dev.mars.querystudio.testkit.NorthstarPostgres;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every function Expression Builder offers (checklist G27) runs on the database it is offered for: each
 * template, its placeholders filled with Northstar's fields, is compiled by Query Studio and run.
 */
class FunctionsTest {

    /** What each placeholder becomes: a field or a value of the type it asks for. */
    static final Map<String, String> SAMPLES = Map.ofEntries(
            Map.entry("«text»", "\"Orders\".\"status\""), Map.entry("«search»", "'e'"), Map.entry("«replacement»", "'x'"),
            Map.entry("«start»", "1"), Map.entry("«length»", "3"), Map.entry("«number»", "\"Orders\".\"total\""),
            Map.entry("«places»", "2"), Map.entry("«divisor»", "7"), Map.entry("«power»", "2"),
            Map.entry("«date»", "\"Orders\".\"order_date\""), Map.entry("«value»", "\"Orders\".\"status\""),
            Map.entry("«otherwise»", "'none'"), Map.entry("«other»", "'Completed'"),
            Map.entry("«condition»", "\"Orders\".\"total\" > 100"));

    @TempDir
    static Path dir;
    static String sqlite;
    static String postgresql;

    @BeforeAll
    static void databases() {
        sqlite = "jdbc:sqlite:" + NorthstarDatabase.create(dir.resolve("northstar.db"));
        postgresql = NorthstarPostgres.create();
    }

    static String fill(String template) {
        String sql = template;
        for (Map.Entry<String, String> e : SAMPLES.entrySet()) {
            sql = sql.replace(e.getKey(), e.getValue());
        }
        assertThat(sql).as(template).doesNotContain("«");
        return sql;
    }

    /** The functions that failed to compile or run, by name. */
    static List<String> failing(DialectSupport dialect, String url, String orders) throws Exception {
        List<String> failing = new ArrayList<>();
        try (Connection c = DriverManager.getConnection(url)) {
            QueryCompiler compiler = new QueryCompiler(CatalogReader.read(c, dialect), dialect);
            for (Functions.Group group : dialect.functions()) {
                for (Functions.Function f : group.functions()) {
                    try (PreparedStatement ps = c.prepareStatement(compiler.compile(
                            "SELECT " + fill(f.template()) + " AS \"v\" FROM " + orders + " AS \"Orders\"").sql())) {
                        ps.executeQuery().close();
                    } catch (Exception e) {
                        failing.add(f.name() + ": " + e.getMessage());
                    }
                }
            }
        }
        return failing;
    }

    @Test
    void everyFunctionOfferedOnSqliteRunsThere() throws Exception {
        assertThat(failing(DialectSupport.forId("sqlite"), sqlite, "\"Orders\"")).isEmpty();
    }

    @Test
    void everyFunctionOfferedOnPostgresqlRunsThere() throws Exception {
        assertThat(failing(DialectSupport.forId("postgresql"), postgresql, "\"public\".\"Orders\"")).isEmpty();
    }

    @Test
    void theBuilderOffersTheStandardFunctionsInGroups_withoutTheOnesADatabaseLacks() {
        List<String> groups = DialectSupport.forId("postgresql").functions().stream().map(Functions.Group::name).toList();
        assertThat(groups).containsExactly("Text", "Numbers", "Dates and times", "Conversion and conditions", "Aggregates");
        assertThat(names("postgresql")).contains("UPPER", "SUBSTRING", "OVERLAY", "ROUND", "EXTRACT", "COALESCE", "SUM", "COUNT(*)");
        assertThat(names("sqlite")).contains("UPPER", "EXTRACT").doesNotContain("OVERLAY");
    }

    static List<String> names(String dialect) {
        return DialectSupport.forId(dialect).functions().stream().flatMap(g -> g.functions().stream()).map(Functions.Function::name).toList();
    }
}
