package dev.mars.querystudio.engine.compiler;

import dev.mars.querystudio.engine.catalog.CatalogReader;
import dev.mars.querystudio.engine.dialects.DialectSupport;
import dev.mars.querystudio.testkit.NorthstarDatabase;
import org.apache.calcite.schema.SchemaPlus;
import org.apache.calcite.sql.type.SqlTypeName;
import org.apache.calcite.tools.Frameworks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Saved queries are views to Calcite, in the {@code queries} schema and named by their ID, so a
 * query can use one as a source, as Access does. Calcite expands the view, so the target SQL is
 * complete without them.
 */
class SavedQuerySchemaTest {

    @TempDir
    static Path dir;
    static final DialectSupport SQLITE = DialectSupport.forId("sqlite");
    static QueryCompiler compiler;
    static SchemaPlus schema;
    static Path db;

    static final Map<String, String> SAVED = Map.of(
            "big", "SELECT \"Orders\".\"customer_id\", \"Orders\".\"total\" FROM \"Orders\" WHERE \"Orders\".\"total\" >= 100",
            "bigger", "SELECT \"b\".\"customer_id\", \"b\".\"total\" FROM \"queries\".\"big\" AS \"b\" WHERE \"b\".\"total\" >= 300",
            "loop", "SELECT \"l\".\"total\" FROM \"queries\".\"loop\" AS \"l\"",
            "prompt", "SELECT \"Orders\".\"total\" FROM \"Orders\" WHERE \"Orders\".\"total\" >= :MinTotal",
            "promptAbove", "SELECT \"p\".\"total\" FROM \"queries\".\"prompt\" AS \"p\" WHERE \"p\".\"total\" < :MaxTotal");

    @BeforeAll
    static void setUp() throws Exception {
        db = NorthstarDatabase.create(dir.resolve("northstar.db"));
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db)) {
            schema = CatalogReader.read(c, SQLITE);
        }
        SavedQuerySchema.attach(schema, SQLITE, new SavedQuerySchema.Source() {
            @Override
            public Set<String> ids() {
                return SAVED.keySet();
            }

            @Override
            public Optional<String> sql(String id) {
                return Optional.ofNullable(SAVED.get(id));
            }
        });
        compiler = new QueryCompiler(schema, SQLITE);
    }

    static List<List<Object>> runSql(String sql) throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db)) {
            return QueryCompilerTest.rows(c.createStatement().executeQuery(sql));
        }
    }

    @Test
    void calciteLookupsReuseTheViewAndReturnNoEntryForAMissingQuery() {
        var views = schema.subSchemas().get(SavedQuerySchema.NAME).unwrap(SavedQuerySchema.class).tables();
        var named = views.getIgnoreCase("big");
        assertThat(named.name()).isEqualTo("big");
        assertThat(named.entity()).isSameAs(views.get("big"));
        assertThat(views.getIgnoreCase("missing")).isNull();
        assertThat(views.get("missing")).isNull();
    }

    @Test
    void validationOfAnAssembledQueryReportsARecursiveSource() throws Exception {
        String sql = "SELECT * FROM \"queries\".\"loop\"";
        var query = org.apache.calcite.sql.parser.SqlParser.create(sql).parseQuery();
        var compiled = org.assertj.core.api.Assertions.catchThrowableOfType(CompilationException.class,
                () -> compiler.compile(sql));
        assertThat(compiled).hasMessage("The saved query loop uses itself, directly or through another query.");
        assertThatThrownBy(() -> compiler.validate(query)).isInstanceOfSatisfying(CompilationException.class,
                e -> assertThat(e.diagnostics()).isEqualTo(compiled.diagnostics()));
    }

    @Test
    void aSavedQueryIsASourceNamedByItsId_expandedIntoTheTargetSql() throws Exception {
        CompiledQuery q = compiler.compile("""
                SELECT "Customers"."name", "Big orders"."total"
                FROM "Customers" INNER JOIN "queries"."big" AS "Big orders" ON "Customers"."customer_id" = "Big orders"."customer_id"
                ORDER BY "Big orders"."total\"""");
        assertThat(q.columns()).extracting(ResultColumn::name).containsExactly("name", "total");
        assertThat(q.sql()).doesNotContain("queries").contains("FROM \"Orders\"").contains(">= 100");
        assertThat(q.references()).extracting(FieldReference::table).doesNotContain(List.of("queries", "big"))
                .contains(List.of("Orders"), List.of("Customers"));
        assertThat(runSql(q.sql())).isNotEmpty().isEqualTo(runSql("""
                SELECT c.name, o.total FROM Customers c JOIN Orders o ON c.customer_id = o.customer_id
                WHERE o.total >= 100 ORDER BY o.total"""));
    }

    @Test
    void aSavedQueryCanUseAnotherSavedQuery() throws Exception {
        CompiledQuery q = compiler.compile("SELECT \"x\".\"total\" FROM \"queries\".\"bigger\" AS \"x\"");
        assertThat(runSql(q.sql())).isNotEmpty()
                .isEqualTo(runSql("SELECT total FROM Orders WHERE total >= 100 AND total >= 300"));
    }

    @Test
    void anUnknownSavedQueryIsNotFound() {
        assertThatThrownBy(() -> compiler.compile("SELECT \"x\".\"total\" FROM \"queries\".\"nope\" AS \"x\""))
                .isInstanceOf(CompilationException.class).hasMessageContaining("nope");
    }

    @Test
    void aSavedQueryThatUsesItselfIsRefused() {
        assertThatThrownBy(() -> compiler.compile("SELECT \"x\".\"total\" FROM \"queries\".\"loop\" AS \"x\""))
                .isInstanceOf(CompilationException.class).hasMessageContaining("uses itself");
    }

    @Test
    void aPlannerWithoutTheParameterRegistryCannotSilentlyLoseSavedQueryParameters() throws Exception {
        String sql = "SELECT \"total\" FROM \"queries\".\"prompt\"";
        try (var planner = Frameworks.getPlanner(Frameworks.newConfigBuilder()
                .defaultSchema(schema).parserConfig(QueryCompiler.CANONICAL).build())) {
            var validated = planner.validate(planner.parse(sql));
            assertThatThrownBy(() -> planner.rel(validated))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("QueryCompiler.compile");
        }
        assertThat(compiler.compile(sql).queryParameters()).extracting(QueryParameter::name).containsExactly("MinTotal");
    }

    @Test
    void aSavedQueryWithParametersIsASource_itsParametersAreAskedForAfterTheQuerysOwn() throws Exception {
        CompiledQuery q = compiler.compile("SELECT \"x\".\"total\" FROM \"queries\".\"prompt\" AS \"x\" WHERE \"x\".\"total\" < :MaxTotal");
        assertThat(q.queryParameters()).extracting(QueryParameter::name).containsExactly("MaxTotal", "MinTotal");
        assertThat(q.queryParameters()).extracting(p -> p.type().getSqlTypeName())
                .containsExactly(SqlTypeName.BIGINT, SqlTypeName.BIGINT);
        assertThat(q.sql()).contains(">= :MinTotal").contains("< :MaxTotal").doesNotContain("?");
        assertThat(run(q.bind(Map.of("MinTotal", 100, "MaxTotal", 300)))).isNotEmpty()
                .containsExactlyInAnyOrderElementsOf(runSql("SELECT total FROM Orders WHERE total >= 100 AND total < 300"));
    }

    @Test
    void aNameUsedByTheQueryAndBySavedQueryItUsesIsOneParameter() throws Exception {
        CompiledQuery q = compiler.compile("SELECT \"x\".\"total\" FROM \"queries\".\"prompt\" AS \"x\" WHERE \"x\".\"total\" <> :MinTotal");
        assertThat(q.queryParameters()).extracting(QueryParameter::name).containsExactly("MinTotal");
        assertThat(run(q.bind(Map.of("MinTotal", 179)))).isNotEmpty()
                .containsExactlyInAnyOrderElementsOf(runSql("SELECT total FROM Orders WHERE total >= 179 AND total <> 179"));
    }

    @Test
    void aSavedQueryWithParametersCanBeUsedByAnotherSavedQuery_eachMarkerKeepsItsName() throws Exception {
        CompiledQuery q = compiler.compile("SELECT \"y\".\"total\" FROM \"queries\".\"promptAbove\" AS \"y\" WHERE \"y\".\"total\" <> :Not");
        // The order the queries are read in: the query, then the saved queries it uses, outer before inner.
        assertThat(q.queryParameters()).extracting(QueryParameter::name).containsExactly("Not", "MaxTotal", "MinTotal");
        assertThat(run(q.bind(Map.of("Not", 248, "MinTotal", 100, "MaxTotal", 300)))).isNotEmpty()
                .containsExactlyInAnyOrderElementsOf(runSql("SELECT total FROM Orders WHERE total >= 100 AND total < 300 AND total <> 248"));
    }

    /** Runs the SQL for preview runs, with its bind values. */
    static List<List<Object>> run(CompiledQuery q) throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db);
             PreparedStatement ps = c.prepareStatement(q.targetSql())) {
            for (int i = 0; i < q.parameters().size(); i++) {
                BoundValue p = q.parameters().get(i);
                SQLITE.binder().bind(ps, i + 1, p.value(), p.type());
            }
            return QueryCompilerTest.rows(ps.executeQuery());
        }
    }
}
