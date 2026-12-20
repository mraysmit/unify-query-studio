package com.unify.querystudio.server.infrastructure;

import com.unify.querystudio.server.application.connections.Targets;
import com.unify.querystudio.server.application.connections.TargetRegistry;
import com.unify.querystudio.server.application.connections.Personal;

import com.unify.querystudio.dialects.DialectSupport;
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

    @Inject
    QueryStudioConfig config;

    @Inject
    com.unify.querystudio.server.infrastructure.PoolFactory factory;

    @Inject
    PersonalConnections personal;

    /** One pool per configured connection, made when the connection is first used. */
    private final Map<String, AgroalDataSource> pools = new ConcurrentHashMap<>();

    @Inject
    Personal.Access identity;

    /**
     * The connection with this ID, if the signed-in user may use it. A connection they may not use
     * answers 404 exactly like one that does not exist, so its existence is not revealed.
     */
    public Target target(String id) {
        QueryStudioConfig.Connection c = config.connections().get(id);
        if (c == null) c = personal.find(id);
        if (c == null || !mayUse(c)) {
            throw new TargetRegistry.Problem(404, "Connection not found.");
        }
        return new Target(id, c, DialectSupport.forId(c.dialect()));
    }

    /** The connection, if the user may also run queries on it; 403 if they may only use it. */
    public Target runnable(String id) {
        Target target = target(id);
        if (!inAny(target.config().runRoles())) {
            throw new TargetRegistry.Problem(403, "You may design queries on this connection but not run them.");
        }
        return target;
    }

    /** IDs of the connections the signed-in user may use. */
    public Set<String> usable() {
        Set<String> ids = new TreeSet<>();
        config.connections().forEach((id, c) -> {
            if (mayUse(c)) ids.add(id);
        });
        ids.addAll(personal.ids());
        return ids;
    }

    private boolean mayUse(QueryStudioConfig.Connection c) {
        return inAny(c.useRoles()) || inAny(c.runRoles());
    }

    private boolean inAny(Optional<Set<String>> roles) {
        return identity.permitted(roles.orElse(Set.of()));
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
                return factory.create(config.pool().maxSize(), config.pool().acquisitionTimeout(), target.config().jdbcUrl(), target.dialect(), Map.of());
            } catch (SQLException e) {
                throw new IllegalStateException("Could not create the connection pool for " + id, e);
            }
        }).getConnection();
    }

    public Personal.ConnectionInfo describe(String id) {
        var connection = target(id).config();
        return new Personal.ConnectionInfo(id, connection.name(), connection.dialect(),
                connection instanceof PersonalConnections.Entry, connection instanceof PersonalConnections.Entry e ? e.postgres() : null);
    }

    public org.apache.calcite.schema.SchemaPlus schema(Targets.Target target) {
        try {
            return com.unify.querystudio.catalog.CatalogReader.read(() -> open((Target) target), target.dialect());
        } catch (SQLException e) {
            throw new Targets.Unavailable(e);
        }
    }

    @PreDestroy
    void closePools() {
        pools.values().forEach(AgroalDataSource::close);
        pools.clear();
    }
}
