package com.unify.querystudio.server.unifyui;

import com.microsoft.playwright.Page;
import com.unify.querystudio.server.NorthstarConnection;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.assertj.core.api.Assertions.assertThat;

/** The demo may use the two named samples. A third authorised connection is deliberately outside the tour. */
@QuarkusTest
@TestProfile(DemoSafetyTest.Samples.class)
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class DemoSafetyTest extends BrowserTest {
    public static class Samples implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            Map<String, String> config = new HashMap<>(new ChoosingADatabaseTest.TwoDatabases().getConfigOverrides());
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
        assertThat(page.locator("#demo-results .fail")).hasCount(0);
    }

    String save(String name) {
        addTable("Customers");
        addField("Customers", "name");
        SavingTest.saveAs(page, name);
        return page.locator("#savedQueries .active").getAttribute("data-query");
    }

    @Test
    void d11_duplicateNamesCannotSelectTheUsersQueryForRenameOrDelete() {
        start("northstar");
        String id = save("City list (demo)");
        fromFile("newQuery");
        runDemo("saving");
        assertThat(page.locator("#savedQueries [data-query='" + id + "']")).hasText("City list (demo)");
        assertThat(page.evaluate("id => fetch('api/queries/' + id).then(r=>r.json()).then(q=>q.version)", id)).isEqualTo(1);
        passed();
    }

    @Test
    void d11_anIndependentSaveDuringAPausedDemoSurvivesStop() {
        start("northstar");
        page.locator("#demoButton").click();
        page.locator("[data-demo=run]").click();
        page.locator("[data-demo=pause]").click();
        Page original = page;
        page = context.newPage();
        page.navigate(root.toString());
        assertThat(page.locator("#catalog [data-table=Customers]")).isVisible();
        String id = save(unique("Other tab") + " (demo)");
        page.close();
        page = original;
        page.locator("[data-demo=stop]").click();
        assertThat(page.locator("#demo-results .sum")).isVisible();
        assertThat(page.evaluate("id => fetch('api/queries/' + id).then(r=>r.status)", id)).isEqualTo(200);
    }

    @Test
    void d12_theDraftSearchTableAndViewSurviveEvenIfTheOriginalCatalogIsUnavailable() {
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
        assertThat(page.evaluate("localStorage.getItem('qs.connection')")).isEqualTo("copy");
        passed();
    }

    @Test
    void d12_aDemoCannotReplaceTheUsersPreviewOrActiveTable() {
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
    void d13_aFailedSampleOpenStopsBeforeAnyRunOnTheOriginalConnection() {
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
    void d14_aHiddenOldPreviewCannotSatisfyTheProductsCheck() {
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
    void d15_bothDemoDatabasesOpenFromTheDialogAndOnlyOtherConnectionsHaveShortcuts() {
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
    void d15_theChooserUsesOnlySampleConnectionsAndRestoresTheOriginal() {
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
        assertThat(page.evaluate("localStorage.getItem('qs.connection')")).isEqualTo("copy");
        fromFile("openItem");
        assertThat(page.locator("#openDatabases .recent-files strong")).hasText(new String[]{"Northstar PostgreSQL"});
    }

    @Test
    void d15_stoppingDuringTheSwitchCleansUpTheSavedEditAndIgnoresLateTables() {
        start("copy");
        addTable("Orders");
        hold("northstar-secondary/catalog");
        page.evaluate("() => { window.reviewRun = QueryStudioDemo.run({speed:0.03, ids:['databases']}); }");
        waitUntilHeld();
        String id = page.locator("#savedQueries .active").getAttribute("data-query");
        assertThat(page.locator("#openingName")).hasText("Second Northstar sample");
        page.locator("[data-demo=stop]").click();
        page.evaluate("() => window.reviewRun");
        assertThat(page.locator("#demo-results")).containsText("Stopped by you");
        page.waitForResponse("**/northstar-secondary/catalog", this::release);
        assertThat(page.evaluate("id => fetch('api/queries/' + id).then(r => r.status)", id)).isEqualTo(404);
        assertThat(page.locator("#databaseName")).hasText("Northstar PostgreSQL");
        assertThat(card("Orders")).isVisible();
    }

    @Test
    void d16_stopWaitsForTheCreateResponseAndCleansUpItsExactId() {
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
    void d17_aRefusedCleanupIsReportedWithTheIdAndDoesNotStrandTheDesigner() {
        start("copy");
        List<String> rejected = new ArrayList<>();
        page.route("**/api/queries/*", route -> {
            if (route.request().method().equals("DELETE")) {
                rejected.add(route.request().url());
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
        assertThat(page.evaluate("url => fetch(url, {method:'DELETE'}).then(r=>r.ok)", url)).isEqualTo(true);
    }

    @Test
    void d19_aUsersPendingSaveCannotBeClaimedByTheDemo() {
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
    void d20_stopDuringASlowSampleOpenRestoresImmediatelyAndIgnoresTheReply() {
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
    void d21_cancelTheDemoWithAnOpenPromptAndRecoverTheOriginalSheet() {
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
    void d22_theUsersUnsavedDesignStillWarnsBeforeLeavingDuringACleanTableDemo() {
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
}
