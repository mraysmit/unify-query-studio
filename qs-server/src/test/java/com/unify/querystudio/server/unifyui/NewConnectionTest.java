package com.unify.querystudio.server.unifyui;

import com.microsoft.playwright.options.FilePayload;
import com.unify.querystudio.server.NorthstarConnection;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.eclipse.microprofile.config.ConfigProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.nio.file.Path;
import java.sql.DriverManager;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class NewConnectionTest extends BrowserTest {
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
    void c20_browseForAnUnconfiguredSqliteFileAndRunAQuery(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("Books.db");
        try (var db = DriverManager.getConnection("jdbc:sqlite:" + file); var sql = db.createStatement()) {
            sql.execute("CREATE TABLE Books (title TEXT, cover BLOB)");
            sql.execute("INSERT INTO Books VALUES ('A new database', zeroblob(340000))");
        }
        signIn();
        addConnection("#startCard");
        page.locator("#connectionFile").setInputFiles(file);
        assertThat(page.locator("#connectionName")).hasValue("Books");
        page.locator("#connectDatabase").click();
        assertThat(page.locator("#databaseName")).hasText("Books");
        assertThat(page.locator("#catalog [data-table=Books]")).isVisible();
        page.keyboard().press("Escape");
        addTable("Books");
        addField("Books", "title");
        page.locator("#runQuery").click();
        assertThat(page.locator("#resultsView")).containsText("A new database");
        SavingTest.saveAs(page, unique("Book titles"));
        reload();
        assertThat(page.locator("#databaseName")).hasText("Books");
        assertThat(page.locator("#savedQueries")).containsText("Book titles");
        forget("Books");
        org.assertj.core.api.Assertions.assertThat(java.nio.file.Files.exists(file)).isTrue();
    }

    @Test
    void c21_connectToPostgresqlFromFileWithoutLosingThePreviousDesign() {
        emptyDesign();
        addTable("Customers");
        fromFile("openItem");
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
        assertThat(page.locator("#dialogTitle")).hasText("Unsaved changes");
        assertThat(page.locator("#connectionPassword")).hasValue("");
        page.locator("#dialogFoot [data-close]").click();
        assertThat(card("Customers")).isVisible();
        page.locator("#databaseName").click();
        page.locator("#openDatabases .connection", new com.microsoft.playwright.Page.LocatorOptions().setHasText("Personal PG")).click();
        page.locator("#discardContinue").click();
        assertThat(page.locator("#databaseName")).hasText("Personal PG");
        assertThat(page.locator("#catalog [data-schema=public]").first()).isVisible();
        page.keyboard().press("Escape");
        page.locator("#catalog [data-table=Orders]").dblclick();
        assertThat(page.locator("#tableRows tbody tr")).hasCount(20);
        forget("Personal PG");
    }

    @Test
    void c22_invalidFileAndConnectionErrorsStayInTheFormAndCancelKeepsTheWorkspace() {
        emptyDesign();
        addTable("Orders");
        page.locator("#databaseName").click();
        addConnection("#openPage");
        page.setViewportSize(320, 640);
        org.assertj.core.api.Assertions.assertThat(page.locator("#newConnection").evaluate("e => e.scrollWidth <= e.clientWidth")).isEqualTo(true);
        page.locator("#connectionFile").setInputFiles(new FilePayload("broken.db", "application/octet-stream", new byte[108]));
        page.locator("#connectDatabase").click();
        assertThat(page.locator("#connectionError")).containsText("SQLite");
        page.locator("#connectionType").selectOption("postgresql");
        page.locator("#connectionHost").fill("not-approved.invalid");
        page.locator("#connectionUser").fill("reader");
        page.locator("#connectionDatabase").fill("catalog");
        page.locator("#connectionPassword").fill("private-value");
        page.locator("#connectDatabase").click();
        assertThat(page.locator("#connectionError")).containsText("server");
        assertThat(page.locator("#connectionPassword")).hasValue("");
        page.locator("#cancelConnection").click();
        assertThat(page.locator("#openPage [data-new-connection]")).isFocused();
        page.keyboard().press("Escape");
        assertThat(card("Orders")).isVisible();
    }
}
