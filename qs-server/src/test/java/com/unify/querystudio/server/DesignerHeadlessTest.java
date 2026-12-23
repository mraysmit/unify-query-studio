package com.unify.querystudio.server;

import com.unify.querystudio.catalog.CatalogReader;
import com.unify.querystudio.compiler.CompiledQuery;
import com.unify.querystudio.dialects.DialectSupport;
import com.unify.querystudio.execution.*;
import com.unify.querystudio.server.application.connections.DatabaseUnavailable;
import com.unify.querystudio.server.application.connections.Personal;
import com.unify.querystudio.server.application.connections.Targets;
import com.unify.querystudio.server.application.design.*;
import com.unify.querystudio.server.application.execution.AuditLog;
import com.unify.querystudio.server.application.execution.Execution;
import com.unify.querystudio.server.application.Actor;
import com.unify.querystudio.server.application.library.RequestScope;
import com.unify.querystudio.server.application.preview.PreviewService;
import com.unify.querystudio.server.application.preview.Runs;
import com.unify.querystudio.server.application.Problem;
import com.unify.querystudio.server.application.queries.SavedQueries;
import com.unify.querystudio.server.application.workspace.Editors;
import com.unify.querystudio.server.application.workspace.GridEditor;
import com.unify.querystudio.server.application.workspace.Workspaces;
import com.unify.querystudio.server.infrastructure.WorkspaceStore;
import org.junit.jupiter.api.Test;
import com.unify.querystudio.server.infrastructure.SavedQueryStore;
import com.unify.querystudio.testkit.NorthstarDatabase;
import com.unify.querystudio.testkit.NorthstarPostgres;
import org.apache.calcite.schema.SchemaPlus;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.postgresql.ds.PGSimpleDataSource;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.*;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DesignerHeadlessTest {
    @Test
    void editsSurviveRestartAndUseTheStoredGridUntilDiscarded(@TempDir Path directory) {
        var db = new PGSimpleDataSource();
        db.setUrl(NorthstarPostgres.url("postgres"));
        Flyway.configure().dataSource(db).load().migrate();
        var json = new ObjectMapper();
        var library = new SavedQueryStore(db, json);
        var target = new Database("sqlite", "jdbc:sqlite:" + NorthstarDatabase.create(directory.resolve("draft.db")));
        var catalogs = new Catalogs(target, library);
        var designs = new DesignService(library, target, catalogs, new Events(), target);
        var queries = new SavedQueries(library, target, catalogs);
        var store = new WorkspaceStore(db, json, library, Duration.ofHours(24));
        var editors = new Editors(store, target, queries, designs, new com.unify.querystudio.server.application.design.SqlService(target, catalogs));
        var workspaces = new Workspaces(store, target, editors, new com.unify.querystudio.server.application.preview.Runs());
        var grids = new GridEditor(editors, designs);
        var workspace = workspaces.start(owner, target.id());
        var start = open(workspaces, workspace);
        var added = designs.addSource(target.id(), new DesignService.AddSource(null, target.table("Customers"), null, true), owner);
        var seed = ((DesignService.Added) added.answer()).design();
        var add = json.readValue("""
                {"action":"ADD_FIELDS","source":"Customers","fields":["city"]}
                """, DesignEdits.Edit.class);
        var first = new GridEditor.GridCommand(UUID.randomUUID(), 0, seed, add, Map.of("zoom", 90), "Cities");
        var saved = grids.edit(owner, new Editors.Address(workspace.id(), start.id()), first);
        assertThat(saved.dirty()).isTrue();
        assertThat(saved.grid().design().columns().getFirst().field()).isEqualTo("city");
        for (var total : List.of("SUM", "AVG", "STDEV", "VAR", "MADE_UP")) {
            var invalid = json.readValue("""
                    {"action":"TOTAL","column":"k1","text":"%s"}
                    """.formatted(total), DesignEdits.Edit.class);
            var command = new GridEditor.GridCommand(UUID.randomUUID(), 1, null, invalid, null, null);
            assertThatThrownBy(() -> grids.edit(owner, new Editors.Address(workspace.id(), start.id()), command))
                    .isInstanceOfSatisfying(Problem.class, p -> assertThat(p.reason).isEqualTo(Problem.Reason.INVALID_INPUT));
            assertThat(editors.get(owner, new Editors.Address(workspace.id(), start.id()))).isEqualTo(saved);
        }
        var again = new Editors(new WorkspaceStore(db, json, library, Duration.ofHours(24)), target, queries, designs, new com.unify.querystudio.server.application.design.SqlService(target, catalogs));
        var resumed = new GridEditor(again, designs);
        assertThat(again.get(owner, new Editors.Address(workspace.id(), start.id()))).isEqualTo(saved);
        assertThat(resumed.edit(owner, new Editors.Address(workspace.id(), start.id()), first)).isEqualTo(saved);
        assertThatThrownBy(() -> resumed.edit(owner, new Editors.Address(workspace.id(), start.id()),
                new GridEditor.GridCommand(UUID.randomUUID(), 0, seed, add, null, null)))
                .isInstanceOfSatisfying(Problem.class, p -> assertThat(p.reason).isEqualTo(Problem.Reason.CONFLICT));
        var filter = json.readValue("""
                {"action":"CRITERIA","row":0,"column":"k1","text":"'Seattle'"}
                """, DesignEdits.Edit.class);
        var edited = resumed.edit(owner, new Editors.Address(workspace.id(), start.id()), new GridEditor.GridCommand(UUID.randomUUID(), 1, null, filter, null, null));
        assertThat(edited.grid().design().criteria().getFirst()).containsEntry("k1", "'Seattle'");
        assertThat(edited.revision()).isEqualTo(2);
        var unchanged = resumed.edit(owner, new Editors.Address(workspace.id(), start.id()), new GridEditor.GridCommand(UUID.randomUUID(), 2, null, filter, null, null));
        assertThat(unchanged).isEqualTo(edited);
        var prompt = again.apply(owner, new Editors.Address(workspace.id(), start.id()), new Editors.Command(UUID.randomUUID(), 2, Editors.Action.NEW, null, null, null, null));
        assertThat(prompt.grid()).isEqualTo(edited.grid());
        assertThatThrownBy(() -> resumed.edit(owner, new Editors.Address(workspace.id(), start.id()), new GridEditor.GridCommand(UUID.randomUUID(), 3, null, filter, null, null)))
                .isInstanceOf(Problem.class);
        var blank = again.apply(owner, new Editors.Address(workspace.id(), start.id()), new Editors.Command(UUID.randomUUID(), 3, Editors.Action.DISCARD, null, null, prompt.decision(), null));
        assertThat(blank.grid()).isNull();
        assertThat(blank.dirty()).isFalse();
        var snapshot = new GridEditor.Checkpoint(UUID.randomUUID(), blank.revision(),
                new GridEditor.Grid(seed, 2, Map.of("sources", Map.of("Customers", Map.of("x",55))),
                        "My draft", "By city", null));
        var onlySource = resumed.checkpoint(owner, new Editors.Address(workspace.id(), blank.id()), snapshot);
        assertThat(onlySource.dirty()).isTrue();
        assertThat(onlySource.draft()).isNull();
        assertThat(onlySource.grid().design().columns()).isEmpty();
        assertThat(onlySource.grid().design().sources()).hasSize(1);
        var noFields = new Editors.Command(UUID.randomUUID(), onlySource.revision(), Editors.Action.SAVE, null, "No fields", null, null);
        assertThatThrownBy(() -> again.apply(owner, new Editors.Address(workspace.id(), blank.id()), noFields))
                .isInstanceOfSatisfying(Editors.InvalidDesign.class, e -> assertThat(e.diagnostics).isNotEmpty());
        assertThat(onlySource.queryId()).isNull();
        assertThat(grids.checkpoint(owner, new Editors.Address(workspace.id(), blank.id()), snapshot)).isEqualTo(onlySource);
        assertThatThrownBy(() -> grids.checkpoint(owner, new Editors.Address(workspace.id(), blank.id()),
                new GridEditor.Checkpoint(UUID.randomUUID(), blank.revision(), snapshot.grid())))
                .isInstanceOfSatisfying(Problem.class, p -> assertThat(p.reason).isEqualTo(Problem.Reason.CONFLICT));
        var city = grids.edit(owner, new Editors.Address(workspace.id(), blank.id()),
                new GridEditor.GridCommand(UUID.randomUUID(), onlySource.revision(), null, add, null, null));
        assertThat(city.grid().title()).isEqualTo("By city");
        assertThat(city.grid().design().columns().getFirst().id()).isEqualTo("k3");
        assertThat(city.grid().layout()).isEqualTo(snapshot.grid().layout());
        assertThat(again.get(owner, new Editors.Address(workspace.id(), blank.id()))).isEqualTo(city);
        var text = "SELECT city FROM Customers WHERE  ";
        var pending = new GridEditor.Checkpoint(UUID.randomUUID(), city.revision(), city.grid(), text);
        var unfinished = grids.checkpoint(owner, new Editors.Address(workspace.id(), city.id()), pending);
        assertThat(unfinished.pendingSql().text()).isEqualTo(text);
        assertThat(unfinished.pendingSql().baseDirty()).isTrue();
        assertThat(unfinished.grid()).isEqualTo(city.grid());
        assertThat(resumed.checkpoint(owner, new Editors.Address(workspace.id(), city.id()), pending)).isEqualTo(unfinished);
        var save = new Editors.Command(UUID.randomUUID(), unfinished.revision(), Editors.Action.SAVE,
                null, "Unfinished", null, null);
        assertThatThrownBy(() -> again.apply(owner, new Editors.Address(workspace.id(), city.id()), save)).isInstanceOf(Problem.class);
        var reverted = again.apply(owner, new Editors.Address(workspace.id(), city.id()), new Editors.Command(UUID.randomUUID(),
                unfinished.revision(), Editors.Action.REVERT_SQL, null, null, null, null));
        assertThat(reverted.pendingSql()).isNull();
        assertThat(reverted.grid()).isEqualTo(city.grid());
        assertThat(reverted.dirty()).isTrue();
        var clean = open(workspaces, workspaces.get(owner, workspace.id()));
        var empty = grids.checkpoint(owner, new Editors.Address(workspace.id(), clean.id()), new GridEditor.Checkpoint(
                UUID.randomUUID(), clean.revision(), snapshot.grid(), ""));
        assertThat(empty.pendingSql().text()).isEmpty();
        assertThat(empty.pendingSql().baseDirty()).isFalse();
        var reset = again.apply(owner, new Editors.Address(workspace.id(), clean.id()), new Editors.Command(UUID.randomUUID(),
                empty.revision(), Editors.Action.REVERT_SQL, null, null, null, null));
        assertThat(reset.dirty()).isFalse();
        assertThat(reset.grid()).isNull();
    }
    private Editors.View open(Workspaces workspaces, Workspaces.View workspace) {
        return workspaces.open(owner, workspace.id(), new Workspaces.Open(UUID.randomUUID(), workspace.revision(), null, null)).editor();
    }

    private final RequestScope owner = new RequestScope(new Actor("analyst", Set.of()), "");

    @Test
    void sourceEditsPreserveWorkingColumnsAndCriteriaAcrossRenames(@TempDir Path directory) {
        var db = new PGSimpleDataSource();
        db.setUrl(NorthstarPostgres.url("postgres"));
        Flyway.configure().dataSource(db).load().migrate();
        var json = new ObjectMapper();
        var library = new SavedQueryStore(db, json);
        var target = new Database("sqlite", "jdbc:sqlite:" + NorthstarDatabase.create(directory.resolve("sources.db")));
        var designs = new DesignService(library, target, new Catalogs(target, library), new Events(), target);
        var seed = json.readValue("""
                {"sources":[{"alias":"Customers","table":["Customers"]}],"joins":[],
                 "columns":[{"id":"k7","table":"Customers","field":"city","alias":"","sort":"","crosstab":""},
                            {"id":"k9","table":"Customers"},
                            {"id":"k21","expression":"Customers.customer_id + 1"}],
                 "criteria":[{"k7":"= Customers.name","k9":"waiting"},{}],"parameterTypes":{"p":"VARCHAR"}}
                """, DesignJson.class);
        var add = json.readValue("""
                {"action":"ADD_SOURCE","add":{"table":["Orders"],"autoJoin":true}}
                """, DesignEdits.Edit.class);
        var joined = designs.edit(target.id(), new DesignEdits.Request(4L, seed, add), owner);
        assertThat(joined.revision()).isEqualTo(5);
        assertThat(joined.design().joins()).hasSize(1);
        assertThat(joined.design().columns()).isEqualTo(seed.columns());
        var rename = json.readValue("""
                {"action":"RENAME_SOURCE","source":"Customers","text":"Buyers"}
                """, DesignEdits.Edit.class);
        var next = designs.edit(target.id(), new DesignEdits.Request(5L, joined.design(), rename), owner).design();
        assertThat(next.columns()).extracting(DesignJson.ColumnJson::id).containsExactly("k7","k9","k21");
        assertThat(next.columns().getFirst().table()).isEqualTo("Buyers");
        assertThat(next.columns().get(1).table()).isEqualTo("Buyers");
        assertThat(next.columns().getLast().expression()).contains("Buyers").doesNotContain("Customers");
        assertThat(next.criteria().getFirst().get("k7")).contains("Buyers").doesNotContain("Customers");
        assertThat(next.criteria().getFirst()).containsEntry("k9","waiting");
        assertThat(next.declaredTypes()).isEqualTo(seed.declaredTypes());
        assertThat(next.joins().getFirst().toString()).contains("Buyers").doesNotContain("Customers");
        assertThat(seed.sources().getFirst().alias()).isEqualTo("Customers");
    }

    @Test
    void compileAndParseWorkingCopiesWithoutAClient(@TempDir Path directory) {
        var db = new PGSimpleDataSource();
        db.setUrl(NorthstarPostgres.url("postgres"));
        Flyway.configure().dataSource(db).load().migrate();
        var json = new ObjectMapper();
        var library = new SavedQueryStore(db, json);
        var target = new Database("sqlite", "jdbc:sqlite:" + NorthstarDatabase.create(directory.resolve("working.db")));
        var catalogs = new Catalogs(target, library);
        var designs = new DesignService(library, target, catalogs, new Events(), target);
        var sql = new SqlService(target, catalogs);
        var working = json.readValue("""
                {"sources":[{"alias":"Customers","table":["Customers"]}],"joins":[],"totals":false,
                 "columns":[{"id":"k3","table":"Customers"},
                            {"id":"k11","table":"Customers","field":"city","alias":"","sort":"","total":"SUM","crosstab":"VALUE"}],
                 "criteria":[{"k3":"unfinished","k11":"'Seattle'"},{}]}
                """, DesignJson.class);
        var result = designs.compileWorking(target.id(), 3L, working, owner);
        assertThat(result.valid()).as("%s", result.answer()).isTrue();
        var compiled = (DesignService.Compiled) result.answer();
        assertThat(compiled.canonicalSql()).contains("Seattle").doesNotContain("unfinished", "SUM(");
        var parsed = sql.parseWorking(target.id(), new SqlService.WorkingText(compiled.canonicalSql(), 11), owner);
        assertThat(parsed.lastColumn()).isEqualTo(12);
        assertThat(parsed.design().columns()).extracting(DesignJson.ColumnJson::id).containsExactly("k12");
        assertThat(parsed.design().criteria()).hasSize(2);
        assertThat(parsed.design().criteria().getFirst()).containsOnlyKeys("k12");
        assertThat(working.columns()).hasSize(2);
        var remove = json.readValue("""
                {"action":"REMOVE_COLUMN","column":"k12","lastColumn":12}
                """, DesignEdits.Edit.class);
        assertThat(designs.edit(target.id(), new DesignEdits.Request(4L, parsed.design(), remove), owner).lastColumn())
                .isEqualTo(12);
    }

    @ParameterizedTest
    @ValueSource(strings = {"sqlite", "postgresql"})
    void buildParseAndExecuteSeattleWithoutHttp(String engine, @TempDir Path directory) throws SQLException {
        var db = new PGSimpleDataSource();
        db.setUrl(NorthstarPostgres.url("postgres"));
        Flyway.configure().dataSource(db).load().migrate();
        var library = new SavedQueryStore(db, new ObjectMapper());
        var target = new Database(engine, engine.equals("sqlite")
                ? "jdbc:sqlite:" + NorthstarDatabase.create(directory.resolve("orders.db")) : NorthstarPostgres.create());
        var catalogs = new Catalogs(target, library);
        var audit = new Events();
        var designs = new DesignService(library, target, catalogs, audit, target);
        var sql = new SqlService(target, catalogs);
        var previews = new PreviewService(target, catalogs, new Runs(), target, audit, library);
        DesignJson design = null;
        for (String table : List.of("Customers", "Orders")) {
            var added = designs.addSource(target.id(), new DesignService.AddSource(design, target.table(table), null, true), owner);
            assertThat(added.valid()).isTrue();
            design = ((DesignService.Added) added.answer()).design();
        }
        assertThat(design.joins()).hasSize(1);
        design = DesignEdits.addFields(design, "Customers", List.of("name", "city"), null);
        design = DesignEdits.addFields(design, "Orders", List.of("order_date", "total"), null);
        design = DesignEdits.totals(design);
        design = DesignEdits.criteria(design, 0, design.columns().get(1).id(), "'Seattle'");
        var response = designs.compile(target.id(), 7L, design, owner);
        assertThat(response.valid()).as("%s", response.answer()).isTrue();
        var compiled = (DesignService.Compiled) response.answer();
        assertThat(compiled.revision()).isEqualTo(7);
        var parsed = sql.parse(target.id(), new SqlService.SqlText(compiled.canonicalSql()), owner);
        assertThat(parsed.representable()).isTrue();
        assertThat(parsed.fields()).containsKeys("Customers", "Orders");
        assertThat(parsed.design().columns()).hasSize(4);
        assertThat(sql.parse(target.id(), new SqlService.SqlText("select from"), owner).diagnostics()).isNotEmpty();

        var request = new PreviewService.RunRequest(UUID.randomUUID().toString(), compiled.canonicalSql(),
                null, null, 100, Map.of(), Map.of());
        var result = previews.run(target.id(), request, owner);
        assertThat(result.outcome()).isEqualTo(PreviewService.Outcome.COMPLETED);
        var actual = result.rows().values().stream().map(row -> tuple(row.get(0),row.get(1),row.get(2),row.get(3))).toList();
        assertThat(actual).containsExactlyInAnyOrder("Amelia Chen|Seattle|2026-10-03|248",
                "Amelia Chen|Seattle|2026-10-18|69", "Mia Johnson|Seattle|2026-10-25|218", "Mia Johnson|Seattle|2026-11-12|199");
        var expected = new ArrayList<String>();
        try (var c = DriverManager.getConnection(target.url()); var s = c.createStatement();
             var rows = s.executeQuery("""
                     SELECT c.name,c.city,o.order_date,o.total FROM "Customers" c
                     JOIN "Orders" o ON o.customer_id=c.customer_id WHERE c.city='Seattle'
                     """)) {
            while (rows.next()) expected.add(tuple(rows.getObject(1),rows.getObject(2),rows.getObject(3),rows.getObject(4)));
        }
        assertThat(actual).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(audit.events).containsExactly("OK");
        assertThat(sql.example(target.id(), owner)).contains("Products");
        assertThat(previews.table(target.id(), UUID.randomUUID().toString(), target.table("Customers"), owner)
                .rows().values()).isNotEmpty();
    }

    private static String tuple(Object name, Object city, Object date, Object total) {
        return name + "|" + city + "|" + date + "|" + new java.math.BigDecimal(total.toString()).stripTrailingZeros().toPlainString();
    }

    private static final class Events implements AuditLog {
        final List<String> events = new ArrayList<>();
        public void run(Attempt a, String sql, Integer rows, Duration d, String outcome, String message) { events.add(outcome); }
        public void columnHeadings(Attempt a, String sql, Integer rows, Duration d, String outcome, String message) {
            throw new AssertionError("Unexpected crosstab");
        }
    }

    private record Database(String engine, String url) implements Targets, Targets.Target, Execution {
        public String id() { return "orders"; }
        List<String> table(String name) { return engine.equals("sqlite") ? List.of(name) : List.of("public", name); }
        public DialectSupport dialect() { return DialectSupport.forId(engine); }
        public Target target(RequestScope scope, String id) { assertThat(id).isEqualTo(id()); return this; }
        public Target runnable(RequestScope scope, String id) { return target(scope, id); }
        public SchemaPlus schema(Target t) {
            try { return CatalogReader.read(() -> DriverManager.getConnection(url), dialect()); }
            catch (SQLException e) { throw new DatabaseUnavailable(e); }
        }
        public Set<String> usable(RequestScope scope) { return Set.of(id()); }
        public Personal.ConnectionInfo describe(RequestScope scope, String id) { throw new UnsupportedOperationException(); }
        public int maxRows() { return 100; }
        public int maxPerUser() { return 4; }
        public Duration timeout() { return Duration.ofSeconds(5); }
        public RunResult execute(Target target, CompiledQuery query, int rows, Function<RunHandle, RunResult> consume) {
            try (var c = DriverManager.getConnection(url)) {
                return consume.apply(new QueryRunner(dialect()).start(c, query, rows, timeout()));
            } catch (SQLException e) { throw new DatabaseUnavailable(e); }
        }
    }
}
