package dev.mars.querystudio.api.browser;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.CDPSession;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Route;
import io.quarkus.test.common.http.TestHTTPResource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestInfo;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/**
 * Drives the designer page in a real browser (Chromium, through Playwright). Each test gets a fresh
 * browser context, so no cookies or local storage carry over, and signs in through the test identity
 * provider's login page as a user would.
 */
public abstract class BrowserTest {

    static Playwright playwright;
    static Browser browser;

    @TestHTTPResource("/")
    URL server;

    String designerPath() {
        return getClass().getAnnotation(DesignerPage.class).value();
    }

    String designerUrl() {
        return URI.create(server.toString()).resolve(designerPath()).toString();
    }

    BrowserContext context;
    protected Page page;
    /** Errors the page's scripts threw and did not catch: any fails the test. */
    final java.util.List<String> pageErrors = new java.util.ArrayList<>();

    /**
     * Where to write which parts of the page's script each test ran, when asked for with
     * {@code -Dui.js-coverage=<directory>}: Chromium's precise coverage, one JSON file per test.
     */
    static final String JS_COVERAGE = System.getProperty("ui.js-coverage");
    CDPSession coverage;
    /** Coverage taken before each reload: a reload discards what the page's scripts ran until then. */
    private final java.util.List<String> captures = new java.util.ArrayList<>();

    @BeforeAll
    protected static void launch() {
        playwright = Playwright.create();
        browser = playwright.chromium().launch();
    }

    @AfterAll
    protected static void close() {
        if (playwright != null) {
            playwright.close();
        }
    }

    @BeforeEach
    protected void open() {
        context = browser.newContext(new Browser.NewContextOptions().setViewportSize(1440, 1000)
                .setPermissions(java.util.List.of("clipboard-read", "clipboard-write")));
        context.setDefaultTimeout(10_000);
        page = context.newPage();
        page.onPageError(pageErrors::add);
        if (JS_COVERAGE != null) {
            coverage = context.newCDPSession(page);
            coverage.send("Profiler.enable");
            JsonObject options = new JsonObject();
            options.addProperty("callCount", true);
            options.addProperty("detailed", true);
            coverage.send("Profiler.startPreciseCoverage", options);
        }
    }

    @AfterEach
    protected void closeContext(TestInfo test) throws IOException {
        if (coverage != null) {
            Path dir = dev.mars.querystudio.api.CoverageRun.current();
            String prefix = designerPath().equals("/unify.html") ? "Unify" : "";
            String name = prefix + getClass().getSimpleName() + "-" + test.getTestMethod().orElseThrow().getName();
            captureCoverage();
            for (int i = 0; i < captures.size(); i++) {
                Files.writeString(dir.resolve(name + (i == 0 ? "" : "-" + i) + ".json"), captures.get(i));
            }
        }
        context.close();
        org.assertj.core.api.Assertions.assertThat(pageErrors).as("errors thrown in the page").isEmpty();
    }

    // Chromium can discard the previous page's scripts on navigation.
    protected void captureCoverage() {
        if (coverage != null) {
            captures.add(coverage.send("Profiler.takePreciseCoverage").toString());
        }
    }

    void reload() {
        captureCoverage();
        page.reload();
    }

    /** The database this browser opens again at the next visit of the account that used it last. */
    Object lastDatabase() {
        return page.evaluate("() => localStorage.getItem('qs.connection.' + localStorage.getItem('qs.account'))");
    }

    /**
     * Answers the next call to this path (a glob, such as {@code **}{@code /api/connections}) with this status
     * and JSON body instead of the server. Only for answers the test server cannot be made to give: failures,
     * and states no test user can reach.
     */
    void answer(String path, int status, String body) {
        page.route(path, route -> route.fulfill(new Route.FulfillOptions().setStatus(status)
                .setContentType("application/json").setBody(body)), new Page.RouteOptions().setTimes(1));
    }

    /** The next call to this path cannot reach the server, as when the network is down. */
    void cut(String path) {
        page.route(path, Route::abort, new Page.RouteOptions().setTimes(1));
    }

    /**
     * Holds the page's next call to a path ending like this (its query aside) on its way to the server, until {@link #release()}:
     * a slow server. The page must be open. (A route cannot hold a call in Playwright for Java: one its
     * handler does not answer goes on at once.)
     */
    void hold(String ending) {
        page.evaluate("""
                ending => {
                  const fetch = window.fetch;
                  window.heldCalls = [];
                  window.fetch = (path, options) => {
                    if (!String(path).split('?')[0].endsWith(ending) || window.fetch.held) return fetch(path, options);
                    window.fetch.held = true;
                    return new Promise(resolve => window.heldCalls.push(() => resolve(fetch(path, options))));
                  };
                }""", ending);
    }

    /** Waits until the held call has been made. */
    void waitUntilHeld() {
        page.waitForFunction("() => window.heldCalls.length > 0");
    }

    /** Waits until the held call has been made, then sends it on to the server. */
    void release() {
        waitUntilHeld();
        page.evaluate("() => window.heldCalls.shift()()");
    }

    /** The message the page shows briefly at the bottom. */
    Locator toast() {
        return page.locator("#toast");
    }

    /** Opens the designer and signs in on the identity provider's page; the start card shows. */
    void signIn() {
        page.navigate(designerUrl());
        page.locator("#login").click();
        assertThat(page.locator("#startCard")).isVisible();
    }

    /** Signs in and picks the Northstar connection; a new query opens with the Add Tables pane. */
    void openNorthstar() {
        signIn();
        openSample("northstar");
        assertThat(page.locator("#addTables")).isVisible();
    }

    void openSample(String id) {
        page.locator("[data-new-connection]:visible").click();
        page.locator("#connectionType").selectOption(id);
        page.locator("#connectDatabase").click();
    }

    /** Opens Northstar and closes the Add Tables pane, leaving an empty design. */
    protected void emptyDesign() {
        openNorthstar();
        page.keyboard().press("Escape");
        assertThat(page.locator("#addTables")).isHidden();
    }

    /** Switches the query window to a view with the status bar's buttons: "Design View", "SQL View" or "Datasheet View". */
    protected void view(String name) {
        page.locator("footer.statusbar [aria-label='" + name + "']").click();
    }

    /** Opens the SQL editor in SQL view. */
    void editSql() {
        view("SQL View");
        sql().click();
    }

    /** Drags a saved query from the Navigation Pane into the upper pane, as in Access, and waits for its card. */
    void addSavedQuery(String name) {
        page.locator("#savedQueries .saved-query", new Page.LocatorOptions().setHasText(name))
                .dragTo(page.locator("#canvasViewport"), new Locator.DragToOptions().setTargetPosition(400, 60));
        assertThat(card(name)).isVisible();
    }

    /** Chooses an item of the File tab's Backstage view. */
    void fromFile(String id) {
        if (page.locator("#backstage").isHidden()) page.locator("#fileTab").click(); // Backstage view, if not there already
        page.locator("#" + id).click();
    }

    void closeCurrentQuery() {
        page.locator("#queryTabs .tab-action.selected button").click();
    }

    /** File -> New query -> Design view. Projects and demos still use a single editor. */
    void newDesignFromFile() {
        Locator tabs = page.locator("#queryTabs [role=tab]");
        int before = tabs.count();
        fromFile("newQuery");
        page.locator("#startDesign").click();
        if (before > 0) assertThat(tabs).hasCount(before + 1);
        // New is a server command. Escape or a drag must address the new canvas, or the pending decision.
        assertThat(page.locator("#addTables:visible, #discardContinue:visible").first()).isVisible();
    }

    /**
     * Adds a table with the Add Tables pane, double-clicking it there as in Access, and leaves the pane as it
     * was: a click in the Navigation Pane only selects a table.
     */
    void addSourceFromPane(String table) {
        boolean open = page.locator("#addTables").isVisible();
        if (!open) page.locator("#addTable").click();
        page.locator("[data-pick-tab='tables']").click();
        page.locator("#pickList .pick", new Page.LocatorOptions().setHas(page.locator("[data-pick='" + table + "']"))).dblclick();
        if (!open) page.locator("#addTables [data-close-pane]").click();
    }

    /** Adds a table with the Add Tables pane and waits for its card. */
    protected Locator addTable(String table) {
        addSourceFromPane(table);
        Locator card = card(table);
        assertThat(card).isVisible();
        return card;
    }

    Locator card(String alias) {
        return page.locator(".table-card[data-alias='" + alias + "']");
    }

    Locator field(String alias, String field) {
        return card(alias).locator(".table-field[data-field='" + field + "']");
    }

    /** Double-clicks a field so it becomes a grid column. */
    protected void addField(String alias, String field) {
        var populated = page.locator(".grid-column:not(.blank)");
        int count = populated.count();
        field(alias, field).dblclick();
        assertThat(populated).hasCount(count + 1);
    }

    /** The grid column at this position (0-based). */
    Locator column(int index) {
        return page.locator(".grid-column").nth(index);
    }

    Locator cell(int column, String row) {
        return column(column).locator("[data-row='" + row + "']");
    }

    /** The SQL tab's text once the design has compiled. */
    Locator sql() {
        return page.locator("#sqlCode");
    }

    /** The Northstar connection's database: sqlite, or postgresql under {@link OnPostgresql}. */
    static String dialect() {
        return org.eclipse.microprofile.config.ConfigProvider.getConfig()
                .getValue("qs.connections.northstar.dialect", String.class);
    }

    /** A table as the connection's SQL names it: {@code "Orders"}, or {@code "public"."Orders"} on PostgreSQL. */
    static String table(String name) {
        return (dialect().equals("postgresql") ? "\"public\"." : "") + "\"" + name + "\"";
    }

    /** What the database under test writes or reports, where SQLite and PostgreSQL differ. */
    static String onEach(String sqlite, String postgresql) {
        return dialect().equals("postgresql") ? postgresql : sqlite;
    }

    static String unique(String name) {
        return name + " " + UUID.randomUUID().toString().substring(0, 8);
    }
}
