package dev.mars.querystudio.server;

import dev.mars.querystudio.engine.catalog.CatalogReader;
import dev.mars.querystudio.engine.dialects.DialectSupport;
import dev.mars.querystudio.server.application.connections.DatabaseUnavailable;
import dev.mars.querystudio.server.application.connections.Personal;
import dev.mars.querystudio.server.application.connections.Targets;
import dev.mars.querystudio.server.application.design.Catalogs;
import dev.mars.querystudio.server.application.library.QueryData.*;
import dev.mars.querystudio.server.application.Actor;
import dev.mars.querystudio.server.application.library.RequestScope;
import dev.mars.querystudio.server.application.queries.SavedQueries;
import dev.mars.querystudio.server.application.queries.ProjectFiles;
import dev.mars.querystudio.server.application.queries.ProjectFiles.Header;
import dev.mars.querystudio.server.application.queries.ProjectFiles.Settings;
import dev.mars.querystudio.server.application.workspace.Editors;
import dev.mars.querystudio.server.application.workspace.Editors.*;
import dev.mars.querystudio.server.application.workspace.GridEditor;
import dev.mars.querystudio.server.application.workspace.Workspaces;
import dev.mars.querystudio.server.application.Problem;
import dev.mars.querystudio.server.infrastructure.SavedQueryStore;
import dev.mars.querystudio.server.infrastructure.WorkspaceStore;
import dev.mars.querystudio.testkit.NorthstarDatabase;
import dev.mars.querystudio.testkit.NorthstarPostgres;
import org.apache.calcite.schema.SchemaPlus;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.postgresql.ds.PGSimpleDataSource;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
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
        var designs = new dev.mars.querystudio.server.application.design.DesignService(store, targets, new Catalogs(targets, store), null, null);
        var working = new WorkspaceStore(db, json, store, Duration.ofHours(24));
        var service = new Editors(working, targets, queries, designs, new dev.mars.querystudio.server.application.design.SqlService(targets, new Catalogs(targets, store)));
        var workspaces = new Workspaces(working, targets, service, new dev.mars.querystudio.server.application.preview.Runs());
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
        var restarted = new Editors(new WorkspaceStore(db, json, store, Duration.ofHours(24)), targets, queries, designs, new dev.mars.querystudio.server.application.design.SqlService(targets, new Catalogs(targets, store)));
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
    void replayingWritesInsideTheStoreCannotDuplicateVersionsOrResurrectDeletedQueries() {
        var db = new PGSimpleDataSource();
        db.setUrl(NorthstarPostgres.url("postgres"));
        Flyway.configure().dataSource(db).load().migrate();
        var store = new SavedQueryStore(db, new ObjectMapper());
        var owner = new RequestScope(new Actor(UUID.randomUUID().toString(), Set.of()), "");
        var create = store.identify(UUID.randomUUID(), "create",
                new SaveRequest("One", "northstar", "SELECT 1", null, null, null));
        var id = store.create(owner, create, "One", null, "northstar", "SELECT 1", null, List.of());
        assertThat(store.create(owner, create, "One", null, "northstar", "SELECT 1", null, List.of())).isEqualTo(id);
        var update = store.identify(UUID.randomUUID(), "update/" + id,
                new SaveRequest("Two", "northstar", "SELECT 2", null, 1, null));
        for (int delivery = 0; delivery < 2; delivery++) {
            assertThat(store.update(id, owner, update, 1, "Two", null, "SELECT 2", null, List.of()))
                    .isEqualTo(new Saved(2));
        }
        assertThat(store.revision(owner)).isEqualTo(2);
        var second = store.latest(id, owner).orElseThrow();
        var project = new RequestScope(owner.actor(), UUID.randomUUID().toString());
        assertThatThrownBy(() -> store.restore(project, id, second)).isInstanceOf(Conflict.class);
        assertThat(store.list(project)).isEmpty();
        assertThatThrownBy(() -> store.closeProject(owner)).isInstanceOf(IllegalArgumentException.class);
        assertThat(store.versions(id, owner)).hasSize(2);
        assertThat(store.delete(id, owner)).isTrue();
        assertThat(store.update(id, owner, null, 2, "Three", null, "SELECT 3", null, List.of())).isInstanceOf(NotFound.class);
        assertThat(store.latest(id, owner)).isEmpty();
    }

    @Test
    void malformedSavesAndProjectVersionsDoNotChangeEitherLibrary(@TempDir Path directory) {
        var db = new PGSimpleDataSource();
        db.setUrl(NorthstarPostgres.url("postgres"));
        Flyway.configure().dataSource(db).load().migrate();
        var json = new ObjectMapper();
        var store = new SavedQueryStore(db, json);
        var targets = new SQLite(NorthstarDatabase.create(directory.resolve("restore.db")));
        var queries = new SavedQueries(store, targets, new Catalogs(targets, store));
        var owner = new RequestScope(new Actor(UUID.randomUUID().toString(), Set.of()), "");
        var project = new RequestScope(owner.actor(), UUID.randomUUID().toString());
        String sql = "SELECT \"city\" FROM \"Customers\"";
        for (var bad : new SaveRequest[]{null, new SaveRequest(null, targets.id(), sql, null, null, null),
                new SaveRequest(" ", targets.id(), sql, null, null, null),
                new SaveRequest("Cities", null, sql, null, null, null),
                new SaveRequest("Cities", targets.id(), null, null, null, null)}) {
            assertThatThrownBy(() -> queries.create(owner, null, bad)).isInstanceOf(SavedQueries.Invalid.class);
        }
        var first = new SaveRequest("Cities", targets.id(), sql, null, null, null);
        var id = queries.create(owner, null, first);
        assertThatThrownBy(() -> queries.update(owner, id, null, first))
                .isInstanceOf(SavedQueries.Invalid.class).hasMessageContaining("baseVersion");
        assertThatThrownBy(() -> queries.closeProject(owner)).isInstanceOf(SavedQueries.Invalid.class);
        assertThat(queries.revision(owner)).isOne();

        var saved = (ObjectNode) json.valueToTree(queries.get(owner, id));
        assertThatThrownBy(() -> queries.restore(project, null)).isInstanceOf(SavedQueries.Invalid.class);
        for (String key : List.of("id", "name", "connectionId", "savedAt", "sql", "references")) {
            var missing = saved.deepCopy();
            missing.remove(key);
            assertThatThrownBy(() -> queries.restore(project, json.treeToValue(missing, QueryView.class)))
                    .as("missing %s", key).isInstanceOf(SavedQueries.Invalid.class);
        }
        for (var bad : List.of(saved.deepCopy().put("version", 0), saved.deepCopy().put("sql", " "),
                saved.deepCopy().put("name", " "), saved.deepCopy().put("name", "x".repeat(256)))) {
            assertThatThrownBy(() -> queries.restore(project, json.treeToValue(bad, QueryView.class)))
                    .isInstanceOf(SavedQueries.Invalid.class);
        }
        for (String references : List.of("[null]", "[{\"table\":[\"Customers\"],\"type\":\"VARCHAR\"}]",
                "[{\"table\":[\"Customers\"],\"column\":\"city\"}]")) {
            var bad = saved.deepCopy();
            bad.set("references", json.readTree(references));
            assertThatThrownBy(() -> queries.restore(project, json.treeToValue(bad, QueryView.class)))
                    .as(references).isInstanceOf(SavedQueries.Invalid.class);
        }
        var malformed = json.treeToValue(saved.deepCopy().put("id", "broken"), QueryView.class);
        assertThatThrownBy(() -> queries.restore(project, malformed)).isInstanceOf(SavedQueries.Missing.class);
        assertThat(queries.list(project)).isEmpty();
        assertThat(queries.revision(project)).isZero();
        queries.restore(project, json.treeToValue(saved, QueryView.class));
        assertThat(queries.get(project, id).sql()).isEqualTo(sql);
        queries.closeProject(project);
        assertThat(queries.versions(owner, id)).hasSize(1);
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

    @Test
    void projectImportPublishesAllVersionsOrNoneAndSurvivesRestart(@TempDir Path directory) throws SQLException {
        var db = new PGSimpleDataSource();
        db.setUrl(NorthstarPostgres.url("postgres"));
        Flyway.configure().dataSource(db).load().migrate();
        var store = new SavedQueryStore(db, new ObjectMapper());
        var targets = new SQLite(NorthstarDatabase.create(directory.resolve("project.db")));
        var projects = new ProjectFiles(store, targets);
        var actor = new Actor("importer", Set.of());
        var copy = new RequestScope(actor, UUID.randomUUID().toString());
        var broken = new RequestScope(actor, UUID.randomUUID().toString());
        var other = new RequestScope(new Actor("visitor", Set.of()), copy.project());
        var library = new RequestScope(actor, "");
        var header = new Header("Query Studio", 1, UUID.randomUUID(), "Sales", "northstar",
                List.of(targets.describe(copy, "northstar")), new Settings(true, true, false));
        var id = UUID.randomUUID().toString();
        var at = java.time.Instant.parse("2026-12-15T09:20:00Z");
        var one = new QueryView(id, "Sales", null, "northstar", 1, "SELECT 1",
                Map.of("view", "sql", "parameterValues", "private"), "untrusted", at, null, List.of());
        var two = new QueryView(id, "Sales", null, "northstar", 2, "SELECT 2",
                null, null, at, null, List.of());
        assertThatThrownBy(() -> projects.stage(library, 0, one)).isInstanceOf(Problem.class);
        projects.stage(broken, 0, one);
        projects.stage(broken, 1, one);
        assertThatThrownBy(() -> projects.publish(broken, header, 2)).isInstanceOf(Conflict.class);
        assertThat(store.list(broken)).isEmpty();
        assertThat(store.revision(broken)).isZero();
        store.closeProject(broken);
        projects.stage(copy, 0, one);
        projects.stage(copy, 0, one);
        assertThatThrownBy(() -> projects.stage(copy, 0, two)).isInstanceOf(Conflict.class);
        assertThatThrownBy(() -> projects.publish(copy, header, 2)).isInstanceOf(Conflict.class);
        assertThat(store.list(copy)).isEmpty();
        assertThatThrownBy(() -> projects.publish(other, header, 1)).isInstanceOf(Conflict.class);
        projects.stage(copy, 1, two);
        var reopened = new ProjectFiles(new SavedQueryStore(db, new ObjectMapper()), targets);
        reopened.publish(copy, header, 2);
        projects.publish(copy, header, 2);
        assertThat(store.revision(copy)).isOne();
        var exported = reopened.snapshot(copy, header);
        assertThat(exported.queries()).hasSize(1);
        var versions = exported.queries().getFirst().versions();
        assertThat(versions).extracting(v -> v.sql()).containsExactly("SELECT 1", "SELECT 2");
        assertThat(versions.getFirst().layout()).containsOnly(entry("view", "sql"));
        assertThat(versions.getFirst().author()).isEqualTo(actor.name());
        assertThat(reopened.snapshot(other, header).queries()).isEmpty();
        assertThat(reopened.snapshot(library, header).queries()).isEmpty();
        var second = new RequestScope(actor, UUID.randomUUID().toString());
        projects.stage(second, 0, one);
        projects.publish(second, header, 1);
        store.closeProject(copy);
        assertThatThrownBy(() -> projects.publish(copy, header, 2)).isInstanceOf(Conflict.class);
        assertThat(reopened.snapshot(second, header).queries().getFirst().versions()).hasSize(1);
        try (var c = db.getConnection(); var s = c.prepareStatement("""
                DELETE FROM query_version WHERE query_id IN
                (SELECT id FROM saved_query WHERE owner = ? AND workspace = ?)""")) {
            s.setString(1, second.owner());
            s.setString(2, second.project());
            assertThat(s.executeUpdate()).isOne();
        }
        assertThatThrownBy(() -> reopened.snapshot(second, header)).isInstanceOf(Conflict.class);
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
        public Personal.ConnectionInfo describe(RequestScope scope, String id) {
            return new Personal.ConnectionInfo(target(scope, id).id(), "Northstar", "sqlite", false, null);
        }
    }
}
