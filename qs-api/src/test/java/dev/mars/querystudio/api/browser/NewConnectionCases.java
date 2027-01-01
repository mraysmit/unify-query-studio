package dev.mars.querystudio.api.browser;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.options.FilePayload;
import org.eclipse.microprofile.config.ConfigProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.nio.file.Path;
import java.sql.DriverManager;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

public abstract class NewConnectionCases extends BrowserTest {
    void addConnection(String from) {
        assertThat(page.locator(from + " [data-new-connection]")).isVisible();
        page.locator(from + " [data-new-connection]").click();
        assertThat(page.locator("#newConnection")).isVisible();
    }

    void forget(String name) {
        fromFile("changeConnection");
        page.locator("#startCard [aria-label='Forget " + name + "']").click();
        page.locator("#confirmForget").click();
        assertThat(page.locator("#connectionList")).not().containsText(name);
    }

    @Test
    protected void c20_browseForAnUnconfiguredSqliteFileAndRunAQuery(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("Books.db");
        try (var db = DriverManager.getConnection("jdbc:sqlite:" + file); var sql = db.createStatement()) {
            sql.execute("CREATE TABLE Books (title TEXT, cover BLOB)");
            sql.execute("INSERT INTO Books VALUES ('A new database', zeroblob(340000))");
        }
        signIn();
        addConnection("#startCard");
        page.locator("#connectionFile").setInputFiles(file);
        assertThat(page.locator("#connectionName")).hasValue("Books");
        hold("/commit");
        page.locator("#connectDatabase").click();
        waitUntilHeld();
        assertThat(page.locator("#openingDatabase button")).isDisabled();
        page.keyboard().press("Escape");
        assertThat(page.locator("#openingDatabase")).isVisible();
        release();
        assertThat(page.locator("#databaseName")).hasText("Books");
        assertThat(page.locator("#catalog [data-table=Books]")).isVisible();
        page.keyboard().press("Escape");
        addTable("Books");
        addField("Books", "title");
        page.locator("#runQuery").click();
        assertThat(page.locator("#resultsView")).containsText("A new database");
        SavingCases.saveAs(page, unique("Book titles"));
        reload();
        assertThat(page.locator("#databaseName")).hasText("Books");
        assertThat(page.locator("#savedQueries")).containsText("Book titles");
        forget("Books");
        org.assertj.core.api.Assertions.assertThat(java.nio.file.Files.exists(file)).isTrue();
    }

    @Test
    protected void c26_recentFilesAreBoundedAndResolvedForThisAccountOnly() {
        String choices = java.util.stream.IntStream.rangeClosed(1, 11)
                .mapToObj(i -> "{\"id\":\"db" + i + "\",\"name\":\"File " + i + "\",\"dialect\":\"sqlite\"}")
                .collect(java.util.stream.Collectors.joining(",", "[", "]"));
        answer("**/api/connections", 200, choices);
        answer("**/api/personal", 200, "{\"enabled\":false,\"historyScope\":\"first\"}");
        page.addInitScript("""
                localStorage.setItem('qs.recent.first', JSON.stringify(['missing', 'db1',
                  ...Array.from({length:11}, (_, i) => 'db' + (i+1))]));
                localStorage.setItem('qs.recent.second', JSON.stringify(['db11']));
                localStorage.setItem('qs.recent.broken', '{');
                """);
        signIn();
        var recent = page.locator("#connectionList .recent-files strong");
        assertThat(recent).hasCount(10);
        assertThat(recent.last()).hasText("File 10");
        assertThat(page.locator("#connectionList .connection")).hasCount(11);
        page.setViewportSize(320, 640);
        org.assertj.core.api.Assertions.assertThat(page.locator("#startCard").evaluate("e => e.scrollWidth <= e.clientWidth")).isEqualTo(true);
        answer("**/api/connections", 200, choices);
        answer("**/api/personal", 200, "{\"enabled\":false,\"historyScope\":\"second\"}");
        reload();
        assertThat(recent).hasText(new String[]{"File 11"});
        answer("**/api/connections", 200, choices);
        answer("**/api/personal", 200, "{\"enabled\":false,\"historyScope\":\"broken\"}");
        reload();
        assertThat(page.locator("#connectionList .recent-files")).containsText("No recent files");
        assertThat(page.locator("#connectionList .connection")).hasCount(11);
    }

    @Test
    protected void c26_theLastDatabaseOptionsAndPanesOfOneAccountAreNotUsedForAnother() {
        emptyDesign();
        fromFile("optionsButton");
        page.locator("#optAutoJoin").uncheck();
        page.locator("#saveOptions").click();
        Locator pane = page.locator(".splitter[data-resize~='canvasViewport']");
        String size = pane.getAttribute("aria-valuenow");
        pane.focus();
        page.keyboard().press("ArrowDown");
        String taller = String.valueOf(Integer.parseInt(size) + 10);
        assertThat(pane).hasAttribute("aria-valuenow", taller);
        Locator shutter = page.locator("#shutter");
        shutter.click();
        answer("**/api/personal", 200, "{\"enabled\":false,\"historyScope\":\"another\"}");
        reload();
        assertThat(page.locator("#startCard")).isVisible(); // their own last database is not opened
        assertThat(shutter).hasAttribute("aria-expanded", "true");
        assertThat(pane).hasAttribute("aria-valuenow", size);
        openSample("northstar");
        assertThat(page.locator("#addTables")).isVisible();
        page.keyboard().press("Escape");
        fromFile("optionsButton");
        assertThat(page.locator("#optAutoJoin")).isChecked();
        page.locator("#dialogFoot [data-close]").click();
        reload(); // signed in as the first account again
        assertThat(page.locator("#databaseName")).hasText("Northstar sample");
        assertThat(shutter).hasAttribute("aria-expanded", "false");
        assertThat(pane).hasAttribute("aria-valuenow", taller);
        fromFile("optionsButton");
        assertThat(page.locator("#optAutoJoin")).not().isChecked();
    }

    @Test
    protected void c26_recentFilesFollowSuccessfulOpensAcrossCloseAndReload(@TempDir Path dir) throws Exception {
        signIn();
        var start = page.locator("#connectionList .recent-files");
        var recent = page.locator("#openDatabases .recent-files");
        assertThat(start).containsText("No recent files");
        for (String name : new String[]{"Alpha", "Beta"}) {
            Path file = dir.resolve(name + ".db");
            try (var db = DriverManager.getConnection("jdbc:sqlite:" + file); var sql = db.createStatement()) {
                sql.execute("CREATE TABLE " + name + " (title TEXT)");
            }
            addConnection("#startCard");
            page.locator("#connectionFile").setInputFiles(file);
            page.locator("#connectDatabase").click();
            assertThat(page.locator("#catalog [data-table=" + name + "]")).isVisible();
            fromFile("changeConnection");
            // Closing now waits for the server to release the editors. Reload only after it completes.
            assertThat(page.locator("#startCard")).isVisible();
            org.assertj.core.api.Assertions.assertThat(lastDatabase()).isNull();
        }
        reload();
        assertThat(start.locator("strong")).hasText(new String[]{"Beta", "Alpha"});
        start.locator("[data-clear-recent]").click();
        assertThat(start).containsText("No recent files");
        assertThat(page.locator("#connectionList .connection")).hasCount(2);
        page.locator("#connectionList .connection").getByText("Beta").click();
        assertThat(page.locator("#catalog [data-table=Beta]")).isVisible();
        fromFile("changeConnection");
        page.locator("#connectionList .connection").getByText("Alpha").click();
        assertThat(page.locator("#catalog [data-table=Alpha]")).isVisible();
        page.keyboard().press("Escape");
        addTable("Alpha");
        fromFile("openItem");
        assertThat(recent.locator("strong")).hasText(new String[]{"Alpha", "Beta"});
        assertThat(recent.locator("[aria-current=true]")).containsText("Alpha");
        recent.locator(".connection").last().click();
        page.locator("#dialogFoot [data-close]").click();
        assertThat(card("Alpha")).isVisible();
        fromFile("openItem");
        assertThat(recent.locator("strong")).hasText(new String[]{"Alpha", "Beta"});
        answer("**/catalog", 502, "{\"message\":\"Unavailable\"}");
        recent.locator(".connection").last().click();
        page.locator("#discardContinue").click();
        assertThat(toast()).containsText("Unavailable");
        fromFile("openItem");
        assertThat(recent.locator("strong")).hasText(new String[]{"Alpha", "Beta"});
        recent.locator("[data-forget]").click();
        page.locator("#confirmForget").click();
        assertThat(recent.locator("strong")).hasText(new String[]{"Alpha"});
        recent.locator("[data-clear-recent]").click();
        assertThat(recent).containsText("No recent files");
        assertThat(page.locator("#openDatabases .connection")).containsText("Alpha");
        reload();
        assertThat(page.locator("#databaseName")).hasText("Alpha");
        // The unsaved query comes back after the reload, so leaving the database asks about it first.
        assertThat(card("Alpha")).isVisible();
        fromFile("changeConnection");
        page.locator("#discardContinue").click();
        page.locator("#startCard [aria-label='Forget Alpha']").click();
        page.locator("#confirmForget").click();
        assertThat(page.locator("#connectionList")).not().containsText("Alpha");
        assertThat(start).containsText("No recent files");
    }

    @Test
    protected void c21_connectToPostgresqlFromFileWithoutLosingThePreviousDesign() {
        emptyDesign();
        addTable("Customers");
        fromFile("openItem");
        var registrations = new java.util.ArrayList<String>();
        page.onRequest(request -> {
            if (request.url().endsWith("/api/personal/postgresql")) registrations.add(request.url());
        });
        requestPostgres();
        org.assertj.core.api.Assertions.assertThat(registrations).isEmpty();
        assertThat(page.locator("#dialogTitle")).hasText("Unsaved changes");
        assertThat(page.locator("#connectionPassword")).hasValue("");
        page.locator("#dialogFoot [data-close]").click();
        assertThat(card("Customers")).isVisible();
        page.locator("#databaseName").click();
        assertThat(page.locator("#openDatabases")).not().containsText("Personal PG");
        requestPostgres();
        page.locator("#discardContinue").click();
        assertThat(page.locator("#databaseName")).hasText("Personal PG");
        assertThat(page.locator("#catalog [data-schema=public]").first()).isVisible();
        page.keyboard().press("Escape");
        page.locator("#catalog [data-table=Orders]").dblclick();
        assertThat(page.locator("#tableRows tbody tr")).hasCount(20);
        org.assertj.core.api.Assertions.assertThat(registrations).hasSize(1);
        forget("Personal PG");
    }

    private void requestPostgres() {
        addConnection("#openPage");
        page.locator("#connectionType").selectOption("postgresql");
        URI db = URI.create(ConfigProvider.getConfig().getValue("qs.connections.northstar-pg.jdbc-url", String.class).substring(5));
        var credentials = java.util.Arrays.stream(db.getQuery().split("&")).map(s -> s.split("=", 2))
                .collect(java.util.stream.Collectors.toMap(parts -> parts[0], parts -> parts[1]));
        page.locator("#connectionName").fill("Personal PG");
        page.locator("#connectionHost").fill(db.getHost());
        page.locator("#connectionPort").fill(Integer.toString(db.getPort()));
        page.locator("#connectionDatabase").fill(db.getPath().substring(1));
        page.locator("#connectionUser").fill(credentials.get("user"));
        page.locator("#connectionPassword").fill(credentials.get("password"));
        page.locator("#connectDatabase").click();
    }

    @Test
    protected void c22_invalidFileAndConnectionErrorsStayInTheFormAndCancelKeepsTheWorkspace() {
        emptyDesign();
        addTable("Orders");
        page.locator("#databaseName").click();
        addConnection("#openPage");
        page.keyboard().press("F4");
        assertThat(page.locator("#propertySheet")).isHidden();
        page.setViewportSize(320, 640);
        org.assertj.core.api.Assertions.assertThat(page.locator("#newConnection").evaluate("e => e.scrollWidth <= e.clientWidth")).isEqualTo(true);
        page.locator("#connectionFile").setInputFiles(new FilePayload("broken.db", "application/octet-stream", new byte[108]));
        page.locator("#connectDatabase").click();
        page.locator("#discardContinue").click();
        assertThat(page.locator("#connectionError")).containsText("SQLite");
        page.locator("#connectionType").selectOption("postgresql");
        page.locator("#connectionHost").fill("not-approved.invalid");
        page.locator("#connectionUser").fill("reader");
        page.locator("#connectionDatabase").fill("catalog");
        page.locator("#connectionPassword").fill("private-value");
        page.locator("#connectDatabase").click();
        page.locator("#discardContinue").click();
        assertThat(page.locator("#connectionError")).containsText("server");
        assertThat(page.locator("#connectionPassword")).hasValue("");
        page.locator("#cancelConnection").click();
        assertThat(page.locator("#openPage [data-new-connection]")).isFocused();
        page.keyboard().press("Escape");
        assertThat(card("Orders")).isVisible();
    }

    @Test
    protected void c23_startWithNoConfiguredDatabaseThenForgetFromFile(@TempDir Path dir) throws Exception {
        answer("**/api/connections", 200, "[]");
        signIn();
        assertThat(page.locator("#startCard [data-new-connection]")).hasText("Open database");
        addConnection("#startCard");
        page.keyboard().press("Escape");
        assertThat(page.locator("#newConnection")).isHidden();
        addConnection("#startCard");
        page.locator("#connectionFile").setInputFiles(new FilePayload("empty.db", "application/octet-stream", new byte[0]));
        page.locator("#connectDatabase").click();
        assertThat(page.locator("#connectionError")).containsText("64 MiB");
        var file = dev.mars.querystudio.testkit.NorthstarDatabase.create(dir.resolve("First.db"));
        page.locator("#connectionFile").setInputFiles(file);
        hold("api/personal/sqlite");
        page.locator("#connectDatabase").click();
        waitUntilHeld();
        page.keyboard().press("Escape");
        assertThat(page.locator("#newConnection")).isVisible();
        release();
        assertThat(page.locator("#databaseName")).hasText("First");
        reload();
        assertThat(page.locator("#databaseName")).hasText("First");
        page.locator("#databaseName").click();
        assertThat(page.locator("#openPage [data-forget]")).hasCount(0);
        assertThat(page.locator("#openDatabases [data-connection=northstar]")).hasCount(0);
        openSample("northstar");
        assertThat(page.locator("#databaseName")).hasText("Northstar sample");
        page.locator("#databaseName").click();
        answer("**/api/personal/*", 503, "{}");
        page.locator("#openPage [aria-label='Forget First']").click();
        page.locator("#confirmForget").click();
        assertThat(toast()).containsText("Could not forget");
        page.locator("#openPage [aria-label='Forget First']").click();
        page.locator("#confirmForget").click();
        assertThat(page.locator("#openDatabases")).not().containsText("First");
    }

    @Test
    protected void c24_theDemoShowsHowToAddBothTypesWithoutSendingCredentials() {
        emptyDesign();
        var registrations = new java.util.ArrayList<String>();
        page.onRequest(request -> {
            if (request.method().equals("POST") && request.url().contains("/api/personal/")) registrations.add(request.url());
        });
        // An implicit form submission must also be harmless while the tour shows PostgreSQL.
        page.evaluate("""
                () => {
                  const type = document.querySelector('#connectionType');
                  type.addEventListener('change', () => {
                    if (type.value !== 'postgresql') return;
                    document.querySelector('#connectionName').value = 'Example';
                    document.querySelector('#connectionDatabase').value = 'example';
                    document.querySelector('#connectionUser').value = 'reader';
                    type.form.requestSubmit();
                  });
                  return QueryStudioDemo.run({speed:0.03,ids:['databases']});
                }""");
        assertThat(page.locator("#demo-results")).containsText("Open database offers SQLite and PostgreSQL");
        assertThat(page.locator("#demo-results .fail")).hasCount(0);
        org.assertj.core.api.Assertions.assertThat(registrations).isEmpty();
        assertThat(page.locator("#newConnection")).isHidden();
    }

    @Test
    protected void c25_connectAndCancelAreAlwaysVisibleOnSmallScreens() {
        signIn();
        addConnection("#startCard");
        page.locator("#connectionType").selectOption("postgresql");
        for (int width : new int[]{1050, 320}) {
            page.setViewportSize(width, 640);
            for (String id : new String[]{"#connectDatabase", "#cancelConnection"}) {
                assertThat(page.locator(id)).isInViewport(new com.microsoft.playwright.assertions.LocatorAssertions.IsInViewportOptions().setRatio(1));
            }
        }
    }
}
