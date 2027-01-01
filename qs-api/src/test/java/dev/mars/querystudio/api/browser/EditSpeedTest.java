package dev.mars.querystudio.api.browser;

import dev.mars.querystudio.api.NorthstarConnection;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Requirement N5 as the user sees it: from leaving a grid cell to the new SQL on the page (A11). The server stores the
 * edit and compiles it in between. The page's own clock times it, so the test's control of the browser is not counted.
 */
@QuarkusTest
@TestProfile(ChoosingADatabaseCases.TwoDatabases.class)
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class EditSpeedTest extends BrowserTest {
    private static final int WARM_UP = 10;
    private static final int MEASURED = 21;

    private String path;

    @Override String designerPath() { return path; }

    /** Measure the first input and Tab separately, up to the same observed SQL change. */
    private static final String CLOCK = """
            text => {
              const sql = document.querySelector('#sqlCode');
              window.editTimes = undefined;
              let typed;
              document.addEventListener('input', () => { typed = performance.now(); }, {capture:true,once:true});
              document.addEventListener('keydown', function onTab(e) {
                if (e.key !== 'Tab') return;
                document.removeEventListener('keydown', onTab, true);
                const left = performance.now();
                new MutationObserver((changes, observer) => {
                  if (!sql.textContent.includes(text)) return;
                  observer.disconnect();
                  const end = performance.now();
                  window.editTimes = [end - typed, end - left];
                }).observe(sql, {childList: true, subtree: true, characterData: true});
              }, true);
            }""";

    @ParameterizedTest
    @CsvSource({"/,sqlite", "/index.html,sqlite", "/unify.html,sqlite",
            "/,postgresql", "/index.html,postgresql", "/unify.html,postgresql"})
    void leavingACellShowsTheNewSqlWithin200Milliseconds(String entry, String database) {
        path = entry;
        if (database.equals("sqlite")) emptyDesign();
        else {
            signIn();
            page.locator("#connectionList [data-connection='copy']").click();
            page.locator("#catalog [data-schema='public'][data-table='Orders']").waitFor();
            page.keyboard().press("Escape");
        }
        addTable("Orders");
        addField("Orders", "total");
        List<Double> typing = new ArrayList<>(), edits = new ArrayList<>();
        for (int i = 0; i < WARM_UP + MEASURED; i++) {
            String text = ">= " + (1000 + i);
            var cell = cell(0, "c0").locator("input");
            cell.selectText();
            page.evaluate(CLOCK, text);
            cell.pressSequentially(text);
            cell.press("Tab");
            var timing = page.waitForFunction("() => window.editTimes");
            var times = (List<?>) timing.jsonValue();
            timing.dispose();
            if (i >= WARM_UP) {
                typing.add(((Number) times.getFirst()).doubleValue());
                edits.add(((Number) times.getLast()).doubleValue());
            }
        }
        report(entry, database, "first input", typing);
        report(entry, database, "Tab", edits);
        assertThat(edits.get(MEASURED / 2)).as("median milliseconds from Tab").isLessThan(200);
    }

    private static void report(String entry, String database, String event, List<Double> times) {
        assertThat(times).hasSize(MEASURED).allMatch(t -> Double.isFinite(t) && t >= 0);
        times.sort(null);
        System.out.printf("N5 %s %s %s to SQL median %.1f ms, p95 %.1f ms, max %.1f ms%n",
                entry, database, event, times.get(MEASURED / 2), times.get((int) Math.ceil(0.95 * MEASURED) - 1), times.getLast());
    }
}
