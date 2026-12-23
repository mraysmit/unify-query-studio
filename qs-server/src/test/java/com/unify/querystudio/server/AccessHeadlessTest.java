package com.unify.querystudio.server;

import com.unify.querystudio.server.application.Actor;
import com.unify.querystudio.server.application.Problem;
import com.unify.querystudio.server.application.connections.Connections;
import com.unify.querystudio.server.application.connections.Personal;
import com.unify.querystudio.server.application.design.*;
import com.unify.querystudio.server.application.execution.AuditLog;
import com.unify.querystudio.server.application.library.QueryData.SaveRequest;
import com.unify.querystudio.server.application.library.RequestScope;
import com.unify.querystudio.server.application.preview.PreviewService;
import com.unify.querystudio.server.application.preview.Runs;
import com.unify.querystudio.server.application.queries.SavedQueries;
import com.unify.querystudio.server.application.workspace.Editors;
import com.unify.querystudio.server.application.workspace.GridEditor;
import com.unify.querystudio.server.application.workspace.Workspaces;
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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;

import static com.unify.querystudio.server.application.Problem.Reason.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Permissions come from the actor each use case is given, so refusals need no HTTP request to test. */
class AccessHeadlessTest {
    private static final String SQL = "SELECT \"city\" FROM \"Customers\"";
    private final RequestScope runner = as("ada", "analysts", "runners");
    private final RequestScope designer = as("ada", "analysts");
    private final RequestScope outsider = as("ada", "visitors");
    private final List<String> audited = new ArrayList<>();

    private Path file;
    private PersonalConnections personal;
    private TargetDatabases targets;
    private CatalogService catalog;
    private DesignService designs;
    private GridEditor grids;
    private SqlService sql;
    private SavedQueries queries;
    private Editors editors;
    private Workspaces workspaces;
    private PreviewService previews;

    private static RequestScope as(String user, String... roles) {
        return new RequestScope(new Actor(user, Set.of(roles)), "");
    }

    @BeforeEach
    void wire(@TempDir Path directory) {
        file = NorthstarDatabase.create(directory.resolve("orders.db"));
        var config = new SmallRyeConfigBuilder().withMapping(QueryStudioConfig.class)
                .withSources(new PropertiesConfigSource(Map.of(
                        "qs.connections.orders.name", "Orders", "qs.connections.orders.dialect", "sqlite",
                        "qs.connections.orders.jdbc-url", "jdbc:sqlite:" + file,
                        "qs.connections.orders.use-roles", "analysts", "qs.connections.orders.run-roles", "runners",
                        "qs.personal.roles", "analysts"), "test", 500)).build().getConfigMapping(QueryStudioConfig.class);
        var db = new PGSimpleDataSource();
        db.setUrl(NorthstarPostgres.url("postgres"));
        Flyway.configure().dataSource(db).load().migrate();
        var json = new ObjectMapper();
        var library = new SavedQueryStore(db, json);
        var pools = new PoolFactory();
        personal = new PersonalConnections(config, pools, new com.unify.querystudio.server.infrastructure.FormerOwners(db));
        targets = new TargetDatabases(config, pools, personal);
        var catalogs = new Catalogs(targets, library);
        var execution = new JdbcExecution(targets, config);
        AuditLog audit = new AuditLog() {
            public void run(Attempt a, String target, Integer rows, Duration d, String outcome, String message) { audited.add(outcome); }
            public void columnHeadings(Attempt a, String target, Integer rows, Duration d, String outcome, String message) {}
        };
        catalog = new CatalogService(targets, catalogs);
        designs = new DesignService(library, targets, catalogs, audit, execution);
        sql = new SqlService(targets, catalogs);
        queries = new SavedQueries(library, targets, catalogs);
        var store = new WorkspaceStore(db, json, library, Duration.ofHours(24));
        editors = new Editors(store, targets, queries, designs, sql);
        grids = new GridEditor(editors, designs);
        workspaces = new Workspaces(store, targets, editors, new Runs());
        previews = new PreviewService(targets, catalogs, new Runs(), execution, audit, library);
    }

    @AfterEach
    void close() {
        targets.close();
        personal.close();
    }

    private static void refused(Problem.Reason reason, ThrowingCallable use) {
        assertThatThrownBy(use).isInstanceOfSatisfying(Problem.class, p -> assertThat(p.reason).isEqualTo(reason));
    }

    private PreviewService.RunRequest run() {
        return new PreviewService.RunRequest(UUID.randomUUID().toString(), SQL, null, null, 5, Map.of(), Map.of());
    }

    @Test
    void someoneWithoutARoleCannotTellThatTheDatabaseExists() {
        assertThat(targets.usable(outsider)).isEmpty();
        refused(NOT_FOUND, () -> targets.describe(outsider, "orders"));
        assertThat(new Connections(targets).list(outsider)).isEmpty();
        refused(NOT_FOUND, () -> catalog.catalog("orders", outsider));
        refused(NOT_FOUND, () -> new FunctionsService(targets).functions("orders", outsider));
        refused(NOT_FOUND, () -> sql.parse("orders", new SqlService.SqlText(SQL), outsider));
        refused(NOT_FOUND, () -> sql.example("orders", outsider));
        refused(NOT_FOUND, () -> designs.choices("orders", new GridChoices.Request(List.of()), outsider));
        refused(NOT_FOUND, () -> queries.create(outsider, null, new SaveRequest("Cities", "orders", SQL, null, null, null)));
        refused(NOT_FOUND, () -> workspaces.start(outsider, "orders"));
        refused(NOT_FOUND, () -> previews.run("orders", run(), outsider));
        assertThat(audited).containsExactly("DENIED");
    }

    @Test
    void someoneWhoMayDesignButNotRunCanBuildAndSaveButNotReadRows() {
        assertThat(targets.usable(designer)).containsExactly("orders");
        assertThat(new Connections(targets).list(designer)).containsExactly(
                new Personal.ConnectionInfo("orders", "Orders", "sqlite", false, null));
        assertThat(catalog.catalog("orders", designer).tables()).isNotEmpty();
        assertThat(sql.parse("orders", new SqlService.SqlText(SQL), designer).representable()).isTrue();
        assertThat(queries.create(designer, null, new SaveRequest("Cities", "orders", SQL, null, null, null))).isNotNull();
        refused(FORBIDDEN, () -> previews.run("orders", run(), designer));
        assertThat(audited).containsExactly("DENIED");
        assertThat(previews.run("orders", run(), runner).outcome()).isEqualTo(PreviewService.Outcome.COMPLETED);
        assertThat(audited).containsExactly("DENIED", "OK");
    }

    @Test
    void anotherUsersEditorAndPersonalDatabaseAreNotFound() throws IOException {
        var bob = as("bob", "analysts", "runners");
        var editor = open(runner);
        refused(NOT_FOUND, () -> editors.get(bob, editor));
        String id = upload(runner);
        assertThat(targets.usable(runner)).contains(id);
        assertThat(targets.target(runner, id).dialect().id()).isEqualTo("sqlite");
        assertThat(targets.usable(bob)).doesNotContain(id);
        refused(NOT_FOUND, () -> targets.target(bob, id));
        refused(NOT_FOUND, () -> personal.forget(bob, id));
        refused(NOT_FOUND, () -> targets.target(outsider, id));
    }

    @Test
    void aRoleRemovedBetweenTwoCommandsStopsTheSecondAndKeepsTheWork() {
        var editor = open(designer);
        var edited = grids.edit(designer, editor, new GridEditor.GridCommand(UUID.randomUUID(), 0, null, SQL, null, null, null, null));
        var save = new Editors.Command(UUID.randomUUID(), 1, Editors.Action.SAVE, "Cities", null, null);
        refused(NOT_FOUND, () -> editors.apply(outsider, editor, save));
        refused(NOT_FOUND, () -> editors.get(outsider, editor));
        assertThat(queries.list(designer)).noneMatch(q -> q.id().equals(String.valueOf(edited.queryId())));
        assertThat(editors.get(designer, editor)).isEqualTo(edited);
        assertThat(editors.apply(designer, editor, save).version()).isEqualTo(1);
    }

    private Editors.Address open(RequestScope user) {
        var workspace = workspaces.start(user, "orders");
        var opened = workspaces.open(user, workspace.id(), new Workspaces.Open(UUID.randomUUID(), 0, null, null));
        return new Editors.Address(workspace.id(), opened.editor().id());
    }

    private String upload(RequestScope owner) throws IOException {
        byte[] bytes = Files.readAllBytes(file);
        var transfer = UUID.randomUUID();
        for (int at = 0; ; ) {
            var part = Arrays.copyOfRange(bytes, at, Math.min(bytes.length, at + 100_000));
            var result = personal.sqlite(owner, "Mine", transfer, at, bytes.length, part, null);
            at += part.length;
            if (at == bytes.length) return result.id();
        }
    }
}
