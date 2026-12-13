package com.unify.querystudio.server.unifyui;

import com.unify.querystudio.server.NorthstarConnection;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.junit.jupiter.api.Test;

import java.net.URL;
import java.util.regex.Pattern;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/**
 * The alternative page, /unify.html: Query Studio's layout as it was before it took Access's (commit 2f631a2), in the
 * Unify project's styling (its ui-mockup): the navy rail, the blue accent, the soft page, Inter, and its brand.
 */
@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class UnifyStyleTest extends BrowserTest {

    @TestHTTPResource("/")
    URL accessPage;

    @Test
    void theUnifyPageIsTheEarlierLayoutInUnifysStyle_andTheAccessPageStaysAsItIs() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        // The earlier layout: a sidebar, the top bar, the toolbar, and the output panel's SQL and Results tabs.
        assertThat(page.locator("aside.sidebar")).isVisible();
        assertThat(page.locator("header.topbar #runQuery")).isVisible();
        assertThat(page.locator("#outputPanel #sqlTab")).isVisible();
        assertThat(page.locator("#outputPanel #resultsTab")).isVisible();
        // Unify's styling.
        assertThat(page.locator("aside.sidebar")).hasCSS("background-color", "rgb(17, 34, 59)"); // --nav #11223b
        assertThat(page.locator("body")).hasCSS("background-color", "rgb(244, 247, 251)"); // --soft #f4f7fb
        assertThat(page.locator("#runQuery")).hasCSS("background-color", "rgb(44, 96, 206)"); // --blue #2c60ce
        assertThat(page.locator("#sqlTab")).hasCSS("border-bottom-color", "rgb(44, 96, 206)"); // the chosen tab, underlined in blue
        assertThat(page.locator("body")).hasCSS("font-family", Pattern.compile("^Inter"));
        assertThat(page.locator("#sqlCode")).hasCSS("font-family", Pattern.compile("^\"Cascadia Code\""));
        assertThat(page.locator(".sidebar .brand")).containsText("unify");
        assertThat(page.locator(".sidebar .brand")).containsText("Query Studio");
        assertThat(page).hasTitle("Query Studio · Unify");
        // The Access page is untouched.
        page.navigate(accessPage.toString());
        assertThat(page.locator("#ribbon")).isVisible();
    }
}
