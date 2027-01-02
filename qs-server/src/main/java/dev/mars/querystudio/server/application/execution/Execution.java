package dev.mars.querystudio.server.application.execution;

import dev.mars.querystudio.engine.compiler.CompiledQuery;
import dev.mars.querystudio.engine.execution.RunHandle;
import dev.mars.querystudio.engine.execution.RunResult;
import dev.mars.querystudio.server.application.connections.Targets.Target;

import java.time.Duration;
import java.util.function.Function;

/** The infrastructure implementation owns the JDBC connection until the callback finishes. */
public interface Execution {
    int maxRows();
    /** Reservations on one database are shared across the user's projects and tabs. */
    record Limits(String database, int perUser, int total) {
        public Limits {
            if (database == null || database.isBlank() || perUser < 1 || total < 1) {
                throw new IllegalArgumentException("Database preview limits must be positive.");
            }
        }
    }

    Limits limits(Target target);
    Duration timeout();
    RunResult execute(Target target, CompiledQuery query, int rows, Function<RunHandle, RunResult> consume);
}
