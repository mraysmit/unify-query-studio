package com.unify.querystudio.server;

import com.unify.querystudio.server.application.library.QueryLibrary;
import com.unify.querystudio.server.application.library.QueryLibrary.QueryView;
import com.unify.querystudio.server.http.LibraryRequest;
import com.unify.querystudio.catalog.CatalogReader;
import com.unify.querystudio.compiler.SavedQuerySchema;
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
    LibraryRequest libraryRequest;

    @Inject
    QueryLibrary savedQueries;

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
        var scope = libraryRequest.scope();
        SavedQuerySchema.attach(schema, target.dialect(), new SavedQuerySchema.Source() {
            @Override
            public Set<String> ids() {
                return savedQueries.ids(scope, target.id());
            }

            @Override
            public Optional<String> sql(String id) {
                try {
                    return savedQueries.version(UUID.fromString(id), scope, null)
                            .filter(q -> q.connectionId().equals(target.id()))
                            .map(QueryView::sql);
                } catch (IllegalArgumentException e) {
                    return Optional.empty();
                }
            }
        });
        return schema;
    }
}
