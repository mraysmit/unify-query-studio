package com.unify.querystudio.server;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import org.eclipse.microprofile.config.ConfigProvider;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.isOneOf;
import static org.hamcrest.Matchers.not;

/**
 * The API on a PostgreSQL connection: tables are named by schema and table, everywhere a table is
 * named (the catalog, adding a source, designs and SQL), and queries run on PostgreSQL.
 */
@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class PostgresqlApiTest {

    static final String PATH = "/api/connections/northstar-pg/";

    static RequestSpecification pg() {
        return given().urlEncodingEnabled(false).auth().oauth2(Users.token("alice", "pg")).contentType(ContentType.JSON);
    }

    @Test
    void theCatalogNamesEachTableWithItsSchema() {
        pg().when().get(PATH + "catalog").then().log().ifValidationFails()
                .statusCode(200)
                .body("tables.qualifiedName", hasItem(List.of("public", "Orders")))
                .body("tables.find { it.name == 'Orders' }.type", equalTo("TABLE"));
    }

    /** A schema named queries: in SQL that name means the user's saved queries. */
    @BeforeAll
    static void createASchemaNamedQueries() throws Exception {
        String url = ConfigProvider.getConfig().getValue("qs.connections.northstar-pg.jdbc-url", String.class);
        try (Connection c = DriverManager.getConnection(url)) {
            c.createStatement().execute("CREATE SCHEMA IF NOT EXISTS queries");
            c.createStatement().execute("CREATE TABLE IF NOT EXISTS queries.\"Reports\" (id integer)");
        }
    }

    @Test
    void aSchemaNamedQueriesIsNotListed_andTheCatalogSaysWhy() {
        pg().when().get(PATH + "catalog").then().log().ifValidationFails()
                .statusCode(200)
                .body("tables.qualifiedName", not(hasItem(List.of("queries", "Reports"))))
                .body("notices", contains(containsString("saved queries")));
    }

    @Test
    void aTableInASchemaNamedQueriesCannotBeAdded() {
        pg().body("""
                {"design": {"sources": []}, "table": ["queries", "Reports"]}""")
                .when().post(PATH + "design:add-source").then().log().ifValidationFails()
                .statusCode(422)
                .body("diagnostics[0].message", containsString("saved queries"));
    }

    @Test
    void aTableIsAddedByItsQualifiedName_andItsForeignKeysDrawJoins() {
        pg().body("""
                {"design": {"sources": [{"alias": "Customers", "table": ["public", "Customers"]}]}, "table": ["public", "Orders"]}""")
                .when().post(PATH + "design:add-source").then().log().ifValidationFails()
                .statusCode(200)
                .body("source.alias", equalTo("Orders"))
                .body("source.table", contains("public", "Orders"))
                .body("joins[0].left.source", equalTo("Customers"))
                .body("joins[0].right.source", equalTo("Orders"))
                .body("fields.name", contains("order_id", "customer_id", "order_date", "status", "total"))
                .body("fields.find { it.name == 'order_id' }.type", equalTo("INTEGER"))
                .body("fields.find { it.name == 'order_id' }.key", equalTo(true))
                .body("fields.find { it.name == 'order_id' }.nullable", equalTo(false))
                .body("fields.find { it.name == 'customer_id' }.key", equalTo(false))
                .body("fields.find { it.name == 'customer_id' }.nullable", equalTo(true))
                .body("fields.find { it.name == 'customer_id' }.references.table", contains("public", "Customers"))
                .body("fields.find { it.name == 'customer_id' }.references.column", equalTo("customer_id"));
    }

    @Test
    void aDesignCompilesToPostgresqlSql() {
        pg().body("""
                {
                  "sources": [{"alias": "Customers", "table": ["public", "Customers"]}, {"alias": "Orders", "table": ["public", "Orders"]}],
                  "joins": [{"type": "INNER", "left": {"source": "Customers", "column": "customer_id"},
                             "right": {"source": "Orders", "column": "customer_id"}}],
                  "columns": [
                    {"id": "c1", "table": "Customers", "field": "name"},
                    {"id": "c2", "table": "Orders", "field": "order_date", "criteria": []},
                    {"id": "c3", "table": "Orders", "field": "total", "show": false}
                  ],
                  "criteria": [{"c2": ">= DATE '2026-10-15'", "c3": ">= 100"}]
                }""").when().post(PATH + "design:compile").then().log().ifValidationFails()
                .statusCode(200)
                .body("canonicalSql", containsString("FROM \"public\".\"Customers\""))
                .body("targetSql", containsString("FROM \"public\".\"Customers\"\nINNER JOIN \"public\".\"Orders\""))
                .body("targetSql", containsString("\"Orders\".\"order_date\" >= DATE '2026-10-15'"))
                .body("diagnostics", empty());
    }

    @Test
    void sqlComesBackAsADesignOnQualifiedTables() {
        pg().body(Map.of("sql", "SELECT \"Orders\".\"order_id\" FROM \"public\".\"Orders\""))
                .when().post(PATH + "sql:parse").then().log().ifValidationFails()
                .statusCode(200)
                .body("design.sources[0].alias", equalTo("Orders"))
                .body("design.sources[0].table", contains("public", "Orders"));
    }

    @Test
    void aRunOnPostgresqlReturnsTypedRows_datesAsIsoTextAndBooleansAsBooleans() {
        pg().body(Map.of("runId", UUID.randomUUID().toString(), "maxRows", 100, "sql", """
                SELECT "Orders"."order_id", "Orders"."order_date", "Orders"."total" FROM "public"."Orders"
                WHERE "Orders"."order_id" = 1001"""))
                .when().post(PATH + "runs").then().log().ifValidationFails()
                .statusCode(200)
                .body("columns.type", contains("INTEGER", "DATE", "INTEGER"))
                .body("rows[0][1]", equalTo("2026-10-03"));
        pg().body(Map.of("runId", UUID.randomUUID().toString(), "maxRows", 100,
                        "sql", "SELECT \"Products\".\"in_stock\" FROM \"public\".\"Products\""))
                .when().post(PATH + "runs").then().log().ifValidationFails()
                .statusCode(200)
                .body("rows.flatten()", everyItem(isOneOf(true, false)));
    }

    @Test
    void anAverageOfWholeNumbersRunsAsAFraction() {
        pg().body(Map.of("runId", UUID.randomUUID().toString(), "maxRows", 100,
                        "sql", "SELECT AVG(\"Orders\".\"total\") AS \"a\" FROM \"public\".\"Orders\""))
                .when().post(PATH + "runs").then().log().ifValidationFails()
                .statusCode(200)
                .body("columns.type", contains("DOUBLE"));
    }
}
