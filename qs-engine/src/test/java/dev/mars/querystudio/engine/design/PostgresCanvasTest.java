package dev.mars.querystudio.engine.design;

import dev.mars.querystudio.engine.catalog.CatalogReader;
import dev.mars.querystudio.engine.compiler.QueryCompiler;
import dev.mars.querystudio.engine.dialects.DialectSupport;
import dev.mars.querystudio.testkit.NorthstarPostgres;
import org.apache.calcite.schema.SchemaPlus;
import org.apache.calcite.sql.JoinType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The canvas on a database with schemas: a table is added by its qualified name, its card is named
 * after the table alone, and foreign keys draw joins across schemas as within one.
 */
class PostgresCanvasTest {

    static final DialectSupport POSTGRESQL = DialectSupport.forId("postgresql");
    static final DesignView EMPTY = DesignView.of(List.of(), List.of(), List.of());
    static SchemaPlus northstar;
    static String url;

    @BeforeAll
    static void setUp() throws Exception {
        url = NorthstarPostgres.create();
        try (Connection c = DriverManager.getConnection(url)) {
            c.createStatement().execute("CREATE SCHEMA sales");
            c.createStatement().execute("CREATE TABLE sales.\"Orders\" (ref text PRIMARY KEY)");
            c.createStatement().execute("CREATE TABLE sales.\"Targets\" (customer_id integer REFERENCES \"Customers\", target integer)");
            c.createStatement().execute("CREATE SCHEMA queries");
            c.createStatement().execute("CREATE TABLE queries.\"Reports\" (id integer)");
            northstar = CatalogReader.read(c, POSTGRESQL);
        }
    }

    static DesignView add(DesignView design, String... qualifiedName) {
        return Canvas.addSource(design, northstar, List.of(qualifiedName));
    }

    @Test
    void aTableIsAddedByItsQualifiedName_andNamedAfterTheTableAlone() {
        DesignView design = add(EMPTY, "public", "Orders");
        assertThat(design.sources()).containsExactly(new Source("Orders", List.of("public", "Orders")));
    }

    @Test
    void foreignKeysDrawJoins() {
        DesignView design = add(add(EMPTY, "public", "Customers"), "public", "Orders");
        assertThat(design.joins()).containsExactly(
                new JoinLine("Customers", "customer_id", "Orders", "customer_id", JoinType.INNER));
    }

    @Test
    void foreignKeysDrawJoinsAcrossSchemas() {
        DesignView design = add(add(EMPTY, "sales", "Targets"), "public", "Customers");
        assertThat(design.joins()).containsExactly(
                new JoinLine("Customers", "customer_id", "Targets", "customer_id", JoinType.INNER));
    }

    @Test
    void aTableOfTheSameNameInAnotherSchemaIsAFurtherCopy_withNoJoins() {
        DesignView design = add(add(add(EMPTY, "public", "Customers"), "public", "Orders"), "sales", "Orders");
        assertThat(design.sources()).extracting(Source::alias).containsExactly("Customers", "Orders", "Orders_1");
        assertThat(design.sources().getLast().table()).containsExactly("sales", "Orders");
        assertThat(design.joins()).hasSize(1);
    }

    @Test
    void anUnknownTableIsRefusedByItsQualifiedName() {
        assertThatThrownBy(() -> add(EMPTY, "public", "Nope"))
                .isInstanceOf(DesignException.class).hasMessageContaining("public.Nope");
        assertThatThrownBy(() -> add(EMPTY, "Orders"))
                .isInstanceOf(DesignException.class).hasMessageContaining("Orders");
    }

    @Test
    void aTableInASchemaNamedQueriesIsRefused_becauseThatNameMeansSavedQueries() {
        assertThatThrownBy(() -> add(EMPTY, "queries", "Reports"))
                .isInstanceOf(DesignException.class)
                .hasMessageContaining("saved queries");
    }

    @Test
    void aDesignOnQualifiedTablesCompilesAndComesBackFromItsSql() {
        DesignView design = add(add(EMPTY, "public", "Customers"), "public", "Orders");
        design = DesignView.of(design.sources(), design.joins(), List.of(
                GridColumn.field("Customers", "name"),
                GridColumn.field("Orders", "total").criteria(">= 100")));
        String sql = DesignToSql.toSql(design);
        assertThat(sql).contains("FROM \"public\".\"Customers\"").contains("INNER JOIN \"public\".\"Orders\"");
        assertThat(SqlToDesign.toDesign(sql)).isEqualTo(new SqlToDesign.Representable(design));
        assertThat(DesignCompiler.compile(design, new QueryCompiler(northstar, POSTGRESQL)).query().sql())
                .contains("FROM \"public\".\"Customers\"");
    }
}
