package com.unify.querystudio.server.application.execution;

import com.unify.querystudio.server.application.Actor;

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

    void run(Attempt attempt, String targetSql, Integer rowCount, Duration duration, String outcome, String message);
    void columnHeadings(Attempt attempt, String targetSql, Integer rowCount, Duration duration, String outcome, String message);
}
