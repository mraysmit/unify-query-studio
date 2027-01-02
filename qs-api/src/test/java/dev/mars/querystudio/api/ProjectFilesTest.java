package dev.mars.querystudio.api;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;

@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class ProjectFilesTest {
    private final String workspace = UUID.randomUUID().toString();
    private final String id = UUID.randomUUID().toString();
    private final Map<String, Object> header = Map.of("format", "Query Studio", "version", 1,
            "name", "Private", "id", UUID.randomUUID(), "activeConnection", "northstar",
            "settings", Map.of("autoJoin", true, "outputAllFields", false, "showTableNames", true),
            "connections", List.of(Map.of("id", "northstar", "name", "Northstar", "dialect", "sqlite", "personal", false)));

    private RequestSpecification as(String user) {
        return given().auth().oauth2(Users.token(user)).contentType(ContentType.JSON)
                .header("X-Query-Studio-Project", workspace);
    }

    private Map<String, Object> version(int n) {
        return Map.of("id", id, "name", "Cities", "connectionId", "northstar", "version", n,
                "sql", "SELECT " + n, "savedAt", "2026-12-20T14:20:00Z", "references", List.of(),
                "layout", Map.of("view", "sql", "parameterValues", "private"));
    }

    @Test
    void onlyTheCompleteDocumentCanBeOpenedOrDownloaded() {
        as("alice").body(version(1)).post("/api/v1/projects/versions/0").then().statusCode(204);
        as("alice").get("/api/queries").then().statusCode(200).body("$", empty());
        as("alice").body(header).post("/api/v1/projects/publish/2").then().statusCode(409);
        as("alice").body(version(2)).post("/api/v1/projects/versions/1").then().statusCode(204);
        as("bob").body(header).post("/api/v1/projects/publish/2").then().statusCode(409);
        for (int i = 0; i < 2; i++) {
            as("alice").body(header).post("/api/v1/projects/publish/2").then().statusCode(204);
        }
        as("alice").body(header).post("/api/v1/projects/export").then().statusCode(200)
                .body("queries.id", contains(id)).body("queries[0].versions.version", contains(1, 2))
                .body("queries[0].versions.sql", contains("SELECT 1", "SELECT 2"))
                .body("queries[0].versions[0].layout", not(hasKey("parameterValues")));
        as("bob").body(header).post("/api/v1/projects/export").then().statusCode(200).body("queries", empty());
    }

    @Test
    void wrongScopeAndInvalidLayoutAreRejectedWithoutPublishing() {
        given().auth().oauth2(Users.token("alice")).contentType(ContentType.JSON).body(version(1))
                .post("/api/v1/projects/versions/0").then().statusCode(400);
        var malformed = new java.util.HashMap<>(version(1));
        malformed.put("layout", Map.of("sources", Map.of("Customers", Map.of("x", -1, "y", 2))));
        as("alice").body(malformed).post("/api/v1/projects/versions/0").then().statusCode(400);
        as("alice").body(header).post("/api/v1/projects/publish/1").then().statusCode(409);
        as("alice").get("/api/queries").then().statusCode(200).body("$", empty());
    }
}
