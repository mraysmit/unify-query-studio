package dev.mars.querystudio.api;

import dev.mars.querystudio.server.application.design.DesignEdits;
import dev.mars.querystudio.server.application.workspace.Editors;
import dev.mars.querystudio.api.http.Contract;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import io.restassured.specification.RequestSpecification;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Stream;

import static dev.mars.querystudio.api.ContractCheck.CONTRACT;
import static dev.mars.querystudio.api.RunsResourceTest.SLOW;
import static org.assertj.core.api.Assertions.assertThat;

/** openapi.yaml is written by hand, so real answers from every operation in it are checked against it. */
@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class ContractTest {
    private static final String ROOT = "/api/v1/workspaces", DESIGNER = "/api/v1/connections/northstar/";
    private static final Map<String, ?> EMPTY = Map.of("sources", List.of(), "joins", List.of(), "columns", List.of(), "criteria", List.of());
    private static final Map<String, ?> ADD = Map.of("action", "ADD_SOURCE", "add", Map.of("table", List.of("Orders")));

    private static RequestSpecification alice() {
        return SavedQueriesTest.as("alice").urlEncodingEnabled(false);
    }

    private static String post(int status, String path, Object body, String result) {
        return alice().body(body).post(path).then().statusCode(status).extract().path(result);
    }

    private static Map<String, ?> command(int revision, Map<String, ?> rest) {
        var body = new HashMap<String, Object>(rest);
        body.putAll(Map.of("id", UUID.randomUUID(), "revision", revision));
        return body;
    }

    @Test
    void everyOperationSucceedsAndFailsAsDocumented() throws Exception {
        String workspace = ROOT + "/" + post(201, ROOT, Map.of("connectionId", "northstar"), "id");
        post(404, ROOT, Map.of("connectionId", "nowhere"), "code");
        String editor = workspace + "/editors/" + post(200, workspace + "/editors", command(0, Map.of()), "editor.id");
        post(409, workspace + "/editors", command(0, Map.of()), "code");
        alice().get(ROOT).then().statusCode(200);
        alice().header("X-Query-Studio-Project", "none").get(ROOT).then().statusCode(400);
        alice().get(workspace).then().statusCode(200);
        alice().get(ROOT + "/" + UUID.randomUUID()).then().statusCode(404);

        post(200, editor + "/edits", command(0, Map.of("edit", ADD)), "id");
        post(200, editor + "/edits", command(1, Map.of("edit", Map.of("action", "TYPE", "text", "Orders.total"))), "id");
        post(409, editor + "/edits", command(0, Map.of("edit", ADD)), "code");
        post(200, editor + "/edits", command(2, Map.of("title", "Work", "layout", Map.of("width", 80), "description", "",
                "pendingSql", "SELECT")), "id");
        post(400, editor + "/edits", command(3, Map.of()), "code");
        post(200, editor + "/commands", command(3, Map.of("action", "REVERT_SQL")), "id");
        post(200, editor + "/commands", command(4, Map.of("action", "SAVE", "name", "Contract " + UUID.randomUUID(),
                "layout", Map.of("view", "sql"))), "id");
        post(409, editor + "/commands", command(0, Map.of("action", "SAVE")), "code");
        alice().get(editor).then().statusCode(200);
        post(200, editor + "/runs", Map.of("runId", UUID.randomUUID(), "revision", 5, "parameterValues", Map.of()), "runId");
        post(409, editor + "/runs", Map.of("runId", UUID.randomUUID(), "revision", 0), "code");
        alice().get(workspace + "/editors/" + UUID.randomUUID()).then().statusCode(404);
        String unsaved = post(200, workspace + "/editors", command(1, Map.of("sql", "SELECT 1")), "editor.id");
        for (boolean discard : new boolean[]{false, true}) {
            post(200, workspace + "/commands", command(2, Map.of("action", "CLOSE", "editors",
                    List.of(Map.of("id", unsaved, "revision", 0, "discard", discard)))), "workspace.id");
        }
        post(400, workspace + "/commands", command(3, Map.of("action", "CLOSE")), "code");

        var text = Map.of("lastColumn", 0, "sql", "SELECT \"C\".\"city\", \"O\".\"customer_id\" FROM \"Customers\" AS \"C\" "
                + "INNER JOIN \"Orders\" AS \"O\" ON \"C\".\"customer_id\" = \"O\".\"customer_id\"");
        var design = alice().body(text).post(DESIGNER + "sql:parse").then().statusCode(200).extract().<Map<String, Object>>path("design");
        alice().body(Map.of("lastColumn", 0, "sql", "SELECT FROM")).post(DESIGNER + "sql:parse").then().statusCode(422);
        post(400, DESIGNER + "sql:parse", Map.of("sql", "SELECT 1"), "code");
        alice().body(design).post(DESIGNER + "design:compile?revision=2").then().statusCode(200);
        alice().body(EMPTY).post(DESIGNER + "design:compile").then().statusCode(422);
        post(400, DESIGNER + "design:compile", Map.of(), "code");
        alice().body(Map.of("sources", design.get("sources"))).post(DESIGNER + "choices").then().statusCode(200);
        post(400, DESIGNER + "choices", Map.of(), "code");
        alice().body(Map.of("revision", 0, "design", design, "edit", ADD)).post(DESIGNER + "edits").then().statusCode(200);
        post(400, DESIGNER + "edits", Map.of("revision", 0, "design", design), "code");
        alice().get(DESIGNER + "example").then().statusCode(200);
        alice().get("/api/v1/connections/nowhere/example").then().statusCode(404);
        var run = UUID.randomUUID();
        alice().body(Map.of("runId", run, "table", List.of("Orders"))).post(DESIGNER + "runs").then().statusCode(200);
        post(422, DESIGNER + "runs", Map.of("runId", run, "sql", "SELECT FROM"), "code");
        post(422, DESIGNER + "runs", Map.of("runId", run, "sql", SavedQueriesTest.SQL_1 + " WHERE \"total\" > :Least"), "code");

        alice().delete("/api/runs/" + run).then().statusCode(404);
        try (var worker = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var stopped = worker.submit(() -> post(409, DESIGNER + "runs", Map.of("runId", run, "sql", SLOW), "code"));
            // Stop answers 404 until the run has started.
            for (int i = 0; i < 100 && alice().delete("/api/runs/" + run).statusCode() != 204; i++) Thread.sleep(50);
            assertThat(stopped.get()).isEqualTo("CANCELLED");
        }
        String project = "/api/v1/projects/";
        String scope = UUID.randomUUID().toString();
        var header = Map.of("id", UUID.randomUUID(), "name", "Contract", "format", "Query Studio",
                "version", 1, "activeConnection", "northstar",
                "connections", List.of(Map.of("id", "northstar", "name", "Northstar", "dialect", "sqlite", "personal", false)),
                "settings", Map.of("showTableNames", true, "autoJoin", true, "outputAllFields", false));
        var version = Map.of("id", UUID.randomUUID(), "name", "Cities", "connectionId", "northstar",
                "version", 1, "sql", "SELECT 1", "references", List.of(), "savedAt", "2026-12-20T14:20:00Z");
        alice().body(version).post(project + "versions/0").then().statusCode(400);
        alice().header("X-Query-Studio-Project", scope).body(version).post(project + "versions/0").then().statusCode(204);
        alice().header("X-Query-Studio-Project", scope).body(header).post(project + "publish/2").then().statusCode(409);
        alice().header("X-Query-Studio-Project", scope).body(header).post(project + "publish/1").then().statusCode(204);
        alice().body(Map.of("format", "unknown")).post(project + "export").then().statusCode(400);
        alice().header("X-Query-Studio-Project", scope).body(header).post(project + "export").then().statusCode(200);
        assertThat(CONTRACT.checked).containsAll(CONTRACT.operations.stream()
                .flatMap(o -> Stream.of(o.id() + " success", o.id() + " failure")).toList());
    }

    @Test
    void theListedValuesAreTheOnesJavaAccepts() {
        assertThat(values("GridRequest/properties/edit/properties/action")).isEqualTo(names(DesignEdits.Action.values()));
        assertThat(values("Command/properties/action")).isEqualTo(names(Editors.Action.values()));
        assertThat(values("Editor/properties/prompt")).isEqualTo(names(Editors.Prompt.values()));
        assertThat(values("WorkspaceCommand/properties/action")).isEqualTo(names(Contract.WorkspaceAction.values()));
        assertThat(values("Failure/properties/code")).isEqualTo(names(Contract.Code.values()));
    }

    private static TreeSet<String> values(String schema) {
        return CONTRACT.at("/components/schemas/" + schema).path("enum").valueStream().filter(JsonNode::isString)
                .map(JsonNode::asString).collect(java.util.stream.Collectors.toCollection(TreeSet::new));
    }

    private static TreeSet<String> names(Enum<?>[] values) {
        return Stream.of(values).map(Enum::name).collect(java.util.stream.Collectors.toCollection(TreeSet::new));
    }
}
