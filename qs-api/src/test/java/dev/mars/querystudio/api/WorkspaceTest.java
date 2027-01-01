package dev.mars.querystudio.api;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static dev.mars.querystudio.api.SavedQueriesTest.as;
import static org.hamcrest.Matchers.*;

@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class WorkspaceTest {
    @jakarta.inject.Inject javax.sql.DataSource db;

    private static final String ROOT = "/api/v1/workspaces";

    private static String workspace() {
        return ROOT + "/" + as("alice").body(Map.of("connectionId", "northstar")).post(ROOT)
                .then().statusCode(201).body("revision", equalTo(0)).body("connectionId", equalTo("northstar"))
                .body("project", nullValue()).body("editors", empty()).extract().path("id");
    }

    /** Opens another query, empty unless {@code content} names a saved one or holds SQL, and returns its path. */
    private static String open(String workspace, int revision, Map<String, ?> content) {
        var body = new java.util.HashMap<String, Object>(content);
        body.putAll(Map.of("id", UUID.randomUUID(), "revision", revision));
        return workspace + "/editors/" + as("alice").body(body).post(workspace + "/editors")
                .then().statusCode(200).extract().path("editor.id");
    }

    private static String start() {
        return open(workspace(), 0, Map.of());
    }

    /** Sends one change to an open query: a design edit, SQL, unfinished SQL, the layout, the title or the description. */
    private static io.restassured.response.ValidatableResponse edit(String editor, int revision, Map<String, ?> change) {
        return post(editor + "/edits", revision, change);
    }

    private static io.restassured.response.ValidatableResponse command(String editor, int revision, String action, Map<String, ?> rest) {
        var body = new java.util.HashMap<String, Object>(rest);
        body.put("action", action);
        return post(editor + "/commands", revision, body);
    }

    private static io.restassured.response.ValidatableResponse post(String path, int revision, Map<String, ?> content) {
        var body = new java.util.HashMap<String, Object>(content);
        body.putAll(Map.of("id", UUID.randomUUID(), "revision", revision));
        return as("alice").body(body).post(path).then();
    }

    private static Map<String, ?> closing(String editor, int revision, boolean discard) {
        return Map.of("id", editor.substring(editor.lastIndexOf('/') + 1), "revision", revision, "discard", discard);
    }

    @Test
    void aProjectWorkspaceIsOnlyVisibleInThatProject() {
        var header = "X-Query-Studio-Project";
        var project = UUID.randomUUID().toString();
        String id = as("alice").header(header, project).body(Map.of("connectionId", "northstar")).post(ROOT)
                .then().statusCode(201).body("project", equalTo(project)).extract().path("id");
        var path = ROOT + "/" + id;
        as("alice").get(path).then().statusCode(404);
        as("alice").header(header, UUID.randomUUID().toString()).get(path).then().statusCode(404);
        as("alice").header(header, project).get(path).then().statusCode(200).body("project", equalTo(project));
    }

    @Test
    void discardWithoutAnEditorRevisionCannotCloseEvenTheFirstRevision() {
        var workspace = workspace();
        var editor = open(workspace, 0, Map.of("sql", "SELECT \"city\" FROM \"Customers\""));
        var id = editor.substring(editor.lastIndexOf('/') + 1);
        post(workspace + "/commands", 1, Map.of("action", "CLOSE",
                "editors", java.util.List.of(Map.of("id", id, "discard", true))))
                .statusCode(200).body("workspace.revision", equalTo(1)).body("unsaved.id", contains(id));
        as("alice").get(editor).then().statusCode(200).body("revision", equalTo(0)).body("dirty", is(true));
    }

    @Test
    void manyQueriesOpenListAndCloseTogether() {
        var workspace = workspace();
        var first = open(workspace, 0, Map.of("sql", "SELECT \"city\" FROM \"Customers\""));
        var second = open(workspace, 1, Map.of());
        as("alice").get(workspace).then().statusCode(200).header("Cache-Control", "no-store").body("revision", equalTo(2))
                .body("editors.dirty", contains(true, false)).body("editors.name", contains(nullValue(), nullValue()));
        as("alice").get(ROOT).then().statusCode(200).body("[0].id", equalTo(workspace.substring(ROOT.length() + 1)))
                .body("[0].editors", hasSize(2));
        as("bob").get(ROOT).then().statusCode(200).body("$", empty());
        // Either query can change without the other, or the workspace, moving.
        edit(second, 0, Map.of("title", "Second")).statusCode(200).body("revision", equalTo(1));
        as("alice").get(first).then().statusCode(200).body("revision", equalTo(0)).body("dirty", is(true));

        var path = workspace + "/commands";
        as("alice").body(Map.of("id", UUID.randomUUID(), "revision", 2, "action", "CLOSE",
                        "editors", java.util.List.of(closing(first, 0, true), closing(second, 1, false)))).post(path)
                .then().statusCode(200).body("workspace.revision", equalTo(2)).body("workspace.editors", hasSize(2))
                .body("unsaved.id", contains(second.substring(second.lastIndexOf('/') + 1)));
        var close = Map.of("id", UUID.randomUUID(), "revision", 2, "action", "CLOSE",
                "editors", java.util.List.of(closing(first, 0, true), closing(second, 1, true)));
        as("bob").body(close).post(path).then().statusCode(404);
        for (int delivery = 0; delivery < 2; delivery++) {
            as("alice").body(close).post(path).then().statusCode(200).body("workspace.revision", equalTo(3))
                    .body("workspace.editors", empty()).body("unsaved", empty());
        }
        as("alice").get(first).then().statusCode(404).body("code", equalTo("NOT_FOUND"));
        as("alice").body(Map.of("id", UUID.randomUUID(), "revision", 3, "editors", java.util.List.of())).post(path)
                .then().statusCode(400).body("code", equalTo("INVALID_INPUT"));
    }

    @Test
    void openingASavedQueryAgainReturnsItsEditor() {
        String query = as("alice").body(Map.of("name", "Cities " + UUID.randomUUID(), "connectionId", "northstar",
                        "sql", "SELECT \"city\" FROM \"Customers\"")).post("/api/queries").then().statusCode(201).extract().path("id");
        var workspace = workspace();
        var editor = open(workspace, 0, Map.of("queryId", query));
        // The revision is out of date by now. The query is open, so there is nothing to conflict with.
        org.assertj.core.api.Assertions.assertThat(open(workspace, 0, Map.of("queryId", query))).isEqualTo(editor);
        as("alice").get(editor).then().statusCode(200).body("queryId", equalTo(query)).body("version", equalTo(1))
                .body("dirty", is(false));
        as("alice").body(Map.of("id", UUID.randomUUID(), "revision", 0)).post(workspace + "/editors")
                .then().statusCode(409).body("code", equalTo("CONFLICT"));
        as("alice").body(Map.of("id", UUID.randomUUID())).post(workspace + "/editors").then().statusCode(400);
    }

    private static final String CITY = "SELECT \"Customers\".\"city\" FROM \"Customers\"";
    private static final String UNION = "SELECT \"name\" FROM \"Customers\" UNION SELECT \"name\" FROM \"Products\"";

    @Test
    void unfinishedTextCannotBecomeSavedSqlAndIsClearedByTheSqlThatReplacesIt() {
        var path = start();
        String text = "SELECT 1\nWHERE  ";
        edit(path, 0, Map.of("title", "Work", "pendingSql", text)).statusCode(200).body("pendingSql.text", equalTo(text))
                .body("dirty", is(true)).body("pendingSql.baseDirty", is(false));
        command(path, 1, "SAVE", Map.of("name", "Invalid")).statusCode(409);
        as("bob").get(path).then().statusCode(404);
        as("alice").get(path).then().body("pendingSql.text", equalTo(text)).body("queryId", nullValue());
        // Moving a card does not finish the SQL.
        edit(path, 1, Map.of("layout", Map.of("zoom", 90))).statusCode(200).body("pendingSql.text", equalTo(text));
        edit(path, 2, Map.of("sql", CITY)).statusCode(200).body("pendingSql", nullValue())
                .body("revision", equalTo(3)).body("dirty", is(true)).body("grid.design.columns.field", contains("city"));
    }

    @Test
    void anEditNamesWhatChangedAndKeepsTheRest() {
        var path = start();
        var first = Map.of("id", UUID.randomUUID(), "revision", 0, "sql", CITY, "title", "Cities", "description", "Draft");
        for (int delivery = 0; delivery < 2; delivery++) {
            as("alice").body(first).post(path + "/edits").then().statusCode(200).body("revision", equalTo(1)).body("dirty", is(true))
                    .body("grid.design.columns.id", contains("k1")).body("grid.lastColumn", equalTo(1));
        }
        as("bob").body(first).post(path + "/edits").then().statusCode(404);
        var places = Map.of("sources", Map.of("Customers", Map.of("x", 40, "y", 50)));
        for (int revision = 1; revision < 3; revision++) {
            // The second one changes nothing, so the revision stays.
            edit(path, revision, Map.of("layout", places)).statusCode(200).body("revision", equalTo(2))
                    .body("grid.title", equalTo("Cities")).body("grid.design.columns.field", contains("city"));
        }
        edit(path, 2, Map.of("description", "")).statusCode(200).body("grid.description", equalTo(""))
                .body("grid.layout.sources.Customers.x", equalTo(40));
        // New SQL gets new column IDs, so a late edit cannot reach a column that has gone.
        edit(path, 3, Map.of("sql", CITY)).statusCode(200).body("grid.design.columns.id", contains("k2"))
                .body("grid.layout.sources.Customers.x", equalTo(40)).body("grid.title", equalTo("Cities"));
        edit(path, 4, Map.of("sql", UNION)).statusCode(200).body("grid.sqlOnly.sql", equalTo(UNION))
                .body("grid.sqlOnly.reason", not(emptyOrNullString())).body("draft", nullValue());
    }

    @Test
    void aMembershipSubquerySurvivesReloadWithoutAllocatingGridColumns() {
        var path = start();
        String sql = "SELECT \"Customers\".\"name\" FROM \"Customers\" WHERE \"Customers\".\"customer_id\" "
                + "IN (SELECT \"Orders\".\"customer_id\" FROM \"Orders\")";
        edit(path, 0, Map.of("sql", CITY)).statusCode(200).body("grid.lastColumn", equalTo(1));
        edit(path, 1, Map.of("sql", sql)).statusCode(200).body("grid.sqlOnly.reason", containsString("SQL view"));
        as("alice").get(path).then().statusCode(200).body("grid.sqlOnly.sql", equalTo(sql))
                .body("grid.lastColumn", equalTo(1)).body("revision", equalTo(2));
        edit(path, 2, Map.of("sql", CITY)).statusCode(200).body("grid.sqlOnly", nullValue())
                .body("grid.design.columns.id", contains("k2")).body("grid.design.columns.field", contains("city"));
    }

    @Test
    void anEditThatSaysNothingOrTooMuchOrIsNotAQueryLeavesTheWorkAlone() {
        var path = start();
        edit(path, 0, Map.of("sql", CITY)).statusCode(200);
        var totals = Map.of("action", "TOTALS");
        for (var bad : java.util.List.of(Map.<String, Object>of(), Map.of("sql", " "), Map.of("sql", CITY, "edit", totals),
                Map.of("sql", CITY, "pendingSql", "SELECT"), Map.of("title", "x".repeat(256)))) {
            edit(path, 1, bad).statusCode(400).body("code", equalTo("INVALID_INPUT"));
        }
        for (var sql : java.util.List.of("SELECT FROM", "SELECT \"nothing\" FROM \"Customers\" UNION SELECT 1")) {
            edit(path, 1, Map.of("sql", sql)).statusCode(422).body("code", equalTo("INVALID_SQL")).body("diagnostics", not(empty()));
        }
        as("alice").get(path).then().body("revision", equalTo(1)).body("grid.design.columns.field", contains("city"));
        // SQL that names a missing field still opens as a grid, so that the user can see and fix it.
        edit(path, 1, Map.of("sql", "SELECT \"Customers\".\"nothing\" FROM \"Customers\"")).statusCode(200)
                .body("grid.design.columns.field", contains("nothing"));
    }

    @Test
    void aClientCannotReplaceTheServersCopy() {
        var path = start();
        var other = Map.of("design", customers("name"), "lastColumn", 1);
        as("alice").body(Map.of("id", UUID.randomUUID(), "revision", 0, "grid", other)).post(path + "/drafts").then().statusCode(404);
        edit(path, 0, Map.of("grid", other)).statusCode(400);
        edit(path, 0, Map.of("seed", customers("name"), "edit", Map.of("action", "TOTALS"))).statusCode(200)
                .body("grid.design.columns", empty()).body("grid.design.totals", is(true));
        command(path, 1, "EDIT", Map.of("draft", Map.of("sql", CITY))).statusCode(400);
        as("alice").get(path).then().body("revision", equalTo(1)).body("draft", nullValue());
    }

    @Test
    void aBlankQueryStartsWithTheUsersOptions() {
        String editor = open(workspace(), 0, Map.of("outputAllFields", true));
        as("alice").get(editor).then().body("dirty", is(false)).body("grid.design.outputAllFields", is(true));
        edit(editor, 0, Map.of("edit", Map.of("action", "ADD_SOURCE", "add", Map.of("table", java.util.List.of("Customers")))))
                .statusCode(200).body("grid.design.outputAllFields", is(true)).body("grid.design.sources.alias", contains("Customers"));
        String decision = command(editor, 1, "NEW", Map.of("outputAllFields", true)).statusCode(200)
                .body("prompt", equalTo("UNSAVED")).extract().path("decision");
        command(editor, 2, "DISCARD", Map.of("outputAllFields", true, "decision", decision)).statusCode(200)
                .body("dirty", is(false)).body("grid.design.outputAllFields", is(true)).body("grid.design.sources", empty());
        command(editor, 3, "NEW", Map.of()).statusCode(200).body("grid", nullValue());
    }

    /** A saved query with a second version that selects the name in place of the city. */
    private static String twoVersions() {
        String query = saved(CITY, Map.of());
        as("alice").body(Map.of("name", "Second", "connectionId", "northstar", "sql", CITY.replace("city", "name"), "baseVersion", 1))
                .put("/api/queries/" + query).then().statusCode(200);
        return query;
    }

    @Test
    void openingAnotherVersionOnlyDiscardsEditsWhenThatVersionCanBeRead() {
        String query = twoVersions(), path = open(workspace(), 0, Map.of("queryId", query));
        String untitled = open(workspace(), 0, Map.of());
        edit(untitled, 0, Map.of("pendingSql", "SELECT")).statusCode(200);
        String discard = command(untitled, 1, "NEW", Map.of()).statusCode(200).extract().path("decision");
        command(untitled, 2, "OPEN", Map.of("queryId", query, "decision", discard)).statusCode(409);
        as("alice").get(untitled).then().body("pendingSql.text", equalTo("SELECT")).body("revision", equalTo(2));

        edit(path, 0, Map.of("pendingSql", "SELECT city FROM")).statusCode(200);
        command(path, 1, "OPEN", Map.of("queryId", query, "version", 1)).statusCode(409);
        String decision = command(path, 1, "NEW", Map.of()).statusCode(200).extract().path("decision");
        command(path, 2, "OPEN", Map.of("queryId", UUID.randomUUID(), "decision", decision)).statusCode(409);
        command(path, 2, "OPEN", Map.of("queryId", query, "version", 9, "decision", decision)).statusCode(404);
        as("alice").get(path).then().body("pendingSql.text", equalTo("SELECT city FROM")).body("revision", equalTo(2));
        command(path, 2, "OPEN", Map.of("queryId", query, "version", 1, "decision", decision)).statusCode(200)
                .body("grid.design.columns.field", contains("city")).body("pendingSql", nullValue()).body("prompt", nullValue());
    }

    @Test
    void anEarlierVersionOpensAsUnsavedWorkOnTheNewest() {
        String query = twoVersions(), editor = start();
        command(editor, 0, "OPEN", Map.of("queryId", query, "version", 9)).statusCode(404)
                .body("message", equalTo("Version 9 is no longer available."));
        command(editor, 0, "OPEN", Map.of("queryId", query, "version", 1)).statusCode(200).body("version", equalTo(2))
                .body("dirty", is(true)).body("grid.design.columns.field", contains("city")).body("prompt", nullValue());
        command(editor, 1, "SAVE", Map.of()).statusCode(200).body("version", equalTo(3)).body("dirty", is(false));
        as("alice").get("/api/queries/" + query).then().body("sql", containsString("\"city\""));
    }

    @Test
    void workThatCannotBeSavedOverSomeoneElsesIsSavedAsACopy() {
        String query = saved(CITY, Map.of()), editor = open(workspace(), 0, Map.of("queryId", query));
        edit(editor, 0, Map.of("edit", Map.of("action", "TYPE", "text", "Customers.customer_id"))).statusCode(200);
        as("alice").body(Map.of("name", "Theirs", "connectionId", "northstar", "sql", CITY.replace("city", "name"), "baseVersion", 1))
                .put("/api/queries/" + query).then().statusCode(200);
        command(editor, 1, "SAVE", Map.of()).statusCode(409).body("current.version", equalTo(2));
        command(editor, 1, "SAVE_AS", Map.of("name", " ")).statusCode(400);
        String copy = command(editor, 1, "SAVE_AS", Map.of("name", "Mine")).statusCode(200).body("version", equalTo(1))
                .body("name", equalTo("Mine")).body("dirty", is(false)).body("queryId", not(equalTo(query))).extract().path("queryId");
        as("alice").get("/api/queries/" + copy).then().body("sql", containsString("customer_id"));
        as("alice").get("/api/queries/" + query).then().body("version", equalTo(2)).body("name", equalTo("Theirs"));
    }

    @Test
    void renamingAnOpenQueryKeepsItsUnsavedChanges() {
        String query = saved(CITY, Map.of()), editor = open(workspace(), 0, Map.of("queryId", query));
        edit(editor, 0, Map.of("edit", Map.of("action", "TYPE", "text", "Customers.name"))).statusCode(200);
        command(editor, 1, "RENAMED", Map.of()).statusCode(409);
        as("alice").body(Map.of("name", "New name", "connectionId", "northstar", "sql", CITY, "layout", Map.of(),
                        "description", "Kept", "baseVersion", 1)).put("/api/queries/" + query).then().statusCode(200);
        command(editor, 1, "RENAMED", Map.of()).statusCode(200).body("name", equalTo("New name")).body("version", equalTo(2))
                .body("dirty", is(true)).body("grid.design.columns.field", contains("city", "name"));
        command(editor, 2, "SAVE", Map.of()).statusCode(200).body("version", equalTo(3)).body("name", equalTo("New name"));
        // A version with other content is someone's work, so the next save must still report the conflict.
        as("alice").body(Map.of("name", "New name", "connectionId", "northstar", "sql", CITY, "baseVersion", 3))
                .put("/api/queries/" + query).then().statusCode(200);
        command(editor, 3, "RENAMED", Map.of()).statusCode(409);
        command(start(), 0, "RENAMED", Map.of()).statusCode(409);
    }

    @Test
    void addAndRenameShareTheWorkspaceRevisionAndReplayWithoutDuplicatingCards() {
        var workspace = start();
        var path = workspace + "/edits";
        var add = Map.of("action","ADD_SOURCE","add",Map.of("table",java.util.List.of("Customers"),"x",77,"y",88));
        var first = Map.of("revision",0,"id",UUID.randomUUID(),"edit",add);
        for (int delivery = 0; delivery < 2; delivery++) {
            as("alice").body(first).post(path).then().statusCode(200)
                    .body("revision", equalTo(1)).body("grid.design.sources.alias",contains("Customers"))
                    .body("grid.added.fields.name",hasItem("city"))
                    .body("grid.layout.sources.Customers.x",equalTo(77));
        }
        as("bob").body(first).post(path).then().statusCode(404);
        var rename = Map.of("action","RENAME_SOURCE","source","Customers","text","Buyers");
        var second = Map.of("revision",1,"id",UUID.randomUUID(),"edit",rename);
        as("alice").body(second).post(path).then().statusCode(200).body("revision",equalTo(2));
        as("alice").body(second).post(path).then().statusCode(200).body("revision",equalTo(2));
        as("alice").body(Map.of("revision",1,"id",UUID.randomUUID(),"edit",add)).post(path).then().statusCode(409);
        as("alice").body(Map.of("revision",2,"id",UUID.randomUUID(),"edit",Map.of("action","ADD_SOURCE")))
                .post(path).then().statusCode(400);
        as("alice").get(workspace).then().statusCode(200).body("revision",equalTo(2))
                .body("grid.design.sources.alias",contains("Buyers")).body("grid.layout.sources.Buyers.y",equalTo(88))
                .body("grid.layout.sources",not(hasKey("Customers"))).body("grid.added",nullValue());
    }

    @Test
    void gridCommandsResumeWithinTheSameAccountAndRejectStaleOrReusedRequests() {
        var workspace = start();
        var path = workspace + "/edits";
        var key = UUID.randomUUID();
        var first = Map.of("revision", 0, "id", key, "sql", CITY);
        as("alice").body(first).post(path).then().statusCode(200).body("revision", equalTo(1))
                .body("dirty", is(true)).body("grid.design.columns[0].field", equalTo("city"));
        as("alice").body(first).post(path).then().statusCode(200).body("revision", equalTo(1));
        as("bob").get(workspace).then().statusCode(404);
        as("bob").body(first).post(path).then().statusCode(404);
        as("alice").body(Map.of("revision", 0, "id", key, "edit", Map.of("action","TOTALS")))
                .post(path).then().statusCode(409);
        as("alice").body(Map.of("revision", 0, "id", UUID.randomUUID(), "edit", Map.of("action","TOTALS")))
                .post(path).then().statusCode(409);
        as("alice").body(Map.of("id", UUID.randomUUID(), "edit", Map.of("action","TOTALS")))
                .post(path).then().statusCode(400);
        as("alice").body(Map.of("revision", 1, "id", UUID.randomUUID(), "edit", Map.of("action","TOTALS")))
                .post(path).then().statusCode(200).body("revision", equalTo(2));
        as("alice").get(workspace).then().statusCode(200).header("Cache-Control", "no-store")
                .body("grid.design.totals", is(true)).body("grid.design.columns.size()", equalTo(1));
    }

    private static Map<String, ?> customers(String field) {
        return Map.of("sources", java.util.List.of(Map.of("alias", "Customers", "table", java.util.List.of("Customers"))),
                "columns", java.util.List.of(Map.of("id", "k1", "table", "Customers", "field", field, "show", true)),
                "joins", java.util.List.of(), "criteria", java.util.List.of());
    }

    @Test
    void saveStoresTheGridTheServerHoldsAndNoSqlFromTheClient() {
        String editor = start();
        edit(editor, 0, Map.of("sql", CITY, "description", "Where they are")).statusCode(200);
        String query = command(editor, 1, "SAVE", Map.of("draft", Map.of("sql", "SELECT \"name\" FROM \"Customers\""),
                "name", "Cities " + UUID.randomUUID(), "layout", Map.of("view", "sql")))
                .statusCode(200).body("version", equalTo(1)).body("dirty", is(false)).extract().path("queryId");
        as("alice").get("/api/queries/" + query).then().statusCode(200).body("sql", containsString("\"city\""))
                .body("sql", not(containsString("\"name\""))).body("layout.view", equalTo("sql"))
                .body("description", equalTo("Where they are"));
    }

    @Test
    void saveRefusesAGridWithAProblemAndStoresTextThatOnlySqlCanShow() {
        String editor = start();
        edit(editor, 0, Map.of("sql", CITY.replace("city", "missing"))).statusCode(200);
        command(editor, 1, "SAVE", Map.of("name", "Broken")).statusCode(422).body("code", equalTo("INVALID_SQL"))
                .body("diagnostics", not(empty()));
        as("alice").get(editor).then().body("revision", equalTo(1)).body("dirty", is(true)).body("queryId", nullValue());
        edit(editor, 1, Map.of("sql", UNION)).statusCode(200);
        String query = command(editor, 2, "SAVE", Map.of("name", "Names " + UUID.randomUUID())).statusCode(200).extract().path("queryId");
        as("alice").get("/api/queries/" + query).then().statusCode(200).body("sql", equalTo(UNION));
    }

    private static String saved(String sql, Map<String, ?> layout) {
        return as("alice").body(Map.of("name", "Saved " + UUID.randomUUID(), "connectionId", "northstar", "sql", sql,
                "layout", layout, "description", "Kept")).post("/api/queries").then().statusCode(201).extract().path("id");
    }

    @Test
    void aSavedQueryOpensAsAGridThatCanBeEditedAndSavedWithoutSendingItBack() {
        var query = saved("SELECT \"Customers\".\"city\" FROM \"Customers\" WHERE \"Customers\".\"city\" = :Town",
                Map.of("parameters", Map.of("Town", "VARCHAR"), "sources", Map.of("Customers", Map.of("x", 40, "y", 50))));
        String editor = open(workspace(), 0, Map.of("queryId", query));
        as("alice").get(editor).then().statusCode(200).body("dirty", is(false)).body("grid.design.columns.field", hasItem("city"))
                .body("grid.design.parameterTypes.Town", equalTo("VARCHAR")).body("grid.description", equalTo("Kept"))
                .body("grid.layout.sources.Customers.x", equalTo(40)).body("grid.sqlOnly", nullValue());
        var add = Map.of("action", "TYPE", "text", "Customers.name");
        as("alice").body(Map.of("revision", 0, "id", UUID.randomUUID(), "edit", add)).post(editor + "/edits")
                .then().statusCode(200).body("dirty", is(true)).body("grid.design.columns.field", hasItems("city", "name"));
        as("alice").body(Map.of("action", "SAVE", "id", UUID.randomUUID(), "revision", 1)).post(editor + "/commands")
                .then().statusCode(200).body("version", equalTo(2)).body("dirty", is(false))
                .body("grid.design.columns.field", hasItems("city", "name"));
        as("alice").body(Map.of("revision", 2, "id", UUID.randomUUID(), "edit", Map.of("action", "TOTALS"))).post(editor + "/edits")
                .then().statusCode(200).body("grid.design.totals", is(true));
        as("alice").get("/api/queries/" + query).then().body("sql", containsString("\"name\"")).body("layout.sources.Customers.y", equalTo(50));
    }

    @Test
    void savedSqlThatNoGridCanShowOpensAsTextAndACrosstabReadsItsHeadingsAgain() {
        as("alice").get(open(workspace(), 0, Map.of("queryId", saved(UNION, Map.of())))).then().statusCode(200)
                .body("grid.sqlOnly.sql", equalTo(UNION)).body("grid.sqlOnly.reason", not(emptyOrNullString()))
                .body("grid.design.columns", empty()).body("dirty", is(false));
        String crosstab = "SELECT \"Orders\".\"customer_id\", SUM(CASE WHEN \"Orders\".\"status\" = 'Shipped' THEN \"Orders\".\"total\" END) AS \"Shipped\" "
                + "FROM \"Orders\" GROUP BY \"Orders\".\"customer_id\"";
        as("alice").get(open(workspace(), 0, Map.of("queryId", saved(crosstab, Map.of("headingsFromData", true))))).then().statusCode(200)
                .body("grid.design.crosstab", is(true)).body("grid.design.columnHeadings", empty());
        as("alice").get(open(workspace(), 0, Map.of("queryId", saved(crosstab, Map.of())))).then().statusCode(200)
                .body("grid.design.columnHeadings", hasSize(1));
        as("alice").get(open(workspace(), 0, Map.of("sql", "SELECT \"city\" FROM \"Customers\""))).then().statusCode(200)
                .body("grid.design.columns.field", contains("city")).body("dirty", is(true));
    }

    private static io.restassured.response.ValidatableResponse run(String user, String editor, long revision, Map<String, ?> values) {
        return as(user).body(Map.of("runId", UUID.randomUUID(), "revision", revision, "parameterValues", values))
                .post(editor + "/runs").then();
    }

    @Test
    void runUsesTheGridTheServerHoldsAtTheRevisionNamed() {
        String editor = open(workspace(), 0, Map.of("queryId", saved("SELECT \"Customers\".\"city\" FROM \"Customers\" WHERE \"Customers\".\"city\" = :Town",
                Map.of("parameters", Map.of("Town", "VARCHAR")))));
        run("alice", editor, 0, Map.of()).statusCode(422).body("code", equalTo("INVALID_SQL")).body("parameter", equalTo("Town"));
        run("alice", editor, 0, Map.of("Town", "Seattle")).statusCode(200).body("columns.name", contains("city"))
                .body("rows", everyItem(contains("Seattle"))).body("rows", not(empty()));
        run("bob", editor, 0, Map.of("Town", "Seattle")).statusCode(404);
        run("alice", editor, 1, Map.of("Town", "Seattle")).statusCode(409).body("code", equalTo("CONFLICT"));
        as("alice").body(Map.of("revision", 0)).post(editor + "/runs").then().statusCode(400);
        as("alice").body(Map.of("revision", 0, "id", UUID.randomUUID(), "edit", Map.of("action", "TYPE", "text", "Customers.name")))
                .post(editor + "/edits").then().statusCode(200);
        run("alice", editor, 0, Map.of("Town", "Seattle")).statusCode(409);
        run("alice", editor, 1, Map.of("Town", "Seattle")).statusCode(200).body("columns.name", contains("city", "name"));
        // Running does not change the query.
        as("alice").get(editor).then().body("revision", equalTo(1));
    }

    @Test
    void runRefusesUnfinishedSqlAnEmptyQueryAndAGridWithAProblem() {
        run("alice", start(), 0, Map.of()).statusCode(400);
        String editor = start();
        edit(editor, 0, Map.of("pendingSql", "SELECT")).statusCode(200);
        run("alice", editor, 1, Map.of()).statusCode(409);
        edit(editor, 1, Map.of("sql", CITY.replace("city", "missing"))).statusCode(200);
        run("alice", editor, 2, Map.of()).statusCode(422);
    }

    @Test
    void closingAQueryStopsItsRun() throws Exception {
        String workspace = workspace(), code = null;
        try (var worker = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            // Closed before its run has started, the query is not found. Allow longer and try again.
            for (int wait = 200, revision = 0; !"CANCELLED".equals(code) && wait < 10_000; wait *= 2, revision += 2) {
                String editor = open(workspace, revision, Map.of("sql", RunsResourceTest.SLOW));
                var stopped = worker.submit(() -> run("alice", editor, 0, Map.of()).extract().<String>path("code"));
                Thread.sleep(wait);
                as("alice").body(Map.of("id", UUID.randomUUID(), "revision", revision + 1, "action", "CLOSE",
                        "editors", java.util.List.of(closing(editor, 0, true)))).post(workspace + "/commands").then().statusCode(200);
                code = stopped.get(20, java.util.concurrent.TimeUnit.SECONDS);
            }
        }
        org.assertj.core.api.Assertions.assertThat(code).isEqualTo("CANCELLED");
    }

    @Test
    void openApiDescribesTheTransport() {
        as("alice").get("/q/openapi?format=json").then().statusCode(200)
                .body("openapi", startsWith("3.1"))
                .body("paths.'/api/v1/workspaces/{id}/editors/{editorId}/commands'.post", notNullValue());
    }

    @Test
    void scopedEditorRejectsStaleCommandsAndRecoversASave() {
        String editor = start();
        as("bob").get(editor).then().statusCode(404);
        as("alice").header("X-Query-Studio-Project", UUID.randomUUID().toString()).get(editor).then().statusCode(404);
        String commands = editor + "/commands";
        edit(editor, 0, Map.of("sql", CITY, "layout", Map.of("width", 83))).statusCode(200).body("dirty", equalTo(true));
        as("alice").body(Map.of("action", "NEW", "id", UUID.randomUUID(), "revision", 0))
                .post(commands).then().statusCode(409).body("code", equalTo("CONFLICT"))
                .header("X-Request-ID", not(emptyOrNullString()));
        String decision = as("alice").body(Map.of("action", "SAVE", "id", UUID.randomUUID(), "revision", 1))
                .post(commands).then().statusCode(200).body("prompt", equalTo("NAME")).extract().path("decision");
        var key = UUID.randomUUID();
        var save = Map.of("action", "SAVE", "id", key, "revision", 2, "name", "Cities", "decision", decision);
        as("alice").body(save).post(commands).then().statusCode(200).body("version", equalTo(1));
        String query = as("alice").body(save).post(commands).then().statusCode(200)
                .body("revision", equalTo(3)).body("dirty", equalTo(false)).extract().path("queryId");
        as("alice").get("/api/queries/" + query + "/versions").then().body("size()", equalTo(1));
        as("alice").get("/api/queries/writes/" + key).then().statusCode(200).body("id", equalTo(query));
        as("alice").body(Map.of("action", "OPEN", "id", UUID.randomUUID(), "revision", 0, "queryId", query))
                .post(start() + "/commands").then().statusCode(200).body("name", equalTo("Cities"))
                .body("draft.layout.width", equalTo(83));
    }

    @Test
    void expiredDraftsCannotBeReadOrMutatedAndTheirReceiptsAreReclaimed() throws Exception {
        String workspace = workspace(), path = open(workspace, 0, Map.of());
        var id = UUID.fromString(path.substring(path.lastIndexOf('/') + 1));
        var command = Map.of("id", UUID.randomUUID(), "revision", 0, "action", "NEW");
        as("alice").body(command).post(path + "/commands").then().statusCode(200);
        try (var connection = db.getConnection();
             var expire = connection.prepareStatement("UPDATE workspace SET expires_at=now() WHERE id=?");
             var count = connection.prepareStatement("SELECT count(*) FROM editor_command WHERE editor=?")) {
            expire.setObject(1, UUID.fromString(workspace.substring(ROOT.length() + 1)));
            org.assertj.core.api.Assertions.assertThat(expire.executeUpdate()).isOne();
            as("alice").get(workspace).then().statusCode(404);
            as("alice").get(path).then().statusCode(404);
            as("alice").body(command).post(path + "/commands").then().statusCode(404);
            start();
            count.setObject(1, id);
            try (var rows = count.executeQuery()) {
                rows.next();
                org.assertj.core.api.Assertions.assertThat(rows.getInt(1)).isZero();
            }
        }
    }

    @Test
    void concurrentDeliveriesOfOneCommandProduceOneSavedVersion() throws Exception {
        String editor = start();
        String path = editor + "/commands";
        edit(editor, 0, Map.of("sql", CITY)).statusCode(200);
        var command = Map.of("id", UUID.randomUUID(), "action", "SAVE", "name", "Race", "revision", 1);
        var barrier = new java.util.concurrent.CyclicBarrier(2);
        java.util.concurrent.Callable<String> submit = () -> {
            var request = as("alice").body(command);
            barrier.await(10, java.util.concurrent.TimeUnit.SECONDS);
            return request.post(path).then().statusCode(200).body("revision", equalTo(2))
                    .body("version", equalTo(1)).extract().path("queryId");
        };
        try (var workers = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var first = workers.submit(submit);
            var second = workers.submit(submit);
            String id = first.get();
            org.assertj.core.api.Assertions.assertThat(second.get()).isEqualTo(id);
            as("alice").get("/api/queries/" + id + "/versions").then().statusCode(200).body("size()", equalTo(1));
        }
    }
}
