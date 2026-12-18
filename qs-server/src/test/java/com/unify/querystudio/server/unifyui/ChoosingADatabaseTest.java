package com.unify.querystudio.server.unifyui;

import com.microsoft.playwright.Locator;
import com.unify.querystudio.server.NorthstarConnection;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/**
 * UI concept specification, "Choosing a connection" (C11–C12): File › Open lists the databases as Access's does, and
 * the title bar's database name opens that list. On a server with a second database the user may use.
 */
@QuarkusTest
@TestProfile(ChoosingADatabaseTest.TwoDatabases.class)
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class ChoosingADatabaseTest extends BrowserTest {

    public static class TwoDatabases implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of(
                    "qs.connections.copy.name", "Northstar copy",
                    "qs.connections.copy.dialect", "sqlite",
                    "qs.connections.copy.jdbc-url", "${qs.connections.northstar.jdbc-url}",
                    "qs.connections.copy.use-roles", "user",
                    "qs.connections.copy.run-roles", "user");
        }
    }

    Locator databases() {
        return page.locator("#openPage .connection");
    }

    Locator database(String name) {
        return databases().filter(new Locator.FilterOptions().setHasText(name));
    }

    @Test
    void c11_fileOpenListsTheDatabases_andChoosingAnotherOpensIt_askingFirstOverUnsavedChanges() {
        emptyDesign();
        fromFile("openItem");
        assertThat(page.locator("#openPage h2")).hasText(new String[]{"Databases", "Queries"});
        assertThat(databases()).hasCount(2);
        assertThat(database("Northstar sample")).hasAttribute("aria-current", "true"); // the one open
        assertThat(database("Northstar sample")).containsText("open now");
        assertThat(database("Northstar copy")).not().hasAttribute("aria-current", "true");
        assertThat(database("Northstar copy")).not().containsText("open now");
        // The open one: nothing changes.
        database("Northstar sample").click();
        assertThat(page.locator("#backstage")).isHidden();
        assertThat(page.locator("#addTables")).isHidden();
        // Over unsaved changes it asks first; Cancel keeps the query and the database.
        addTable("Customers");
        fromFile("openItem");
        database("Northstar copy").click();
        assertThat(page.locator("#dialogTitle")).hasText("Unsaved changes");
        page.locator("#dialogFoot [data-close]").click();
        assertThat(page.locator("#databaseName")).hasText("Northstar sample");
        assertThat(card("Customers")).isVisible();
        // Discarded, the other database opens as the start screen opens one, and is the one opened next visit.
        fromFile("openItem");
        database("Northstar copy").click();
        page.locator("#discardContinue").click();
        assertThat(page.locator("#databaseName")).hasText("Northstar copy");
        assertThat(page.locator("#addTables")).isVisible();
        assertThat(page.locator("#cards .table-card")).hasCount(0);
        assertThat(page.locator("#catalog [data-table='Customers']")).isVisible();
        reload();
        assertThat(page.locator("#databaseName")).hasText("Northstar copy");
    }

    @Test
    void c12_theTitleBarsDatabaseNameOpensTheList() {
        emptyDesign();
        Locator name = page.locator(".title-bar #databaseName");
        assertThat(name).hasAttribute("title", "Choose a database (File › Open)");
        name.click();
        assertThat(page.locator("#backstage")).isVisible();
        assertThat(page.locator("#openItem")).hasAttribute("aria-current", "page");
        assertThat(page.locator("#openItem")).isFocused();
        assertThat(databases()).hasCount(2);
        page.keyboard().press("Escape");
        assertThat(page.locator("#backstage")).isHidden();
    }
}
