package com.unify.querystudio.server.ui;

import com.microsoft.playwright.Locator;
import com.unify.querystudio.server.NorthstarConnection;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.junit.jupiter.api.Test;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/** UI concept specification, "Keyboard and accessibility" (checklist K1). */
@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class KeyboardTest extends BrowserTest {

    @Test
    void k1_f6MovesBetweenTheCanvasTheGridAndTheOutputPanel() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        Locator header = card("Customers").locator(".table-head");
        page.locator("#tableSearch").focus();
        page.keyboard().press("F6");
        assertThat(header).isFocused();
        page.keyboard().press("F6");
        assertThat(cell(0, "field").locator("input")).isFocused();
        page.keyboard().press("F6");
        assertThat(page.locator("#sqlTab")).isFocused();
        page.keyboard().press("F6");
        assertThat(header).isFocused();
        page.keyboard().press("Shift+F6");
        assertThat(page.locator("#sqlTab")).isFocused();
    }

    @Test
    void k1_f6ReturnsToWhereTheFocusWasInAPane() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        Locator criteria = cell(0, "c0").locator("input");
        criteria.focus();
        page.keyboard().press("F6");
        assertThat(page.locator("#sqlTab")).isFocused();
        page.keyboard().press("F6");
        assertThat(card("Customers").locator(".table-head")).isFocused();
        page.keyboard().press("F6");
        assertThat(criteria).isFocused();
    }
}
