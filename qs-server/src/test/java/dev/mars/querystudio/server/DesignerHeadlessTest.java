package dev.mars.querystudio.server;

import dev.mars.querystudio.engine.catalog.CatalogReader;
import dev.mars.querystudio.engine.compiler.CompiledQuery;
import dev.mars.querystudio.engine.dialects.DialectSupport;
import dev.mars.querystudio.engine.execution.*;
import dev.mars.querystudio.server.application.connections.DatabaseUnavailable;
import dev.mars.querystudio.server.application.connections.Personal;
import dev.mars.querystudio.server.application.connections.Targets;
import dev.mars.querystudio.server.application.design.*;
import dev.mars.querystudio.server.application.design.DesignJson.SourceJson;
import dev.mars.querystudio.server.application.design.DesignService.AddSource;
import dev.mars.querystudio.server.application.design.DesignService.RenameSource;
import dev.mars.querystudio.server.application.execution.AuditLog;
import dev.mars.querystudio.server.application.execution.Execution;
import dev.mars.querystudio.server.application.Actor;
import dev.mars.querystudio.server.application.library.QueryData.SaveRequest;
import dev.mars.querystudio.server.application.library.RequestScope;
import dev.mars.querystudio.server.application.preview.PreviewService;
import dev.mars.querystudio.server.application.preview.Runs;
import dev.mars.querystudio.server.application.Problem;
import dev.mars.querystudio.server.application.queries.SavedQueries;
import dev.mars.querystudio.server.application.workspace.Editors;
import dev.mars.querystudio.server.application.workspace.GridEditor;
import dev.mars.querystudio.server.application.workspace.Workspaces;
import dev.mars.querystudio.server.infrastructure.WorkspaceStore;
import org.junit.jupiter.api.Test;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import dev.mars.querystudio.server.infrastructure.SavedQueryStore;
import dev.mars.querystudio.testkit.NorthstarDatabase;
import dev.mars.querystudio.testkit.NorthstarPostgres;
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
        var editors = new Editors(store, target, queries, designs, new dev.mars.querystudio.server.application.design.SqlService(target, catalogs));
        var workspaces = new Workspaces(store, target, editors, new dev.mars.querystudio.server.application.preview.Runs());
        var grids = new GridEditor(editors, designs);
        var workspace = workspaces.start(owner, target.id());
        var start = open(workspaces, workspace);
        var at = new Editors.Address(workspace.id(), start.id());
        var source = json.readValue("""
                {"action":"ADD_SOURCE","add":{"table":["Customers"]}}
                """, DesignEdits.Edit.class);
        var addSource = change(0, source);
        assertThat(grids.edit(owner, at, addSource).grid().added().alias()).isEqualTo("Customers");
        var add = json.readValue("""
                {"action":"ADD_FIELDS","source":"Customers","fields":["city"]}
                """, DesignEdits.Edit.class);
        var first = new GridEditor.GridCommand(UUID.randomUUID(), 1, add, null, null, Map.of("zoom", 90), null, "Cities");
        var saved = grids.edit(owner, at, first);
        assertThat(grids.edit(owner, at, addSource)).isEqualTo(saved);
        assertThat(saved.dirty()).isTrue();
        assertThat(saved.grid().design().columns().getFirst().field()).isEqualTo("city");
        for (var total : List.of("SUM", "AVG", "STDEV", "VAR", "MADE_UP")) {
            var invalid = json.readValue("""
                    {"action":"TOTAL","column":"k1","text":"%s"}
                    """.formatted(total), DesignEdits.Edit.class);
            assertThatThrownBy(() -> grids.edit(owner, at, change(2, invalid)))
                    .isInstanceOfSatisfying(Problem.class, p -> assertThat(p.reason).isEqualTo(Problem.Reason.INVALID_INPUT));
            assertThat(editors.get(owner, at)).isEqualTo(saved);
        }
        var again = new Editors(new WorkspaceStore(db, json, library, Duration.ofHours(24)), target, queries, designs, new dev.mars.querystudio.server.application.design.SqlService(target, catalogs));
        var resumed = new GridEditor(again, designs);
        assertThat(again.get(owner, at)).isEqualTo(saved);
        assertThat(resumed.edit(owner, at, first)).isEqualTo(saved);
        assertThatThrownBy(() -> resumed.edit(owner, at, change(0, add)))
                .isInstanceOfSatisfying(Problem.class, p -> assertThat(p.reason).isEqualTo(Problem.Reason.CONFLICT));
        var filter = json.readValue("""
                {"action":"CRITERIA","row":0,"column":"k1","text":"'Seattle'"}
                """, DesignEdits.Edit.class);
        var edited = resumed.edit(owner, at, change(2, filter));
        assertThat(edited.grid().design().criteria().getFirst()).containsEntry("k1", "'Seattle'");
        assertThat(edited.revision()).isEqualTo(3);
        assertThat(resumed.edit(owner, at, change(3, filter))).isEqualTo(edited);
        var prompt = again.apply(owner, at, new Editors.Command(UUID.randomUUID(), 3, Editors.Action.NEW, null, null, null));
        assertThat(prompt.grid()).isEqualTo(edited.grid());
        assertThatThrownBy(() -> resumed.edit(owner, at, change(4, filter))).isInstanceOf(Problem.class);
        var blank = again.apply(owner, at, new Editors.Command(UUID.randomUUID(), 4, Editors.Action.DISCARD, null, prompt.decision(), null));
        assertThat(blank.grid()).isNull();
        assertThat(blank.dirty()).isFalse();
        var layout = Map.<String, Object>of("sources", Map.of("Customers", Map.of("x", 55)));
        var described = new GridEditor.GridCommand(UUID.randomUUID(), 6, null, null, null, layout, "By city", "My draft");
        resumed.edit(owner, at, change(5, source));
        var onlySource = resumed.edit(owner, at, described);
        assertThat(onlySource.dirty()).isTrue();
        assertThat(onlySource.draft()).isNull();
        assertThat(onlySource.grid().design().columns()).isEmpty();
        assertThat(onlySource.grid().design().sources()).hasSize(1);
        var noFields = new Editors.Command(UUID.randomUUID(), 7, Editors.Action.SAVE, "No fields", null, null);
        assertThatThrownBy(() -> again.apply(owner, at, noFields))
                .isInstanceOfSatisfying(Editors.InvalidDesign.class, e -> assertThat(e.diagnostics).isNotEmpty());
        assertThat(onlySource.queryId()).isNull();
        assertThat(grids.edit(owner, at, described)).isEqualTo(onlySource);
        var city = grids.edit(owner, at, change(7, add));
        assertThat(city.grid().title()).isEqualTo("By city");
        assertThat(city.grid().design().columns().getFirst().id()).isEqualTo("k1");
        assertThat(city.grid().layout()).isEqualTo(layout);
        assertThat(again.get(owner, at)).isEqualTo(city);
        var text = "SELECT city FROM Customers WHERE  ";
        var pending = unfinished(8, text);
        var unfinished = grids.edit(owner, at, pending);
        assertThat(unfinished.pendingSql()).isEqualTo(new Editors.PendingSql(text, true));
        assertThat(unfinished.grid()).isEqualTo(city.grid());
        assertThat(resumed.edit(owner, at, pending)).isEqualTo(unfinished);
        assertThatThrownBy(() -> again.apply(owner, at, new Editors.Command(UUID.randomUUID(), 9, Editors.Action.SAVE,
                "Unfinished", null, null))).isInstanceOf(Problem.class);
        var reverted = again.apply(owner, at, new Editors.Command(UUID.randomUUID(), 9, Editors.Action.REVERT_SQL, null, null, null));
        assertThat(reverted.pendingSql()).isNull();
        assertThat(reverted.grid()).isEqualTo(city.grid());
        assertThat(reverted.dirty()).isTrue();
        var clean = new Editors.Address(workspace.id(), open(workspaces, workspaces.get(owner, workspace.id())).id());
        assertThat(grids.edit(owner, clean, unfinished(0, "")).pendingSql()).isEqualTo(new Editors.PendingSql("", false));
        // A change to the design beside the text is work of its own, so Escape must not lose it.
        assertThat(grids.edit(owner, clean, change(1, source)).pendingSql()).isEqualTo(new Editors.PendingSql("", true));
        var untouched = new Editors.Address(workspace.id(), open(workspaces, workspaces.get(owner, workspace.id())).id());
        grids.edit(owner, untouched, unfinished(0, "SELECT"));
        var reset = again.apply(owner, untouched, new Editors.Command(UUID.randomUUID(), 1, Editors.Action.REVERT_SQL, null, null, null));
        assertThat(reset.dirty()).isFalse();
        assertThat(reset.grid().design().sources()).isEmpty();
    }

    private static GridEditor.GridCommand change(long revision, DesignEdits.Edit edit) {
        return new GridEditor.GridCommand(UUID.randomUUID(), revision, edit, null, null, null, null, null);
    }

    private static GridEditor.GridCommand unfinished(long revision, String text) {
        return new GridEditor.GridCommand(UUID.randomUUID(), revision, null, null, text, null, null, null);
    }

    private Editors.View open(Workspaces workspaces, Workspaces.View workspace) {
        return workspaces.open(owner, workspace.id(), new Workspaces.Open(UUID.randomUUID(), workspace.revision(), null, null)).editor();
    }

    private final RequestScope owner = new RequestScope(new Actor("analyst", Set.of()), "");

    private static SavedQueryStore library() {
        var db = new PGSimpleDataSource();
        db.setUrl(NorthstarPostgres.url("postgres"));
        Flyway.configure().dataSource(db).load().migrate();
        return new SavedQueryStore(db, new ObjectMapper());
    }

    private static Database orders(Path directory) {
        return new Database("sqlite", "jdbc:sqlite:" + NorthstarDatabase.create(directory.resolve("orders.db")));
    }

    private static void invalid(ThrowingCallable request) {
        assertThatThrownBy(request).isInstanceOfSatisfying(Problem.class,
                p -> assertThat(p.reason).isEqualTo(Problem.Reason.INVALID_INPUT));
    }

    @Test
    void choicesDistinguishMissingTablesFromMalformedSources(@TempDir Path directory) {
        var target = orders(directory);
        var library = library();
        var designs = new DesignService(library, target, new Catalogs(target, library), new Events(), target);
        var table = List.of("Orders");
        var orders = new SourceJson("o", table);
        invalid(() -> designs.choices(target.id(), null, owner));
        for (var source : new SourceJson[]{null, new SourceJson(null, table), new SourceJson(" ", table),
                new SourceJson("o", List.of("Customers")), new SourceJson("c", null),
                new SourceJson("c", List.of()), new SourceJson("c", Arrays.asList("main", null))}) {
            var request = new GridChoices.Request(Arrays.asList(orders, source));
            invalid(() -> designs.choices(target.id(), request, owner));
        }
        var missing = new SourceJson("old", List.of("removed", "Customers"));
        var choices = designs.choices(target.id(), new GridChoices.Request(List.of(orders, missing)), owner);
        assertThat(choices.qualified()).contains("o.total", "old.*");
        assertThat(choices.sources().getLast().fields()).containsExactly("old.*");
        assertThat(designs.card(target.id(), missing, owner).fields()).isEmpty();
    }

    @Test
    void malformedCommandsAreRefusedBeforeChangingTheCanvas(@TempDir Path directory) {
        var target = orders(directory);
        var library = library();
        var designs = new DesignService(library, target, new Catalogs(target, library), new Events(), target);
        var json = new ObjectMapper();
        var blank = DesignJson.blank(false);
        var bad = json.readValue("""
                {"columns":[{"id":"k1","field":"city","sort":"sideways"}]}
                """, DesignJson.class);
        invalid(() -> designs.compile(target.id(), 0L, bad, owner));
        for (var request : new RenameSource[]{null, new RenameSource(null, "o", "x"),
                new RenameSource(blank, null, "x"), new RenameSource(blank, "o", null), new RenameSource(bad, "o", "x")})
            invalid(() -> designs.renameSource(target.id(), request, owner));
        for (var request : new AddSource[]{null, new AddSource(blank, null, null, true),
                new AddSource(blank, List.of("Orders"), "q", true), new AddSource(blank, List.of(), null, true),
                new AddSource(blank, Arrays.asList("main", null), null, true),
                new AddSource(bad, List.of("Orders"), null, true)})
            invalid(() -> designs.addSource(target.id(), request, owner));
        var edit = json.readValue("{\"action\":\"TOTALS\"}", DesignEdits.Edit.class);
        for (String text : List.of("""
                {"action":"ADD_SOURCE"}
                """, """
                {"action":"ADD_SOURCE","add":{"table":["Orders"],"y":50}}
                """)) {
            var incomplete = json.readValue(text, DesignEdits.Edit.class);
            invalid(() -> designs.edit(target.id(), new DesignEdits.Request(0L, blank, incomplete), owner));
        }
        for (var request : new DesignEdits.Request[]{null, new DesignEdits.Request(0L, blank, null),
                new DesignEdits.Request(0L, blank, json.readValue("{}", DesignEdits.Edit.class)),
                new DesignEdits.Request(0L, null, edit)})
            invalid(() -> designs.edit(target.id(), request, owner));
        DesignService.Result<?> missing = designs.addSource(target.id(), new AddSource(blank, null, "bad-id", true), owner);
        assertThat(missing.valid()).isFalse();
        assertThat(((DesignService.Compiled) missing.answer()).diagnostics().getFirst().message()).contains("bad-id");
    }

    private static DesignJson crosstab(String heading) {
        return new ObjectMapper().readValue("""
                {"sources":[{"alias":"Orders","table":["Orders"]}],"totals":true,"crosstab":true,
                 "columns":[{"id":"k1","table":"Orders","field":"customer_id","crosstab":"ROW_HEADING"},
                            {"id":"k2","table":"Orders","field":"%s","crosstab":"COLUMN_HEADING"},
                            {"id":"k3","table":"Orders","field":"total","total":"SUM","crosstab":"VALUE"}]}
                """.formatted(heading), DesignJson.class);
    }

    @Test
    void aSavedSourceThatLostAFieldReturnsADesignDiagnostic(@TempDir Path directory) throws SQLException {
        var target = orders(directory);
        var library = library();
        var catalogs = new Catalogs(target, library);
        var queries = new SavedQueries(library, target, catalogs);
        var designs = new DesignService(library, target, catalogs, new Events(), target);
        var scope = new RequestScope(new Actor(UUID.randomUUID().toString(), Set.of()), "");
        var id = queries.create(scope, null, new SaveRequest("Cities", target.id(),
                "SELECT \"city\" FROM \"Customers\"", null, null, null));
        var add = new AddSource(null, null, id.toString(), true);
        assertThat(designs.addSource(target.id(), add, scope).valid()).isTrue();
        try (var db = DriverManager.getConnection(target.url()); var statement = db.createStatement()) {
            statement.execute("ALTER TABLE Customers RENAME COLUMN city TO old_city");
        }
        DesignService.Result<?> result = designs.addSource(target.id(), add, scope);
        assertThat(result.valid()).isFalse();
        var fault = ((DesignService.Compiled) result.answer()).diagnostics().getFirst();
        assertThat(fault.element()).isEqualTo("design");
        assertThat(fault.message()).contains(id.toString(), "city");
    }

    @Test
    void unreadableCrosstabHeadingsIdentifyTheFaultBeforeExecuting(@TempDir Path directory) {
        var target = orders(directory);
        var library = library();
        var audit = new Events();
        var designs = new DesignService(library, target, new Catalogs(target, library), audit, target);
        var unknown = designs.compile(target.id(), 0L, crosstab("missing"), owner);
        assertThat(unknown.valid()).isFalse();
        assertThat(unknown.answer().diagnostics().getFirst().message()).contains("missing");
        var star = designs.compile(target.id(), 0L, crosstab("*"), owner);
        assertThat(star.valid()).isFalse();
        assertThat(star.answer().diagnostics().getFirst().column()).isEqualTo("k2");
        assertThat(audit.events).isEmpty();
    }

    @Test
    void failedConnectionsWhenReadingHeadingsAreAudited(@TempDir Path directory) {
        var target = orders(directory);
        var library = library();
        var audit = new Events();
        var offline = new Database("sqlite", "jdbc:sqlite:" + directory.resolve("missing/orders.db"));
        var designs = new DesignService(library, target, new Catalogs(target, library), audit, offline);
        assertThatThrownBy(() -> designs.compile(target.id(), 0L, crosstab("status"), owner))
                .isInstanceOf(DatabaseUnavailable.class);
        assertThat(audit.events).containsExactly("headings:UNREACHABLE");
    }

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
                            {"id":"k10","table":"Customers","field":""},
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
        assertThat(next.columns()).extracting(DesignJson.ColumnJson::id).containsExactly("k7","k9","k10","k21");
        assertThat(next.columns().getFirst().table()).isEqualTo("Buyers");
        assertThat(next.columns().get(1).table()).isEqualTo("Buyers");
        assertThat(next.columns().get(2).table()).isEqualTo("Buyers");
        assertThat(next.columns().get(2).field()).isEmpty();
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
                            {"id":"k4","table":"Customers","field":""},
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
        assertThat(working.columns()).hasSize(3);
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
        public void run(Attempt a, String sql, Integer rows, Duration d, String outcome, DatabaseError error) { events.add(outcome); }
        public void columnHeadings(Attempt a, String sql, Integer rows, Duration d, String outcome, DatabaseError error) {
            events.add("headings:" + outcome);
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
        public Limits limits(Target target) { return new Limits(target.id(), 4, Integer.MAX_VALUE); }
        public Duration timeout() { return Duration.ofSeconds(5); }
        public RunResult execute(Target target, CompiledQuery query, int rows, Function<RunHandle, RunResult> consume) {
            try (var c = DriverManager.getConnection(url)) {
                return consume.apply(new QueryRunner(dialect()).start(c, query, rows, timeout()));
            } catch (SQLException e) { throw new DatabaseUnavailable(e); }
        }
    }
}
