package dev.mars.querystudio.engine.compiler;

import dev.mars.querystudio.engine.catalog.CatalogReader;
import dev.mars.querystudio.engine.dialects.DialectSupport;
import dev.mars.querystudio.testkit.NorthstarDatabase;
import org.apache.calcite.sql.SqlNode;
import org.apache.calcite.sql.SqlSelect;
import org.apache.calcite.sql.dialect.CalciteSqlDialect;
import org.apache.calcite.sql.fun.SqlStdOperatorTable;
import org.apache.calcite.sql.parser.SqlParser;
import org.apache.calcite.sql.parser.SqlParserPos;
import org.apache.calcite.sql.type.SqlTypeName;
import org.apache.calcite.util.Litmus;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Named parameters, written {@code :name} (standard SQL's host-variable form): typed by Calcite
 * from where they are used, kept by name in the complete SQL, and bound from values at run time.
 */
class NamedParametersTest {

    @TempDir
    static Path dir;
    static final DialectSupport SQLITE = DialectSupport.forId("sqlite");
    static QueryCompiler compiler;
    static Path db;

    /** Runs compiled SQL with its parameters, bound by the dialect's binder. */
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

    @BeforeAll
    static void setUp() throws Exception {
        db = NorthstarDatabase.create(dir.resolve("northstar.db"));
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db)) {
            compiler = new QueryCompiler(CatalogReader.read(c, SQLITE), SQLITE);
        }
    }

    static final String BY_TOTAL_AND_STATUS = """
            SELECT "Orders"."order_id" FROM "Orders"
            WHERE "Orders"."total" >= :MinTotal AND "Orders"."status" = :Status
            ORDER BY "Orders"."order_id\"""";

    @Test
    void markingTurnsNamesIntoMarkers_andLeavesQuotedTextAlone() {
        NamedParameters.Marked m = NamedParameters.mark("SELECT ':Not' AS \":nor\" FROM t WHERE a = :A AND b > :b_2 OR c = :A");
        assertThat(m.sql()).isEqualTo("SELECT ':Not' AS \":nor\" FROM t WHERE a = ? AND b > ? OR c = ?");
        assertThat(m.names()).containsExactly("A", "b_2", "A");
    }

    @Test
    void markingAndRestoringPreserveCommentsCastsAndArithmetic() {
        String sql = ":_base::integer - :Δ2 / :factor /* :not ? */ -- :ignored ?\n+ :last -- :end";
        var marked = NamedParameters.mark(sql);
        assertThat(marked.names()).containsExactly("_base", "Δ2", "factor", "last");
        assertThat(marked.sql()).isEqualTo("?::integer - ? / ? /* :not ? */ -- :ignored ?\n+ ? -- :end");
        assertThat(NamedParameters.unmark(marked.sql(), List.of(0, 1, 2, 3), marked.names()::get)).isEqualTo(sql);
    }

    @Test
    void incompleteInputOnlyMarksNamesOutsideUnfinishedQuotesAndComments() {
        for (var suffix : List.of(":", ":7", "-", "/", "/* :hidden ?", "'unfinished :hidden ?", "\"name :hidden ?")) {
            var marked = NamedParameters.mark(":value " + suffix);
            assertThat(marked.names()).containsExactly("value");
            assertThat(marked.sql()).isEqualTo("? " + suffix);
        }
    }

    @Test
    void unmarkFollowsTheRecordedOrderAndLeavesUnassignedQuestionMarksAlone() {
        assertThat(NamedParameters.unmark("? + ? + ?", List.of(1, 0), List.of("a", "b")::get))
                .isEqualTo(":b + :a + ?");
    }

    @Test
    void aPositionInTheMarkedSqlMapsBackToTheTextAsWritten() {
        // "a = :Min AND b > :b_2 OR 0" marks as "a = ? AND b > ? OR 0".
        NamedParameters.Marked m = NamedParameters.mark("a = :Min AND b > :b_2 OR 0");
        assertThat(m.original(0)).isZero();
        assertThat(m.original(4)).isEqualTo(4);   // the first marker is where :Min starts
        assertThat(m.original(5)).isEqualTo(8);   // the text after it moves by "Min".length()
        assertThat(m.original(14)).isEqualTo(17); // the second marker is where :b_2 starts
        assertThat(m.original(19)).isEqualTo(25); // the 0, after both
        assertThat(m.original(m.sql().length())).isEqualTo(26); // the end maps to the end
    }

    @Test
    void aBareQuestionMarkIsRefused_parametersHaveNames() {
        assertThatThrownBy(() -> NamedParameters.mark("SELECT a FROM t WHERE a = ?"))
                .isInstanceOf(ParameterException.class).hasMessageContaining(":name");
    }

    /** An expression parsed on its own, as a grid cell is, with its parameters named. */
    static SqlNode named(String expression) throws Exception {
        NamedParameters.Marked m = NamedParameters.mark(expression);
        return m.named(SqlParser.create(m.sql(), QueryCompiler.CANONICAL).parseExpression());
    }

    @Test
    void aParsedNodeKeepsItsParametersNames_soPiecesParsedApartAreWrittenWithThem() throws Exception {
        // Each marker is number 0 in its own parse; only its name tells them apart.
        SqlNode both = SqlStdOperatorTable.AND.createCall(SqlParserPos.ZERO,
                named("\"total\" >= :Min"), named("\"status\" = :Status"));
        assertThat(both.toSqlString(CalciteSqlDialect.DEFAULT).getSql()).isEqualTo("\"total\" >= :Min AND \"status\" = :Status");
        assertThat(named("1 + :Min").clone(SqlParserPos.ZERO).toString()).isEqualTo("1 + :Min");
    }

    @Test
    void theSameNameIsTheSameParameter_whereverItWasParsed() throws Exception {
        assertThat(named(":A").equalsDeep(named(":A"), Litmus.IGNORE)).isTrue();
        assertThat(named(":A").equalsDeep(named(":B"), Litmus.IGNORE)).isFalse();
        assertThat(named(":A").equalsDeep(named("\"A\""), Litmus.IGNORE)).isFalse();
    }

    @Test
    void aQueryAssembledFromNamedPiecesIsValidated_theirTypesFromWhereTheyAreUsed() throws Exception {
        SqlSelect select = (SqlSelect) SqlParser.create("SELECT * FROM \"Orders\"", QueryCompiler.CANONICAL).parseQuery();
        select.setWhere(named("\"Orders\".\"total\" >= :Min"));
        compiler.validate(select);
    }

    @Test
    void parametersAreTypedFromWhereTheyAreUsed_andKeptByNameInTheCompleteSql() {
        CompiledQuery q = compiler.compile(BY_TOTAL_AND_STATUS);
        assertThat(q.queryParameters()).extracting(QueryParameter::name).containsExactly("MinTotal", "Status");
        assertThat(q.queryParameters()).extracting(p -> p.type().getSqlTypeName())
                .containsExactly(SqlTypeName.BIGINT, SqlTypeName.VARCHAR);
        assertThat(q.sql()).contains("WHERE \"total\" >= :MinTotal AND \"status\" = :Status");
    }

    @Test
    void theSameParameterUsedTwiceIsAskedForOnce() {
        CompiledQuery q = compiler.compile("""
                SELECT "Orders"."order_id" FROM "Orders" WHERE "Orders"."total" >= :Limit OR "Orders"."customer_id" >= :Limit""");
        assertThat(q.queryParameters()).extracting(QueryParameter::name).containsExactly("Limit");
        assertThat(q.sql()).contains(">= :Limit OR").endsWith(">= :Limit");
    }

    @Test
    void aParameterUsedAsTwoTypesIsRefused() {
        assertThatThrownBy(() -> compiler.compile("""
                SELECT "Orders"."order_id" FROM "Orders" WHERE "Orders"."total" >= :X AND "Orders"."status" = :X"""))
                .isInstanceOf(CompilationException.class).hasMessageContaining(":X");
    }

    @Test
    void boundValuesRunTheQuery_withTheRowsOfTheSameQueryWrittenWithValues() throws Exception {
        CompiledQuery bound = compiler.compile(BY_TOTAL_AND_STATUS).bind(java.util.Map.of("MinTotal", 100, "Status", "Completed"));
        assertThat(run(bound)).isNotEmpty().isEqualTo(run(compiler.compile("""
                SELECT "Orders"."order_id" FROM "Orders"
                WHERE "Orders"."total" >= 100 AND "Orders"."status" = 'Completed'
                ORDER BY "Orders"."order_id\"""")));
    }

    @Test
    void anExistsSubqueryPromptsForItsParametersAndBindsItsValues_asTheQueryItselfDoes() throws Exception {
        // Unique Records (G36) puts the other sources and the criteria in a correlated EXISTS. Found by
        // DesignRoundTripProperties.
        CompiledQuery q = compiler.compile("""
                SELECT "Customers"."name" FROM "Customers"
                WHERE EXISTS (SELECT * FROM "Orders" WHERE "Customers"."customer_id" = "Orders"."customer_id"
                AND "Orders"."total" >= :MinTotal AND "Orders"."status" = 'Completed')
                ORDER BY "Customers"."name\"""");
        assertThat(q.queryParameters()).extracting(QueryParameter::name).containsExactly("MinTotal");
        assertThat(q.targetSql()).doesNotContain("Completed");
        // Saved queries record the fields they read, for drift: those in EXISTS too.
        assertThat(q.references()).extracting(r -> r.table().getLast() + "." + r.column()).containsExactlyInAnyOrder(
                "Customers.name", "Customers.customer_id", "Orders.customer_id", "Orders.total", "Orders.status");
        assertThat(run(q.bind(java.util.Map.of("MinTotal", 100)))).isNotEmpty().isEqualTo(run(compiler.compile("""
                SELECT DISTINCT "Customers"."name" FROM "Customers"
                INNER JOIN "Orders" ON "Customers"."customer_id" = "Orders"."customer_id"
                WHERE "Orders"."total" >= 100 AND "Orders"."status" = 'Completed'
                ORDER BY "Customers"."name\"""")));
    }

    @Test
    void valuesAreCheckedAgainstTheParameterTypes() throws Exception {
        CompiledQuery q = compiler.compile(BY_TOTAL_AND_STATUS);
        assertThatThrownBy(() -> q.bind(java.util.Map.of("Status", "Completed")))
                .isInstanceOf(ParameterException.class).hasMessageContaining(":MinTotal");
        assertThatThrownBy(() -> q.bind(java.util.Map.of("MinTotal", "lots", "Status", "Completed")))
                .isInstanceOf(ParameterException.class).hasMessageContaining(":MinTotal").hasMessageContaining("number");

        CompiledQuery dated = compiler.compile("""
                SELECT "Orders"."order_id" FROM "Orders" WHERE "Orders"."order_date" >= :From ORDER BY "Orders"."order_id\"""");
        assertThat(run(dated.bind(java.util.Map.of("From", "2026-10-15")))).isNotEmpty();
        assertThatThrownBy(() -> dated.bind(java.util.Map.of("From", "15/10/2026")))
                .isInstanceOf(ParameterException.class).hasMessageContaining("date");
        Map<String, Object> nothing = new HashMap<>();
        nothing.put("From", null);
        assertThat(run(dated.bind(nothing))).as("NULL matches no row").isEmpty();
    }

    @Test
    void aQueryWithoutParametersHasNone_andTextLiteralsAreNotParameters() {
        CompiledQuery q = compiler.compile("SELECT \"Orders\".\"order_id\" FROM \"Orders\" WHERE \"Orders\".\"status\" = 'a:b'");
        assertThat(q.queryParameters()).isEmpty();
        assertThat(q.sql()).contains("'a:b'");
        assertThat(q.bind(java.util.Map.of()).parameters()).hasSize(1);
        assertThat(List.of(q.bind(java.util.Map.of()).parameters().getFirst().value().toString())).containsExactly("a:b");
    }
    /** Compiles with parameter types declared, as the Parameters dialog declares them. */
    static CompiledQuery compile(String sql, java.util.Map<String, String> types) {
        return compiler.withParameterTypes(types).compile(sql);
    }

    @Test
    void aDeclaredTypeIsCastAtEveryUse_asAccesssQueryParametersDeclareIt() throws Exception {
        CompiledQuery q = compile("SELECT \"order_id\" FROM \"Orders\" WHERE \"total\" >= :Low AND \"order_id\" > :Low",
                java.util.Map.of("Low", "DECIMAL"));
        assertThat(q.queryParameters()).extracting(p -> p.type().getSqlTypeName()).containsExactly(SqlTypeName.DECIMAL);
        assertThat(q.sql()).contains("CAST(:Low AS DECIMAL(19, 6))");
        assertThatThrownBy(() -> q.bind(java.util.Map.of("Low", "lots"))).isInstanceOf(ParameterException.class)
                .hasMessage("The value for :Low must be a number.");
        assertThat(compile("SELECT \"order_id\" FROM \"Orders\" WHERE \"order_date\" >= :From", java.util.Map.of("From", "DATE"))
                .queryParameters()).extracting(p -> p.type().getSqlTypeName()).containsExactly(SqlTypeName.DATE);
    }

    @Test
    void aParameterAloneInTheSelectListIsText_unlessItIsDeclared_asInAccess() throws Exception {
        CompiledQuery text = compile("SELECT :Note AS \"note\", \"order_id\" FROM \"Orders\"", java.util.Map.of());
        assertThat(text.queryParameters()).extracting(p -> p.type().getSqlTypeName()).containsExactly(SqlTypeName.VARCHAR);
        assertThat(text.sql()).contains("CAST(:Note AS TEXT)"); // SQLite writes text casts as TEXT
        CompiledQuery number = compile("SELECT :Note, \"order_id\" FROM \"Orders\"", java.util.Map.of("Note", "INTEGER"));
        assertThat(number.queryParameters()).extracting(p -> p.type().getSqlTypeName()).containsExactly(SqlTypeName.INTEGER);
        assertThat(number.sql()).contains("CAST(:Note AS INTEGER)").doesNotContain("TEXT");
    }

    @Test
    void aDeclaredTypeMustBeOneTheDesignerOffers() {
        assertThatThrownBy(() -> compile("SELECT \"order_id\" FROM \"Orders\" WHERE \"total\" > :X", java.util.Map.of("X", "MONEY")))
                .isInstanceOf(CompilationException.class)
                .hasMessageContaining("MONEY is not a type a parameter can be declared as.");
    }
}
