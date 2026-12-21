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
    private static final String ROOT = "/api/v1/workspaces";
    private String start() {
        return ROOT + "/" + as("alice").body(Map.of("connectionId", "northstar")).post(ROOT)
                .then().statusCode(201).body("revision", equalTo(0)).extract().path("id");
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
}
