package dev.mars.querystudio.api.browser;

import com.microsoft.playwright.options.FilePayload;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

public abstract class ProjectCases extends BrowserTest {
    // Capture in one disposable test process and replay in a second, with a fresh server and browser.
    private Path recovery(Path original) throws Exception {
        String capture = System.getenv("QS_RECOVERY_CAPTURE");
        String replay = System.getenv("QS_RECOVERY_REPLAY");
        Path relative = Path.of(getClass().getPackageName(), original.getFileName().toString());
        if (capture != null) {
            Path output = Path.of(capture).resolve(relative);
            Files.createDirectories(output.getParent());
            Files.copy(original, output);
        }
        return replay == null ? original : Path.of(replay).resolve(relative);
    }

    void name(String name) {
        page.locator("#projectName").fill(name);
        page.locator("#confirmProject").click();
        assertThat(page.locator("#projectTitle")).containsText(name);
    }

    @Test
    protected void f1_fileCommandsKeepVersionsAndCopiesIndependent(@TempDir Path files) throws Exception {
        emptyDesign();
        fromFile("newProject");
        name("Sales");
        assertThat(page.locator("#savedQueries .saved-query")).hasCount(0);
        fromFile("newQuery");
        page.locator("#startSql").click();
        page.locator("#sqlEditor").fill("SELECT 42 AS answer");
        SavingCases.saveAs(page, "Answer");
        page.locator("#sqlEditor").fill("SELECT 73 AS answer");
        var original = page.waitForDownload(() -> fromFile("saveProject"));
        original.saveAs(files.resolve("Sales.qstudio"));
        org.assertj.core.api.Assertions.assertThat(original.suggestedFilename()).isEqualTo("Sales.qstudio");
        String contents = Files.readString(original.path());
        org.assertj.core.api.Assertions.assertThat(contents)
                .contains("northstar", "Answer", "42", "73", "layout", "settings").doesNotContain("password", "jdbc:");
        fromFile("saveProjectAs");
        page.locator("#projectName").fill("Forecast");
        page.waitForDownload(() -> page.locator("#confirmProject").click());
        assertThat(page.locator("#projectTitle")).containsText("Forecast");
        page.locator("#sqlEditor").fill("SELECT 95 AS answer");
        var copy = page.waitForDownload(() -> fromFile("saveProject"));
        org.assertj.core.api.Assertions.assertThat(copy.suggestedFilename()).isEqualTo("Forecast.qstudio");
        copy.saveAs(files.resolve("Forecast.qstudio"));
        fromFile("closeProject");
        reload();
        page.locator("#startCard [data-recent-project]").first().click();
        assertThat(page.locator("#projectTitle")).containsText("Forecast");
        runAnswer("95");
        // Drop the browser's recent projects and temporary downloads. Only the saved files survive.
        fromFile("closeProject");
        captureCoverage();
        context.close();
        open();
        signIn();
        assertThat(page.locator("#startCard [data-recent-project]")).hasCount(0);
        var restores = new java.util.ArrayList<String>();
        page.onRequest(request -> {
            if (request.url().contains("/api/v1/projects/versions/")) restores.add(request.url());
        });
        // Lose the successful publish reply. A replay must not create a second copy or extra versions.
        var publishes = new java.util.ArrayList<String>();
        page.route("**/api/v1/projects/publish/*", route -> {
            publishes.add(route.request().headers().get("x-query-studio-project"));
            if (publishes.size() == 1) {
                var reply = route.fetch();
                org.assertj.core.api.Assertions.assertThat(reply.status()).isEqualTo(204);
                reply.dispose();
                route.abort();
            } else route.resume();
        }, new com.microsoft.playwright.Page.RouteOptions().setTimes(2));
        String exported = Files.readString(files.resolve("Forecast.qstudio"));
        int lastReferences = exported.lastIndexOf("\"references\"");
        org.assertj.core.api.Assertions.assertThat(lastReferences).isPositive();
        String damaged = exported.substring(0, lastReferences)
                + exported.substring(lastReferences).replace("\"references\"", "\"missing\"");
        page.locator("#projectFile").setInputFiles(new FilePayload("damaged.qstudio", "application/json",
                damaged.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertThat(page.locator("#dialogBody")).containsText("valid Query Studio project");
        assertThat(page.locator("#startCard [data-recent-project]")).hasCount(0);
        org.assertj.core.api.Assertions.assertThat(restores).isEmpty();
        page.keyboard().press("Escape");
        page.waitForFileChooser(() -> page.locator("#startCard [data-open-project]").click())
                .setFiles(recovery(files.resolve("Forecast.qstudio")));
        assertThat(page.locator("#projectTitle")).containsText("Forecast");
        org.assertj.core.api.Assertions.assertThat(restores).hasSize(3);
        org.assertj.core.api.Assertions.assertThat(publishes).hasSize(2).doesNotContainNull().containsOnly(publishes.getFirst());
        runAnswer("95");
        fromFile("historyButton");
        assertThat(page.locator("#dialogBody .version")).hasCount(3);
        page.keyboard().press("Escape");
        fromFile("openItem");
        page.waitForFileChooser(() -> page.locator("#openPage [data-open-project]").click())
                .setFiles(recovery(files.resolve("Sales.qstudio")));
        assertThat(page.locator("#projectTitle")).containsText("Sales");
        runAnswer("73");
        fromFile("historyButton");
        assertThat(page.locator("#dialogBody .version")).hasCount(2);
    }

    void runAnswer(String answer) {
        page.locator("#savedQueries .saved-query").dblclick();
        assertThat(page.locator("#queryName")).hasText("Answer");
        page.locator("#runQuery").click();
        assertThat(page.locator("#resultsView td").last()).hasText(answer);
    }

    @Test
    protected void f2_reattachSqliteAfterForgetAndReopenADependentDesign(@TempDir Path dir) throws Exception {
        Path db = dir.resolve("Shop.db");
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + db); var sql = connection.createStatement()) {
            sql.execute("CREATE TABLE Books (title TEXT)");
            sql.execute("INSERT INTO Books VALUES ('A new database')");
        }
        signIn();
        page.locator("#startCard [data-new-project]").click();
        page.locator("#projectName").fill("Inventory");
        page.locator("#confirmProject").click();
        page.locator("#startCard [data-new-connection]").click();
        page.locator("#connectionFile").setInputFiles(db);
        page.locator("#connectDatabase").click();
        assertThat(page.locator("#addTables")).isVisible();
        page.keyboard().press("Escape");
        addTable("Books");
        addField("Books", "title");
        SavingCases.saveAs(page, "Titles");
        newDesignFromFile();
        page.keyboard().press("Escape");
        addSavedQuery("Titles");
        addField("Titles", "title");
        SavingCases.saveAs(page, "Report");
        var download = page.waitForDownload(() -> fromFile("saveProject"));
        fromFile("closeProject");
        page.locator("#startCard [aria-label='Forget Shop']").click();
        page.locator("#confirmForget").click();
        assertThat(page.locator("#connectionList")).not().containsText("Shop");
        Path inventory = dir.resolve("Inventory.qstudio");
        download.saveAs(inventory);
        db = recovery(db);
        inventory = recovery(inventory);
        page.waitForFileChooser(() -> page.locator("#startCard [data-open-project]").click()).setFiles(inventory);
        Path other = dir.resolve("Other.db");
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + other); var sql = connection.createStatement()) {
            sql.execute("CREATE TABLE Other (value TEXT)");
        }
        assertThat(page.locator("#newConnection")).isVisible();
        page.locator("#connectionFile").setInputFiles(other);
        page.locator("#connectDatabase").click();
        assertThat(page.locator("#connectionError")).containsText("does not match");
        assertThat(page.locator("#newConnection")).isVisible();
        // Abort the last restore after the first query has really been staged. Neither the
        // candidate target nor the partially restored library may escape that attempt.
        var restores = new java.util.ArrayList<String>();
        page.route("**/api/v1/projects/versions/*", route -> {
            restores.add(route.request().headers().get("x-query-studio-project"));
            if (restores.size() == 2) {
                route.fulfill(new com.microsoft.playwright.Route.FulfillOptions().setStatus(503).setBody("{}"));
            } else route.resume();
        }, new com.microsoft.playwright.Page.RouteOptions().setTimes(2));
        page.locator("#connectionFile").setInputFiles(db);
        page.locator("#connectDatabase").click();
        assertThat(page.locator("#dialogBody")).containsText("Could not open");
        org.assertj.core.api.Assertions.assertThat(restores).hasSize(2).doesNotContainNull().containsOnly(restores.getFirst());
        org.assertj.core.api.Assertions.assertThat(page.evaluate("""
                async workspace => {
                  const targets = await (await fetch('api/connections')).json();
                  const library = await (await fetch('api/queries', {headers:{'X-Query-Studio-Project':workspace}})).json();
                  return !targets.some(c=>c.name==='Shop') && library.length === 0;
                }""", restores.getFirst())).isEqualTo(true);
        page.keyboard().press("Escape");
        assertThat(page.locator("#startCard")).isVisible();
        page.waitForFileChooser(() -> page.locator("#startCard [data-open-project]").click()).setFiles(inventory);
        assertThat(page.locator("#newConnection")).isVisible();
        page.locator("#connectionFile").setInputFiles(db);
        page.locator("#connectDatabase").click();
        assertThat(page.locator("#startCard")).isHidden();
        page.locator("#savedQueries .saved-query").getByText("Report").dblclick();
        assertThat(card("Titles")).isVisible();
        page.locator("#runQuery").click();
        assertThat(page.locator("#resultsView")).containsText("A new database");
        fromFile("closeProject");
        assertThat(page.locator("#startCard [aria-label='Forget Other']")).hasCount(0);
        forgetPersonal("Shop");
    }

    @Test
    protected void f3_addPostgresToASqliteProjectThenRestoreSettingsAndReconnectWithoutAPassword(@TempDir Path dir) throws Exception {
        emptyDesign();
        fromFile("newProject");
        name("Combined");
        fromFile("optionsButton");
        page.locator("#optAutoJoin").uncheck();
        page.locator("#saveOptions").click();
        fromFile("openItem");
        page.locator("#openPage [data-new-connection]").click();
        page.locator("#connectionType").selectOption("postgresql");
        var db = java.net.URI.create(org.eclipse.microprofile.config.ConfigProvider.getConfig()
                .getValue("qs.connections.northstar-pg.jdbc-url", String.class).substring(5));
        // Restart runs keep a disposable loopback PostgreSQL server alive across both Maven invocations.
        String port = System.getenv("QS_RECOVERY_PG_PORT");
        if (port != null) {
            db = java.net.URI.create("postgresql://127.0.0.1:" + Integer.parseInt(port)
                    + "/postgres?user=postgres&password=" + System.getenv("QS_RECOVERY_PG_PASSWORD"));
        }
        var credentials = java.util.Arrays.stream(db.getQuery().split("&")).map(s -> s.split("=", 2))
                .collect(java.util.stream.Collectors.toMap(parts -> parts[0], parts -> parts[1]));
        page.locator("#connectionName").fill("Project PG");
        page.locator("#connectionHost").fill(db.getHost());
        page.locator("#connectionPort").fill(Integer.toString(db.getPort()));
        page.locator("#connectionDatabase").fill(db.getPath().substring(1));
        page.locator("#connectionUser").fill(credentials.get("user"));
        page.locator("#connectionPassword").fill(credentials.get("password"));
        page.locator("#connectDatabase").click();
        assertThat(page.locator("#databaseName")).hasText("Project PG");
        page.keyboard().press("Escape");
        fromFile("newQuery");
        page.locator("#startSql").click();
        page.locator("#sqlEditor").fill("SELECT 101 AS answer");
        SavingCases.saveAs(page, "Answer");
        var downloaded = page.waitForDownload(() -> fromFile("saveProject"));
        var combined = dir.resolve("Combined.qstudio");
        downloaded.saveAs(combined);
        if (port != null) combined = recovery(combined);
        var text = Files.readString(combined);
        org.assertj.core.api.Assertions.assertThat(text).contains("northstar", "Project PG", db.getHost(), "username")
                .doesNotContain("\"password\"", "jdbc:");
        fromFile("closeProject");
        page.locator("#startCard [aria-label='Forget Project PG']").click();
        page.locator("#confirmForget").click();
        assertThat(page.locator("#connectionList")).not().containsText("Project PG");
        var open = page.waitForFileChooser(() -> page.locator("#startCard [data-open-project]").click());
        open.setFiles(combined);
        assertThat(page.locator("#connectionPassword")).hasValue("");
        assertThat(page.locator("#connectionUser")).hasValue(credentials.get("user"));
        assertThat(page.locator("#connectionHost")).hasValue(db.getHost());
        page.locator("#cancelConnection").click();
        boolean blocked = System.getenv("QS_RECOVERY_REPLAY") != null;
        if (blocked) {
            page.evaluate("Object.defineProperty(window, 'indexedDB', {get() { throw new DOMException('Blocked'); }})");
            page.waitForFileChooser(() -> page.locator("#startCard [data-open-project]").click()).setFiles(combined);
        } else page.locator("#startCard [data-recent-project]").first().click();
        page.locator("#connectionPassword").fill(credentials.get("password"));
        page.locator("#connectDatabase").click();
        assertThat(page.locator("#databaseName")).hasText("Project PG");
        runAnswer("101");
        fromFile("optionsButton");
        assertThat(page.locator("#optAutoJoin")).not().isChecked();
        page.keyboard().press("Escape");
        fromFile("openItem");
        openSample("northstar");
        assertThat(page.locator("#databaseName")).hasText("Northstar sample");
        fromFile("closeProject");
        page.waitForDownload(() -> page.locator("#keepProject").click());
        if (blocked) page.locator("#confirmDownload").click();
        else {
            page.locator("#startCard [data-clear-projects]").click();
            assertThat(page.locator("#startCard [data-recent-project]")).hasCount(0);
        }
        forgetPersonal("Project PG");
    }

    @Test
    protected void f4_saveStandaloneLibraryAndFailAnImportWithoutReplacingIt() throws Exception {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        String title = unique("Standalone");
        SavingCases.saveAs(page, title);
        fromFile("saveProject");
        page.locator("#projectName").fill("bad/name");
        page.locator("#projectName").press("Enter");
        assertThat(page.locator("#projectError")).containsText("valid");
        page.locator("#projectName").fill("Library");
        var download = page.waitForDownload(() -> page.locator("#projectName").press("Enter"));
        assertThat(page.locator("#projectTitle")).containsText("Library");
        var input = new FilePayload("Library.qstudio", "application/json", Files.readAllBytes(download.path()));
        answer("**/api/v1/projects/versions/*", 503, "{}");
        page.locator("#projectFile").setInputFiles(input);
        assertThat(page.locator("#dialogBody")).containsText("Could not open");
        page.keyboard().press("Escape");
        assertThat(page.locator("#queryName")).hasText(title);
        assertThat(card("Customers")).isVisible();
        answer("**/api/v1/projects/export", 503, "{}");
        fromFile("saveProject");
        assertThat(page.locator("#dialogBody")).containsText("Could not save");
        page.keyboard().press("Escape");
        assertThat(page.locator("#queryName")).hasText(title);
        fromFile("closeProject");
        openSample("northstar");
        assertThat(page.locator("#savedQueries")).containsText(title);
    }

    void forgetPersonal(String name) {
        page.locator("#startCard [aria-label='Forget " + name + "']").click();
        page.locator("#confirmForget").click();
        assertThat(page.locator("#startCard [aria-label='Forget " + name + "']")).hasCount(0);
    }

    @Test
    protected void f5_openExampleThroughThePickerAndRunItsDesign() {
        signIn();
        var runs = new java.util.ArrayList<String>();
        page.onRequest(request -> {
            if (request.url().contains("/editors/") && request.url().endsWith("/runs")) {
                runs.add(request.headers().get("x-query-studio-project"));
            }
        });
        var chooser = page.waitForFileChooser(() -> page.locator("#startCard [data-open-project]").click());
        hold("api/v1/projects/versions/0");
        chooser.setFiles(Path.of("..", "samples", "Northstar.qstudio").toAbsolutePath());
        waitUntilHeld();
        page.keyboard().press("Escape");
        assertThat(page.locator("#projectProgress")).isVisible();
        release();
        page.locator("#savedQueries .saved-query").getByText("Seattle customers").dblclick();
        assertThat(card("Customers")).isVisible();
        page.locator("#runQuery").click();
        assertThat(page.locator("#resultsView tbody tr")).hasCount(2);
        assertThat(page.locator("#resultsView")).containsText("Amelia Chen");
        assertThat(page.locator("#resultsView")).containsText("Mia Johnson");
        org.assertj.core.api.Assertions.assertThat(runs).hasSize(1).doesNotContainNull();
        page.waitForDownload(() -> page.keyboard().press("Control+s"));
        reload();
        assertThat(page.locator("#startCard")).isVisible();
        page.locator("#startCard [data-recent-project]").first().click();
        assertThat(page.locator("#projectTitle")).hasText("Northstar.qstudio");
        page.evaluate("() => QueryStudioDemo.run({speed: 0.03, ids: ['saving']})");
        assertThat(page.locator("#projectTitle")).hasText("Northstar.qstudio");
        assertThat(page.locator("#savedQueries .saved-query")).hasCount(1);
        fromFile("optionsButton");
        page.locator("#optAutoJoin").uncheck();
        page.locator("#saveOptions").click();
        org.assertj.core.api.Assertions.assertThat(page.evaluate(
                "() => !window.dispatchEvent(new Event('beforeunload', {cancelable:true}))")).isEqualTo(true);
        fromFile("closeProject");
        page.locator("#discardProject").click();
    }

    @Test
    protected void f6_missingOrUnavailableConnectionsDoNotReplaceAnOpenDesign() throws Exception {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        SavingCases.saveAs(page, unique("Keep me"));
        var input = page.locator("#projectFile");
        String text = Files.readString(Path.of("..", "samples", "Northstar.qstudio"));
        var good = new FilePayload("Northstar.qstudio", "application/json", text.getBytes());
        input.setInputFiles(new FilePayload("Missing.qstudio", "application/json", text.replace("northstar", "missing").getBytes()));
        assertThat(page.locator("#dialogBody")).containsText("unavailable");
        page.keyboard().press("Escape");
        answer("**/api/connections", 503, "{}");
        input.setInputFiles(good);
        assertThat(page.locator("#dialogBody")).containsText("Could not open");
        page.keyboard().press("Escape");
        answer("**/api/connections/northstar/catalog", 503, "{\"message\":\"Offline\"}");
        input.setInputFiles(good);
        assertThat(toast()).containsText("Offline");
        assertThat(card("Customers")).isVisible();
        answer("**/api/v1/projects/versions/*", 503, "{}");
        fromFile("saveProject");
        page.locator("#confirmProject").click();
        assertThat(page.locator("#dialogBody")).containsText("Could not save");
        page.keyboard().press("Escape");
        assertThat(card("Customers")).isVisible();
    }

    @Test
    protected void f7_browserStorageUnavailableStillAllowsAnActualFileDownload() {
        emptyDesign();
        fromFile("newProject");
        name("Portable");
        // Simulate a browser policy denying IndexedDB access, with normal downloads still available.
        page.evaluate("Object.defineProperty(window, 'indexedDB', {get() { throw new DOMException('Blocked'); }})");
        var download = page.waitForDownload(() -> fromFile("saveProject"));
        org.assertj.core.api.Assertions.assertThat(download.suggestedFilename()).isEqualTo("Portable.qstudio");
        assertThat(toast()).containsText("Recent projects unavailable");
        // Clearing the picker delivers no file.
        page.locator("#projectFile").setInputFiles(new Path[0]);
        assertThat(page.locator("#dialogBody")).containsText("Could not read");
        page.keyboard().press("Escape");
        assertThat(page.locator("#projectTitle")).hasText("Portable.qstudio");
        fromFile("closeProject");
        assertThat(page.locator("#dialogBody")).containsText("download");
        page.keyboard().press("Escape");
        assertThat(page.locator("#projectTitle")).hasText("Portable.qstudio");
        fromFile("closeProject");
        page.locator("#confirmDownload").click();
        assertThat(page.locator("#startCard")).isVisible();
    }

    @Test
    protected void f8_brokenFilesAndCancelledCloseKeepTheCurrentProject() {
        emptyDesign();
        fromFile("newProject");
        name("Keep");
        fromFile("openItem");
        page.locator("#projectFile").setInputFiles(new FilePayload("broken.qstudio", "application/json", "{}".getBytes()));
        assertThat(page.locator("#dialogBody")).containsText("project");
        page.keyboard().press("Escape");
        fromFile("closeProject");
        assertThat(page.locator("#dialogBody")).containsText("Keep");
        page.keyboard().press("Escape");
        assertThat(page.locator("#projectTitle")).containsText("Keep");
        fromFile("closeProject");
        page.locator("#discardProject").click();
        assertThat(page.locator("#startCard")).isVisible();
        page.locator("#startCard [data-new-project]").click();
        page.locator("#projectName").fill("Cancelled");
        page.locator("#confirmProject").click();
        assertThat(page.locator("#startProjectName")).hasText("Cancelled.qstudio");
        page.locator("#cancelProject").click();
        assertThat(page.locator("#projectStart")).isVisible();
        assertThat(page.locator("#startProjectName")).hasText("Get started");
        assertThat(page.locator("#cancelProject")).isHidden();
    }

    @Test
    protected void f9_importSqlInAProjectOpensTheFileAsAnUnsavedQuery() {
        signIn();
        var project = page.waitForFileChooser(() -> page.locator("#startCard [data-open-project]").click());
        project.setFiles(Path.of("..", "samples", "Northstar.qstudio").toAbsolutePath());
        page.locator("#savedQueries .saved-query").getByText("Seattle customers").dblclick();
        assertThat(card("Customers")).isVisible();
        var chooser = page.waitForFileChooser(() -> page.locator("#importSql").click());
        chooser.setFiles(new FilePayload("Names.sql", "application/sql", "SELECT \"name\" FROM \"Customers\"".getBytes()));
        assertThat(page.locator("#queryName")).hasText("Names");
        assertThat(cell(0, "field").locator("input")).hasValue("name");
        assertThat(page.locator("#projectTitle")).hasText("Northstar.qstudio");
        fromFile("closeProject");
        page.locator("#discardContinue").click(); // it is not saved until Save
        assertThat(page.locator("#startCard")).isVisible();
    }
}
