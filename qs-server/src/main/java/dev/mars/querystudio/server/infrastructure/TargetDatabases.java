package dev.mars.querystudio.server.infrastructure;

import dev.mars.querystudio.server.application.Problem;
import dev.mars.querystudio.server.application.connections.DatabaseUnavailable;
import dev.mars.querystudio.server.application.connections.Targets;
import dev.mars.querystudio.server.application.library.RequestScope;
import dev.mars.querystudio.server.application.connections.Personal;

import dev.mars.querystudio.engine.dialects.DialectSupport;
import io.agroal.api.AgroalDataSource;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The configured target databases: a connection ID resolves to its dialect, and connections come
 * from a pool per target.
 */
@ApplicationScoped
public class TargetDatabases implements Targets {

    /** One configured connection with its dialect bundle. */
    public record Target(String id, QueryStudioConfig.Connection config, DialectSupport dialect) implements Targets.Target {
    }

    private final QueryStudioConfig config;
    private final PoolFactory factory;
    private final PersonalConnections personal;

    @Inject
    public TargetDatabases(QueryStudioConfig config, PoolFactory factory, PersonalConnections personal) {
        this.config = config;
        this.factory = factory;
        this.personal = personal;
    }

    /** One pool per configured connection, made when the connection is first used. */
    private final Map<String, AgroalDataSource> pools = new ConcurrentHashMap<>();

    /**
     * The connection with this ID, if the signed-in user may use it. A connection they may not use
     * answers 404 exactly like one that does not exist, so its existence is not revealed.
     */
    public Target target(RequestScope scope, String id) {
        QueryStudioConfig.Connection c = config.connections().get(id);
        if (c == null) c = personal.find(scope, id);
        if (c == null || !mayUse(scope, c)) {
            throw new Problem(Problem.Reason.NOT_FOUND, "Connection not found.");
        }
        return new Target(id, c, DialectSupport.forId(c.dialect()));
    }

    /** The connection, if the user may also run queries on it; 403 if they may only use it. */
    public Target runnable(RequestScope scope, String id) {
        Target target = target(scope, id);
        if (!inAny(scope, target.config().runRoles())) {
            throw new Problem(Problem.Reason.FORBIDDEN, "You may design queries on this connection but not run them.");
        }
        return target;
    }

    /** IDs of the connections the signed-in user may use. */
    public Set<String> usable(RequestScope scope) {
        Set<String> ids = new TreeSet<>();
        config.connections().forEach((id, c) -> {
            if (mayUse(scope, c)) ids.add(id);
        });
        ids.addAll(personal.ids(scope));
        return ids;
    }

    private boolean mayUse(RequestScope scope, QueryStudioConfig.Connection c) {
        return inAny(scope, c.useRoles()) || inAny(scope, c.runRoles());
    }

    private static boolean inAny(RequestScope scope, Optional<Set<String>> roles) {
        return scope.actor().inAny(roles.orElse(Set.of()));
    }

    /**
     * A connection from the target's pool; closing it returns it to the pool. Always read-only: the
     * pool opens its connections with the dialect's read-only properties (for SQLite: no writes, no
     * file is ever created, and LIKE minds case as standard SQL's does; for PostgreSQL: every
     * transaction read-only).
     */
    public Connection open(Target target) throws SQLException {
        if (target.config() instanceof PersonalConnections.Entry entry) return entry.source().getConnection();
        return pools.computeIfAbsent(target.id(), id -> {
            try {
                var connection = target.config();
                var properties = connection.credentials()
                        .map(login -> Map.of("user", login.username(), "password", login.password()))
                        .orElseGet(Map::of);
                return factory.create(config.pool().maxSize(), config.pool().acquisitionTimeout(),
                        connection.jdbcUrl(), target.dialect(), properties);
            } catch (SQLException e) {
                throw new IllegalStateException("Could not create the connection pool for " + id, e);
            }
        }).getConnection();
    }

    public Personal.ConnectionInfo describe(RequestScope scope, String id) {
        var connection = target(scope, id).config();
        return new Personal.ConnectionInfo(id, connection.name(), connection.dialect(),
                connection instanceof PersonalConnections.Entry, connection instanceof PersonalConnections.Entry e ? e.postgres() : null);
    }

    public org.apache.calcite.schema.SchemaPlus schema(Targets.Target target) {
        try {
            return dev.mars.querystudio.engine.catalog.CatalogReader.read(() -> open((Target) target), target.dialect());
        } catch (SQLException e) {
            throw new DatabaseUnavailable(e);
        }
    }

    @PreDestroy
    public void close() {
        pools.values().forEach(AgroalDataSource::close);
        pools.clear();
    }
}
