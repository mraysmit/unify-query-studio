package dev.mars.querystudio.server.application.design;

import dev.mars.querystudio.server.application.connections.Targets;
import dev.mars.querystudio.server.application.library.RequestScope;

import dev.mars.querystudio.server.application.library.QueryLibrary;
import dev.mars.querystudio.server.application.library.QueryData.QueryView;
import dev.mars.querystudio.engine.compiler.SavedQuerySchema;
import jakarta.inject.Inject;
import org.apache.calcite.schema.SchemaPlus;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Reads a target's catalog into a Calcite schema, lazily, on every request; there is no cache (see N5). */
@jakarta.inject.Singleton
public class Catalogs {

    private final Targets databases;
    private final QueryLibrary savedQueries;

    @Inject
    public Catalogs(Targets databases, QueryLibrary savedQueries) {
        this.databases = databases;
        this.savedQueries = savedQueries;
    }

    /**
     * The database's tables and views only, as the table list shows them. Read lazily (requirement
     * F2): the table names now, and a table's columns and keys only when a query uses it, each on a
     * connection of its own, so a request reads only the tables its query names.
     */
    public SchemaPlus schema(Targets.Target target) {
        return databases.schema(target);
    }

    /**
     * The tables and views, plus the signed-in user's saved queries on this connection as views in
     * the {@code queries} schema, so a query can use a saved query as a source.
     */
    public SchemaPlus withSavedQueries(Targets.Target target, RequestScope scope) {
        SchemaPlus schema = schema(target);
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
