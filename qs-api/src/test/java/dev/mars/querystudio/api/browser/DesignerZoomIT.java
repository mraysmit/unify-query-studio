package dev.mars.querystudio.api.browser;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.options.ForcedColors;
import dev.mars.querystudio.api.NorthstarConnection;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.assertj.core.api.Assertions.assertThat;

/** Opt-in qualification. Change Chromium's tab zoom inside a disposable profile, preserving the display settings. */
@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class DesignerZoomIT extends ZoomBrowserTest {
    private String path;

    @Override String designerPath() { return path; }

    @ParameterizedTest
    @ValueSource(strings = {"/", "/index.html", "/unify.html"})
    void keyboardFocusReachesThePanesBelowTheRibbon(String entry) throws IOException {
        path = entry;
        emptyDesign();
        addTable("Customers");
        addField("Customers", "city");
        assertThat(sql()).containsText("city");
        Path out = Files.createDirectories(Path.of("../test-reports/qualification", entry.equals("/") ? "access" : entry.substring(1)));
        for (int percent : List.of(100, 125, 200)) {
            zoom(percent, 1280);
            assertThat(page.evaluate("document.documentElement.scrollWidth <= innerWidth")).isEqualTo(true);
            page.locator("#tableSearch").focus();
            page.keyboard().press("F6");
            checkFocus(card("Customers").locator(".table-head"));
            page.keyboard().press("F6");
            checkFocus(cell(0, "field").locator("input"));
            page.screenshot(new Page.ScreenshotOptions().setPath(out.resolve(percent + "-grid.png")));
            page.keyboard().press("Control+s");
            assertThat(page.locator("#saveName")).isFocused();
            page.keyboard().press("Escape");
            assertThat(page.locator("#dialog")).isHidden();
            checkFocus(cell(0, "field").locator("input"));
            String facts = page.evaluate("""
                    () => JSON.stringify({browser:navigator.userAgent, scale:devicePixelRatio, width:innerWidth,
                      height:innerHeight, scrollWidth:document.documentElement.scrollWidth,
                      focus:document.activeElement.getAttribute('aria-label')})
                    """).toString();
            Files.writeString(out.resolve(percent + "-focus.json"), facts);
            System.out.println("Keyboard " + entry + " " + percent + "% " + facts);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/", "/unify.html"})
    void joinMenuAndGridWithForcedColorsAndExtraTextSpacing(String entry) throws IOException {
        path = entry;
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        addField("Customers", "city");
        assertThat(sql()).containsText("city");
        Path out = Files.createDirectories(Path.of("../test-reports/qualification",
                entry.equals("/") ? "access" : entry.substring(1)));
        page.emulateMedia(new Page.EmulateMediaOptions().setForcedColors(ForcedColors.ACTIVE));
        assertThat(page.evaluate("matchMedia('(forced-colors: active)').matches")).isEqualTo(true);
        Locator join = page.locator("#connections .join-label").first();
        join.focus();
        checkFocus(join);
        page.screenshot(new Page.ScreenshotOptions().setPath(out.resolve("contrast.png")));
        page.keyboard().press("Shift+F10");
        assertThat(page.getByRole(AriaRole.MENUITEM, new Page.GetByRoleOptions().setName("Join Properties"))).isFocused();
        page.keyboard().press("Escape");
        checkFocus(join);
        page.emulateMedia(new Page.EmulateMediaOptions().setForcedColors(ForcedColors.NONE));
        page.addStyleTag(new Page.AddStyleTagOptions().setContent("""
                * { line-height: 1.5 !important; letter-spacing: .12em !important; word-spacing: .16em !important; }
                p { margin-bottom: 2em !important; }
                """));
        page.keyboard().press("F6");
        checkFocus(cell(0, "field").locator("input"));
        assertThat(page.evaluate("document.documentElement.scrollWidth <= innerWidth")).isEqualTo(true);
        page.screenshot(new Page.ScreenshotOptions().setPath(out.resolve("spacing.png")));
    }

    private void checkFocus(Locator target) {
        assertThat(target).isFocused();
        assertThat(target).isInViewport();
    }
}
