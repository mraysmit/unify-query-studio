package dev.mars.querystudio.api;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.jboss.logmanager.ExtLogRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static dev.mars.querystudio.api.SavedQueriesTest.as;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/** Every route refuses in one form, and the request ID in it leads to the log and the audit event. */
@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class ErrorsTest {
    private static final String WORKSPACES = "/api/v1/workspaces";

    private record Line(String request, String text) {}

    private final List<Line> log = new CopyOnWriteArrayList<>();
    private final Handler collector = new Handler() {
        @Override public void publish(LogRecord record) {
            log.add(new Line(ExtLogRecord.wrap(record).getMdc("requestId"), ExtLogRecord.wrap(record).getFormattedMessage()));
        }
        @Override public void flush() {}
        @Override public void close() {}
    };
    private static final Logger LOGGER = Logger.getLogger("dev.mars.querystudio");

    @Inject DataSource db;

    @BeforeEach
    void collect() { LOGGER.addHandler(collector); }

    @AfterEach
    void stop() { LOGGER.removeHandler(collector); }

    private String refused(Response response, int status, String code, boolean retryable) {
        response.then().statusCode(status);
        var body = response.jsonPath();
        assertThat(body.getString("code")).as(response.asString()).isEqualTo(code);
        assertThat(body.getString("message")).isNotBlank();
        assertThat(body.getBoolean("retryable")).isEqualTo(retryable);
        assertThat(body.getList("diagnostics")).isNotNull();
        String request = body.getString("requestId");
        assertThat(response.header("X-Request-ID")).isEqualTo(request);
        assertThat(log).as("log of %s", request).anyMatch(l -> request.equals(l.request()) && l.text().contains(code));
        return request;
    }

    @Test
    void everyRouteRefusesInOneForm() {
        var unknown = UUID.randomUUID();
        refused(as("alice").get(WORKSPACES + "/" + unknown), 404, "NOT_FOUND", false);
        refused(as("alice").get(WORKSPACES + "/not-an-id"), 404, "NOT_FOUND", false);
        refused(as("alice").get("/api/queries/" + unknown), 404, "NOT_FOUND", false);
        refused(as("alice").delete("/api/runs/" + unknown), 404, "NOT_FOUND", false);
        refused(as("alice").get("/api/connections/nowhere/catalog"), 404, "NOT_FOUND", false);
        refused(as("alice").header("X-Query-Studio-Project", "no").get("/api/queries"), 400, "INVALID_INPUT", false);
        refused(as("alice").header("X-Query-Studio-Project", UUID.randomUUID().toString(), UUID.randomUUID().toString())
                .get("/api/queries"), 400, "INVALID_INPUT", false);
        refused(as("alice").body("null").post(WORKSPACES), 400, "INVALID_INPUT", false);
        refused(as("alice").body("{").post(WORKSPACES), 400, "INVALID_INPUT", false);
        refused(as("alice").body("[]").post(WORKSPACES), 400, "INVALID_INPUT", false);
        refused(as("alice").body(Map.of("name", "")).post("/api/queries"), 400, "INVALID_INPUT", false);
        refused(as("alice").contentType("text/plain").body("x").post(WORKSPACES), 415, "INVALID_INPUT", false);
        refused(as("alice").put(WORKSPACES), 405, "INVALID_INPUT", false);
    }

    @Test
    void aQueryThatFailsDuringExecutionIsDistinctFromInvalidSql() {
        var run = Map.of("runId", UUID.randomUUID(),
                "sql", "SELECT 1 / (\"order_id\" - \"order_id\") FROM \"public\".\"Orders\"");
        refused(as("alice", "pg").body(run).post("/api/connections/northstar-pg/runs"), 502, "QUERY_FAILED", false);
    }

    @Test
    void sqlErrorsAndNewerVersionsCarryTheirDetails() {
        var bad = as("alice").body(Map.of("name", "Bad", "connectionId", "northstar", "sql", "SELECT nope FROM \"Orders\"")).post("/api/queries");
        refused(bad, 422, "INVALID_SQL", false);
        assertThat(bad.jsonPath().getString("diagnostics[0].element")).isEqualTo("sql");

        var query = Map.of("name", "Ids " + UUID.randomUUID(), "connectionId", "northstar", "sql", SavedQueriesTest.SQL_1);
        String id = as("alice").body(query).post("/api/queries").then().statusCode(201).extract().path("id");
        var update = new java.util.HashMap<String, Object>(query);
        update.put("baseVersion", 9);
        var stale = as("alice").body(update).put("/api/queries/" + id);
        refused(stale, 409, "VERSION_CONFLICT", false);
        assertThat(stale.jsonPath().getString("current.id")).isEqualTo(id);
        assertThat(stale.jsonPath().getString("current.author")).isEqualTo("alice");
        assertThat(stale.jsonPath().getInt("current.version")).isEqualTo(1);
    }

    @Test
    void anUnexpectedErrorIsLoggedAndTellsTheUserNothingPrivate() throws SQLException {
        sql("ALTER TABLE workspace RENAME TO moved_away");
        try {
            var response = as("alice").get(WORKSPACES + "/" + UUID.randomUUID());
            refused(response, 500, "INTERNAL", true);
            assertThat(response.asString()).doesNotContain("relation", "SQL", "workspace");
        } finally {
            sql("ALTER TABLE moved_away RENAME TO workspace");
        }
    }

    @Test
    void theAuditEventNamesTheRequest() throws SQLException {
        var run = UUID.randomUUID();
        String request = as("alice").body(Map.of("runId", run, "sql", SavedQueriesTest.SQL_1)).post("/api/connections/northstar/runs")
                .then().statusCode(200).extract().header("X-Request-ID");
        try (var c = db.getConnection(); var s = c.prepareStatement("SELECT request_id FROM audit_event WHERE run_id = ?")) {
            s.setString(1, run.toString());
            try (var rows = s.executeQuery()) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getString(1)).isEqualTo(request);
            }
        }
    }

    @Test
    void aRequestWithoutASignInCanBeTracedToo() {
        var one = given().get(WORKSPACES).then().statusCode(401).extract().header("X-Request-ID");
        var two = given().get(WORKSPACES).then().statusCode(401).extract().header("X-Request-ID");
        assertThat(UUID.fromString(one)).isNotEqualTo(UUID.fromString(two));
    }

    private void sql(String statement) throws SQLException {
        try (var c = db.getConnection(); var s = c.createStatement()) {
            s.execute(statement);
        }
    }
}
