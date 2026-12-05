package com.unify.querystudio.server;

import com.unify.querystudio.catalog.CatalogReader;
import com.unify.querystudio.compiler.SavedQuerySchema;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.apache.calcite.schema.SchemaPlus;

import java.sql.SQLException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Reads a target's catalog into a Calcite schema, lazily, on every request; there is no cache (see N5). */
@ApplicationScoped
public class Catalogs {

    @Inject
    TargetDatabases databases;

    @Inject
    SavedQueryStore savedQueries;

    @Inject
    SecurityIdentity identity;

    /**
     * The database's tables and views only, as the table list shows them. Read lazily (requirement
     * F2): the table names now, and a table's columns and keys only when a query uses it, each on a
     * connection of its own, so a request reads only the tables its query names.
     */
    public SchemaPlus schema(TargetDatabases.Target target) throws SQLException {
        return CatalogReader.read(() -> databases.open(target), target.dialect());
    }

    /**
     * The tables and views, plus the signed-in user's saved queries on this connection as views in
     * the {@code queries} schema, so a query can use a saved query as a source.
     */
    public SchemaPlus withSavedQueries(TargetDatabases.Target target) throws SQLException {
        SchemaPlus schema = schema(target);
        String user = identity.getPrincipal().getName();
        SavedQuerySchema.attach(schema, target.dialect(), new SavedQuerySchema.Source() {
            @Override
            public Set<String> ids() {
                try {
                    return savedQueries.ids(user, target.id());
                } catch (SQLException e) {
                    throw new IllegalStateException("Saved queries could not be read", e);
                }
            }

            @Override
            public Optional<String> sql(String id) {
                try {
                    return savedQueries.version(UUID.fromString(id), user, null)
                            .filter(q -> q.connectionId().equals(target.id()))
                            .map(SavedQueriesResource.QueryView::sql);
                } catch (IllegalArgumentException e) {
                    return Optional.empty();
                } catch (SQLException e) {
                    throw new IllegalStateException("Saved queries could not be read", e);
                }
            }
        });
        return schema;
    }
}
