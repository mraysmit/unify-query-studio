package com.unify.querystudio.server.infrastructure;

import com.unify.querystudio.compiler.CompiledQuery;
import com.unify.querystudio.execution.QueryRunner;
import com.unify.querystudio.execution.RunHandle;
import com.unify.querystudio.execution.RunResult;
import com.unify.querystudio.server.application.connections.DatabaseUnavailable;
import com.unify.querystudio.server.application.connections.Targets;
import com.unify.querystudio.server.application.execution.Execution;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.sql.SQLException;
import java.time.Duration;
import java.util.function.Function;

@ApplicationScoped
public class JdbcExecution implements Execution {
    private final TargetDatabases databases;
    private final QueryStudioConfig config;

    @Inject
    public JdbcExecution(TargetDatabases databases, QueryStudioConfig config) {
        this.databases = databases;
        this.config = config;
    }

    public int maxRows() { return config.run().maxRows(); }
    public int maxPerUser() { return config.run().maxPerUser(); }
    public Duration timeout() { return config.run().timeout(); }

    public RunResult execute(Targets.Target target, CompiledQuery query, int rows, Function<RunHandle, RunResult> consume) {
        try (var connection = databases.open((TargetDatabases.Target) target)) {
            var handle = new QueryRunner(target.dialect()).start(connection, query, rows, timeout());
            return consume.apply(handle);
        } catch (SQLException e) {
            throw new DatabaseUnavailable(e);
        }
    }
}
