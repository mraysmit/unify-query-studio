package com.unify.querystudio.server;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static com.unify.querystudio.server.SavedQueriesTest.as;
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

    private static Map<String, ?> closing(String editor, int revision, boolean discard) {
        return Map.of("id", editor.substring(editor.lastIndexOf('/') + 1), "revision", revision, "discard", discard);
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
        as("alice").body(Map.of("id", UUID.randomUUID(), "revision", 0, "action", "EDIT", "draft", Map.of("sql", "SELECT 2")))
                .post(second + "/commands").then().statusCode(200).body("revision", equalTo(1));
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

    @Test
    void unfinishedTextCannotBecomeSavedSqlAndCanBeClearedByACorrectedCheckpoint() {
        var path = start();
        var design = Map.of("sources",java.util.List.of(),"joins",java.util.List.of(),
                "columns",java.util.List.of(),"criteria",java.util.List.of());
        var grid = Map.of("design",design,"lastColumn",0,"title","Work");
        String text = "SELECT 1\nWHERE  ";
        as("alice").body(Map.of("id",UUID.randomUUID(),"revision",0,"grid",grid,"pendingSql",text))
                .post(path+"/drafts").then().statusCode(200).body("pendingSql.text",equalTo(text))
                .body("dirty",is(true)).body("pendingSql.baseDirty",is(false));
        as("alice").body(Map.of("id",UUID.randomUUID(),"revision",1,"action","SAVE","name","Invalid"))
                .post(path+"/commands").then().statusCode(409);
        as("alice").body(Map.of("id",UUID.randomUUID(),"revision",1,"action","EDIT","draft",Map.of("sql","select 1")))
                .post(path+"/commands").then().statusCode(409);
        as("bob").get(path).then().statusCode(404);
        as("alice").get(path).then().body("pendingSql.text",equalTo(text)).body("queryId",nullValue());
        as("alice").body(Map.of("id",UUID.randomUUID(),"revision",1,"grid",grid))
                .post(path+"/drafts").then().statusCode(200).body("pendingSql",nullValue())
                .body("revision",equalTo(2)).body("dirty",is(true));
    }

    @Test
    void checkpointsAreScopedRevisionedAndValidatedBeforeTheyCanReplaceTheDraft() {
        var path = start();
        var target = path + "/drafts";
        var design = Map.of("sources",java.util.List.of(),"joins",java.util.List.of(),
                "columns",java.util.List.of(),"criteria",java.util.List.of());
        var body = Map.of("id",UUID.randomUUID(),"revision",0,"grid",Map.of("design",design,"lastColumn",0,
                "title","Product list","description","Draft","sqlOnly",Map.of("sql","SELECT 1 UNION SELECT 2","reason","Union")));
        as("alice").body(body).post(target).then().statusCode(200).body("dirty",is(true)).body("revision",equalTo(1));
        as("alice").body(body).post(target).then().statusCode(200).body("revision",equalTo(1));
        as("bob").body(body).post(target).then().statusCode(404);
        as("alice").body(Map.of("id",UUID.randomUUID(),"revision",1,"grid",Map.of("design",Map.of())))
                .post(target).then().statusCode(400);
        as("alice").body(Map.of("id",UUID.randomUUID(),"revision",1,"grid",Map.of("design",design,"lastColumn",-1)))
                .post(target).then().statusCode(400);
        as("alice").get(path).then().statusCode(200).body("revision",equalTo(1))
                .body("grid.title",equalTo("Product list")).body("grid.sqlOnly.sql",equalTo("SELECT 1 UNION SELECT 2"))
                .body("draft",nullValue()).body("queryId",nullValue());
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
        var seed = Map.of("sources", java.util.List.of(Map.of("alias","Customers","table",java.util.List.of("Customers"))),
                "columns", java.util.List.of(), "joins", java.util.List.of(), "criteria", java.util.List.of());
        var first = Map.of("revision", 0, "id", key, "seed", seed,
                "edit", Map.of("action","TYPE","text","Customers.city"));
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
        String editor = start(), commands = editor + "/commands";
        var seed = Map.of("sources", customers("city").get("sources"), "columns", java.util.List.of(),
                "joins", java.util.List.of(), "criteria", java.util.List.of());
        as("alice").body(Map.of("revision", 0, "id", UUID.randomUUID(), "seed", seed, "description", "Where they are",
                "edit", Map.of("action", "TYPE", "text", "Customers.city"))).post(editor + "/edits").then().statusCode(200);
        var other = Map.of("sql", "SELECT \"name\" FROM \"Customers\"");
        as("alice").body(Map.of("action", "EDIT", "draft", other, "id", UUID.randomUUID(), "revision", 1))
                .post(commands).then().statusCode(409).body("code", equalTo("CONFLICT"));
        String query = as("alice").body(Map.of("action", "SAVE", "draft", other, "name", "Cities " + UUID.randomUUID(),
                        "layout", Map.of("view", "sql"), "id", UUID.randomUUID(), "revision", 1))
                .post(commands).then().statusCode(200).body("version", equalTo(1)).body("dirty", is(false))
                .extract().path("queryId");
        as("alice").get("/api/queries/" + query).then().statusCode(200).body("sql", containsString("\"city\""))
                .body("sql", not(containsString("\"name\""))).body("layout.view", equalTo("sql"))
                .body("description", equalTo("Where they are"));
    }

    @Test
    void saveRefusesAGridWithAProblemAndStoresTextThatOnlySqlCanShow() {
        String editor = start(), commands = editor + "/commands";
        as("alice").body(Map.of("id", UUID.randomUUID(), "revision", 0, "grid", Map.of("design", customers("missing"), "lastColumn", 1)))
                .post(editor + "/drafts").then().statusCode(200);
        as("alice").body(Map.of("action", "SAVE", "name", "Broken", "id", UUID.randomUUID(), "revision", 1))
                .post(commands).then().statusCode(422).body("code", equalTo("INVALID_SQL")).body("diagnostics", not(empty()));
        as("alice").get(editor).then().body("revision", equalTo(1)).body("dirty", is(true)).body("queryId", nullValue());

        String union = "SELECT \"name\" FROM \"Customers\" UNION SELECT \"name\" FROM \"Products\"";
        as("alice").body(Map.of("id", UUID.randomUUID(), "revision", 1, "grid", Map.of("design", customers("city"), "lastColumn", 1,
                "sqlOnly", Map.of("sql", union, "reason", "Union")))).post(editor + "/drafts").then().statusCode(200);
        String query = as("alice").body(Map.of("action", "SAVE", "name", "Names " + UUID.randomUUID(), "id", UUID.randomUUID(), "revision", 2))
                .post(commands).then().statusCode(200).extract().path("queryId");
        as("alice").get("/api/queries/" + query).then().statusCode(200).body("sql", equalTo(union));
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
        String union = "SELECT \"name\" FROM \"Customers\" UNION SELECT \"name\" FROM \"Products\"";
        as("alice").get(open(workspace(), 0, Map.of("queryId", saved(union, Map.of())))).then().statusCode(200)
                .body("grid.sqlOnly.sql", equalTo(union)).body("grid.sqlOnly.reason", not(emptyOrNullString()))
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
        for (var pending : new String[]{"SELECT", null}) {
            var body = new java.util.HashMap<String, Object>(Map.of("id", UUID.randomUUID(), "revision", pending == null ? 1 : 0,
                    "grid", Map.of("design", customers("missing"), "lastColumn", 1)));
            body.put("pendingSql", pending);
            as("alice").body(body).post(editor + "/drafts").then().statusCode(200);
            run("alice", editor, pending == null ? 2 : 1, Map.of()).statusCode(pending == null ? 422 : 409);
        }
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
        var draft = Map.of("sql", "SELECT \"city\" FROM \"Customers\"", "layout", Map.of("width", 83));
        as("alice").body(Map.of("action", "EDIT", "draft", draft, "id", UUID.randomUUID(), "revision", 0))
                .post(commands).then().statusCode(200).body("dirty", equalTo(true));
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
        var draft = Map.of("sql", "SELECT \"city\" FROM \"Customers\"");
        as("alice").body(Map.of("action", "EDIT", "draft", draft, "id", UUID.randomUUID(), "revision", 0))
                .post(path).then().statusCode(200);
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
