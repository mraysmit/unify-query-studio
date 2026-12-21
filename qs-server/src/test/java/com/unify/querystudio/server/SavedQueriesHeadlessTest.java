package com.unify.querystudio.server;

import com.unify.querystudio.catalog.CatalogReader;
import com.unify.querystudio.dialects.DialectSupport;
import com.unify.querystudio.server.application.connections.Personal;
import com.unify.querystudio.server.application.connections.Targets;
import com.unify.querystudio.server.application.design.Catalogs;
import com.unify.querystudio.server.application.library.QueryData.*;
import com.unify.querystudio.server.application.library.RequestScope;
import com.unify.querystudio.server.application.queries.SavedQueries;
import com.unify.querystudio.server.infrastructure.SavedQueryStore;
import com.unify.querystudio.testkit.NorthstarDatabase;
import com.unify.querystudio.testkit.NorthstarPostgres;
import org.apache.calcite.schema.SchemaPlus;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.postgresql.ds.PGSimpleDataSource;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

class SavedQueriesHeadlessTest {
    @Test
    void retryConflictHistoryAndProjectCopiesWithoutHttp(@TempDir Path directory) throws SQLException {
        var db = new PGSimpleDataSource();
        db.setUrl(NorthstarPostgres.url("postgres"));
        Flyway.configure().dataSource(db).load().migrate();
        var store = new SavedQueryStore(db, new ObjectMapper());
        var targets = new SQLite(NorthstarDatabase.create(directory.resolve("northstar.db")));
        var queries = new SavedQueries(store, targets, new Catalogs(targets, store));
        var owner = new RequestScope("owner", "");
        var write = new Write(UUID.randomUUID(), "initial");
        var first = new SaveRequest("Cities", "northstar", "SELECT \"city\" FROM \"Customers\"",
                Map.of("width", 80), null, "My query");
        var id = queries.create(owner, write, first);
        assertThat(queries.create(owner, write, first)).isEqualTo(id);
        assertThat(queries.versions(owner, id)).hasSize(1);
        assertThat(queries.get(owner, id).references()).isNotEmpty();
        assertThatThrownBy(() -> queries.get(new RequestScope("other", ""), id))
                .isInstanceOf(SavedQueries.Missing.class);

        var edit = new SaveRequest(first.name(), first.connectionId(), first.sql(), first.layout(), 1, "Edited");
        var update = new Write(UUID.randomUUID(), "update");
        assertThat(queries.update(owner, id, update, edit)).isEqualTo(new Saved(2));
        assertThat(queries.update(owner, id, null, edit)).isInstanceOf(Stale.class);
        var copy = new RequestScope("owner", UUID.randomUUID().toString());
        var history = queries.versions(owner, id);
        assertThat(history).hasSize(2);
        assertThatThrownBy(() -> queries.restore(owner, history.getFirst()))
                .isInstanceOf(SavedQueries.Invalid.class);
        history.stream().sorted(java.util.Comparator.comparingInt(QueryView::version))
                .forEach(version -> queries.restore(copy, version));
        assertThat(queries.get(copy, id).description()).isEqualTo("Edited");
        assertThat(queries.get(copy, id).layout()).isEqualTo(first.layout());
        queries.closeProject(copy);
        assertThat(queries.list(copy)).isEmpty();
        assertThat(queries.versions(owner, id)).hasSize(2);

        // A lost reply must remain recoverable even if the source schema changes afterwards.
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + targets.file());
             var statement = c.createStatement()) {
            statement.execute("ALTER TABLE Customers RENAME COLUMN city TO old_city");
        }
        assertThatThrownBy(() -> queries.create(owner, null, first)).isInstanceOf(SavedQueries.InvalidSql.class);
        assertThat(queries.create(owner, write, first)).isEqualTo(id);
        assertThat(queries.update(owner, id, update, edit)).isEqualTo(new Saved(2));
        assertThat(queries.revision(owner)).isEqualTo(2);
    }

    private record SQLite(Path file) implements Targets, Targets.Target {
        public String id() { return "northstar"; }
        public DialectSupport dialect() { return DialectSupport.forId("sqlite"); }
        public Target target(String id) {
            assertThat(id).isEqualTo(id());
            return this;
        }
        public SchemaPlus schema(Target target) {
            try {
                return CatalogReader.read(() -> DriverManager.getConnection("jdbc:sqlite:" + file), dialect());
            } catch (SQLException e) {
                throw new Unavailable(e);
            }
        }
        public Set<String> usable() { return Set.of(id()); }
        public Target runnable(String id) { throw new AssertionError("Unexpected execution"); }
        public Personal.ConnectionInfo describe(String id) { throw new UnsupportedOperationException(); }
    }
}
