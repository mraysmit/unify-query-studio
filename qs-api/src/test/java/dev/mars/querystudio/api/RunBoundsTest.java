package dev.mars.querystudio.api;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;

/** Runs stopped at their timeout, and databases that cannot be reached. */
@QuarkusTest
@TestProfile(RunBoundsTest.Bounds.class)
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class RunBoundsTest {

    public static class Bounds implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of(
                    "qs.run.timeout", "PT0.3S",
                    "qs.run.max-per-user", "1",
                    "qs.run.targets.northstar.max-total", "2",
                    "qs.connections.missing.name", "Gone",
                    "qs.connections.missing.dialect", "sqlite",
                    "qs.connections.missing.jdbc-url", "jdbc:sqlite:/no/such/dir/secret-name.db",
                    "qs.connections.missing.use-roles", "user");
        }
    }

    @Test
    void aSharedDatabaseRefusesExcessWorkAndRecoversAfterTimeout() throws Exception {
        try (var workers = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new java.util.concurrent.CyclicBarrier(3);
            var statuses = new java.util.ArrayList<java.util.concurrent.Future<Integer>>();
            for (String user : java.util.List.of("alice", "bob", "carol")) {
                statuses.add(workers.submit(() -> {
                    start.await();
                    var reply = RunsResourceTest.run(user, UUID.randomUUID().toString(), RunsResourceTest.SLOW, 10);
                    int status = reply.extract().statusCode();
                    if (status == 429) reply.body("code", equalTo("BUSY"))
                            .body("retryable", equalTo(true)).body("message", containsString("database"));
                    return status;
                }));
            }
            org.assertj.core.api.Assertions.assertThat(java.util.List.of(
                    statuses.get(0).get(), statuses.get(1).get(), statuses.get(2).get()))
                    .containsExactlyInAnyOrder(504, 504, 429);
        }
        RunsResourceTest.run("carol", UUID.randomUUID().toString(), "SELECT 1 AS \"One\"", 10).statusCode(200);
    }

    @Test
    void aRunThatExceedsTheTimeoutIsStopped() {
        RunsResourceTest.run("alice", UUID.randomUUID().toString(), RunsResourceTest.SLOW, 10)
                .statusCode(504)
                .body("message", containsString("was stopped"));
    }

    @Test
    void aUserAtTheRunLimitIsAskedToWaitAndOthersAreNot() throws Exception {
        try (var worker = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new java.util.concurrent.CyclicBarrier(3);
            var runs = new java.util.ArrayList<java.util.concurrent.Future<Integer>>();
            for (String user : new String[]{"alice", "alice", "bob"}) {
                runs.add(worker.submit(() -> {
                    start.await();
                    var answer = RunsResourceTest.run(user, UUID.randomUUID().toString(), RunsResourceTest.SLOW, 10);
                    int status = answer.extract().statusCode();
                    if (status == 429) answer.body("code", org.hamcrest.Matchers.equalTo("BUSY"))
                            .body("retryable", org.hamcrest.Matchers.is(true)).body("message", containsString("running"));
                    return status;
                }));
            }
            org.assertj.core.api.Assertions.assertThat(java.util.List.of(runs.get(0).get(), runs.get(1).get()))
                    .containsExactlyInAnyOrder(504, 429);
            org.assertj.core.api.Assertions.assertThat(runs.get(2).get()).isEqualTo(504);
        }
        RunsResourceTest.run("alice", UUID.randomUUID().toString(), "SELECT 1 AS \"One\"", 10).statusCode(200);
    }

    @Test
    void readingACrosstabsHeadingsIsStoppedAtTheTimeoutToo_andTheReplyAsksForThemToBeTyped() {
        String orders = java.util.stream.Stream.of("a", "b", "c", "d", "e", "f", "g")
                .map(alias -> "{\"alias\": \"" + alias + "\", \"table\": [\"Orders\"]}").collect(java.util.stream.Collectors.joining(", "));
        RunsResourceTest.as("alice").urlEncodingEnabled(false).contentType("application/json").body("""
                {
                  "sources": [%s],
                  "columns": [{"id": "c1", "table": "a", "field": "customer_id", "crosstab": "ROW_HEADING"},
                              {"id": "c2", "table": "b", "field": "status", "crosstab": "COLUMN_HEADING"},
                              {"id": "c3", "table": "c", "field": "total", "total": "SUM", "crosstab": "VALUE"}],
                  "totals": true, "crosstab": true, "columnHeadings": []
                }""".formatted(orders)).when().post("/api/connections/northstar/design:compile").then().log().ifValidationFails()
                .statusCode(422)
                .body("diagnostics[0].message", containsString("was stopped; type the headings in Column Headings."));
    }

    @Test
    void anUnreachableDatabaseIsABadGateway_withoutItsLocation() {
        RunsResourceTest.as("alice").when().get("/api/connections/missing/catalog").then()
                .statusCode(502)
                .body("message", equalTo("The database could not be reached."))
                .body("code", equalTo("DATABASE_UNAVAILABLE")).body("retryable", equalTo(true))
                .body("message", not(containsString("secret-name")));
        RunsResourceTest.run("alice", UUID.randomUUID().toString(), "SELECT 1", 10).statusCode(200);
    }
}
