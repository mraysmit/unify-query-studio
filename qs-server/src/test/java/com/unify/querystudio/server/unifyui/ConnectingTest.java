package com.unify.querystudio.server.unifyui;

import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.Page;
import com.unify.querystudio.server.NorthstarConnection;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.junit.jupiter.api.Test;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/** On the Unify-styled page (yesterday's layout, 2f631a2): UI concept specification, "Connecting and the table list" (checklist C1–C6, C9–C10). */
@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class ConnectingTest extends BrowserTest {

    @Test
    void c1_theStartCardListsTheConnectionsTheUserMayUse() {
        signIn();
        assertThat(page.locator("#startCard .connection")).hasCount(1);
        assertThat(page.locator("#startCard")).containsText("Northstar sample");
        assertThat(page.locator("#startCard")).containsText(dialect());
        assertThat(page.locator("#startCard")).not().containsText("Finance");
    }

    @Test
    void c2_pickingAConnectionFillsTheSidebarAndOpensAddTables() {
        openNorthstar();
        assertThat(page.locator("#databaseName")).hasText("Northstar sample");
        assertThat(page.locator("#databaseMeta")).containsText(dialect());
        assertThat(page.locator("#catalog [data-table='Customers']")).isVisible();
        assertThat(page.locator("#tableCount")).not().hasText("0");
    }

    @Test
    void c3_theLastConnectionOpensAutomaticallyOnTheNextVisit() {
        openNorthstar();
        reload();
        assertThat(page.locator("#databaseName")).hasText("Northstar sample");
        assertThat(page.locator("#startCard")).isHidden();
    }

    @Test
    void c4_changeConnectionReturnsToTheList() {
        emptyDesign();
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Change connection")).click();
        assertThat(page.locator("#startCard")).isVisible();
    }

    @Test
    void c5_findATableFiltersTheList() {
        emptyDesign();
        page.locator("#tableSearch").fill("cust");
        assertThat(page.locator("#catalog [data-table]")).hasCount(1);
        assertThat(page.locator("#catalog [data-table='Customers']")).isVisible();
    }

    @Test
    void c6_aTableOnTheCanvasIsTickedInTheList() {
        emptyDesign();
        assertThat(page.locator("#catalog [data-table='Customers'] .plus")).hasText("+");
        addTable("Customers");
        assertThat(page.locator("#catalog [data-table='Customers'] .plus")).hasText("✓");
    }

    @Test
    void c9_aUserWithNoConnectionsIsToldToAskForAccess() {
        answer("**/api/connections", 200, "[]");
        signIn();
        assertThat(page.locator("#connectionList")).hasText("You may not use any connection yet. Ask an administrator for access.");
    }

    @Test
    void c10_aTableListThatCannotBeReadAgainIsReported_andTheListIsKept() {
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
