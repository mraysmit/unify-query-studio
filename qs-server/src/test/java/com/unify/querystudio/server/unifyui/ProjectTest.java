package com.unify.querystudio.server.unifyui;

import com.microsoft.playwright.options.FilePayload;
import com.unify.querystudio.server.NorthstarConnection;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class ProjectTest extends BrowserTest {
    void name(String name) {
        page.locator("#projectName").fill(name);
        page.locator("#confirmProject").click();
        assertThat(page.locator("#projectTitle")).containsText(name);
    }

    @Test
    void fileCommandsKeepVersionsAndCopiesIndependent() throws Exception {
        emptyDesign();
        fromFile("newProject");
        name("Sales");
        assertThat(page.locator("#savedQueries .saved-query")).hasCount(0);
        fromFile("newQuery");
        page.locator("#startSql").click();
        page.locator("#sqlEditor").fill("SELECT 42 AS answer");
        SavingTest.saveAs(page, "Answer");
        page.locator("#sqlEditor").fill("SELECT 73 AS answer");
        var original = page.waitForDownload(() -> fromFile("saveProject"));
        org.assertj.core.api.Assertions.assertThat(original.suggestedFilename()).isEqualTo("Sales.qstudio");
        String contents = Files.readString(original.path());
        org.assertj.core.api.Assertions.assertThat(contents)
                .contains("northstar", "Answer", "42", "73", "layout", "settings").doesNotContain("password", "jdbc:");
        fromFile("saveProjectAs");
        page.locator("#projectName").fill("Forecast");
        page.waitForDownload(() -> page.locator("#confirmProject").click());
        assertThat(page.locator("#projectTitle")).containsText("Forecast");
        page.locator("#sqlEditor").fill("SELECT 95 AS answer");
        page.waitForDownload(() -> fromFile("saveProject"));
        fromFile("closeProject");
        reload();
        page.locator("#startCard [data-recent-project]").first().click();
        assertThat(page.locator("#projectTitle")).containsText("Forecast");
        runAnswer("95");
        fromFile("openItem");
        page.locator("#projectFile").setInputFiles(new FilePayload("Sales.qstudio", "application/json", contents.getBytes()));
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
    void reattachSqliteAfterForgetAndReopenADependentDesign(@TempDir Path dir) throws Exception {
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
        SavingTest.saveAs(page, "Titles");
        newDesignFromFile();
        page.keyboard().press("Escape");
        addSavedQuery("Titles");
        addField("Titles", "title");
        SavingTest.saveAs(page, "Report");
        var download = page.waitForDownload(() -> fromFile("saveProject"));
        fromFile("closeProject");
        page.locator("#startCard [aria-label='Forget Shop']").click();
        page.locator("#confirmForget").click();
        assertThat(page.locator("#connectionList")).not().containsText("Shop");
        page.locator("#projectFile").setInputFiles(new FilePayload("Inventory.qstudio", "application/json", Files.readAllBytes(download.path())));
        assertThat(page.locator("#newConnection")).isVisible();
        page.locator("#connectionFile").setInputFiles(db);
        page.locator("#connectDatabase").click();
        page.locator("#savedQueries .saved-query").getByText("Report").dblclick();
        assertThat(card("Titles")).isVisible();
        page.locator("#runQuery").click();
        assertThat(page.locator("#resultsView")).containsText("A new database");
    }

    @Test
    void addPostgresToASqliteProjectThenRestoreSettingsAndReconnectWithoutAPassword() throws Exception {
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
        var downloaded = page.waitForDownload(() -> fromFile("saveProject"));
        var text = Files.readString(downloaded.path());
        org.assertj.core.api.Assertions.assertThat(text).contains("northstar", "Project PG", db.getHost(), "username")
                .doesNotContain("\"password\"", "jdbc:");
        fromFile("closeProject");
        page.locator("#startCard [aria-label='Forget Project PG']").click();
        page.locator("#confirmForget").click();
        assertThat(page.locator("#connectionList")).not().containsText("Project PG");
        var open = page.waitForFileChooser(() -> page.locator("#startCard [data-open-project]").click());
        open.setFiles(new FilePayload("Combined.qstudio", "application/json", text.getBytes()));
        assertThat(page.locator("#connectionPassword")).hasValue("");
        assertThat(page.locator("#connectionUser")).hasValue(credentials.get("user"));
        assertThat(page.locator("#connectionHost")).hasValue(db.getHost());
        page.locator("#cancelConnection").click();
        page.locator("#startCard [data-recent-project]").first().click();
        page.locator("#connectionPassword").fill(credentials.get("password"));
        page.locator("#connectDatabase").click();
        assertThat(page.locator("#databaseName")).hasText("Project PG");
        fromFile("optionsButton");
        assertThat(page.locator("#optAutoJoin")).not().isChecked();
        page.keyboard().press("Escape");
        fromFile("openItem");
        openSample("northstar");
        assertThat(page.locator("#databaseName")).hasText("Northstar sample");
        fromFile("closeProject");
        page.waitForDownload(() -> page.locator("#keepProject").click());
        page.locator("#startCard [data-clear-projects]").click();
        assertThat(page.locator("#startCard [data-recent-project]")).hasCount(0);
    }

    @Test
    void saveStandaloneLibraryAndFailAnImportWithoutReplacingIt() throws Exception {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        String title = unique("Standalone");
        SavingTest.saveAs(page, title);
        fromFile("saveProject");
        page.locator("#projectName").fill("bad/name");
        page.locator("#projectName").press("Enter");
        assertThat(page.locator("#projectError")).containsText("valid");
        page.locator("#projectName").fill("Library");
        var download = page.waitForDownload(() -> page.locator("#projectName").press("Enter"));
        assertThat(page.locator("#projectTitle")).containsText("Library");
        var input = new FilePayload("Library.qstudio", "application/json", Files.readAllBytes(download.path()));
        answer("**/api/queries/restore", 503, "{}");
        page.locator("#projectFile").setInputFiles(input);
        assertThat(page.locator("#dialogBody")).containsText("Could not open");
        page.keyboard().press("Escape");
        assertThat(page.locator("#queryName")).hasText(title);
        assertThat(card("Customers")).isVisible();
        answer("**/api/queries", 503, "{}");
        fromFile("saveProject");
        assertThat(page.locator("#dialogBody")).containsText("Could not save");
        page.keyboard().press("Escape");
        assertThat(page.locator("#queryName")).hasText(title);
        fromFile("closeProject");
        openSample("northstar");
        assertThat(page.locator("#savedQueries")).containsText(title);
    }

    @Test
    void brokenFilesAndCancelledCloseKeepTheCurrentProject() {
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
    }
}
