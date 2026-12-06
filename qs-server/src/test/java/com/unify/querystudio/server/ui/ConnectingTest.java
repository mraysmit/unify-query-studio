package com.unify.querystudio.server.ui;

import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.Page;
import com.unify.querystudio.server.NorthstarConnection;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.junit.jupiter.api.Test;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/** UI concept specification, "Connecting and the table list" (checklist C1–C6). */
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
        page.reload();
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
}
