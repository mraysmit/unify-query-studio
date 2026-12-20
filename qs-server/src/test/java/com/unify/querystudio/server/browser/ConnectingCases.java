package com.unify.querystudio.server.browser;

import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.Page;
import org.junit.jupiter.api.Test;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/** UI concept specification, "Connecting and the table list" (checklist C1–C6, C9–C10; C11–C12 in ChoosingADatabaseTest). */
public abstract class ConnectingCases extends BrowserTest {

    @Test
    protected void c1_openDatabaseOffersAuthorisedSamplesWithoutStartPageShortcuts() {
        signIn();
        org.assertj.core.api.Assertions.assertThat(page.evaluate("location.pathname")).isEqualTo(designerPath());
        for (String module : java.util.List.of("bootstrap", "application/workspace", "ui/workbench")) {
            org.assertj.core.api.Assertions.assertThat(page.evaluate("""
                    path => performance.getEntriesByType('resource')
                        .filter(entry => new URL(entry.name).pathname === path).length
                    """, "/js/" + module + ".js")).as("%s loads once per document", module).isEqualTo(1);
        }
        org.assertj.core.api.Assertions.assertThat(page.evaluate("""
                () => performance.getEntriesByType('resource')
                    .some(entry => new URL(entry.name).pathname === '/js/legacy-controller.js')
                """)).as("retired controller is absent").isEqualTo(false);
        page.evaluate("""
                async () => {
                    const {boot} = await import('/js/bootstrap.js');
                    const mounted = boot();
                    await mounted.ready;
                    mounted.dispose();
                    await boot().ready;
                }
                """);
        assertThat(page.locator("#startCard .connection, #startCard [data-open-demo]")).hasCount(0);
        assertThat(page.locator("#startCard")).not().containsText("Northstar");
        assertThat(page.locator("#startCard [data-new-connection]")).hasText("Open database");
        page.locator("#startCard [data-new-connection]").click();
        assertThat(page.locator("#connectionType optgroup option")).hasCount(1);
        assertThat(page.locator("#connectionType option[value=northstar]")).containsText("Northstar sample");
        assertThat(page.locator("#connectionType")).not().containsText("Finance");
        page.locator("#connectionType").selectOption("northstar");
        assertThat(page.locator("#connectionFile")).isDisabled();
        assertThat(page.locator("#connectionName")).isHidden();
        page.locator("#cancelConnection").click();
        assertThat(page.locator("#startCard")).isVisible();
    }

    @Test
    protected void c1_sampleAccessDoesNotRequirePermissionToUpload() {
        answer("**/api/personal", 200, "{\"enabled\":false}");
        signIn();
        page.locator("#startCard [data-new-connection]").click();
        assertThat(page.locator("#connectionType option")).hasCount(1);
        assertThat(page.locator("#connectionType")).hasValue("northstar");
        page.locator("#connectDatabase").click();
        assertThat(page.locator("#catalog [data-table=Customers]")).isVisible();
    }

    @Test
    protected void c1_openingTheCurrentSampleAgainKeepsTheDesign() {
        emptyDesign();
        addTable("Customers");
        fromFile("openItem");
        page.locator("#openPage [data-new-connection]").click();
        page.locator("#connectionType").selectOption("northstar");
        page.locator("#connectDatabase").click();
        assertThat(page.locator("#dialog")).isHidden();
        assertThat(page.locator("#backstage")).isHidden();
        assertThat(card("Customers")).isVisible();
    }

    @Test
    protected void c2_pickingAConnectionFillsTheSidebarAndOpensAddTables() {
        openNorthstar();
        assertThat(page.locator("#databaseName")).hasText("Northstar sample");
        assertThat(page.locator("#dialectLabel")).hasText(dialect());
        assertThat(page.locator("#catalog [data-table='Customers']")).isVisible();
    }

    @Test
    protected void c3_theLastConnectionOpensAutomaticallyOnTheNextVisit() {
        openNorthstar();
        reload();
        assertThat(page.locator("#databaseName")).hasText("Northstar sample");
        assertThat(page.locator("#startCard")).isHidden();
    }

    @Test
    protected void c4_changeConnectionReturnsToTheList() {
        emptyDesign();
        fromFile("changeConnection"); // File's Close, as Access closes a database
        assertThat(page.locator("#startCard")).isVisible();
        assertThat(page.locator("#startCard [data-connection=northstar]")).hasCount(0);
    }

    @Test
    protected void c5_findATableFiltersTheList() {
        emptyDesign();
        page.locator("#tableSearch").fill("cust");
        assertThat(page.locator("#catalog [data-table]")).hasCount(1);
        assertThat(page.locator("#catalog [data-table='Customers']")).isVisible();
    }

    @Test
    protected void c9_aUserWithNoConnectionsIsToldToAskForAccess() {
        answer("**/api/connections", 200, "[]");
        answer("**/api/personal", 200, "{\"enabled\":false}");
        signIn();
        assertThat(page.locator("#connectionList")).hasText("You may not use any connection yet. Ask an administrator for access.");
        assertThat(page.locator("#startCard [data-new-connection]")).isHidden();
    }

    @Test
    protected void c10_aTableListThatCannotBeReadAgainIsReported_andTheListIsKept() {
        emptyDesign();
        cut("**/catalog");
        page.locator("#refreshCatalog").click();
        assertThat(toast()).hasText("The server could not be reached, or your session has ended. Reload the page to sign in again.");
        assertThat(page.locator("#catalog [data-table='Customers']")).isVisible();
        // The message goes at the next key or click (K11).
        page.keyboard().press("Shift");
        assertThat(toast()).not().hasClass(java.util.regex.Pattern.compile("visible"));
        answer("**/catalog", 500, "{\"message\":\"The database is down.\"}");
        page.locator("#refreshCatalog").click();
        assertThat(toast()).hasText("The database is down.");
        assertThat(page.locator("#catalog [data-table='Customers']")).isVisible();
        page.locator("#refreshCatalog").click();
        assertThat(toast()).hasText("Catalog read again.");
    }
}
