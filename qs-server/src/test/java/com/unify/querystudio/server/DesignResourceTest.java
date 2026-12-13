package com.unify.querystudio.server;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import org.junit.jupiter.api.Test;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;

@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class DesignResourceTest {

    static RequestSpecification alice() {
        return given().urlEncodingEnabled(false).auth().oauth2(Users.token("alice")).contentType(ContentType.JSON);
    }

    /** The prototype's "completed orders" starter query, as the designer sends it. */
    static String completedOrders(String totalCriteria, String totalField) {
        return """
                {
                  "sources": [{"alias": "Customers", "table": ["Customers"]}, {"alias": "Orders", "table": ["Orders"]}],
                  "joins": [{"type": "INNER", "left": {"source": "Customers", "column": "customer_id"},
                             "right": {"source": "Orders", "column": "customer_id"}}],
                  "columns": [
                    {"id": "c1", "table": "Customers", "field": "name", "alias": "customer"},
                    {"id": "c2", "table": "Customers", "field": "city"},
                    {"id": "c3", "table": "Orders", "field": "order_date", "sort": "DESC"},
                    {"id": "c4", "table": "Orders", "field": "%s"},
                    {"id": "c5", "table": "Orders", "field": "status"}
                  ],
                  "criteria": [{"c4": "%s", "c5": "'Completed'"}]
                }""".formatted(totalField, totalCriteria);
    }

    @Test
    void aDesignCompilesToCanonicalSqlAndCompleteTargetSql_valuesWrittenIn() {
        alice().body(completedOrders(">= 100", "total")).when().post("/api/connections/northstar/design:compile").then().log().ifValidationFails()
                .statusCode(200)
                .body("canonicalSql", containsString("WHERE \"Orders\".\"total\" >= 100 AND \"Orders\".\"status\" = 'Completed'"))
                .body("targetSql", equalTo("""
                        SELECT "Customers"."name" AS "customer", "Customers"."city", "Orders"."order_date", "Orders"."total", "Orders"."status"
                        FROM "Customers"
                        INNER JOIN "Orders" ON "Customers"."customer_id" = "Orders"."customer_id"
                        WHERE "Orders"."total" >= 100 AND "Orders"."status" = 'Completed'
                        ORDER BY "Orders"."order_date" DESC"""))
                .body("columns.name", contains("customer", "city", "order_date", "total", "status"))
                .body("columns.find { it.name == 'order_date' }.type", equalTo("DATE"))
                .body("diagnostics", empty());
    }

    @Test
    void compilingSaysWhereTheTimeWent_readingTheCatalogAndCompiling() {
        String duration = "\\d+(\\.\\d+)?";
        alice().body(completedOrders(">= 100", "total")).when().post("/api/connections/northstar/design:compile").then()
                .statusCode(200)
                .header("Server-Timing", matchesPattern("catalog;dur=" + duration + ", compile;dur=" + duration));
        alice().body(completedOrders("Between 1", "total")).when().post("/api/connections/northstar/design:compile").then()
                .statusCode(422)
                .header("Server-Timing", matchesPattern("catalog;dur=" + duration + ", compile;dur=" + duration));
    }

    @Test
    void aBadCriteriaCellIsReportedAgainstThatCell() {
        alice().body(completedOrders("Between 1", "total")).when().post("/api/connections/northstar/design:compile").then().log().ifValidationFails()
                .statusCode(422)
                .body("diagnostics[0].element", equalTo("cell"))
                .body("diagnostics[0].column", equalTo("c4"))
                .body("diagnostics[0].row", equalTo(0))
                .body("diagnostics[0].message", not(empty()));
    }

    @Test
    void aBadCriteriaCellNamesTheCharactersAtFault_asInTheSqlDiagnostics() {
        // ">= 1 0": the stray 0 is the sixth character; columns are 1-based and the end is inclusive.
        alice().body(completedOrders(">= 1 0", "total")).when().post("/api/connections/northstar/design:compile").then().log().ifValidationFails()
                .statusCode(422)
                .body("diagnostics[0].element", equalTo("cell"))
                .body("diagnostics[0].line", equalTo(1))
                .body("diagnostics[0].startColumn", equalTo(6))
                .body("diagnostics[0].endLine", equalTo(1))
                .body("diagnostics[0].endColumn", equalTo(6))
                .body("diagnostics[0].message", not(containsString("column")));
    }

    @Test
    void aCriteriaCellTheValidatorRejectsNamesTheCharactersAtFault() {
        // "= nope": the unknown name is characters 3 to 6.
        alice().body(completedOrders("= nope", "total")).when().post("/api/connections/northstar/design:compile").then().log().ifValidationFails()
                .statusCode(422)
                .body("diagnostics[0].element", equalTo("cell"))
                .body("diagnostics[0].column", equalTo("c4"))
                .body("diagnostics[0].message", containsString("nope"))
                .body("diagnostics[0].startColumn", equalTo(3))
                .body("diagnostics[0].endColumn", equalTo(6));
    }

    @Test
    void anUnknownFieldIsReportedOnItsColumn() {
        alice().body(completedOrders(">= 100", "nope")).when().post("/api/connections/northstar/design:compile").then().log().ifValidationFails()
                .statusCode(422)
                .body("diagnostics[0].element", equalTo("column"))
                .body("diagnostics[0].column", equalTo("c4"))
                .body("diagnostics[0].message", containsString("nope"));
    }

    @Test
    void addingATableNamesItsCopyAndDrawsItsJoins() {
        String onCanvas = """
                {"design": {"sources": [{"alias": "Customers", "table": ["Customers"]}]}, "table": ["%s"]}""";
        alice().body(onCanvas.formatted("Orders")).when().post("/api/connections/northstar/design:add-source").then()
                .log().ifValidationFails()
                .statusCode(200)
                .body("source.alias", equalTo("Orders"))
                .body("source.table", contains("Orders"))
                .body("joins.type", contains("INNER"))
                .body("joins[0].left.source", equalTo("Customers"))
                .body("joins[0].left.column", equalTo("customer_id"))
                .body("joins[0].right.source", equalTo("Orders"))
                .body("joins[0].right.column", equalTo("customer_id"))
                .body("fields.find { it.name == 'order_id' }.key", equalTo(true))
                .body("fields.find { it.name == 'status' }.key", equalTo(false))
                // A foreign key's field names what it references, for the join line's 1 and ∞, as in Access.
                .body("fields.find { it.name == 'customer_id' }.references.table", contains("Customers"))
                .body("fields.find { it.name == 'customer_id' }.references.column", equalTo("customer_id"))
                .body("fields.find { it.name == 'status' }.references", nullValue());
        alice().body(onCanvas.formatted("Customers")).when().post("/api/connections/northstar/design:add-source").then()
                .statusCode(200)
                .body("source.alias", equalTo("Customers_1"))
                .body("joins", empty());
    }

    @Test
    void autoJoinIsOnUnlessTheRequestTurnsItOff_asAccesssEnableAutoJoinOption() {
        // In the large catalog every table has an "id" key: t5 and t7 have no foreign key between them, so
        // AutoJoin joins id to id; with it off, nothing is drawn.
        String request = """
                {"design": {"sources": [{"alias": "t5", "table": ["t5"]}]}, "table": ["t7"]%s}""";
        RequestSpecification perf = given().urlEncodingEnabled(false).auth().oauth2(Users.token("alice", "perf")).contentType(ContentType.JSON);
        perf.body(request.formatted("")).when().post("/api/connections/large/design:add-source").then()
                .statusCode(200).body("joins[0].left.column", equalTo("id")).body("joins[0].right.column", equalTo("id"));
        given().urlEncodingEnabled(false).auth().oauth2(Users.token("alice", "perf")).contentType(ContentType.JSON)
                .body(request.formatted(", \"autoJoin\": false")).when().post("/api/connections/large/design:add-source").then()
                .statusCode(200).body("joins", empty());
    }

    @Test
    void renamingASourceRewritesTheDesign_andAnAliasInUseIsRefused() {
        String design = """
                {"sources": [{"alias": "Customers", "table": ["Customers"]}, {"alias": "Orders", "table": ["Orders"]}],
                 "joins": [{"type": "INNER", "left": {"source": "Customers", "column": "customer_id"},
                            "right": {"source": "Orders", "column": "customer_id"}}],
                 "columns": [{"id": "k1", "table": "Customers", "field": "name", "show": true}],
                 "criteria": [{"k1": "<> \\"Customers\\".\\"city\\""}]}""";
        alice().body("{\"design\": " + design + ", \"from\": \"Customers\", \"to\": \"Buyers\"}")
                .when().post("/api/connections/northstar/design:rename-source").then()
                .log().ifValidationFails()
                .statusCode(200)
                .body("design.sources.alias", contains("Buyers", "Orders"))
                .body("design.sources[0].table", contains("Customers"))
                .body("design.joins[0].left.source", equalTo("Buyers"))
                .body("design.columns[0].table", equalTo("Buyers"))
                .body("design.criteria[0].c1", equalTo("<> \"Buyers\".\"city\""));
        alice().body("{\"design\": " + design + ", \"from\": \"Customers\", \"to\": \"Orders\"}")
                .when().post("/api/connections/northstar/design:rename-source").then()
                .statusCode(422)
                .body("diagnostics[0].message", equalTo("Another source is already named Orders."));
    }

    @Test
    void addingAnUnknownTableIsRefused() {
        alice().body("""
                {"design": {"sources": []}, "table": ["Nope"]}""").when().post("/api/connections/northstar/design:add-source")
                .then().statusCode(422)
                .body("diagnostics[0].message", containsString("Nope"));
    }

    @Test
    void ambiguousOuterJoinsAreReportedOnTheSourceWhereTheyMeet() {
        alice().body("""
                {
                  "sources": [{"alias": "Customers", "table": ["Customers"]}, {"alias": "Orders", "table": ["Orders"]},
                              {"alias": "OrderItems", "table": ["OrderItems"]}],
                  "joins": [{"type": "LEFT", "left": {"source": "Customers", "column": "customer_id"},
                             "right": {"source": "Orders", "column": "customer_id"}},
                            {"type": "INNER", "left": {"source": "Orders", "column": "order_id"},
                             "right": {"source": "OrderItems", "column": "order_id"}}],
                  "columns": [{"id": "c1", "table": "Customers", "field": "name"}]
                }""").when().post("/api/connections/northstar/design:compile").then().log().ifValidationFails()
                .statusCode(422)
                .body("diagnostics[0].element", equalTo("source"))
                .body("diagnostics[0].source", equalTo("Orders"))
                .body("diagnostics[0].message", containsString("ambiguous outer joins"));
    }

    @Test
    void aJoinOnAnUnknownFieldIsReportedOnItsLine() {
        alice().body("""
                {
                  "sources": [{"alias": "Customers", "table": ["Customers"]}, {"alias": "Orders", "table": ["Orders"]}],
                  "joins": [{"type": "INNER", "left": {"source": "Customers", "column": "customer_id"},
                             "right": {"source": "Orders", "column": "nope"}}],
                  "columns": [{"id": "c1", "table": "Customers", "field": "name"}]
                }""").when().post("/api/connections/northstar/design:compile").then().log().ifValidationFails()
                .statusCode(422)
                .body("diagnostics[0].element", equalTo("join"))
                .body("diagnostics[0].join", equalTo(0))
                .body("diagnostics[0].message", containsString("nope"));
    }

    @Test
    void outputAllFieldsIsWrittenAsTheSourcesStar_andABareStarComesBackAsThatColumn() {
        alice().body("""
                {
                  "sources": [{"alias": "Orders", "table": ["Orders"]}],
                  "columns": [{"id": "c1", "table": "Orders", "field": "total", "show": false}],
                  "criteria": [{"c1": ">= 100"}],
                  "outputAllFields": true
                }""").when().post("/api/connections/northstar/design:compile").then().log().ifValidationFails()
                .statusCode(200)
                .body("canonicalSql", containsString("SELECT \"Orders\".*"))
                .body("columns", org.hamcrest.Matchers.hasSize(5));
        alice().body("""
                {"sql": "SELECT * FROM \\"Orders\\" WHERE \\"Orders\\".\\"total\\" >= 100"}""")
                .when().post("/api/connections/northstar/sql:parse").then().log().ifValidationFails()
                .statusCode(200)
                .body("design.outputAllFields", equalTo(false))
                .body("design.columns[0].table", equalTo("Orders"))
                .body("design.columns[0].field", equalTo("*"));
    }

    @Test
    void uniqueRecordsIsWrittenAsAnExists_comesBackFromSql_andIsRefusedWithTheReason() {
        String design = """
                {
                  "sources": [{"alias": "Customers", "table": ["Customers"]}, {"alias": "Orders", "table": ["Orders"]}],
                  "joins": [{"type": "INNER", "left": {"source": "Customers", "column": "customer_id"},
                             "right": {"source": "Orders", "column": "customer_id"}}],
                  "columns": [{"id": "c1", "table": "Customers", "field": "name"},
                              {"id": "c2", "table": "Orders", "field": "total", "show": %s}],
                  "criteria": [{"c2": ">= 100"}],
                  "uniqueRecords": true
                }""";
        alice().body(design.formatted("false")).when().post("/api/connections/northstar/design:compile").then().log().ifValidationFails()
                .statusCode(200)
                .body("canonicalSql", containsString("FROM \"Customers\"\nWHERE EXISTS (SELECT *"));
        alice().body("""
                {"sql": "SELECT \\"Customers\\".\\"name\\" FROM \\"Customers\\" WHERE EXISTS (SELECT * FROM \\"Orders\\" \
                WHERE \\"Customers\\".\\"customer_id\\" = \\"Orders\\".\\"customer_id\\")"}""")
                .when().post("/api/connections/northstar/sql:parse").then().log().ifValidationFails()
                .statusCode(200)
                .body("design.uniqueRecords", equalTo(true))
                .body("design.uniqueValues", equalTo(false));
        alice().body(design.formatted("true")).when().post("/api/connections/northstar/design:compile").then().log().ifValidationFails()
                .statusCode(422)
                .body("diagnostics[0].message", containsString("Unique Records needs every shown or sorted field to come from one source"));
    }

    static final String CROSSTAB = """
            {
              "sources": [{"alias": "Customers", "table": ["Customers"]}, {"alias": "Orders", "table": ["Orders"]}],
              "joins": [{"type": "INNER", "left": {"source": "Customers", "column": "customer_id"},
                         "right": {"source": "Orders", "column": "customer_id"}}],
              "columns": [{"id": "c1", "table": "Customers", "field": "country", "crosstab": "ROW_HEADING"},
                          {"id": "c2", "table": "Orders", "field": "%s", "crosstab": "COLUMN_HEADING"},
                          {"id": "c3", "table": "Orders", "field": "total", "total": "SUM", "crosstab": "VALUE"}],
              "criteria": [{"c2": "%s"}],
              "totals": true, "crosstab": true, "columnHeadings": %s
            }""";

    @Test
    void aCrosstabReadsItsHeadingsFromTheData_compilesToAColumnPerHeading_andComesBackFromSql() {
        alice().body(CROSSTAB.formatted("status", "<> 'Cancelled'", "[]"))
                .when().post("/api/connections/northstar/design:column-headings").then().log().ifValidationFails()
                .statusCode(200)
                .body("headings", contains("'Completed'", "'Processing'", "'Shipped'"));
        alice().body(CROSSTAB.formatted("customer_id", "< 3", "[]"))
                .when().post("/api/connections/northstar/design:column-headings").then().log().ifValidationFails()
                .statusCode(200)
                .body("headings", contains("1", "2"));
        String sql = alice().body(CROSSTAB.formatted("status", "", "[\"'Completed'\", \"'Shipped'\"]"))
                .when().post("/api/connections/northstar/design:compile").then().log().ifValidationFails()
                .statusCode(200)
                .body("columns.name", contains("country", "Completed", "Shipped"))
                .extract().path("canonicalSql");
        alice().body(java.util.Map.of("sql", sql))
                .when().post("/api/connections/northstar/sql:parse").then().log().ifValidationFails()
                .statusCode(200)
                .body("design.crosstab", equalTo(true))
                .body("design.columnHeadings", contains("'Completed'", "'Shipped'"))
                .body("design.columns.crosstab", contains("ROW_HEADING", "COLUMN_HEADING", "VALUE"));
    }

    @Test
    void aCrosstabSaysWhatItLacks_whetherCompiledOrReadingItsHeadings() {
        String noHeading = CROSSTAB.formatted("status", "", "[]").replace("\"COLUMN_HEADING\"", "\"ROW_HEADING\"");
        for (String action : java.util.List.of("design:column-headings", "design:compile")) {
            alice().body(noHeading).when().post("/api/connections/northstar/" + action).then().log().ifValidationFails()
                    .statusCode(422)
                    .body("diagnostics[0].message", equalTo("A crosstab needs at least one Row Heading, one Column Heading and one Value."));
        }
        // Headings are read without asking for values: criteria with parameters can't be read.
        alice().body(CROSSTAB.formatted("status", "<> :Not", "[]"))
                .when().post("/api/connections/northstar/design:column-headings").then().log().ifValidationFails()
                .statusCode(422)
                .body("diagnostics[0].message", equalTo("Column Headings can't be read from the data while the criteria have "
                        + "parameters; type the headings in Column Headings."));
    }

    @Test
    void aDesignWithParametersListsThemWithTheirTypes_andKeepsThemInTheTargetSql() {
        alice().body("""
                {
                  "sources": [{"alias": "Orders", "table": ["Orders"]}],
                  "columns": [{"id": "c1", "table": "Orders", "field": "order_id"},
                              {"id": "c2", "table": "Orders", "field": "total", "show": false}],
                  "criteria": [{"c2": ">= :MinTotal"}]
                }""").when().post("/api/connections/northstar/design:compile").then().log().ifValidationFails()
                .statusCode(200)
                .body("parameters.name", contains("MinTotal"))
                .body("parameters.type", contains("BIGINT"))
                .body("targetSql", containsString(">= :MinTotal"));
    }
    @Test
    void aDeclaredParameterTypeIsCastInTheTargetSql_andAnUnknownTypeIsRefused() {
        String design = """
                {
                  "sources": [{"alias": "Orders", "table": ["Orders"]}],
                  "columns": [{"id": "c1", "table": "Orders", "field": "order_id"},
                              {"id": "c2", "table": "Orders", "field": "total", "show": false}],
                  "criteria": [{"c2": ">= :MinTotal"}],
                  "parameterTypes": {"MinTotal": "%s"}
                }""";
        alice().body(design.formatted("INTEGER")).when().post("/api/connections/northstar/design:compile").then()
                .log().ifValidationFails().statusCode(200)
                .body("parameters.type", contains("INTEGER"))
                .body("targetSql", containsString("CAST(:MinTotal AS INTEGER)"));
        alice().body(design.formatted("MONEY")).when().post("/api/connections/northstar/design:compile").then()
                .statusCode(422).body("diagnostics[0].message", containsString("MONEY is not a type"));
    }
}
