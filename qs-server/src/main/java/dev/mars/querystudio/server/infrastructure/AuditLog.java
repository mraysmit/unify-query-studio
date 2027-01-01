package dev.mars.querystudio.server.infrastructure;

import dev.mars.querystudio.engine.execution.DatabaseError;
import io.agroal.api.AgroalDataSource;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Writes audit events (technical design, security model): the account and its user name at the time, connection, the saved query and
 * version if one ran, a SHA-256 of the canonical SQL (not the SQL itself, so criteria values are not
 * kept), the target SQL that ran, row count, duration and outcome. Each event is its own
 * auto-committed statement, so a failed run is still recorded.
 */
@ApplicationScoped
public class AuditLog implements dev.mars.querystudio.server.application.execution.AuditLog {
    @Inject
    AgroalDataSource db;

    /**
     * How a run attempt ended: OK, INVALID, DENIED, CANCELLED, TIMEOUT, FAILED or UNREACHABLE.
     * Target SQL, rows and duration only when known.
     */
    public void run(Attempt attempt, String targetSql, Integer rowCount, Duration duration, String outcome,
                    DatabaseError error) {
        record("RUN", attempt, targetSql, rowCount, duration, outcome, error);
    }

    /** As {@link #run}, for a query run to read a crosstab's column headings. */
    public void columnHeadings(Attempt attempt, String targetSql, Integer rowCount, Duration duration, String outcome,
                               DatabaseError error) {
        record("COLUMN_HEADINGS", attempt, targetSql, rowCount, duration, outcome, error);
    }

    private void record(String action, Attempt attempt, String targetSql, Integer rowCount, Duration duration,
                        String outcome, DatabaseError error) {
        try (Connection c = db.getConnection();
             PreparedStatement s = c.prepareStatement("""
                     INSERT INTO audit_event (id, at, user_name, action, connection_id, run_id, query_id,
                                              query_version, sql_sha256, target_sql, row_count, duration_ms,
                                              outcome, sql_state, vendor_code, request_id, account)
                     VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")) {
            s.setObject(1, UUID.randomUUID());
            s.setTimestamp(2, Timestamp.from(Instant.now()));
            s.setString(3, attempt.actor().name());
            s.setString(4, action);
            s.setString(5, attempt.connectionId());
            s.setString(6, attempt.runId());
            s.setObject(7, attempt.queryId(), Types.OTHER);
            s.setObject(8, attempt.queryVersion(), Types.INTEGER);
            s.setString(9, attempt.canonicalSql() == null ? null : sha256(attempt.canonicalSql()));
            s.setString(10, targetSql);
            s.setObject(11, rowCount, Types.INTEGER);
            s.setObject(12, duration == null ? null : duration.toMillis(), Types.BIGINT);
            s.setString(13, outcome);
            s.setString(14, error == null ? null : error.sqlState());
            s.setObject(15, error == null ? null : error.vendorCode(), Types.INTEGER);
            s.setObject(16, attempt.request(), Types.OTHER);
            s.setString(17, attempt.actor().subject());
            s.executeUpdate();
        } catch (SQLException e) {
            // An audit log that silently loses events is worse than a failed request.
            throw new IllegalStateException("The audit event could not be written", e);
        }
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by every Java platform", e);
        }
    }
}
