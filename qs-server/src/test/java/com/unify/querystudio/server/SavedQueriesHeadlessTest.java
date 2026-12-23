package com.unify.querystudio.server;

import com.unify.querystudio.catalog.CatalogReader;
import com.unify.querystudio.dialects.DialectSupport;
import com.unify.querystudio.server.application.connections.DatabaseUnavailable;
import com.unify.querystudio.server.application.connections.Personal;
import com.unify.querystudio.server.application.connections.Targets;
import com.unify.querystudio.server.application.design.Catalogs;
import com.unify.querystudio.server.application.library.QueryData.*;
import com.unify.querystudio.server.application.Actor;
import com.unify.querystudio.server.application.library.RequestScope;
import com.unify.querystudio.server.application.queries.SavedQueries;
import com.unify.querystudio.server.application.workspace.Editors;
import com.unify.querystudio.server.application.workspace.Editors.*;
import com.unify.querystudio.server.application.workspace.GridEditor;
import com.unify.querystudio.server.application.workspace.Workspaces;
import com.unify.querystudio.server.application.Problem;
import com.unify.querystudio.server.infrastructure.SavedQueryStore;
import com.unify.querystudio.server.infrastructure.WorkspaceStore;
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
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

class SavedQueriesHeadlessTest {
    @Test
    void fileMenuSurvivesCancelStaleEditsLostSaveAndRestart(@TempDir Path directory) {
        var db = new PGSimpleDataSource();
        db.setUrl(NorthstarPostgres.url("postgres"));
        Flyway.configure().dataSource(db).load().migrate();
        var json = new ObjectMapper();
        var store = new SavedQueryStore(db, json);
        var targets = new SQLite(NorthstarDatabase.create(directory.resolve("cities.db")));
        var queries = new SavedQueries(store, targets, new Catalogs(targets, store));
        var designs = new com.unify.querystudio.server.application.design.DesignService(store, targets, new Catalogs(targets, store), null, null);
        var working = new WorkspaceStore(db, json, store, Duration.ofHours(24));
        var service = new Editors(working, targets, queries, designs, new com.unify.querystudio.server.application.design.SqlService(targets, new Catalogs(targets, store)));
        var workspaces = new Workspaces(working, targets, service, new com.unify.querystudio.server.application.preview.Runs());
        var owner = new RequestScope(new Actor("designer", Set.of()), "");
        var workspace = workspaces.start(owner, "northstar").id();
        var fresh = new Address(workspace, workspaces.open(owner, workspace,
                new Workspaces.Open(UUID.randomUUID(), 0, null, null)).editor().id());
        var layout = Map.<String, Object>of("width", 80);
        var edited = new GridEditor(service, designs).edit(owner, fresh, new GridEditor.GridCommand(UUID.randomUUID(), 0, null,
                "SELECT \"city\" FROM \"Customers\"", null, layout, null, "Selected cities"));
        assertThat(edited.dirty()).isTrue();
        var prompt = service.apply(owner, fresh, command(edited, Action.NEW));
        assertThat(prompt.prompt()).isEqualTo(Prompt.UNSAVED);
        var cancelled = service.apply(owner, fresh, command(prompt, Action.CANCEL));
        assertThat(cancelled.grid()).isEqualTo(edited.grid());
        assertThat(cancelled.dirty()).isTrue();
        assertThatThrownBy(() -> service.apply(owner, fresh, command(edited, Action.NEW)))
                .isInstanceOfSatisfying(Problem.class, e -> assertThat(e.reason).isEqualTo(Problem.Reason.CONFLICT));
        var naming = service.apply(owner, fresh, command(cancelled, Action.SAVE));
        assertThat(naming.prompt()).isEqualTo(Prompt.NAME);
        var save = new Command(UUID.randomUUID(), naming.revision(), Action.SAVE,
                "Cities", naming.decision(), null);
        var committed = service.apply(owner, fresh, save);
        var restarted = new Editors(new WorkspaceStore(db, json, store, Duration.ofHours(24)), targets, queries, designs, new com.unify.querystudio.server.application.design.SqlService(targets, new Catalogs(targets, store)));
        assertThat(restarted.apply(owner, fresh, save)).isEqualTo(committed);
        assertThat(committed.dirty()).isFalse();
        assertThat(queries.versions(owner, committed.queryId())).hasSize(1);
        assertThatThrownBy(() -> restarted.apply(owner, fresh, new Command(save.id(), save.revision(),
                Action.SAVE, "Different", naming.decision(), null))).isInstanceOf(Problem.class);
        for (var other : new RequestScope[]{new RequestScope(new Actor("other", Set.of()), ""),
                new RequestScope(new Actor("designer", Set.of()), UUID.randomUUID().toString())}) {
            assertThatThrownBy(() -> restarted.get(other, fresh)).isInstanceOfSatisfying(Problem.class,
                    e -> assertThat(e.reason).isEqualTo(Problem.Reason.NOT_FOUND));
        }
        var next = restarted.apply(owner, fresh, command(committed, Action.NEW));
        assertThat(next.queryId()).isNull();
        var reopened = restarted.apply(owner, fresh, new Command(UUID.randomUUID(), next.revision(),
                Action.OPEN, null, null, committed.queryId()));
        assertThat(reopened.draft()).isEqualTo(committed.draft());
        assertThat(reopened.draft().sql()).contains("\"city\"");
        assertThat(reopened.draft().layout()).isEqualTo(layout);
        assertThat(reopened.draft().description()).isEqualTo("Selected cities");
        assertThat(reopened.name()).isEqualTo("Cities");
        assertThat(reopened.version()).isOne();
    }

    private static Command command(View view, Action action) {
        return new Command(UUID.randomUUID(), view.revision(), action, null, view.decision(), null);
    }

    @Test
    void retryConflictHistoryAndProjectCopiesWithoutHttp(@TempDir Path directory) throws SQLException {
        var db = new PGSimpleDataSource();
        db.setUrl(NorthstarPostgres.url("postgres"));
        Flyway.configure().dataSource(db).load().migrate();
        var store = new SavedQueryStore(db, new ObjectMapper());
        var targets = new SQLite(NorthstarDatabase.create(directory.resolve("northstar.db")));
        var queries = new SavedQueries(store, targets, new Catalogs(targets, store));
        var owner = new RequestScope(new Actor("owner", Set.of()), "");
        var write = UUID.randomUUID();
        var first = new SaveRequest("Cities", "northstar", "SELECT \"city\" FROM \"Customers\"",
                Map.of("width", 80), null, "My query");
        var id = queries.create(owner, write, first);
        assertThat(queries.create(owner, write, first)).isEqualTo(id);
        assertThat(queries.versions(owner, id)).hasSize(1);
        assertThat(queries.get(owner, id).references()).isNotEmpty();
        assertThatThrownBy(() -> queries.get(new RequestScope(new Actor("other", Set.of()), ""), id))
                .isInstanceOf(SavedQueries.Missing.class);

        var edit = new SaveRequest(first.name(), first.connectionId(), first.sql(), first.layout(), 1, "Edited");
        var update = UUID.randomUUID();
        assertThat(queries.update(owner, id, update, edit)).isEqualTo(new Saved(2));
        assertThat(queries.update(owner, id, null, edit)).isInstanceOf(Stale.class);
        var copy = new RequestScope(new Actor("owner", Set.of()), UUID.randomUUID().toString());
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
        public Target target(RequestScope scope, String id) {
            assertThat(id).isEqualTo(id());
            return this;
        }
        public SchemaPlus schema(Target target) {
            try {
                return CatalogReader.read(() -> DriverManager.getConnection("jdbc:sqlite:" + file), dialect());
            } catch (SQLException e) {
                throw new DatabaseUnavailable(e);
            }
        }
        public Set<String> usable(RequestScope scope) { return Set.of(id()); }
        public Target runnable(RequestScope scope, String id) { throw new AssertionError("Unexpected execution"); }
        public Personal.ConnectionInfo describe(RequestScope scope, String id) { throw new UnsupportedOperationException(); }
    }
}
