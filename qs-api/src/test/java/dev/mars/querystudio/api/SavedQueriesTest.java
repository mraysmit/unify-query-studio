package dev.mars.querystudio.api;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;

/**
 * Saved queries: canonical SQL plus layout, a new version on every save, optimistic locking, and
 * private to their owner until sharing exists.
 */
@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class SavedQueriesTest {

    @jakarta.inject.Inject
    io.agroal.api.AgroalDataSource applicationDb;

    @Test
    void upgradeAPopulatedLibraryThroughEveryMigrationWithoutChangingExistingRows() throws Exception {
        try (var c = applicationDb.getConnection(); var sql = c.createStatement()) {
            c.setAutoCommit(false);
            try {
                String schema = "upgrade_" + java.util.UUID.randomUUID().toString().replace("-", "");
                sql.execute("CREATE SCHEMA " + schema);
                sql.execute("SET LOCAL search_path TO " + schema);
                var path = java.nio.file.Path.of("../qs-server/src/main/resources/db/migration");
                try (var files = java.nio.file.Files.list(path)) {
                    for (var migration : files.sorted(java.util.Comparator.comparingInt(SavedQueriesTest::number)).toList()) {
                        if (!migration.getFileName().toString().endsWith(".sql")) continue;
                        sql.execute(java.nio.file.Files.readString(migration));
                        if (migration.getFileName().toString().startsWith("V1__")) {
                            sql.execute("INSERT INTO saved_query VALUES (gen_random_uuid(),'owner','Legacy','northstar',1,now())");
                            sql.execute("INSERT INTO query_version SELECT gen_random_uuid(),id,1,'SELECT 7',null,'owner',now() FROM saved_query");
                        }
                    }
                }
                try (var rs = sql.executeQuery("""
                        SELECT q.id=q.logical_id, q.workspace, v.sql, q.owner
                        FROM saved_query q JOIN query_version v ON v.query_id=q.id""")) {
                    org.assertj.core.api.Assertions.assertThat(rs.next()).isTrue();
                    org.assertj.core.api.Assertions.assertThat(rs.getBoolean(1)).isTrue();
                    org.assertj.core.api.Assertions.assertThat(rs.getString(2)).isEmpty();
                    org.assertj.core.api.Assertions.assertThat(rs.getString(3)).isEqualTo("SELECT 7");
                    org.assertj.core.api.Assertions.assertThat(rs.getString(4)).isEqualTo("owner");
                    org.assertj.core.api.Assertions.assertThat(rs.next()).isFalse();
                }
            } finally {
                c.rollback();
            }
        }
    }

    /** V10 comes after V9, not after V1. */
    private static int number(java.nio.file.Path migration) {
        return Integer.parseInt(migration.getFileName().toString().replaceAll("^V(\\d+)__.*", "$1"));
    }

    @jakarta.inject.Inject
    dev.mars.querystudio.server.application.library.QueryLibrary repository;

    @Test
    void aRepositoryCallNeedsOnlyTheExplicitScope() {
        var workspace = java.util.UUID.randomUUID().toString();
        var user = new dev.mars.querystudio.server.application.library.RequestScope(new dev.mars.querystudio.server.application.Actor("owner", java.util.Set.of()), workspace);
        var other = new dev.mars.querystudio.server.application.library.RequestScope(new dev.mars.querystudio.server.application.Actor("other", java.util.Set.of()), workspace);
        var standalone = new dev.mars.querystudio.server.application.library.RequestScope(new dev.mars.querystudio.server.application.Actor("owner", java.util.Set.of()), "");
        var id = repository.create(user, null, "Scoped", "", "northstar", SQL_1, Map.of(), java.util.List.of());
        try {
            org.assertj.core.api.Assertions.assertThat(repository.latest(id, user)).isPresent();
            org.assertj.core.api.Assertions.assertThat(repository.latest(id, other)).isEmpty();
            org.assertj.core.api.Assertions.assertThat(repository.latest(id, standalone)).isEmpty();
            repository.closeProject(other);
            org.assertj.core.api.Assertions.assertThat(repository.ids(user, "northstar")).containsExactly(id.toString());
        } finally {
            repository.closeProject(user);
        }
        org.assertj.core.api.Assertions.assertThat(repository.latest(id, user)).isEmpty();
    }

    static RequestSpecification as(String user, String... groups) {
        return given().filter(ContractCheck.CONTRACT).auth().oauth2(Users.token(user, groups.length == 0 ? new String[]{"user"} : groups))
                .contentType(ContentType.JSON);
    }

    static final String SQL_1 = "SELECT \"Orders\".\"order_id\" FROM \"Orders\"";
    static final String SQL_2 = "SELECT \"Orders\".\"order_id\", \"Orders\".\"total\" FROM \"Orders\"";

    static Map<String, Object> query(String name, String sql, Integer baseVersion) {
        Map<String, Object> body = new HashMap<>();
        body.put("name", name);
        body.put("connectionId", "northstar");
        body.put("sql", sql);
        body.put("layout", Map.of("tables", Map.of("Orders", Map.of("x", 40, "y", 60))));
        if (baseVersion != null) body.put("baseVersion", baseVersion);
        return body;
    }

    static String save(String user, String name, String sql) {
        return as(user).body(query(name, sql, null)).post("/api/queries").then()
                .statusCode(201).body("version", equalTo(1)).extract().path("id");
    }

    @Test
    void retriesUseScopedReceiptsAndARevisionChangesOnlyForCommittedLibraryChanges() {
        String project = java.util.UUID.randomUUID().toString();
        String receipt = java.util.UUID.randomUUID().toString();
        String scope = "X-Query-Studio-Project", key = "X-Query-Studio-Write";
        String path = "/api/queries", revision = path + "/revision", outcome = path + "/writes/" + receipt;
        var body = query("Shared name", SQL_1, null);
        as("alice").header(scope, project).get(revision).then().statusCode(200).body("revision", equalTo(0));
        String id = as("alice").header(scope, project).header(key, receipt).body(body)
                .post(path).then().statusCode(201).extract().path("id");
        as("alice").header(scope, project).body(body).post(path).then().statusCode(201).body("id", not(id));
        as("alice").header(scope, project).header(key, receipt).body(body).post(path)
                .then().statusCode(201).body("id", equalTo(id)).body("version", equalTo(1));
        as("alice").header(scope, project).get(outcome).then().statusCode(200).body("id", equalTo(id));
        as("bob").header(scope, project).get(outcome).then().statusCode(404);
        as("alice").get(outcome).then().statusCode(404);
        as("alice").header(scope, project).header(key, receipt).body(query("Different", SQL_2, null))
                .post(path).then().statusCode(409);
        // The same write ID cannot be reused with a different body, even when that SQL is invalid.
        as("alice").header(scope, project).header(key, receipt).body(query("Different", "SELECT bad_field", null))
                .post(path).then().statusCode(409);
        String update = java.util.UUID.randomUUID().toString();
        for (int i = 0; i < 2; i++) {
            as("alice").header(scope, project).header(key, update).body(query("Edit", SQL_2, 1))
                    .put(path + "/" + id).then().statusCode(200).body("version", equalTo(2));
        }
        as("alice").header(scope, project).get(path + "/" + id + "/versions").then().body("size()", equalTo(2));
        as("alice").header(scope, project).get(revision).then().body("revision", equalTo(3));
        as("alice").header(scope, project).delete(path + "/project").then().statusCode(204);
        as("alice").header(scope, project).get(outcome).then().statusCode(404);
    }

    @Test
    void rejectMalformedWorkspaceAndWriteIdsBeforeChangingData() {
        as("alice").header("X-Query-Studio-Project", "1-2-3-4-5").get("/api/queries").then().statusCode(400);
        as("alice").header("X-Query-Studio-Write", "bad").body(query("No", SQL_1, null))
                .post("/api/queries").then().statusCode(400);
    }

    @Test
    void projectQueriesKeepTheirIdsAcrossCopiesAndArePrivateToTheProjectAndOwner() {
        String scope = java.util.UUID.randomUUID().toString(), copy = java.util.UUID.randomUUID().toString();
        String header = "X-Query-Studio-Project";
        String id = as("alice").header(header, scope).body(query("Order IDs", SQL_1, null))
                .post("/api/queries").then().statusCode(201).extract().path("id");
        String path = "/api/queries/" + id;
        as("alice").get("/api/queries").then().body("id", not(hasItem(id)));
        as("alice").header(header, copy).get(path).then().statusCode(404);
        as("bob").header(header, scope).get(path).then().statusCode(404);
        as("alice").header(header, copy).delete(path).then().statusCode(404);
        as("alice").header(header, copy).body(query("New", SQL_2, 1)).put(path).then().statusCode(404);
        var version = as("alice").header(header, scope).get(path + "/versions").then()
                .statusCode(200).extract().jsonPath().getMap("[0]");
        as("alice").body(version).post("/api/queries/restore").then().statusCode(400);
        as("alice").header(header, copy).body(version).post("/api/queries/restore").then().statusCode(204);
        as("alice").header(header, copy).body(version).post("/api/queries/restore").then().statusCode(409);
        as("alice").header(header, copy).body(query("New", SQL_2, 1)).put(path).then().statusCode(200);
        as("alice").header(header, copy).get(path).then().body("sql", equalTo(SQL_2));
        as("alice").header(header, scope).get(path).then().body("sql", equalTo(SQL_1));
        as("alice").header(header, copy).delete("/api/queries/project").then().statusCode(204);
        as("alice").header(header, copy).get(path).then().statusCode(404);
        as("alice").header(header, scope).get(path).then().statusCode(200);
    }

    @Test
    void aSavedQueryKeepsItsSqlLayoutAuthorAndVersion() {
        String id = save("alice", "Order IDs", SQL_1);
        as("alice").get("/api/queries/" + id).then().statusCode(200)
                .body("name", equalTo("Order IDs"))
                .body("connectionId", equalTo("northstar"))
                .body("sql", equalTo(SQL_1))
                .body("layout.tables.Orders.x", equalTo(40))
                .body("version", equalTo(1))
                .body("author", equalTo("alice"))
                .body("savedAt", notNullValue());
        as("alice").get("/api/queries").then().statusCode(200).body("id", hasItem(id));
    }

    @Test
    void deletingAQueryRemovesItAndEveryVersion_andOnlyItsOwnerMay() {
        String id = save("alice", "Gone soon", SQL_1);
        as("alice").body(query("Gone soon", SQL_2, 1)).put("/api/queries/" + id).then().statusCode(200);
        as("bob").delete("/api/queries/" + id).then().statusCode(404); // another user's is not there for them
        as("alice").get("/api/queries/" + id).then().statusCode(200);
        as("alice").delete("/api/queries/" + id).then().statusCode(204);
        as("alice").get("/api/queries/" + id).then().statusCode(404);
        as("alice").get("/api/queries/" + id + "/versions").then().statusCode(404);
        as("alice").get("/api/queries").then().statusCode(200).body("id", not(hasItem(id)));
        as("alice").delete("/api/queries/" + id).then().statusCode(404); // gone already
        as("alice").delete("/api/queries/not-a-uuid").then().statusCode(404);
    }

    @Test
    void deletingAQueryWhileAnEditIsInFlightDoesNotRecreateIt() throws Exception {
        String id = save("alice", "Concurrent delete", SQL_1);
        String path = "/api/queries/" + id;
        String write = UUID.randomUUID().toString();
        try (var workers = Executors.newVirtualThreadPerTaskExecutor(); var c = applicationDb.getConnection()) {
            Future<Response> deletion, edit;
            c.setAutoCommit(false);
            try {
                // Hold the query row. DELETE will own the library lock while PUT reads the still-visible
                // query and compiles the edit, then waits for DELETE to release the library.
                int holder;
                try (var lock = c.prepareStatement("SELECT pg_backend_pid() FROM saved_query WHERE logical_id = ? FOR UPDATE")) {
                    lock.setObject(1, UUID.fromString(id));
                    try (var row = lock.executeQuery()) {
                        org.assertj.core.api.Assertions.assertThat(row.next()).isTrue();
                        holder = row.getInt(1);
                    }
                }
                deletion = workers.submit(() -> as("alice").delete(path));
                int deleting = awaitBlockedRequest(c, holder);
                edit = workers.submit(() -> as("alice").header("X-Query-Studio-Write", write)
                        .body(query("Edited", SQL_2, 1)).put(path));
                awaitBlockedRequest(c, deleting);
            } finally {
                c.rollback();
            }
            deletion.get(10, TimeUnit.SECONDS).then().statusCode(204);
            edit.get(10, TimeUnit.SECONDS).then().statusCode(404).body("code", equalTo("NOT_FOUND"));
        }
        as("alice").get(path).then().statusCode(404);
        as("alice").get("/api/queries/writes/" + write).then().statusCode(404);
    }

    private static int awaitBlockedRequest(Connection c, int blocker) throws SQLException, InterruptedException {
        try (var waiters = c.prepareStatement("""
                SELECT pid FROM pg_locks
                WHERE NOT granted AND ? = ANY(pg_blocking_pids(pid))
                """)) {
            waiters.setInt(1, blocker);
            long start = System.nanoTime();
            while (System.nanoTime() - start < TimeUnit.SECONDS.toNanos(10)) {
                try (var rows = waiters.executeQuery()) {
                    if (rows.next()) return rows.getInt(1);
                }
                Thread.sleep(20);
            }
            throw new AssertionError("No request waited for PostgreSQL backend " + blocker);
        }
    }

    @Test
    void everySaveIsANewVersion() {
        String id = save("alice", "Totals", SQL_1);
        as("alice").body(query("Totals", SQL_2, 1)).put("/api/queries/" + id).then()
                .statusCode(200).body("version", equalTo(2));
        as("alice").get("/api/queries/" + id).then().body("sql", equalTo(SQL_2)).body("version", equalTo(2));
        as("alice").get("/api/queries/" + id + "/versions").then().statusCode(200)
                .body("version", contains(2, 1))
                .body("sql", contains(SQL_2, SQL_1));
    }

    @Test
    void savingOverANewerVersionIsRefused_andTheNewerVersionIsOffered() {
        String id = save("alice", "Shared edit", SQL_1);
        as("alice").body(query("Shared edit", SQL_2, 1)).put("/api/queries/" + id).then().statusCode(200);
        as("alice").body(query("Shared edit", SQL_1, 1)).put("/api/queries/" + id).then()
                .statusCode(409)
                .body("current.version", equalTo(2))
                .body("current.id", equalTo(id))
                .body("current.author", equalTo("alice"));
    }

    @Test
    void queriesArePrivateToTheirOwner() {
        String id = save("alice", "Private", SQL_1);
        as("bob").get("/api/queries/" + id).then().statusCode(404);
        as("bob").body(query("Mine now", SQL_2, 1)).put("/api/queries/" + id).then().statusCode(404);
        as("bob").get("/api/queries").then().statusCode(200).body("id", not(hasItem(id)));
    }

    @Test
    void onlyValidSqlForAConnectionYouMayUseIsSaved() {
        as("alice").body(query("Broken", "SELECT \"nope\" FROM \"Orders\"", null)).post("/api/queries").then()
                .statusCode(422).body("diagnostics[0].message", containsString("nope"));
        Map<String, Object> elsewhere = query("Elsewhere", SQL_1, null);
        elsewhere.put("connectionId", "finance");
        as("alice").body(elsewhere).post("/api/queries").then().statusCode(404);
    }

    @Test
    void aQueryKeepsItsDescription() {
        Map<String, Object> body = query("Described", SQL_1, null);
        body.put("description", "Every order, for the monthly check");
        String id = as("alice").body(body).post("/api/queries").then().statusCode(201).extract().path("id");
        as("alice").get("/api/queries/" + id).then().body("description", equalTo("Every order, for the monthly check"));
        as("alice").get("/api/queries").then().body("find { it.id == '" + id + "' }.description",
                equalTo("Every order, for the monthly check"));
        Map<String, Object> edit = query("Described", SQL_1, 1);
        edit.put("description", "Changed");
        as("alice").body(edit).put("/api/queries/" + id).then().statusCode(200);
        as("alice").get("/api/queries/" + id).then().body("description", equalTo("Changed"));
    }
}
