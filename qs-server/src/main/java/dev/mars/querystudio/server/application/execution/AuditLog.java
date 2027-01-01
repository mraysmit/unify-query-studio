package dev.mars.querystudio.server.application.execution;

import dev.mars.querystudio.server.application.Actor;

import java.sql.SQLException;
import java.time.Duration;
import java.util.UUID;

public interface AuditLog {
    /**
     * What is known about a run attempt before it starts. Any part may be null when the request did
     * not supply it; {@code queryId} and {@code queryVersion} only when a saved query was run.
     */
    public record Attempt(UUID request, Actor actor, String connectionId, String runId, String canonicalSql,
                          UUID queryId, Integer queryVersion) {

        public Attempt withSavedQuery(String sql, UUID id, int version) {
            return new Attempt(request, actor, connectionId, runId, sql, id, version);
        }
    }

    /** Only structured JDBC codes may cross the audit boundary. Driver messages can quote input values. */
    record DatabaseError(String sqlState, Integer vendorCode) {
        public DatabaseError {
            if (sqlState != null && !sqlState.matches("[0-9A-Z]{5}")) {
                sqlState = null;
            }
        }

        public static DatabaseError from(Throwable failure) {
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (cause instanceof SQLException sql) {
                    return new DatabaseError(sql.getSQLState(), sql.getErrorCode() == 0 ? null : sql.getErrorCode());
                }
            }
            return null;
        }
    }

    void run(Attempt attempt, String targetSql, Integer rowCount, Duration duration, String outcome, DatabaseError error);
    void columnHeadings(Attempt attempt, String targetSql, Integer rowCount, Duration duration, String outcome, DatabaseError error);
}
