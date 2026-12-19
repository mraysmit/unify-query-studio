package com.unify.querystudio.server;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import io.restassured.specification.RequestSpecification;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;

@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class PersonalConnectionsTest {
    private static final String PERSONAL = "/api/personal";
    private static final String PG = PERSONAL + "/postgresql";

    private RequestSpecification user(String name) {
        return given().auth().oauth2(Users.token(name)).contentType("application/json");
    }

    @Test
    void onlyAuthorisedUsersCanRegisterAndConfiguredConnectionsCannotBeForgotten() {
        given().get(PERSONAL).then().statusCode(401);
        user("owner").get(PERSONAL).then().statusCode(200).body("enabled", is(true));
        PermissionsTest.as("vic", "viewer").get(PERSONAL).then().statusCode(200).body("enabled", is(false));
        PermissionsTest.as("vic", "viewer").body(Map.of("host", "localhost", "port", 5432, "database", "test",
                "username", "reader", "name", "New")).post(PG).then().statusCode(403);
        user("owner").delete(PERSONAL + "/northstar").then().statusCode(404);
    }

    @Test
    void recentFileHistoryHasAStableScopePerAccount() {
        String scope = user("owner").get(PERSONAL).then().statusCode(200)
                .body("historyScope", not(emptyOrNullString())).extract().path("historyScope");
        user("owner").get(PERSONAL).then().body("historyScope", equalTo(scope));
        user("other").get(PERSONAL).then().body("historyScope", not(equalTo(scope)));
    }

    @Test
    void postgresRejectsUnapprovedDestinationsAndDriverOptionsBeforeConnecting() {
        for (String host : new String[]{"not-approved.invalid", "localhost:5432/other", "jdbc:postgresql://localhost"}) {
            user("owner").body(Map.of("host", host, "port", 5432, "database", "test", "username", "reader",
                    "password", "never-return-this", "name", "New")).post(PG).then()
                    .statusCode(anyOf(is(400), is(403))).body(not(containsString("never-return-this")));
        }
        user("owner").body(Map.of("host", "localhost", "port", 5432, "database", "test?readOnly=false",
                "username", "reader", "name", "New")).post(PG).then().statusCode(400);
    }

    @Test
    void sqliteOnlyAcceptsBoundedInOrderFileContent() {
        String path = PERSONAL + "/sqlite?name=Example&upload=" + UUID.randomUUID();
        for (String slice : new String[]{"&offset=0&total=90000000", "&offset=10&total=40", "&offset=0&total=3"}) {
            user("owner").contentType("application/octet-stream").body(new byte[4])
                    .post(path + slice).then().statusCode(400);
        }
        user("owner").get("/api/connections").then().body("name", not(hasItem("Example")));
    }

    @Test
    void personalFilesArePrivateAndCanBeReconnectedWithoutLosingTheirIdentity(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        byte[] file = java.nio.file.Files.readAllBytes(com.unify.querystudio.testkit.NorthstarDatabase.create(dir.resolve("local.db")));
        String id = null;
        for (int i = 0; i < 2; i++) {
            String added = user("owner").contentType("application/octet-stream").body(file)
                    .post(PERSONAL + "/sqlite?name=Mine&upload=" + UUID.randomUUID() + "&offset=0&total=" + file.length)
                    .then().statusCode(200).body("name", is("Mine")).body("personal", is(true))
                    .body("$", not(hasKey("jdbcUrl"))).extract().path("id");
            if (id != null) org.assertj.core.api.Assertions.assertThat(added).isEqualTo(id);
            id = added;
            user("other").get("/api/connections").then().body("id", not(hasItem(id)));
            user("other").get("/api/connections/" + id + "/catalog").then().statusCode(404);
            user("other").delete(PERSONAL + "/" + id).then().statusCode(404);
            user("owner").body(PermissionsTest.run()).post("/api/connections/" + id + "/runs").then().statusCode(200);
            user("owner").delete(PERSONAL + "/" + id).then().statusCode(204);
            user("owner").get("/api/connections/" + id + "/catalog").then().statusCode(404);
        }
    }
}
