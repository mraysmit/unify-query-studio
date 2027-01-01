package dev.mars.querystudio.api.browser;

import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import dev.mars.querystudio.api.NorthstarConnection;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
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
class DesignerZoomIT extends BrowserTest {
    @TempDir Path temporary;
    private String path;

    @Override String designerPath() { return path; }

    @Override @BeforeEach
    protected void open() {
        Path extension = temporary.resolve("zoom");
        try {
            Files.createDirectories(extension);
            Files.writeString(extension.resolve("manifest.json"), """
                    {"manifest_version":3,"name":"Query Studio zoom test","version":"1",
                     "background":{"service_worker":"zoom.js"},
                     "content_scripts":[{"matches":["http://localhost/*","http://127.0.0.1/*"],"js":["test.js"]}]}
                    """);
            Files.writeString(extension.resolve("zoom.js"), """
                    chrome.runtime.onMessage.addListener((factor, sender, reply) => {
                      chrome.tabs.setZoom(sender.tab.id, factor).then(() => chrome.tabs.getZoom(sender.tab.id)).then(reply);
                      return true;
                    });
                    """);
            Files.writeString(extension.resolve("test.js"), """
                    document.addEventListener('testZoom', async e => {
                      const actual = await chrome.runtime.sendMessage(e.detail);
                      document.documentElement.dataset.zoom = String(actual);
                    });
                    """);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        context = playwright.chromium().launchPersistentContext(temporary.resolve("profile"),
                new BrowserType.LaunchPersistentContextOptions().setChannel("chromium").setHeadless(true)
                        .setViewportSize(1280, 720).setArgs(List.of("--disable-extensions-except=" + extension,
                                "--load-extension=" + extension)));
        context.setDefaultTimeout(10_000);
        page = context.pages().getFirst();
        page.onPageError(pageErrors::add);
    }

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
            double factor = percent / 100d;
            page.evaluate("factor => document.dispatchEvent(new CustomEvent('testZoom', {detail:factor}))", factor);
            page.waitForFunction("factor => Math.abs(Number(document.documentElement.dataset.zoom)-factor)<0.01", factor);
            page.waitForFunction("factor => Math.abs(devicePixelRatio-factor)<0.01 && Math.abs(innerWidth*factor-1280)<2", factor);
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

    private void checkFocus(Locator target) {
        assertThat(target).isFocused();
        assertThat(target).isInViewport();
    }
}
