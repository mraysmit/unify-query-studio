package dev.mars.querystudio.api;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Every run attempt is audited: who, where, which SQL, what ran, how many rows, how long, and how it ended. */
@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class AuditLogTest {

    @Inject
    AgroalDataSource db;

    static final String SQL = "SELECT \"Orders\".\"order_id\" FROM \"Orders\"";

    /** One row of the audit log, as stored. */
    record AuditEvent(String userName, String connectionId, String sqlSha256, String targetSql, Integer rowCount,
                      Long durationMs, String outcome, Instant at) {
    }

    AuditEvent event(String runId) throws SQLException {
        try (Connection c = db.getConnection();
             PreparedStatement s = c.prepareStatement("""
                     SELECT user_name, connection_id, sql_sha256, target_sql, row_count, duration_ms, outcome, at
                     FROM audit_event WHERE run_id = ?""")) {
            s.setString(1, runId);
            List<AuditEvent> events = new ArrayList<>();
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    events.add(new AuditEvent(r.getString(1), r.getString(2), r.getString(3), r.getString(4),
                            r.getObject(5, Integer.class), r.getObject(6, Long.class), r.getString(7),
                            r.getTimestamp(8).toInstant()));
                }
            }
            assertThat(events).hasSize(1);
            return events.getFirst();
        }
    }

    static String sha256(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void aRunIsAuditedWithItsSqlRowsAndDuration() throws Exception {
        String runId = UUID.randomUUID().toString();
        RunsResourceTest.run("alice", runId, SQL, 5).statusCode(200);
        AuditEvent e = event(runId);
        assertThat(e.userName()).isEqualTo("alice");
        assertThat(e.connectionId()).isEqualTo("northstar");
        assertThat(e.sqlSha256()).isEqualTo(sha256(SQL));
        assertThat(e.targetSql()).startsWith("SELECT \"order_id\"");
        assertThat(e.rowCount()).isEqualTo(5);
        assertThat(e.durationMs()).isNotNull().isGreaterThanOrEqualTo(0L);
        assertThat(e.outcome()).isEqualTo("OK");
        assertThat(e.at()).isNotNull();
    }

    @Test
    void refusedAndInvalidRunsAreAuditedToo() throws Exception {
        String invalid = UUID.randomUUID().toString();
        RunsResourceTest.run("alice", invalid, "DELETE FROM \"Orders\"", 5).statusCode(422);
        assertThat(event(invalid).outcome()).isEqualTo("INVALID");
        assertThat(event(invalid).targetSql()).isNull();

        String denied = UUID.randomUUID().toString();
        PermissionsTest.as("vic", "viewer").body(Map.of("runId", denied, "sql", SQL, "maxRows", 5))
                .post("/api/connections/northstar/runs").then().statusCode(403);
        assertThat(event(denied).outcome()).isEqualTo("DENIED");
        assertThat(event(denied).userName()).isEqualTo("vic");
    }

    @Test
    void malformedAndDuplicateRequestsAreAuditedAndCannotReplaceTheRegisteredRun() throws Exception {
        String id = UUID.randomUUID().toString();
        RunsResourceTest.as("malformed").body(java.util.Map.of("runId", id))
                .post("/api/connections/northstar/runs").then().statusCode(400);
        assertThat(lastOf("malformed").get(1)).isEqualTo("INVALID");
        String key = UUID.randomUUID().toString();
        var concurrent = java.util.concurrent.CompletableFuture.supplyAsync(() ->
                RunsResourceTest.run("original", key, RunsResourceTest.SLOW, 10).extract().statusCode());
        try {
            long deadline = System.nanoTime() + java.time.Duration.ofSeconds(6).toNanos();
            int status;
            do {
                Thread.sleep(100);
                status = RunsResourceTest.run("duplicate", key, "SELECT 1", 1).extract().statusCode();
            } while (status == 200 && System.nanoTime() < deadline);
            assertThat(status).isEqualTo(409);
            assertThat(lastOf("duplicate").get(1)).isEqualTo("INVALID");
            RunsResourceTest.awaitCancel("duplicate", key, 404);
        } finally {
            RunsResourceTest.awaitCancel("original", key, 204);
        }
        assertThat(concurrent.get()).isEqualTo(409);
        RunsResourceTest.run("replacement", key, "SELECT 1", 1).statusCode(200);
    }

    @Test
    void invalidSqlAndParametersLeaveNoDiagnosticTextInTheAuditLog() throws Exception {
        String user = "invalid-" + UUID.randomUUID();
        RunsResourceTest.run(user, UUID.randomUUID().toString(),
                "SELECT \"private_marker\" FROM \"Orders\"", 5).statusCode(422);
        checkFailure(user, "RUN", "INVALID", null);

        String binding = "binding-" + UUID.randomUUID();
        RunsResourceTest.as(binding).body(Map.of("runId", UUID.randomUUID().toString(),
                "sql", SQL + " WHERE \"order_id\" = :amount", "parameterTypes", Map.of("amount", "INTEGER"),
                "parameterValues", Map.of("amount", "private_marker")))
                .post("/api/connections/northstar/runs").then().statusCode(422);
        checkFailure(binding, "RUN", "INVALID", null);
    }

    @Test
    void postgresFailuresKeepTheDatabaseCodeWithoutTheRejectedValue() throws Exception {
        String user = "preview-" + UUID.randomUUID();
        PermissionsTest.as(user, "pg").body(Map.of("runId", UUID.randomUUID().toString(),
                "sql", "SELECT CAST(\"status\" AS INTEGER) FROM \"public\".\"Orders\""))
                .post("/api/connections/northstar-pg/runs").then().statusCode(502);
        checkFailure(user, "RUN", "FAILED", "22P02");
    }

    @Test
    void failedHeadingReadsAlsoDiscardTheDriverMessage() throws Exception {
        String user = "headings-" + UUID.randomUUID();
        String design = DesignResourceTest.CROSSTAB.formatted("status", "", "[]")
                .replace("\"table\": [", "\"table\": [\"public\", ")
                .replace("\"table\": \"Orders\", \"field\": \"status\"",
                        "\"expression\": \"CAST(\\\"Orders\\\".\\\"status\\\" AS INTEGER)\"");
        PermissionsTest.as(user, "pg").body(design)
                .post("/api/connections/northstar-pg/design:compile").then().statusCode(422);
        checkFailure(user, "COLUMN_HEADINGS", "FAILED", "22P02");
    }

    private void checkFailure(String user, String action, String outcome, String state) throws SQLException {
        try (var connection = db.getConnection();
             var statement = connection.prepareStatement("""
                     SELECT action, outcome, message, sql_state, request_id, vendor_code
                     FROM audit_event WHERE user_name = ?""")) {
            statement.setString(1, user);
            try (var rows = statement.executeQuery()) {
                assertThat(rows.next()).as(action).isTrue();
                assertThat(rows.getString(1)).isEqualTo(action);
                assertThat(rows.getString(2)).isEqualTo(outcome);
                assertThat(rows.getString(3)).isNull();
                assertThat(rows.getString(4)).isEqualTo(state);
                assertThat(rows.getObject(5)).isNotNull();
                assertThat(rows.getObject(6)).isNull();
                assertThat(rows.next()).isFalse();
            }
        }
    }

    @Test
    void aCancelledRunIsAuditedAsCancelled() throws Exception {
        String runId = UUID.randomUUID().toString();
        var status = java.util.concurrent.CompletableFuture.supplyAsync(
                () -> RunsResourceTest.run("alice", runId, RunsResourceTest.SLOW, 10).extract().statusCode());
        RunsResourceTest.awaitCancel("alice", runId, 204);
        assertThat(status.get()).isEqualTo(409);
        assertThat(event(runId).outcome()).isEqualTo("CANCELLED");
    }

    /** The last event of this user: its action, outcome and row count. */
    List<Object> lastOf(String user) throws SQLException {
        try (Connection c = db.getConnection();
             PreparedStatement s = c.prepareStatement("""
                     SELECT action, outcome, row_count FROM audit_event WHERE user_name = ? ORDER BY at DESC LIMIT 1""")) {
            s.setString(1, user);
            try (ResultSet r = s.executeQuery()) {
                assertThat(r.next()).as("an audit event of %s", user).isTrue();
                return java.util.Arrays.asList(r.getString(1), r.getString(2), r.getObject(3, Integer.class));
            }
        }
    }

    @Test
    void readingColumnHeadingsToCompileACrosstabIsAuditedAsSuch_whetherRefusedOrDone() throws Exception {
        String design = DesignResourceTest.CROSSTAB.formatted("status", "<> 'Cancelled'", "[]");
        String viewer = "viewer-" + UUID.randomUUID();
        // One who may design but not run is told to type the headings: reading them runs a query.
        PermissionsTest.as(viewer, "viewer").body(design).post("/api/connections/northstar/design:compile")
                .then().statusCode(422)
                .body("diagnostics[0].message", org.hamcrest.Matchers.equalTo("Column Headings can't be read from the data "
                        + "without the right to run queries on this connection; type the headings in Column Headings."));
        assertThat(lastOf(viewer)).containsExactly("COLUMN_HEADINGS", "DENIED", null);
        String user = "user-" + UUID.randomUUID();
        PermissionsTest.as(user, "user").body(design).post("/api/connections/northstar/design:compile")
                .then().statusCode(200);
        assertThat(lastOf(user)).containsExactly("COLUMN_HEADINGS", "OK", 3);
    }
}
