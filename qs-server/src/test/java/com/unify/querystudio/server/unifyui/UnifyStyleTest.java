package com.unify.querystudio.server.unifyui;

import com.microsoft.playwright.Locator;
import com.unify.querystudio.server.NorthstarConnection;
import com.unify.querystudio.server.browser.BrowserTest;
import com.unify.querystudio.server.browser.DesignerPage;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.junit.jupiter.api.Test;

import java.net.URL;
import java.util.List;
import java.util.regex.Pattern;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/**
 * The alternative page, /unify.html: the Access page's layout, point for point (checklist U10; the rest of this
 * package is the Access page's checklist, run against it), in the Unify project's styling (its ui-mockup): the navy
 * rail, the blue accent, the soft page, Inter and Cascadia Code, its brand, and its folding groups' chevron.
 */
@QuarkusTest
@DesignerPage("/unify.html")
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class UnifyStyleTest extends BrowserTest {

    @TestHTTPResource("/")
    URL accessPage;

    /** The Unify mark's two strokes, as Unify's ui-mockup draws them (index.html, its brand-mark). */
    static final String UNIFY_U = "M3 5v13c0 7 5 11 12 11s12-4 12-11V5";
    static final String UNIFY_INNER = "M10 2v15c0 3 2 5 5 5s5-2 5-5V2";

    /** The mark is the Unify mockup's: the U in the mark's colour, five wide, and the inner stroke in white, three wide. */
    static void assertUnifyMark(String svg) {
        org.assertj.core.api.Assertions.assertThat(svg.replace("'", "\""))
                .contains("<path d=\"" + UNIFY_U + "\" stroke=\"currentColor\" stroke-width=\"5\"")
                .contains("<path d=\"" + UNIFY_INNER + "\" stroke=\"#fff\" stroke-width=\"3\"");
    }

    static final Pattern FOLDED = Pattern.compile("matrix\\([^,]+, -1, 1,"); // rotate(-90deg)

    @Test
    void u10_theUnifyPageIsTheAccessLayoutInUnifysStyle_andTheAccessPageStaysAsItIs() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        // The Access page's layout: the title bar, the ribbon, the Navigation Pane, the query window and the status bar.
        assertThat(page.locator("header.title-bar")).isVisible();
        assertThat(page.locator("#ribbon")).isVisible();
        assertThat(page.locator("aside.nav-pane")).isVisible();
        assertThat(page.locator("#queryWindow #queryTab")).isVisible();
        assertThat(page.locator("footer.statusbar [aria-label='SQL View']")).isVisible();
        // Unify's styling: its rail for the title bar and the Navigation Pane, the soft page, the blue accent.
        assertThat(page.locator("header.title-bar")).hasCSS("background-color", "rgb(17, 34, 59)"); // --rail #11223b
        assertThat(page.locator("aside.nav-pane")).hasCSS("background-color", "rgb(17, 34, 59)");
        assertThat(page.locator("body")).hasCSS("background-color", "rgb(244, 247, 251)"); // #f4f7fb
        assertThat(page.locator("#runQuery")).hasCSS("background-color", "rgb(44, 96, 206)"); // --accent #2c60ce
        assertThat(page.locator("#designTab")).hasCSS("border-bottom-color", "rgb(44, 96, 206)"); // the chosen tab, underlined in blue
        assertThat(page.locator("body")).hasCSS("font-family", Pattern.compile("^Inter"));
        view("SQL View");
        assertThat(page.locator("#sqlCode")).hasCSS("font-family", Pattern.compile("^\"Cascadia Code\", \"?SFMono-Regular\"?, Consolas, monospace$")); // the stack once; quotes as the browser writes them
        view("Design View");
        // The Unify project's logo (its ui-mockup's brand): its mark, the U in teal with a white stroke, and "unify", at the
        // title bar's left as at the top left of Unify's own; Query Studio's name is the title's.
        Locator logo = page.locator("header.title-bar > .brand:first-child");
        assertThat(logo).hasText("unify");
        assertThat(logo.locator(".brand-mark svg")).hasAttribute("viewBox", "0 0 30 32");
        assertUnifyMark(logo.locator(".brand-mark svg").innerHTML());
        assertThat(logo.locator(".brand-mark")).hasCSS("color", "rgb(113, 217, 201)"); // #71d9c9
        assertThat(logo.locator(".brand-mark")).hasCSS("background-color", "rgba(0, 0, 0, 0)"); // the mark alone, on no tile
        assertThat(logo).hasCSS("color", "rgb(255, 255, 255)");
        assertThat(logo).hasCSS("font-weight", "650");
        assertThat(page.locator("header.title-bar .title-text")).containsText("Query Studio");
        // The start screen shows the same logo, in its own colours on Unify's navy.
        Locator start = page.locator("#startCard .brand-logo");
        assertUnifyMark(start.locator("svg").innerHTML());
        assertThat(start).hasCSS("background-color", "rgb(17, 34, 59)");
        assertThat(start.locator(".brand-mark")).hasCSS("color", "rgb(113, 217, 201)");
        assertThat(start.locator(".brand-mark")).hasCSS("background-color", "rgba(0, 0, 0, 0)");
        // The tab's icon is the Unify mark.
        String icon = page.locator("link[rel=icon]").getAttribute("href");
        org.assertj.core.api.Assertions.assertThat(icon.replace("%23", "#").replace("%3C", "<").replace("%3E", ">"))
                .startsWith("data:image/svg+xml,").contains(UNIFY_U).contains(UNIFY_INNER).contains("#71d9c9").contains("#11223b");
        assertThat(page).hasTitle("Query Studio · Unify");
        // The Navigation Pane's groups fold with the Unify mockup's chevron: down when open, right when folded.
        Locator tables = page.locator(".pane-group-head[aria-controls='tablesGroup']");
        assertThat(tables.locator(".chevron")).hasCSS("transform", "none");
        tables.click();
        assertThat(tables.locator(".chevron")).hasCSS("transform", FOLDED);
        // No violet is left: every colour in the page's styles is Unify's, the blues and greys of its palette.
        @SuppressWarnings("unchecked")
        List<String> violets = (List<String>) page.evaluate("""
                () => {
                  const css = [...document.styleSheets].flatMap(s => [...s.cssRules]).map(r => r.cssText).join('\\n');
                  const hue = ([r, g, b]) => {
                    const max = Math.max(r, g, b), min = Math.min(r, g, b), d = max - min;
                    if (!d) return {h: 0, s: 0};
                    const h = max === r ? ((g - b) / d) % 6 : max === g ? (b - r) / d + 2 : (r - g) / d + 4;
                    return {h: (h * 60 + 360) % 360, s: d / 255};
                  };
                  return [...new Set(css.match(/rgba?\\([^)]*\\)/g) || [])].filter(c => {
                    const {h, s} = hue(c.match(/[\\d.]+/g).slice(0, 3).map(Number));
                    return s > 0.08 && h >= 235 && h <= 300;
                  });
                }""");
        org.assertj.core.api.Assertions.assertThat(violets).as("violet colours on the Unify page").isEmpty();
        // The Access page is untouched: its own white Navigation Pane, and no Unify brand.
        captureCoverage();
        page.navigate(accessPage.toString());
        assertThat(page.locator("aside.nav-pane")).hasCSS("background-color", "rgb(255, 255, 255)");
        assertThat(page.locator("header.title-bar .brand")).hasCount(0);
    }
}
