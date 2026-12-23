package com.unify.querystudio.server;

import com.unify.querystudio.server.application.Actor;
import com.unify.querystudio.server.application.Problem;
import com.unify.querystudio.server.application.design.Catalogs;
import com.unify.querystudio.server.application.library.QueryData.SaveRequest;
import com.unify.querystudio.server.application.library.RequestScope;
import com.unify.querystudio.server.application.queries.SavedQueries;
import com.unify.querystudio.server.application.workspace.Editors;
import com.unify.querystudio.server.application.workspace.GridEditor;
import com.unify.querystudio.server.application.workspace.GridEditor.GridCommand;
import com.unify.querystudio.server.application.workspace.Editors.Action;
import com.unify.querystudio.server.application.workspace.Editors.Address;
import com.unify.querystudio.server.application.workspace.Workspaces;
import com.unify.querystudio.server.application.workspace.Workspaces.*;
import com.unify.querystudio.server.infrastructure.*;
import com.unify.querystudio.testkit.NorthstarDatabase;
import com.unify.querystudio.testkit.NorthstarPostgres;
import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfigBuilder;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.postgresql.ds.PGSimpleDataSource;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

import static com.unify.querystudio.server.application.Problem.Reason.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** One workspace holds any number of open queries, each with its own revision. */
class WorkspacesHeadlessTest {
    private static final String CITIES = "SELECT \"city\" FROM \"Customers\"";
    private static final String NAMES = "SELECT \"name\" FROM \"Customers\"";
    // Each test has its own user, so that lists contain only what the test opened.
    private final RequestScope owner = as(UUID.randomUUID().toString(), "analysts");
    private final PGSimpleDataSource db = new PGSimpleDataSource();
    private final ObjectMapper json = new ObjectMapper();

    private TargetDatabases targets;
    private PersonalConnections personal;
    private SavedQueries queries;
    private Editors editors;
    private Workspaces workspaces;
    private GridEditor grids;

    private static RequestScope as(String user, String... roles) {
        return new RequestScope(new Actor(user, Set.of(roles)), "");
    }

    @BeforeEach
    void wire(@TempDir Path directory) {
        var file = NorthstarDatabase.create(directory.resolve("orders.db"));
        var config = new SmallRyeConfigBuilder().withMapping(QueryStudioConfig.class)
                .withSources(new PropertiesConfigSource(Map.of(
                        "qs.connections.orders.name", "Orders", "qs.connections.orders.dialect", "sqlite",
                        "qs.connections.orders.jdbc-url", "jdbc:sqlite:" + file,
                        "qs.connections.orders.use-roles", "analysts"), "test", 500))
                .build().getConfigMapping(QueryStudioConfig.class);
        db.setUrl(NorthstarPostgres.url("postgres"));
        Flyway.configure().dataSource(db).load().migrate();
        personal = new PersonalConnections(config, new PoolFactory(), new com.unify.querystudio.server.infrastructure.FormerOwners(db));
        targets = new TargetDatabases(config, new PoolFactory(), personal);
        restart();
    }

    /** New instances share nothing with the old ones except the database. */
    private void restart() {
        var library = new SavedQueryStore(db, json);
        var store = new WorkspaceStore(db, json, library, Duration.ofHours(24));
        var catalogs = new Catalogs(targets, library);
        queries = new SavedQueries(library, targets, catalogs);
        var designs = new com.unify.querystudio.server.application.design.DesignService(library, targets, catalogs, null, null);
        editors = new Editors(store, targets, queries, designs,
                new com.unify.querystudio.server.application.design.SqlService(targets, catalogs));
        workspaces = new Workspaces(store, targets, editors, new com.unify.querystudio.server.application.preview.Runs());
        grids = new GridEditor(editors, designs);
    }

    @AfterEach
    void close() {
        targets.close();
        personal.close();
    }

    private static void refused(Problem.Reason reason, ThrowingCallable use) {
        assertThatThrownBy(use).isInstanceOfSatisfying(Problem.class, p -> assertThat(p.reason).isEqualTo(reason));
    }

    private Opened open(View workspace, UUID query) {
        return workspaces.open(owner, workspace.id(), new Open(UUID.randomUUID(), workspace.revision(), query, null));
    }

    private Editors.View save(Address at, long revision, String name) {
        return editors.apply(owner, at, new Editors.Command(UUID.randomUUID(), revision, Action.SAVE, name, null, null));
    }

    private static GridCommand sql(UUID id, long revision, String sql) {
        return new GridCommand(id, revision, null, sql, null, null, null, null);
    }

    private Editors.View write(Address at, long revision, String sql) {
        return grids.edit(owner, at, sql(UUID.randomUUID(), revision, sql));
    }

    private static Closing closing(Editors.View editor, boolean discard) {
        return new Closing(editor.id(), editor.revision(), discard);
    }

    private UUID saved(String name, String sql) {
        return queries.create(owner, null, new SaveRequest(name, "orders", sql, null, null, null));
    }

    @Test
    void openQueriesSurviveARestartAndCloseTogetherOnceEachIsSavedOrDiscarded() {
        var workspace = workspaces.start(owner, "orders");
        assertThat(workspace.editors()).isEmpty();
        var first = open(workspace, null);
        var second = open(first.workspace(), null);
        var third = open(second.workspace(), null);
        assertThat(third.workspace().revision()).isEqualTo(3);
        var at = List.of(first, second, third).stream().map(o -> new Address(workspace.id(), o.editor().id())).toList();
        write(at.get(0), 0, CITIES);
        var unsaved = write(at.get(1), 0, NAMES);
        var cities = save(at.get(0), 1, "Cities");

        restart();
        var found = workspaces.get(owner, workspace.id());
        assertThat(found.revision()).isEqualTo(3);
        assertThat(found.editors()).containsExactly(
                new Summary(cities.id(), 2, "Cities", cities.queryId(), false),
                new Summary(unsaved.id(), 1, null, null, true),
                new Summary(third.editor().id(), 0, null, null, false));
        assertThat(editors.get(owner, at.get(0))).isEqualTo(cities);
        assertThat(editors.get(owner, at.get(1))).isEqualTo(unsaved);
        assertThat(editors.get(owner, at.get(2))).isEqualTo(third.editor());
        assertThat(workspaces.list(owner)).containsExactly(found);

        var all = List.of(closing(cities, false), closing(unsaved, false), closing(third.editor(), false));
        var kept = workspaces.close(owner, workspace.id(), new Close(UUID.randomUUID(), 3, all));
        assertThat(kept.unsaved()).containsExactly(found.editors().get(1));
        assertThat(kept.workspace()).isEqualTo(found);

        var agreed = List.of(all.get(0), closing(unsaved, true), all.get(2));
        var closed = workspaces.close(owner, workspace.id(), new Close(UUID.randomUUID(), 3, agreed));
        assertThat(closed.unsaved()).isEmpty();
        assertThat(closed.workspace().editors()).isEmpty();
        assertThat(closed.workspace().revision()).isEqualTo(4);
        refused(NOT_FOUND, () -> editors.get(owner, at.get(1)));
        assertThat(queries.get(owner, cities.queryId()).sql()).contains("\"city\"").doesNotContain("\"name\"");
    }

    @Test
    void aDiscardAgreedForAnOlderRevisionClosesNothing() {
        var opened = open(workspaces.start(owner, "orders"), null);
        var at = new Address(opened.workspace().id(), opened.editor().id());
        var seen = write(at, 0, CITIES);
        write(at, 1, NAMES);
        var result = workspaces.close(owner, at.workspace(), new Close(UUID.randomUUID(), 1, List.of(closing(seen, true))));
        assertThat(result.unsaved()).extracting(Summary::revision).containsExactly(2L);
        assertThat(editors.get(owner, at).grid().design().columns().getFirst().field()).isEqualTo("name");
    }

    @Test
    void aStaleEditInOneQueryLeavesTheOthersAndTheWorkspaceAlone() {
        var first = open(workspaces.start(owner, "orders"), null);
        var second = open(first.workspace(), null);
        var a = new Address(first.workspace().id(), first.editor().id());
        var b = new Address(first.workspace().id(), second.editor().id());
        write(a, 0, CITIES);
        refused(CONFLICT, () -> write(a, 0, NAMES));
        assertThat(write(b, 0, NAMES).revision()).isEqualTo(1);
        assertThat(write(a, 1, NAMES).revision()).isEqualTo(2);
        assertThat(workspaces.get(owner, a.workspace()).revision()).isEqualTo(2);
    }

    @Test
    void aSavedQueryHasOneEditorHoweverOftenItIsOpened() throws Exception {
        var query = saved("Cities", CITIES);
        var workspace = workspaces.start(owner, "orders");
        var start = new CyclicBarrier(2);
        Callable<Opened> opening = () -> {
            start.await(10, TimeUnit.SECONDS);
            return open(workspace, query);
        };
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var one = workers.submit(opening);
            var two = workers.submit(opening);
            assertThat(one.get().editor()).isEqualTo(two.get().editor());
        }
        var again = open(workspaces.get(owner, workspace.id()), query);
        assertThat(again.workspace().revision()).isEqualTo(1);
        assertThat(again.workspace().editors()).extracting(Summary::queryId).containsExactly(query);
        assertThat(again.editor().name()).isEqualTo("Cities");
        assertThat(again.editor().draft().sql()).isEqualTo(CITIES);
        assertThat(again.editor().dirty()).isFalse();
        var blank = open(again.workspace(), null);
        refused(CONFLICT, () -> editors.apply(owner, new Address(workspace.id(), blank.editor().id()),
                new Editors.Command(UUID.randomUUID(), 0, Action.OPEN, null, null, query)));
    }

    @Test
    void importedSqlOpensAsUnsavedWork() {
        var workspace = workspaces.start(owner, "orders");
        var opened = workspaces.open(owner, workspace.id(), new Open(UUID.randomUUID(), 0, null, CITIES));
        assertThat(opened.editor().dirty()).isTrue();
        assertThat(opened.editor().draft().sql()).isEqualTo(CITIES);
        refused(INVALID_INPUT, () -> workspaces.open(owner, workspace.id(), new Open(UUID.randomUUID(), 1, null, " ")));
        refused(INVALID_INPUT, () -> workspaces.open(owner, workspace.id(),
                new Open(UUID.randomUUID(), 1, saved("Names", NAMES), CITIES)));
    }

    @Test
    void aRepeatedCommandIsAnsweredFromItsReceipt() {
        var workspace = workspaces.start(owner, "orders");
        var opening = new Open(UUID.randomUUID(), 0, null, null);
        var opened = workspaces.open(owner, workspace.id(), opening);
        assertThat(workspaces.open(owner, workspace.id(), opening)).isEqualTo(opened);
        refused(CONFLICT, () -> workspaces.open(owner, workspace.id(), new Open(opening.id(), 0, null, CITIES)));
        refused(CONFLICT, () -> workspaces.open(owner, workspace.id(), new Open(UUID.randomUUID(), 0, null, null)));

        // An edit repeated after a later one has committed is recognised too, and returns the current state.
        var at = new Address(workspace.id(), opened.editor().id());
        var edit = sql(UUID.randomUUID(), 0, CITIES);
        grids.edit(owner, at, edit);
        var latest = write(at, 1, NAMES);
        assertThat(grids.edit(owner, at, edit)).isEqualTo(latest);
        refused(CONFLICT, () -> grids.edit(owner, at, sql(edit.id(), 0, NAMES)));

        var closing = new Close(UUID.randomUUID(), 1, List.of(closing(latest, true)));
        var closed = workspaces.close(owner, workspace.id(), closing);
        assertThat(workspaces.close(owner, workspace.id(), closing)).isEqualTo(closed);
        // The opened query has been closed since, so its receipt has no editor to return.
        refused(NOT_FOUND, () -> workspaces.open(owner, workspace.id(), opening));
    }

    @Test
    void aWorkspaceIsPrivateToItsOwnerItsProjectAndACurrentGrant() {
        var opened = open(workspaces.start(owner, "orders"), null);
        var id = opened.workspace().id();
        var other = workspaces.start(owner, "orders");
        for (var stranger : List.of(as("someone", "analysts"), as(owner.owner(), "visitors"),
                new RequestScope(owner.actor(), UUID.randomUUID().toString()))) {
            refused(NOT_FOUND, () -> workspaces.get(stranger, id));
            refused(NOT_FOUND, () -> workspaces.open(stranger, id, new Open(UUID.randomUUID(), 1, null, null)));
            refused(NOT_FOUND, () -> workspaces.close(stranger, id,
                    new Close(UUID.randomUUID(), 1, List.of(closing(opened.editor(), true)))));
            refused(NOT_FOUND, () -> editors.get(stranger, new Address(id, opened.editor().id())));
            assertThat(workspaces.list(stranger)).isEmpty();
        }
        // An editor is found only through the workspace that holds it.
        refused(NOT_FOUND, () -> editors.get(owner, new Address(other.id(), opened.editor().id())));
        refused(CONFLICT, () -> workspaces.close(owner, other.id(),
                new Close(UUID.randomUUID(), 0, List.of(closing(opened.editor(), true)))));
        assertThat(workspaces.list(owner)).extracting(View::id).containsExactly(other.id(), id);
    }

    @Test
    void workInOneQueryKeepsTheWholeWorkspaceAndExpiryRemovesAllOfIt() throws SQLException {
        var first = open(workspaces.start(owner, "orders"), null);
        var second = open(first.workspace(), null);
        var id = first.workspace().id();
        expireIn(id, "1 minute");
        write(new Address(id, second.editor().id()), 0, CITIES);
        assertThat(count("SELECT count(*) FROM workspace WHERE expires_at > now() + interval '23 hours' AND id = ?", id)).isOne();
        assertThat(editors.get(owner, new Address(id, first.editor().id()))).isEqualTo(first.editor());
        expireIn(id, "0 minutes");
        refused(NOT_FOUND, () -> workspaces.get(owner, id));
        refused(NOT_FOUND, () -> editors.get(owner, new Address(id, second.editor().id())));
        assertThat(workspaces.list(owner)).isEmpty();
        workspaces.start(owner, "orders");
        assertThat(count("SELECT count(*) FROM query_editor WHERE workspace_id = ?", id)).isZero();
    }

    @Test
    void incompleteCommandsAreRefusedBeforeAnythingIsRead() {
        var id = workspaces.start(owner, "orders").id();
        for (var bad : new Open[]{null, new Open(null, 0, null, null), new Open(UUID.randomUUID(), -1, null, null)})
            refused(INVALID_INPUT, () -> workspaces.open(owner, id, bad));
        var editor = new Closing(UUID.randomUUID(), 0, false);
        for (var bad : new Close[]{null, new Close(null, 0, List.of(editor)), new Close(UUID.randomUUID(), -1, List.of(editor)),
                new Close(UUID.randomUUID(), 0, null), new Close(UUID.randomUUID(), 0, List.of()),
                new Close(UUID.randomUUID(), 0, List.of(editor, editor)),
                new Close(UUID.randomUUID(), 0, List.of(new Closing(null, 0, false)))})
            refused(INVALID_INPUT, () -> workspaces.close(owner, id, bad));
        refused(INVALID_INPUT, () -> workspaces.start(owner, " "));
    }

    /** Queries opened before they kept a grid have SQL only. The first edit makes the grid from it. */
    @Test
    void workStoredAsSqlOnlyIsStillAGridToEditAndSqlToSave() throws SQLException {
        var opened = open(workspaces.start(owner, "orders"), null);
        var at = new Address(opened.workspace().id(), opened.editor().id());
        try (var c = db.getConnection(); var s = c.prepareStatement("""
                UPDATE query_editor SET state = state || jsonb_build_object('dirty', true, 'draft', jsonb_build_object('sql', ?::text)) WHERE id = ?
                """)) {
            s.setString(1, CITIES);
            s.setObject(2, at.editor());
            assertThat(s.executeUpdate()).isOne();
        }
        var described = grids.edit(owner, at, new GridCommand(UUID.randomUUID(), 0, null, null, null, null, null, "Where"));
        assertThat(described.grid().design().columns().getFirst().field()).isEqualTo("city");
        assertThat(save(at, 1, "Kept").draft().description()).isEqualTo("Where");
    }

    private void expireIn(UUID id, String interval) throws SQLException {
        try (var c = db.getConnection(); var s = c.prepareStatement(
                "UPDATE workspace SET expires_at = now() + ?::interval WHERE id = ?")) {
            s.setString(1, interval);
            s.setObject(2, id);
            assertThat(s.executeUpdate()).isOne();
        }
    }

    private int count(String sql, UUID id) throws SQLException {
        try (var c = db.getConnection(); var s = c.prepareStatement(sql)) {
            s.setObject(1, id);
            try (var rows = s.executeQuery()) {
                rows.next();
                return rows.getInt(1);
            }
        }
    }
}
