package com.unify.querystudio.server;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.junit.jupiter.api.Test;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.not;

@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class CatalogResourceTest {

    /**
     * The table list holds what the sidebar shows: each table's name, qualified name and kind. A
     * table's fields, key and foreign keys are read when it is added (requirement F2).
     */
    @Test
    void theCatalogListsTablesAndViews_byNameAndKind_withoutReadingTheirColumns() {
        given().auth().oauth2(Users.token("alice")).when().get("/api/connections/northstar/catalog").then()
                .statusCode(200)
                .body("tables.name", containsInAnyOrder("Customers", "Orders", "OrderItems", "Products"))
                .body("tables.find { it.name == 'Orders' }.qualifiedName", contains("Orders"))
                .body("tables.find { it.name == 'Orders' }.type", equalTo("TABLE"))
                .body("tables.find { it.name == 'Orders' }", not(hasKey("columns")))
                .body("notices", org.hamcrest.Matchers.empty());
    }

    @Test
    void anUnknownConnectionIsNotFound() {
        given().auth().oauth2(Users.token("alice")).when().get("/api/connections/nope/catalog").then().statusCode(404);
    }
    /** Expression Builder's functions (G27): the standard ones the connection's database runs, in groups. */
    @Test
    void theFunctionsAreTheOnesTheDatabaseRuns_inGroups_withTheirTemplates() {
        given().auth().oauth2(Users.token("alice")).when().get("/api/connections/northstar/functions").then()
                .statusCode(200)
                .body("name", contains("Text", "Numbers", "Dates and times", "Conversion and conditions", "Aggregates"))
                .body("find { it.name == 'Text' }.functions.find { it.name == 'UPPER' }.template", equalTo("UPPER(«text»)"))
                .body("find { it.name == 'Text' }.functions.name", not(org.hamcrest.Matchers.hasItem("OVERLAY")));
        given().auth().oauth2(Users.token("alice", "pg")).when().get("/api/connections/northstar-pg/functions").then()
                .statusCode(200)
                .body("find { it.name == 'Text' }.functions.name", org.hamcrest.Matchers.hasItem("OVERLAY"));
        given().auth().oauth2(Users.token("alice")).when().get("/api/connections/nope/functions").then().statusCode(404);
    }
}
