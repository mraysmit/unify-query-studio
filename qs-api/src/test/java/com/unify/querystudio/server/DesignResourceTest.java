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

    @Test
    void workingSqlReturnsServerIdsAndMapsDiagnosticsPastBlankColumns() {
        String root = "/api/v1/connections/northstar/";
        String parse = root + "sql:parse";
        alice().body("""
                {"sql":"SELECT city FROM Customers WHERE city='Seattle'","lastColumn":17}
                """).post(parse).then().statusCode(200).body("lastColumn",equalTo(18))
                .body("design.columns.id",contains("k18")).body("design.criteria[0].k18",containsString("Seattle"))
                .body("fields.Customers.name",org.hamcrest.Matchers.hasItem("city"));
        alice().body("""
                {"sql":"SELECT city FROM Customers","lastColumn":-1}
                """).post(parse).then().statusCode(400);
        alice().body("""
                {"sources":[{"alias":"Customers","table":["Customers"]}],"joins":[],
                 "columns":[{"id":"blank"},{"id":"k18","table":"Customers","field":"city","sort":"","crosstab":""}],
                 "criteria":[{"blank":"not finished","k18":"Between 1"}]}
                """).post(root + "design:compile?revision=41").then().statusCode(422)
                .body("revision",equalTo(41)).body("diagnostics[0].column",equalTo("k18"));
    }

    @Test
    void choicesFollowSourceOrderAliasesAndActualColumnTypes() {
        String path = "/api/v1/connections/northstar/choices";
        alice().body("""
                {"sources":[{"alias":"C","table":["Customers"]},{"alias":"O","table":["Orders"]}]}
                """).post(path).then().log().ifValidationFails().statusCode(200)
                .body("qualified[0..6]", contains("C.*", "C.customer_id", "C.name", "C.email", "C.city", "C.country", "O.*"))
                .body("sources[0].alias", equalTo("C"))
                .body("sources[0].fields", contains("C.*", "customer_id", "name", "email", "city", "country"))
                .body("sources[0].totals.city", contains("GROUP_BY", "MIN", "MAX", "COUNT", "EXPRESSION", "WHERE"))
                .body("sources[1].totals.total", contains("GROUP_BY", "SUM", "AVG", "MIN", "MAX", "COUNT", "STDEV", "VAR", "EXPRESSION", "WHERE"));
        alice().body("{\"sources\":[]}").post(path).then().statusCode(200)
                .body("qualified", empty())
                .body("other", contains("GROUP_BY", "MIN", "MAX", "COUNT", "EXPRESSION", "WHERE"))
                .body("expression", contains("GROUP_BY", "SUM", "AVG", "MIN", "MAX", "COUNT", "STDEV", "VAR", "EXPRESSION", "WHERE"));
        alice().body("{\"sources\":[null]}").post(path).then().statusCode(400);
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
    void aGridWithNoSourcesIsASelectWithoutFrom_andAProblemOnAColumnStillGivesItsSql() {
        // "mycol: test" typed with no tables: no table has a field test, so the column is marked, and SQL view shows the SQL.
        alice().body("""
                {"sources": [], "joins": [], "columns": [{"id": "k1", "expression": "test", "alias": "mycol", "show": true}]}""")
                .when().post("/api/connections/northstar/design:compile").then().log().ifValidationFails()
                .statusCode(422)
                .body("canonicalSql", equalTo("SELECT \"test\" AS \"mycol\""))
                .body("diagnostics[0].element", equalTo("column"))
                .body("diagnostics[0].column", equalTo("k1"));
        alice().body("""
                {"sources": [], "joins": [], "columns": [{"id": "k1", "expression": "1 + 1", "alias": "mycol", "show": true}]}""")
                .when().post("/api/connections/northstar/design:compile").then().log().ifValidationFails()
                .statusCode(200)
                .body("canonicalSql", equalTo("SELECT 1 + 1 AS \"mycol\""))
                .body("columns.name", contains("mycol"));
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
    void aCrosstabWithoutColumnHeadingsIsCompiledWithThoseReadFromTheData_andTheReplySaysWhichTheyWere() {
        alice().body(CROSSTAB.formatted("status", "<> 'Cancelled'", "[]"))
                .when().post("/api/connections/northstar/design:compile").then().log().ifValidationFails()
                .statusCode(200)
                .body("columnHeadings", contains("'Completed'", "'Processing'", "'Shipped'"))
                .body("columns.name", contains("country", "Completed", "Processing", "Shipped"));
        alice().body(CROSSTAB.formatted("customer_id", "< 3", "[]"))
                .when().post("/api/connections/northstar/design:compile").then().log().ifValidationFails()
                .statusCode(200)
                .body("columnHeadings", contains("1", "2"))
                .body("columns.name", contains("country", "1", "2"));
    }

    @Test
    void aCrosstabCompilesToAColumnPerTypedHeading_noneAreRead_andItComesBackFromSql() {
        String sql = alice().body(CROSSTAB.formatted("status", "", "[\"'Completed'\", \"'Shipped'\"]"))
                .when().post("/api/connections/northstar/design:compile").then().log().ifValidationFails()
                .statusCode(200)
                .body("columns.name", contains("country", "Completed", "Shipped"))
                .body("columnHeadings", nullValue())
                .extract().path("canonicalSql");
        alice().body(java.util.Map.of("sql", sql))
                .when().post("/api/connections/northstar/sql:parse").then().log().ifValidationFails()
                .statusCode(200)
                .body("design.crosstab", equalTo(true))
                .body("design.columnHeadings", contains("'Completed'", "'Shipped'"))
                .body("design.columns.crosstab", contains("ROW_HEADING", "COLUMN_HEADING", "VALUE"));
    }

    @Test
    void aCrosstabSaysWhatItLacks_andWhyItsHeadingsCantBeRead() {
        String noHeading = CROSSTAB.formatted("status", "", "[]").replace("\"COLUMN_HEADING\"", "\"ROW_HEADING\"");
        alice().body(noHeading).when().post("/api/connections/northstar/design:compile").then().log().ifValidationFails()
                .statusCode(422)
                .body("diagnostics[0].message", equalTo("A crosstab needs at least one Row Heading, one Column Heading and one Value."));
        // Headings are read without asking for values: criteria with parameters can't be read.
        alice().body(CROSSTAB.formatted("status", "<> :Not", "[]"))
                .when().post("/api/connections/northstar/design:compile").then().log().ifValidationFails()
                .statusCode(422)
                .body("columnHeadings", nullValue())
                .body("diagnostics[0].message", equalTo("Column Headings can't be read from the data while the criteria have "
                        + "parameters; type the headings in Column Headings."));
        // Typed, they need no reading.
        alice().body(CROSSTAB.formatted("status", "<> :Not", "[\"'Shipped'\"]"))
                .when().post("/api/connections/northstar/design:compile").then().log().ifValidationFails()
                .statusCode(200)
                .body("columns.name", contains("country", "Shipped"));
    }

    /** A crosstab of two unjoined tables, whose Column Heading has a value for each pair of their rows. */
    static String pairs(String table, String key) {
        return """
                {
                  "sources": [{"alias": "Orders", "table": ["Orders"]}, {"alias": "%1$s", "table": ["%1$s"]}],
                  "columns": [{"id": "c1", "table": "Orders", "field": "status", "crosstab": "ROW_HEADING"},
                              {"id": "c2", "expression": "\\"Orders\\".\\"order_id\\" * 1000 + \\"%1$s\\".\\"%2$s\\"", "crosstab": "COLUMN_HEADING"},
                              {"id": "c3", "table": "Orders", "field": "total", "total": "SUM", "crosstab": "VALUE"}],
                  "totals": true, "crosstab": true, "columnHeadings": []
                }""".formatted(table, key);
    }

    @Test
    void upTo200HeadingsAreReadFromTheData_andWithMoreTheReplyAsksForThemToBeTyped() {
        alice().body(pairs("Products", "product_id")) // 20 orders × 10 products
                .when().post("/api/connections/northstar/design:compile").then().log().ifValidationFails()
                .statusCode(200)
                .body("columnHeadings.size()", equalTo(200));
        alice().body(pairs("OrderItems", "item_id")) // 20 orders × 30 items
                .when().post("/api/connections/northstar/design:compile").then().log().ifValidationFails()
                .statusCode(422)
                .body("diagnostics[0].message", equalTo("The Column Heading has more than 200 values; type the headings in Column Headings."));
    }

    @Test
    void headingsTheDatabaseFailsToReadSayWhatItSaid() {
        alice().body("""
                {
                  "sources": [{"alias": "Orders", "table": ["Orders"]}],
                  "columns": [{"id": "c1", "table": "Orders", "field": "status", "crosstab": "ROW_HEADING"},
                              {"id": "c2", "expression": "ABS(CAST('-9223372036854775808' AS BIGINT))", "crosstab": "COLUMN_HEADING"},
                              {"id": "c3", "table": "Orders", "field": "total", "total": "SUM", "crosstab": "VALUE"}],
                  "totals": true, "crosstab": true, "columnHeadings": []
                }""").when().post("/api/connections/northstar/design:compile").then().log().ifValidationFails()
                .statusCode(422)
                .body("diagnostics[0].message", containsString("The database could not read the column headings: "))
                .body("diagnostics[0].message", containsString("overflow"));
    }

    @Test
    void aCompileAnswersWithTheRevisionItWasAskedFor_soThePageCanTellAnAnswerForADesignSinceChanged() {
        alice().body(CROSSTAB.formatted("status", "", "[\"'Shipped'\"]"))
                .when().post("/api/connections/northstar/design:compile?revision=41").then().log().ifValidationFails()
                .statusCode(200)
                .body("revision", equalTo(41));
        alice().body(CROSSTAB.formatted("status", "<> :Not", "[]"))
                .when().post("/api/connections/northstar/design:compile?revision=42").then().log().ifValidationFails()
                .statusCode(422)
                .body("revision", equalTo(42));
        alice().body("""
                {"sources": [{"alias": "Orders", "table": ["Orders"]}], "columns": [{"id": "c1", "table": "Orders", "field": "nope"}]}""")
                .when().post("/api/connections/northstar/design:compile?revision=43").then().log().ifValidationFails()
                .statusCode(422)
                .body("revision", equalTo(43));
        alice().body(CROSSTAB.formatted("status", "", "[\"'Shipped'\"]"))
                .when().post("/api/connections/northstar/design:compile").then().log().ifValidationFails()
                .statusCode(200)
                .body("revision", nullValue());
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
