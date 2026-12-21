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
    private String start() {
        return ROOT + "/" + as("alice").body(Map.of("connectionId", "northstar")).post(ROOT)
                .then().statusCode(201).body("revision", equalTo(0)).extract().path("id");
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

    @Test
    void openApiDescribesTheTransport() {
        as("alice").get("/q/openapi?format=json").then().statusCode(200)
                .body("openapi", startsWith("3.1"))
                .body("paths.'/api/v1/workspaces/{id}/commands'.post", notNullValue());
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
        String path = start();
        var id = UUID.fromString(path.substring(ROOT.length() + 1));
        var command = Map.of("id", UUID.randomUUID(), "revision", 0, "action", "NEW");
        as("alice").body(command).post(path + "/commands").then().statusCode(200);
        try (var connection = db.getConnection();
             var expire = connection.prepareStatement("UPDATE query_editor SET expires_at=now() WHERE id=?");
             var count = connection.prepareStatement("SELECT count(*) FROM editor_command WHERE editor=?")) {
            expire.setObject(1, id);
            org.assertj.core.api.Assertions.assertThat(expire.executeUpdate()).isOne();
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
