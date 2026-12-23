package com.unify.querystudio.server.application.execution;

import com.unify.querystudio.compiler.CompiledQuery;
import com.unify.querystudio.execution.RunHandle;
import com.unify.querystudio.execution.RunResult;
import com.unify.querystudio.server.application.connections.Targets.Target;

import java.time.Duration;
import java.util.function.Function;

/** The infrastructure implementation owns the JDBC connection until the callback finishes. */
public interface Execution {
    int maxRows();
    /** How many runs one user may have at a time. */
    int maxPerUser();
    Duration timeout();
    RunResult execute(Target target, CompiledQuery query, int rows, Function<RunHandle, RunResult> consume);
}
