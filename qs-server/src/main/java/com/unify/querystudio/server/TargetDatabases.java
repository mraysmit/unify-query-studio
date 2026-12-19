package com.unify.querystudio.server;

import com.unify.querystudio.dialects.DialectSupport;
import io.agroal.api.AgroalDataSource;
import io.agroal.api.security.NamePrincipal;
import io.agroal.api.security.SimplePassword;
import io.agroal.api.configuration.supplier.AgroalDataSourceConfigurationSupplier;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.NotFoundException;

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
public class TargetDatabases {

    /** One configured connection with its dialect bundle. */
    public record Target(String id, QueryStudioConfig.Connection config, DialectSupport dialect) {
    }

    @Inject
    QueryStudioConfig config;

    @Inject
    PersonalConnections personal;

    /** One pool per configured connection, made when the connection is first used. */
    private final Map<String, AgroalDataSource> pools = new ConcurrentHashMap<>();

    @Inject
    SecurityIdentity identity;

    /**
     * The connection with this ID, if the signed-in user may use it. A connection they may not use
     * answers 404 exactly like one that does not exist, so its existence is not revealed.
     */
    public Target target(String id) {
        QueryStudioConfig.Connection c = config.connections().get(id);
        if (c == null) c = personal.find(id);
        if (c == null || !mayUse(c)) {
            throw new NotFoundException();
        }
        return new Target(id, c, DialectSupport.forId(c.dialect()));
    }

    /** The connection, if the user may also run queries on it; 403 if they may only use it. */
    public Target runnable(String id) {
        Target target = target(id);
        if (!inAny(target.config().runRoles())) {
            throw new ForbiddenException("You may design queries on this connection but not run them.");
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
        return roles.orElse(Set.of()).stream().anyMatch(identity::hasRole);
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
                return pool(target.config().jdbcUrl(), target.dialect(), Map.of());
            } catch (SQLException e) {
                throw new IllegalStateException("Could not create the connection pool for " + id, e);
            }
        }).getConnection();
    }

    AgroalDataSource pool(String url, DialectSupport dialect, Map<String, String> properties) throws SQLException {
        return AgroalDataSource.from(new AgroalDataSourceConfigurationSupplier()
                .connectionPoolConfiguration(pool -> pool
                        .maxSize(config.pool().maxSize())
                        .acquisitionTimeout(config.pool().acquisitionTimeout())
                        .connectionFactoryConfiguration(factory -> {
                            factory.jdbcUrl(url);
                            properties.forEach((key, value) -> {
                                switch (key) {
                                    case "user" -> factory.principal(new NamePrincipal(value));
                                    case "password" -> factory.credential(new SimplePassword(value));
                                    default -> factory.jdbcProperty(key, value);
                                }
                            });
                            dialect.readOnly().forEach((key, value) ->
                                    factory.jdbcProperty(key.toString(), value.toString()));
                            return factory;
                        })));
    }
    @PreDestroy
    void closePools() {
        pools.values().forEach(AgroalDataSource::close);
        pools.clear();
    }
}
