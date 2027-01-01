package dev.mars.querystudio.api.browser;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import dev.mars.querystudio.api.NorthstarConnection;
import dev.mars.querystudio.api.Users;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import io.restassured.http.ContentType;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static io.restassured.RestAssured.given;

/** Opt-in P0 evidence for review. Run with -Dtest=DesignerBaselineIT against the test fixtures. */
@QuarkusTest
@TestProfile(ChoosingADatabaseCases.TwoDatabases.class)
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class DesignerBaselineIT extends ZoomBrowserTest {
    private String path;

    @Override
    String designerPath() {
        return path;
    }

    private void capture(String state) throws IOException {
        Path root = Path.of("../test-reports/p0", path.equals("/") ? "access" : "unify");
        for (int width : new int[]{1440, 1280, 1024, 640}) {
            int height = width == 1440 ? 900 : width * 9 / 16;
            int physicalWidth = Math.max(width, 1280);
            page.setViewportSize(physicalWidth, physicalWidth == 1440 ? 900 : 720);
            zoom(physicalWidth * 100 / width, physicalWidth);
            org.assertj.core.api.Assertions.assertThat(page.evaluate("document.documentElement.scrollWidth <= innerWidth"))
                    .as("%s %s at %d", path, state, width).isEqualTo(true);
            Path directory = Files.createDirectories(root.resolve(width + "x" + height));
            page.screenshot(new Page.ScreenshotOptions().setPath(directory.resolve(state + ".png")));
            // The narrow layout stacks the panes below the ribbon. Retain the first screen and the content below it.
            if (width == 640) {
                page.screenshot(new Page.ScreenshotOptions().setFullPage(true).setPath(directory.resolve(state + "-full.png")));
            }
            Files.writeString(directory.resolve(state + ".txt"), page.evaluate("""
                    () => {
                      const el = document.activeElement
                      return JSON.stringify({focus: el.id || el.getAttribute('aria-label') || el.tagName,
                        scale: devicePixelRatio, width: innerWidth, height: innerHeight, scrollWidth: document.documentElement.scrollWidth})
                    }""").toString());
        }
        page.setViewportSize(1440, 900);
        zoom(100, 1440);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/", "/unify.html"})
    void openDesignRunAndSwitch(String entry) throws Exception {
        path = entry;
        page.setViewportSize(1440, 900);
        signIn();
        capture("start");
        page.locator("[data-new-connection]:visible").click();
        page.locator("#connectionType").selectOption("northstar");
        capture("open");
        page.locator("#connectDatabase").click();
        assertThat(page.locator("#addTables")).isVisible();
        page.keyboard().press("Escape");
        assertThat(page.locator("#addTables")).isHidden();
        capture("empty");
        addTable("Customers");
        addField("Customers", "city");
        assertThat(sql()).containsText("city");
        page.locator("#tableSearch").focus();
        page.keyboard().press("F6");
        assertThat(card("Customers").locator(".table-head")).isFocused();
        page.keyboard().press("F6");
        assertThat(cell(0, "field").locator("input")).isFocused();
        capture("design");
        view("SQL View");
        assertThat(sql()).isVisible();
        capture("sql");
        page.locator("#runQuery").click();
        assertThat(page.locator("#resultCount")).hasText("12");
        capture("results");
        view("Design View");
        fromFile("openItem");
        page.locator("#openPage .connection").filter(new Locator.FilterOptions().setHasText("Northstar PostgreSQL")).click();
        assertThat(page.locator("#dialogTitle")).hasText("Unsaved changes");
        capture("switch");
        page.locator("#dialogFoot [data-close]").click();
        assertThat(card("Customers")).isVisible();
        page.locator("#demoButton").click();
        assertThat(page.locator(".demo-list")).isVisible();
        capture("demo");
        page.locator("[data-demo=close]").click();
        newDesignFromFile();
        assertThat(page.locator("#queryTabs [role=tab]")).hasCount(2);
        capture("queries");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/", "/unify.html"})
    void keyboardSwitchWithLostAccessAndRetry(String entry) throws Exception {
        path = entry;
        emptyDesign();
        Locator original = page.locator("#databaseName");
        Locator destination = page.locator("#openPage .connection")
                .filter(new Locator.FilterOptions().setHasText("Northstar PostgreSQL"));
        // Simulate a grant lost after the chooser loaded, then an unavailable target.
        for (int status : new int[]{403, 502}) {
            original.press("Enter");
            assertThat(page.locator("#openItem")).isFocused();
            String message = status == 403 ? "Access denied." : "Database unavailable.";
            answer("**/copy/catalog", status, "{\"message\":\"" + message + "\"}");
            destination.press("Enter");
            assertThat(toast()).containsText(message);
            assertThat(original).hasText("Northstar sample");
            capture(status == 403 ? "denied" : "failed");
        }
        hold("/copy/catalog");
        original.press("Enter");
        destination.press("Enter");
        waitUntilHeld();
        assertThat(page.locator("#openingDatabase")).isVisible();
        capture("loading");
        release();
        assertThat(original).hasText("Northstar PostgreSQL");
        assertThat(page.locator("#catalog [data-table='Customers']")).isVisible();
        capture("retry");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/", "/unify.html"})
    void saveConflict(String entry) throws Exception {
        path = entry;
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        String name = unique("Baseline");
        SavingCases.saveAs(page, name);
        String id = saved(name).getAttribute("data-query");
        given().auth().oauth2(Users.token("alice")).contentType(ContentType.JSON)
                .body(Map.of("name", name, "connectionId", "northstar", "baseVersion", 1,
                        "sql", "SELECT \"city\" FROM \"Customers\""))
                .put(server + "api/queries/" + id).then().statusCode(200);
        addField("Customers", "city");
        page.locator("#saveQuery").click();
        assertThat(page.locator("#dialog")).containsText("newer version");
        capture("conflict");
        page.keyboard().press("Escape");
        assertThat(page.locator("#saveQuery")).isFocused();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/", "/unify.html"})
    void changedCatalog(String entry) throws Exception {
        path = entry;
        String table = "Baseline_" + UUID.randomUUID().toString().substring(0, 8);
        SavingCases.execute("CREATE TABLE " + table + " (code INTEGER, label TEXT)");
        try {
            emptyDesign();
            page.locator("#refreshCatalog").click();
            addTable(table);
            addField(table, "code");
            addField(table, "label");
            String name = unique("Changed catalog");
            SavingCases.saveAs(page, name);
            SavingCases.execute("ALTER TABLE " + table + " RENAME COLUMN label TO description");
            reload();
            saved(name).click();
            assertThat(page.locator("#driftNotice")).isVisible();
            assertThat(page.locator("#driftNotice")).hasAttribute("role", "alert");
            capture("drift");
            page.keyboard().press("F6");
            assertThat(card(table).locator(".table-head")).isFocused();
            page.keyboard().press("F6");
            assertThat(cell(0, "field").locator("input")).isFocused();
        } finally {
            SavingCases.execute("DROP TABLE " + table);
        }
    }

    private Locator saved(String name) {
        return page.locator("#savedQueries .saved-query", new Page.LocatorOptions().setHasText(name));
    }
}
