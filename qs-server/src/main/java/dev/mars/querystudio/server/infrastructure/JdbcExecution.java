package dev.mars.querystudio.server.infrastructure;

import dev.mars.querystudio.engine.compiler.CompiledQuery;
import dev.mars.querystudio.engine.execution.QueryRunner;
import dev.mars.querystudio.engine.execution.RunHandle;
import dev.mars.querystudio.engine.execution.RunResult;
import dev.mars.querystudio.server.application.connections.DatabaseUnavailable;
import dev.mars.querystudio.server.application.connections.Targets;
import dev.mars.querystudio.server.application.execution.Execution;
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
