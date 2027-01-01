package dev.mars.querystudio.api.browser;

import com.microsoft.playwright.BrowserType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Real tab zoom in an isolated Chromium profile for the opt-in qualification suites. */
abstract class ZoomBrowserTest extends BrowserTest {
    @TempDir Path temporary;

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

    void zoom(int percent, int width) {
        double factor = percent / 100d;
        page.evaluate("factor => document.dispatchEvent(new CustomEvent('testZoom', {detail:factor}))", factor);
        page.waitForFunction("factor => Math.abs(Number(document.documentElement.dataset.zoom)-factor)<0.01", factor);
        page.waitForFunction("""
                ([factor, width]) => Math.abs(devicePixelRatio-factor)<0.01 && Math.abs(innerWidth*factor-width)<2
                """, List.of(factor, width));
    }
}
