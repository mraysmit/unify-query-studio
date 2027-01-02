package dev.mars.querystudio.api.browser;

import com.microsoft.playwright.Page;
import dev.mars.querystudio.testkit.NorthstarDatabase;
import io.quarkus.test.junit.QuarkusTestProfile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.assertj.core.api.Assertions.assertThat;

/** The demo may use the two named samples. A third authorised connection is deliberately outside the tour. */
public abstract class DemoSafetyCases extends BrowserTest {
    public static class Samples implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            Map<String, String> config = new HashMap<>(new ChoosingADatabaseCases.TwoDatabases().getConfigOverrides());
            config.put("qs.connections.northstar-secondary.name", "Second Northstar sample");
            config.put("qs.connections.northstar-secondary.dialect", "postgresql");
            config.put("qs.connections.northstar-secondary.jdbc-url", "${qs.connections.northstar-pg.jdbc-url}");
            config.put("qs.connections.northstar-secondary.use-roles", "user");
            config.put("qs.connections.northstar-secondary.run-roles", "user");
            return config;
        }
    }

    void start(String id) {
        signIn();
        if (id.equals("northstar")) openSample(id);
        else page.locator("#connectionList [data-connection='" + id + "']").click();
        assertThat(page.locator("#addTables")).isVisible();
        page.keyboard().press("Escape");
    }

    void runDemo(String... ids) {
        page.evaluate("ids => QueryStudioDemo.run({speed: 0.03, ids})", List.of(ids));
    }

    void passed() {
        assertThat(page.locator("#demo-results .sc")).not().hasCount(0);
        org.assertj.core.api.Assertions.assertThat(DemoCases.failures(com.google.gson.JsonParser.parseString(
                page.locator("#demo-results").getAttribute("data-results")).getAsJsonArray())).isEmpty();
        assertThat(page.locator("#demo-results .fail")).hasCount(0);
    }

    String save(String name) {
        addTable("Customers");
        addField("Customers", "name");
        SavingCases.saveAs(page, name);
        return page.locator("#savedQueries .active").getAttribute("data-query");
    }

    @Test
    protected void d11_duplicateNamesCannotSelectTheUsersQueryForRenameOrDelete() {
        start("northstar");
        String id = save("City list (demo)");
        newDesignFromFile();
        runDemo("saving");
        assertThat(page.locator("#savedQueries [data-query='" + id + "']")).hasText("City list (demo)");
        assertThat(page.evaluate("id => fetch('api/queries/' + id).then(r=>r.json()).then(q=>q.version)", id)).isEqualTo(1);
        passed();
    }

    @Test
    protected void d11_anIndependentSaveDuringAPausedDemoSurvivesStop() {
        start("northstar");
        page.locator("#demoButton").click();
        page.locator("[data-demo=run]").click();
        page.locator("[data-demo=pause]").click();
        Page original = page;
        page = context.newPage();
        page.navigate(designerUrl());
        assertThat(page.locator("#catalog [data-table=Customers]")).isVisible();
        String id = save(unique("Other tab") + " (demo)");
        page.close();
        page = original;
        page.locator("[data-demo=stop]").click();
        assertThat(page.locator("#demo-results .sum")).isVisible();
        assertThat(page.evaluate("id => fetch('api/queries/' + id).then(r=>r.status)", id)).isEqualTo(200);
    }

    @Test
    protected void d12_theDraftSearchTableAndViewSurviveEvenIfTheOriginalCatalogIsUnavailable() {
        start("copy");
        page.locator("#catalog [data-table=Products]").dblclick();
        assertThat(page.locator("#tableTabs .doc-name")).isVisible();
        page.locator("#queryTab").click();
        page.locator("#tableSearch").fill("Cust");
        editSql();
        String draft = "SELECT name FROM Customers WHERE";
        page.locator("#sqlEditor").fill(draft);
        assertThat(page.locator("#sqlNotice")).isVisible();
        answer("**/copy/catalog", 502, "{\"message\":\"Unavailable\"}");
        runDemo("table");
        assertThat(page.locator("#databaseName")).hasText("Northstar PostgreSQL");
        assertThat(page.locator("#sqlEditor")).isVisible();
        assertThat(page.locator("#sqlEditor")).hasValue(draft);
        assertThat(page.locator("#sqlNotice")).isVisible();
        assertThat(page.locator("#tableSearch")).hasValue("Cust");
        assertThat(page.locator("#tableTabs .doc-name")).hasText("Products");
        assertThat(lastDatabase()).isEqualTo("copy");
        passed();
    }

    @Test
    protected void d12_aDemoCannotReplaceTheUsersPreviewOrActiveTable() {
        start("copy");
        addTable("Customers");
        addField("Customers", "name");
        page.locator("#runQuery").click();
        assertThat(page.locator("#resultsView tbody tr")).hasCount(12);
        page.locator("#catalog [data-table=Orders]").dblclick();
        assertThat(page.locator("#tableTabs .doc-name")).isVisible();
        String preview = page.locator("#tableRows").innerText();
        runDemo("criteria");
        assertThat(page.locator("#tableView")).isVisible();
        assertThat(page.locator("#tableRows").innerText()).isEqualTo(preview);
        passed();
        page.locator("[data-demo=close]").click();
        page.locator("#queryTab").click();
        assertThat(page.locator("#datasheetView")).isVisible();
        assertThat(page.locator("#resultsView tbody tr")).hasCount(12);
    }

    @Test
    protected void d13_aFailedSampleOpenStopsBeforeAnyRunOnTheOriginalConnection() {
        start("copy");
        addTable("Orders");
        List<String> runs = new ArrayList<>();
        page.onRequest(r -> { if (r.url().endsWith("/runs")) runs.add(r.url()); });
        answer("**/northstar/catalog", 502, "{\"message\":\"Unavailable\"}");
        runDemo("table", "criteria");
        assertThat(runs).isEmpty();
        assertThat(page.locator("#demo-results")).containsText("Northstar could not be opened");
        assertThat(page.locator("#databaseName")).hasText("Northstar PostgreSQL");
        assertThat(card("Orders")).isVisible();
        assertThat(page.locator("[data-demo=run]")).isEnabled();
    }

    @Test
    protected void d14_aHiddenOldPreviewCannotSatisfyTheProductsCheck() {
        start("northstar");
        page.locator("#catalog [data-table=Orders]").dblclick();
        assertThat(page.locator("#tableTabs .doc-name")).isVisible();
        hold("/runs");
        page.evaluate("() => { window.reviewRun = QueryStudioDemo.run({speed:0.03, ids:['table']}); }");
        waitUntilHeld();
        assertThat(page.locator("#demo-results .pass, #demo-results .fail")).hasCount(0);
        release();
        page.evaluate("() => window.reviewRun");
        passed();
    }

    @Test
    protected void d15_bothDemoDatabasesOpenFromTheDialogAndOnlyOtherConnectionsHaveShortcuts() {
        signIn();
        assertThat(page.locator("#connectionList [data-connection]")).hasCount(1);
        assertThat(page.locator("#connectionList [data-connection=copy]")).isVisible();
        openSample("northstar-secondary");
        assertThat(page.locator("#databaseName")).hasText("Second Northstar sample");
        assertThat(page.locator("#catalog [data-schema=public]").first()).isVisible();
        fromFile("openItem");
        assertThat(page.locator("#openDatabases [data-connection]")).hasCount(1);
        assertThat(page.locator("#openDatabases [data-connection=copy]")).isVisible();
        assertThat(page.locator("#openPage")).not().containsText("Northstar sample");
        fromFile("changeConnection");
        openSample("northstar");
        assertThat(page.locator("#databaseName")).hasText("Northstar sample");
        assertThat(page.locator("#catalog [data-table=Orders]:not([data-schema])")).isVisible();
        page.locator("#databaseName").click();
        assertThat(page.locator("#openDatabases [data-connection]")).hasCount(1);
        assertThat(page.locator("#openPage")).not().containsText("Northstar sample");
    }

    @Test
    protected void d15_theChooserUsesOnlySampleConnectionsAndRestoresTheOriginal() {
        start("copy");
        addTable("Orders");
        List<String> opened = new ArrayList<>();
        page.evaluate("""
                () => {
                  window.choices = [];
                  document.querySelector('#connectionForm').addEventListener('submit',
                    () => window.choices.push(document.querySelector('#connectionType').value), true);
                }""");
        page.onRequest(r -> { if (r.url().endsWith("/catalog")) opened.add(r.url()); });
        runDemo("databases");
        passed();
        assertThat(page.evaluate("() => window.choices")).isEqualTo(List.of("northstar-secondary", "northstar-secondary", "northstar"));
        assertThat(opened).extracting(path -> path.substring(path.indexOf("/connections/")))
                .containsExactly("/connections/northstar/catalog", "/connections/northstar-secondary/catalog",
                        "/connections/northstar/catalog");
        assertThat(page.locator("#demo-results")).containsText("Cancel keeps both fields and the search");
        assertThat(page.locator("#demo-results")).containsText("The saved query includes the new city field");
        assertThat(card("Orders")).isVisible();
        runDemo("draft");
        passed();
        assertThat(opened).noneMatch(path -> path.endsWith("/copy/catalog"));
        assertThat(page.locator("#databaseName")).hasText("Northstar PostgreSQL");
        assertThat(lastDatabase()).isEqualTo("copy");
        fromFile("openItem");
        assertThat(page.locator("#openDatabases .recent-files strong")).hasText(new String[]{"Northstar PostgreSQL"});
    }

    @Test
    protected void d15_stoppingDuringTheSwitchCleansUpTheSavedEditAndIgnoresLateTables() {
        start("copy");
        var scopes = new java.util.ArrayList<String>();
        page.onRequest(request -> {
            if (request.url().endsWith("/commands") && request.postData().contains("\"SAVE\"")) {
                scopes.add(request.headers().get("x-query-studio-project"));
            }
        });
        addTable("Orders");
        hold("northstar-secondary/catalog");
        page.evaluate("() => { window.reviewRun = QueryStudioDemo.run({speed:0.03, ids:['databases']}); }");
        waitUntilHeld();
        String id = page.locator("#savedQueries .active").getAttribute("data-query");
        org.assertj.core.api.Assertions.assertThat(scopes).isNotEmpty().doesNotContainNull().containsOnly(scopes.getFirst());
        assertThat(page.evaluate("id => fetch('api/queries/' + id).then(r => r.status)", id)).isEqualTo(404);
        assertThat(page.evaluate("p => fetch('api/queries/' + p[0], {headers:{'X-Query-Studio-Project':p[1]}}).then(r => r.status)",
                List.of(id, scopes.getFirst()))).isEqualTo(200);
        assertThat(page.locator("#openingName")).hasText("Second Northstar sample");
        page.locator("[data-demo=stop]").click();
        page.evaluate("() => window.reviewRun");
        assertThat(page.locator("#demo-results")).containsText("Stopped by you");
        page.waitForResponse("**/northstar-secondary/catalog", this::release);
        assertThat(page.evaluate("p => fetch('api/queries/' + p[0], {headers:{'X-Query-Studio-Project':p[1]}}).then(r => r.status)",
                List.of(id, scopes.getFirst()))).isEqualTo(404);
        assertThat(page.evaluate("id => fetch('api/queries/' + id).then(r => r.status)", id)).isEqualTo(404);
        assertThat(page.locator("#databaseName")).hasText("Northstar PostgreSQL");
        assertThat(card("Orders")).isVisible();
    }

    @Test
    protected void d16_stopWaitsForTheCreateResponseAndCleansUpItsExactId() {
        start("northstar");
        page.evaluate("() => { window.reviewRun = QueryStudioDemo.run({speed:0.03, ids:['saving']}); }");
        assertThat(card("Customers")).isVisible();
        hold("api/queries");
        waitUntilHeld();
        page.locator("[data-demo=stop]").click();
        release();
        page.evaluate("() => window.reviewRun");
        assertThat(page.locator("#demo-results")).containsText("Stopped by you");
        assertThat(page.evaluate("() => fetch('api/queries').then(r=>r.json()).then(list=>list.some(q=>q.name==='Customer cities (demo)'))"))
                .isEqualTo(false);
        assertThat(page.locator("#queryName")).hasText("Untitled query");
    }

    @Test
    protected void d17_aRefusedCleanupIsReportedWithTheIdAndDoesNotStrandTheDesigner() {
        start("copy");
        List<String> rejected = new ArrayList<>();
        List<String> scopes = new ArrayList<>();
        page.route("**/api/queries/*", route -> {
            if (route.request().method().equals("DELETE") && !route.request().url().endsWith("/project")) {
                rejected.add(route.request().url());
                scopes.add(route.request().headers().get("x-query-studio-project"));
                route.fulfill(new com.microsoft.playwright.Route.FulfillOptions().setStatus(503).setBody("{}"));
            } else route.resume();
        });
        runDemo("sources");
        assertThat(rejected).hasSize(1);
        String url = rejected.getFirst();
        String id = url.substring(url.lastIndexOf('/') + 1);
        assertThat(page.locator("#demo-results")).containsText("Could not remove demo query " + id);
        assertThat(page.locator("#demo-results .sum")).hasClass(java.util.regex.Pattern.compile("\\bfail\\b"));
        assertThat(page.locator("#databaseName")).hasText("Northstar PostgreSQL");
        page.unroute("**/api/queries/*");
        assertThat(page.evaluate("p => fetch(p[0], {headers:{'X-Query-Studio-Project':p[1]}}).then(r => r.status)",
                List.of(url, scopes.getFirst()))).isEqualTo(404);
        assertThat(page.evaluate("url => fetch(url).then(r=>r.status)", url)).isEqualTo(404);
    }

    @Test
    protected void d19_aUsersPendingSaveCannotBeClaimedByTheDemo() {
        start("northstar");
        addTable("Customers");
        addField("Customers", "city");
        String name = unique("Pending user save");
        hold("api/queries");
        page.locator("#saveQuery").click();
        page.locator("#saveName").fill(name);
        page.locator("#confirmSave").click();
        waitUntilHeld();
        page.locator("#demoButton").click();
        page.locator("[data-demo=run]").click();
        assertThat(page.locator("#demo-caption")).containsText("Wait for");
        release();
        assertThat(page.locator("#savedQueries .active")).hasText(name);
        String id = page.locator("#savedQueries .active").getAttribute("data-query");
        // Start in the debounce interval. The pending edit still has to compile on return.
        page.evaluate("""
                () => {
                  const input = document.querySelector('#designGrid [data-criteria="0"]');
                  input.value = "'London'";
                  input.dispatchEvent(new Event('input', {bubbles:true}));
                  return QueryStudioDemo.run({speed:0.03, ids:['table']});
                }""");
        passed();
        assertThat(page.locator("#sqlCode")).containsText("London");
        assertThat(page.evaluate("id => fetch('api/queries/' + id).then(r=>r.status)", id)).isEqualTo(200);
    }

    @Test
    protected void d20_stopDuringASlowSampleOpenRestoresImmediatelyAndIgnoresTheReply() {
        start("copy");
        hold("northstar/catalog");
        page.locator("#demoButton").click();
        page.locator("[data-demo=run]").click();
        waitUntilHeld();
        assertThat(page.locator("#openingName")).hasText("Northstar sample");
        page.locator("[data-demo=stop]").click(new com.microsoft.playwright.Locator.ClickOptions().setTimeout(3000));
        assertThat(page.locator("#demo-results .sum")).isVisible();
        assertThat(page.locator("#demo-results")).containsText("Stopped by you");
        page.waitForResponse("**/northstar/catalog", this::release);
        assertThat(page.locator("#databaseName")).hasText("Northstar PostgreSQL");
        assertThat(page.locator("#openingDatabase")).isHidden();
    }

    @Test
    protected void d21_cancelTheDemoWithAnOpenPromptAndRecoverTheOriginalSheet() {
        start("copy");
        addTable("Customers");
        addField("Customers", "city");
        page.locator(".grid-column[data-column] .column-name").click();
        page.locator("#propertiesButton").click();
        page.locator("#lookupTab").click();
        page.evaluate("() => { window.reviewRun = QueryStudioDemo.run({speed:0.4, ids:['parameters']}); }");
        page.locator("#dialog [data-param]").waitFor();
        page.locator("[data-demo=pause]").click(new com.microsoft.playwright.Locator.ClickOptions().setTimeout(3000));
        page.locator("[data-demo=stop]").click(new com.microsoft.playwright.Locator.ClickOptions().setTimeout(3000));
        page.evaluate("() => window.reviewRun");
        assertThat(page.locator("#demo-results")).containsText("Stopped by you");
        assertThat(page.locator("#dialog")).isHidden();
        assertThat(page.locator("#lookupProps")).isVisible();
        assertThat(page.locator("#databaseName")).hasText("Northstar PostgreSQL");
    }

    boolean warnsBeforeLeaving() {
        return (boolean) page.evaluate("() => !window.dispatchEvent(new Event('beforeunload', {cancelable:true}))");
    }

    @Test
    protected void d22_theUsersUnsavedDesignStillWarnsBeforeLeavingDuringACleanTableDemo() {
        start("copy");
        assertThat(warnsBeforeLeaving()).isFalse();
        addTable("Customers");
        hold("/runs");
        page.evaluate("() => { window.reviewRun = QueryStudioDemo.run({speed:0.03, ids:['table']}); }");
        waitUntilHeld();
        assertThat(page.locator("#cards .table-card")).hasCount(0);
        assertThat(warnsBeforeLeaving()).isTrue();
        release();
        page.evaluate("() => window.reviewRun");
        passed();
        assertThat(card("Customers")).isVisible();
        assertThat(warnsBeforeLeaving()).isTrue();
    }

    @Test
    protected void p1_seattleOnSqliteAndBackFromPostgres() throws Exception {
        seattle("northstar", "northstar-secondary", false);
    }

    @Test
    protected void p1_seattleOnPostgresAndBackFromSqlite() throws Exception {
        seattle("northstar-secondary", "northstar", false);
    }

    @TempDir Path samples;

    @Test
    protected void p1_seattleByChoosingBothRealFiles() throws Exception {
        NorthstarDatabase.main(new String[]{samples.toString()});
        seattle("northstar", "northstar-secondary", true);
    }

    private void choose(String id, boolean upload) {
        if (!upload) {
            openSample(id);
            return;
        }
        page.locator("[data-new-connection]:visible").click();
        page.waitForFileChooser(() -> page.locator("#connectionFile").click())
                .setFiles(samples.resolve(id + ".db").toAbsolutePath());
        page.locator("#connectDatabase").click();
    }

    private String targetName(String id, boolean upload) {
        return upload ? id : id.equals("northstar") ? "Northstar sample" : "Second Northstar sample";
    }

    private List<String> reference(String url, String sql) throws Exception {
        var rows = new ArrayList<String>();
        try (var db = java.sql.DriverManager.getConnection(url);
             var query = db.createStatement(); var result = query.executeQuery(sql)) {
            while (result.next()) {
                rows.add(String.join("|", result.getString(1), result.getString(2), result.getString(3),
                        result.getBigDecimal(4).stripTrailingZeros().toPlainString()));
            }
        }
        return rows;
    }

    private void verifySeattle(List<String> expected) {
        long start = System.nanoTime();
        page.locator("#runQuery").click();
        var rows = page.locator("#resultsView tbody tr");
        assertThat(rows).hasCount(4);
        System.out.printf("Seattle %s %s, Run to four rows %.1f ms%n", designerPath(),
                page.locator("#databaseName").textContent(), (System.nanoTime() - start) / 1e6);
        var actual = rows.all().stream().map(row -> {
            var values = row.locator("td:not(.row-index)").allTextContents();
            return String.join("|", values.subList(0, 3)) + "|"
                    + new java.math.BigDecimal(values.get(3)).stripTrailingZeros().toPlainString();
        }).toList();
        assertThat(actual).containsExactlyInAnyOrderElementsOf(expected);
        view("Design View");
    }

    private void seattle(String source, String other, boolean upload) throws Exception {
        var expected = List.of("Amelia Chen|Seattle|2026-10-03|248", "Amelia Chen|Seattle|2026-10-18|69",
                "Mia Johnson|Seattle|2026-10-25|218", "Mia Johnson|Seattle|2026-11-12|199");
        signIn();
        choose(source, upload);
        assertThat(page.locator("#databaseName")).hasText(targetName(source, upload));
        page.keyboard().press("Escape");
        fromFile("newProject");
        page.locator("#projectName").fill("Seattle");
        page.locator("#confirmProject").click();
        assertThat(page.locator("#projectTitle")).containsText("Seattle.qstudio");
        addTable("Customers");
        addTable("Orders");
        assertThat(page.locator("#connections .join")).hasCount(1);
        addField("Customers", "name");
        addField("Customers", "city");
        addField("Orders", "order_date");
        addField("Orders", "total");
        page.locator("#toggleTotals").click();
        for (int i = 0; i < 4; i++) assertThat(cell(i, "total").locator("select")).hasValue("GROUP_BY");
        cell(1, "c0").locator("input").fill("'Seattle'");
        assertThat(sql()).containsText("Seattle");
        String url = upload ? "jdbc:sqlite:" + samples.resolve(source + ".db").toAbsolutePath()
                : org.eclipse.microprofile.config.ConfigProvider.getConfig()
                .getValue("qs.connections." + source + ".jdbc-url", String.class);
        assertThat(reference(url, """
                SELECT c.name, c.city, o.order_date, o.total FROM "Customers" c
                JOIN "Orders" o ON c.customer_id = o.customer_id WHERE c.city = 'Seattle'
                GROUP BY c.name, c.city, o.order_date, o.total
                """)).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(reference(url, sql().textContent())).containsExactlyInAnyOrderElementsOf(expected);
        verifySeattle(expected);
        SavingCases.saveAs(page, "Seattle orders");
        card("Orders").locator(".table-head").press("ArrowDown");
        String moved = card("Orders").getAttribute("style");
        fromFile("openItem");
        choose(other, upload);
        page.locator("#dialogFoot [data-close]").click();
        assertThat(page.locator("#databaseName")).hasText(targetName(source, upload));
        assertThat(card("Orders")).hasAttribute("style", moved);
        fromFile("openItem");
        choose(other, upload);
        page.locator("#saveContinue").click();
        assertThat(page.locator("#databaseName")).hasText(targetName(other, upload));
        assertThat(page.locator("#savedQueries")).not().containsText("Seattle orders");
        fromFile("openItem");
        if (upload) page.locator("#openDatabases").getByText(source,
                new com.microsoft.playwright.Locator.GetByTextOptions().setExact(true)).click();
        else openSample(source);
        assertThat(page.locator("#databaseName")).hasText(targetName(source, upload));
        page.keyboard().press("Escape");
        page.locator("#savedQueries .saved-query").getByText("Seattle orders").dblclick();
        assertThat(card("Orders")).hasAttribute("style", moved);
        assertThat(cell(1, "c0").locator("input")).hasValue("'Seattle'");
        verifySeattle(expected);
        fromFile("historyButton");
        assertThat(page.locator("#dialogBody .version")).hasCount(2);
        page.keyboard().press("Escape");
        fromFile("closeProject");
        page.locator("#discardProject").click();
        if (upload) {
            for (String id : List.of(source, other)) {
                page.locator("#startCard [aria-label='Forget " + id + "']").click();
                page.locator("#confirmForget").click();
                assertThat(page.locator("#startCard [aria-label='Forget " + id + "']")).hasCount(0);
            }
        }
    }
}
