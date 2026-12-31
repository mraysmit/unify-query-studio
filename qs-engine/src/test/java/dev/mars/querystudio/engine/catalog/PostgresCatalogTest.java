package dev.mars.querystudio.engine.catalog;

import dev.mars.querystudio.engine.dialects.DialectSupport;
import dev.mars.querystudio.testkit.NorthstarPostgres;
import org.apache.calcite.jdbc.JavaTypeFactoryImpl;
import org.apache.calcite.rel.RelReferentialConstraint;
import org.apache.calcite.schema.Schema;
import org.apache.calcite.schema.SchemaPlus;
import org.apache.calcite.schema.Table;
import org.apache.calcite.schema.lookup.LikePattern;
import org.apache.calcite.sql.type.SqlTypeName;
import org.apache.calcite.tools.Frameworks;
import org.apache.calcite.tools.Planner;
import org.apache.calcite.util.mapping.IntPair;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A database with schemas: each schema the user can see is a Calcite sub-schema, so a table is named
 * by schema and table ({@code "public"."Orders"}), and two schemas may each have a table of the same
 * name. PostgreSQL's own schemas are hidden.
 */
class PostgresCatalogTest {

    static final DialectSupport POSTGRESQL = DialectSupport.forId("postgresql");
    static final JavaTypeFactoryImpl TYPES = new JavaTypeFactoryImpl();
    static String url;
    static SchemaPlus root;

    @BeforeAll
    static void readNorthstar() throws Exception {
        url = NorthstarPostgres.create();
        try (Connection c = DriverManager.getConnection(url)) {
            for (String ddl : List.of(
                    "CREATE VIEW \"Big orders\" AS SELECT order_id, total * 2 AS doubled FROM \"Orders\"",
                    "CREATE TABLE line_items (x integer)",
                    "CREATE TABLE \"lineXitems\" (y text)",
                    "CREATE SCHEMA sales",
                    "CREATE TABLE sales.\"Orders\" (ref text PRIMARY KEY, amount numeric(10, 2))",
                    "CREATE TABLE sales.\"Targets\" (customer_id integer REFERENCES \"Customers\", target integer)")) {
                c.createStatement().execute(ddl);
            }
            root = CatalogReader.read(c, POSTGRESQL);
        }
    }

    static Table table(String schema, String name) {
        return root.subSchemas().get(schema).tables().get(name);
    }

    @Test
    void eachSchemaIsASubSchema_andTheRootHoldsNoTables() {
        assertThat(root.tables().getNames(LikePattern.any())).isEmpty();
        assertThat(root.subSchemas().getNames(LikePattern.any())).containsExactlyInAnyOrder("public", "sales");
    }

    @Test
    void aSchemasTablesAndViewsAreItsTables() {
        assertThat(root.subSchemas().get("public").tables().getNames(LikePattern.any())).containsExactlyInAnyOrder(
                "Customers", "Orders", "OrderItems", "Products", "Big orders", "line_items", "lineXitems");
        assertThat(table("public", "Big orders").getJdbcTableType()).isEqualTo(Schema.TableType.VIEW);
        assertThat(((CatalogTable) table("sales", "Targets")).qualifiedName()).containsExactly("sales", "Targets");
    }

    @Test
    void quotedNamesWithDifferentCaseRemainDistinctInForeignKeys() throws Exception {
        try (var connection = DriverManager.getConnection(url);
             var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute("CREATE TABLE sales.orders (ref text, \"Ref\" text PRIMARY KEY)");
            statement.execute("CREATE TABLE sales.lines (id text REFERENCES sales.orders(\"Ref\"))");
            var schema = CatalogReader.read(connection, POSTGRESQL).subSchemas().get("sales");
            assertThat(schema.tables().get("lines").getStatistic().getReferentialConstraints())
                    .singleElement().satisfies(fk -> {
                        assertThat(fk.getTargetQualifiedName()).containsExactly("sales", "orders");
                        assertThat(fk.getColumnPairs()).containsExactly(IntPair.of(0, 1));
                    });
            connection.rollback();
        }
    }

    @Test
    void hiddenSchemasAndTablesDoNotLeaveDanglingRelationships() throws Exception {
        var pg = POSTGRESQL;
        var filtered = new DialectSupport(pg.id(), pg.displayName(), pg.sqlDialect(), pg.columnTypes(), pg.binder(),
                pg.systemSchema().or("sales"::equals), "Customers"::equals, pg.readOnly(), pg.lacks());
        try (var connection = DriverManager.getConnection(url)) {
            var schema = CatalogReader.read(connection, filtered);
            assertThat(schema.subSchemas().getNames(LikePattern.any())).containsExactly("public");
            var tables = schema.subSchemas().get("public").tables();
            assertThat(tables.getNames(LikePattern.any())).doesNotContain("Customers");
            assertThat(tables.get("Orders").getStatistic().getReferentialConstraints()).isEmpty();
            assertThat(tables.get("OrderItems").getStatistic().getReferentialConstraints()).hasSize(2);
        }
    }

    @Test
    void aNameInTwoSchemasIsTwoTables() {
        assertThat(table("public", "Orders").getRowType(TYPES).getFieldNames())
                .containsExactly("order_id", "customer_id", "order_date", "status", "total");
        assertThat(table("sales", "Orders").getRowType(TYPES).getFieldNames()).containsExactly("ref", "amount");
    }

    @Test
    void columnsResolveThroughTheDialect() {
        assertThat(table("public", "Orders").getRowType(TYPES).getFieldList()).extracting(f -> f.getType().getSqlTypeName())
                .containsExactly(SqlTypeName.INTEGER, SqlTypeName.INTEGER, SqlTypeName.DATE, SqlTypeName.VARCHAR, SqlTypeName.INTEGER);
    }

    @Test
    void aTablesNameIsNotAPattern() {
        // In getColumns "_" matches any character, so "line_items" would also match "lineXitems".
        assertThat(table("public", "line_items").getRowType(TYPES).getFieldNames()).containsExactly("x");
    }

    @Test
    void foreignKeysNameTheTableTheyReferenceWithItsSchema_acrossSchemasToo() {
        assertThat(table("public", "Orders").getStatistic().getReferentialConstraints()).singleElement().satisfies(fk -> {
            assertThat(fk.getSourceQualifiedName()).containsExactly("public", "Orders");
            assertThat(fk.getTargetQualifiedName()).containsExactly("public", "Customers");
            assertThat(fk.getColumnPairs()).containsExactly(IntPair.of(1, 0));
        });
        List<RelReferentialConstraint> targets = table("sales", "Targets").getStatistic().getReferentialConstraints();
        assertThat(targets).singleElement().satisfies(fk ->
                assertThat(fk.getTargetQualifiedName()).containsExactly("public", "Customers"));
    }

    @Test
    void readLazily_aTableIsFoundByItsSchemaAndName() throws Exception {
        SchemaPlus lazy = CatalogReader.read(() -> DriverManager.getConnection(url), POSTGRESQL);
        assertThat(lazy.subSchemas().get("sales").tables().get("Orders").getRowType(TYPES).getFieldNames())
                .containsExactly("ref", "amount");
    }

    @Test
    void theValidatorFindsTablesByTheirQualifiedNames() throws Exception {
        Planner planner = Frameworks.getPlanner(Frameworks.newConfigBuilder().defaultSchema(root)
                .parserConfig(org.apache.calcite.sql.parser.SqlParser.config()
                        .withQuoting(org.apache.calcite.avatica.util.Quoting.DOUBLE_QUOTE)
                        .withCaseSensitive(true)
                        .withUnquotedCasing(org.apache.calcite.avatica.util.Casing.UNCHANGED))
                .build());
        var validated = planner.validateAndGetType(planner.parse("""
                SELECT "Orders"."total", "Targets"."target" FROM "public"."Orders"
                INNER JOIN "sales"."Targets" ON "Orders"."customer_id" = "Targets"."customer_id\""""));
        assertThat(validated.right.getFieldNames()).containsExactly("total", "target");
    }
}
