package com.unify.querystudio.server.browser;

import com.unify.querystudio.server.NorthstarConnection;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Requirement N5 as the user sees it: from leaving a grid cell to the new SQL on the page (A11). The server stores the
 * edit and compiles it in between. The page's own clock times it, so the test's control of the browser is not counted.
 */
@QuarkusTest
@DesignerPage("/unify.html")
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class EditSpeedTest extends BrowserTest {
    private static final int WARM_UP = 10;
    private static final int MEASURED = 21;

    /** Starts the clock when Tab leaves the cell, and stops it when the SQL has the text just entered. */
    private static final String CLOCK = """
            text => {
              const sql = document.querySelector('#sqlCode');
              window.editTime = undefined;
              document.addEventListener('keydown', () => {
                const left = performance.now();
                new MutationObserver((changes, observer) => {
                  if (!sql.textContent.includes(text)) return;
                  observer.disconnect();
                  window.editTime = performance.now() - left;
                }).observe(sql, {childList: true, subtree: true, characterData: true});
              }, {capture: true, once: true});
            }""";

    @Test
    void leavingACellShowsTheNewSqlWithin200Milliseconds() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "total");
        List<Double> times = new ArrayList<>();
        for (int i = 0; i < WARM_UP + MEASURED; i++) {
            String text = ">= " + (1000 + i);
            var cell = cell(0, "c0").locator("input");
            cell.fill(text);
            page.evaluate(CLOCK, text);
            cell.press("Tab");
            double time = ((Number) page.waitForFunction("() => window.editTime").jsonValue()).doubleValue();
            if (i >= WARM_UP) {
                times.add(time);
            }
        }
        times.sort(null);
        System.out.printf("N5 on the page: edit to SQL median %.0f ms, slowest %.0f ms%n", times.get(MEASURED / 2), times.getLast());
        assertThat(times.get(MEASURED / 2)).as("median milliseconds").isLessThan(200);
    }
}
