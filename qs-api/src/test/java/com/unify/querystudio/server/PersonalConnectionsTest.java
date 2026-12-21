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
    void stagedTargetsAreOwnerPrivateUntilCommitAndCancellationCannotReplaceAPool(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        byte[] file = java.nio.file.Files.readAllBytes(com.unify.querystudio.testkit.NorthstarDatabase.create(dir.resolve("stage.db")));
        String header = "X-Query-Studio-Attempt";
        String attempt = UUID.randomUUID().toString();
        String endpoint = PERSONAL + "/attempts/" + attempt;
        String url = PERSONAL + "/sqlite?name=Candidate&upload=" + UUID.randomUUID() + "&offset=0&total=" + file.length;
        String id = user("staging").header(header, attempt).contentType("application/octet-stream").body(file).post(url)
                .then().statusCode(200).extract().path("id");
        String catalog = "/api/connections/" + id + "/catalog";
        user("staging").get(catalog).then().statusCode(404);
        user("staging").get("/api/connections").then().body("id", not(hasItem(id)));
        user("other").header(header, attempt).get(catalog).then().statusCode(404);
        user("other").post(endpoint + "/commit").then().statusCode(404);
        user("staging").header(header, attempt).get(catalog).then().statusCode(200);
        for (int i = 0; i < 2; i++) user("staging").post(endpoint + "/commit").then().statusCode(200).body("status", is("committed"));
        user("staging").get(endpoint).then().body("status", is("committed"));
        user("staging").delete(endpoint).then().body("status", is("committed"));
        user("staging").get(catalog).then().statusCode(200);
        String replacement = UUID.randomUUID().toString();
        user("staging").header(header, replacement).contentType("application/octet-stream").body(file)
                .post(url.replace("Candidate", "Replacement")).then().statusCode(200).body("id", is(id));
        user("staging").get("/api/connections").then().body("name", hasItem("Candidate"));
        String second = PERSONAL + "/attempts/" + replacement;
        user("staging").delete(second).then().statusCode(200).body("status", is("cancelled"));
        user("staging").post(second + "/commit").then().body("status", is("cancelled"));
        user("staging").get("/api/connections").then().body("name", not(hasItem("Replacement")));
        user("staging").get(catalog).then().statusCode(200);
        user("staging").delete(PERSONAL + "/" + id).then().statusCode(204);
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
    void entireMaximumUploadIsReadableThenReleased(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        var file = com.unify.querystudio.testkit.NorthstarDatabase.create(dir.resolve("large.db"));
        int maximum = 64 * 1024 * 1024;
        try (var input = new java.io.RandomAccessFile(file.toFile(), "rw")) {
            input.setLength(maximum);
            String url = PERSONAL + "/sqlite?name=Full&upload=" + UUID.randomUUID() + "&total=" + maximum;
            String target = null;
            for (int offset = 0; offset < maximum;) {
                byte[] chunk = new byte[Math.min(maximum - offset, 192 * 1024)];
                input.readFully(chunk);
                var response = user("maximum").contentType("application/octet-stream")
                        .body(chunk).post(url + "&offset=" + offset);
                offset += chunk.length;
                if (offset == maximum) target = response.then().statusCode(200).extract().path("id");
                else response.then().statusCode(202);
            }
            try {
                user("maximum").body(PermissionsTest.run()).post("/api/connections/" + target + "/runs")
                        .then().statusCode(200);
            } finally {
                user("maximum").delete(PERSONAL + "/" + target).then().statusCode(204);
            }
        }
    }

    @Test
    void chunkAndRequestLimitsAndAnInterruptedTransferDoNotPublishATarget() throws Exception {
        String id = UUID.randomUUID().toString();
        String upload = PERSONAL + "/sqlite?name=Interrupted&upload=" + UUID.randomUUID() + "&offset=0&total=";
        String header = "X-Query-Studio-Attempt";
        int chunk = 192 * 1024, maximum = 64 * 1024 * 1024;
        byte[] data = java.util.Arrays.copyOf("SQLite format 3\0".getBytes(java.nio.charset.StandardCharsets.US_ASCII), chunk);
        for (int length : new int[]{chunk + 1, 256 * 1024}) {
            user("bounded").header(header, id).contentType("application/octet-stream")
                    .body(java.util.Arrays.copyOf(data, length)).post(upload + maximum).then()
                    .statusCode(400);
        }
        // Read the rejection before writing the oversized body. Vert.x closes the socket on 413.
        try (var client = java.net.http.HttpClient.newBuilder().version(java.net.http.HttpClient.Version.HTTP_1_1).build()) {
            var request = java.net.http.HttpRequest.newBuilder(java.net.URI.create(
                            "http://localhost:" + io.restassured.RestAssured.port + upload + maximum))
                    .header("Authorization", "Bearer " + Users.token("bounded")).header(header, id)
                    .header("Content-Type", "application/octet-stream").expectContinue(true)
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofByteArray(new byte[256 * 1024 + 1])).build();
            org.assertj.core.api.Assertions.assertThat(client.send(request,
                    java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(413);
        }
        user("bounded").header(header, id).contentType("application/octet-stream")
                .body(data).post(upload + (maximum + 1)).then().statusCode(400);
        user("bounded").header(header, id).contentType("application/octet-stream")
                .body(data).post(upload + maximum).then().statusCode(202);
        user("bounded").delete(PERSONAL + "/attempts/" + id).then().statusCode(200);
        user("bounded").header(header, id).contentType("application/octet-stream")
                .body(data).post(upload.replace("offset=0", "offset=" + chunk) + maximum).then().statusCode(400);
        user("bounded").get("/api/connections").then().body("name", not(hasItem("Interrupted")));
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
