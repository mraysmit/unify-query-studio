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
import org.postgresql.Driver;
import org.postgresql.PGProperty;

import java.sql.SQLException;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.function.Function;

@ApplicationScoped
public class JdbcExecution implements Execution {
    private final TargetDatabases databases;
    private final QueryStudioConfig config;
    private final Map<String, Limits> configured = new HashMap<>();
    private final Map<String, Integer> totals = new HashMap<>();

    @Inject
    public JdbcExecution(TargetDatabases databases, QueryStudioConfig config) {
        this.databases = databases;
        this.config = config;
        config.connections().forEach((id, connection) -> {
            Limits limits = policy(id, connection);
            configured.put(id, limits);
            // Aliases and personal logins to a shared PostgreSQL database use one aggregate budget.
            totals.merge(limits.database(), limits.total(), Math::min);
        });
    }

    public int maxRows() { return config.run().maxRows(); }
    public Duration timeout() { return config.run().timeout(); }

    public Limits limits(Targets.Target target) {
        var limits = configured.get(target.id());
        if (limits == null) limits = policy(target.id(), ((TargetDatabases.Target) target).config());
        int total = totals.getOrDefault(limits.database(), limits.total());
        return new Limits(limits.database(), limits.perUser(), total);
    }

    private Limits policy(String id, QueryStudioConfig.Connection connection) {
        String database = "connection:" + id;
        boolean shared = false;
        if ("postgresql".equals(connection.dialect())) {
            shared = true;
            // Never group by a login, password or raw JDBC URL. The driver expands the default host and port.
            var properties = Driver.parseURL(connection.jdbcUrl(), new Properties());
            if (properties != null) {
                var host = PGProperty.PG_HOST.getOrDefault(properties).toLowerCase(Locale.ROOT);
                var port = PGProperty.PG_PORT.getOrDefault(properties);
                var name = PGProperty.PG_DBNAME.getOrDefault(properties);
                shared = !List.of("localhost", "127.0.0.1", "[::1]", "::1").contains(host);
                database = "postgresql:" + (shared ? host : "localhost") + ":" + port + "/" + name;
            }
        }
        var override = config.run().targets().get(id);
        if (override != null) shared = override.shared().orElse(shared);
        int perUser = config.run().maxPerUser();
        if (shared) perUser = Math.min(perUser, 2);
        int total = shared ? config.pool().maxSize() : Integer.MAX_VALUE;
        if (override != null) {
            perUser = override.maxPerUser().orElse(perUser);
            total = override.maxTotal().orElse(total);
        }
        return new Limits(database, perUser, total);
    }

    public RunResult execute(Targets.Target target, CompiledQuery query, int rows, Function<RunHandle, RunResult> consume) {
        try (var connection = databases.open((TargetDatabases.Target) target)) {
            var handle = new QueryRunner(target.dialect()).start(connection, query, rows, timeout());
            return consume.apply(handle);
        } catch (SQLException e) {
            throw new DatabaseUnavailable(e);
        }
    }
}
