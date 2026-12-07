package com.unify.querystudio.server.ui;

import com.microsoft.playwright.Download;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;
import com.unify.querystudio.server.NorthstarConnection;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.regex.Pattern;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.assertj.core.api.Assertions.assertThat;

/** UI concept specification, "Output panel" (checklist S1–S7, R1–R7). */
@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class OutputTest extends BrowserTest {

    void editSql(String text) {
        sql().click();
        Locator editor = page.locator("#sqlEditor");
        assertThat(editor).isVisible();
        editor.fill(text);
        editor.press("Control+Enter");
    }

    @Test
    void s1_theSqlTabShowsTheCompleteSqlWithLineNumbers() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        cell(0, "c0").locator("input").fill("LIKE 'S%'");
        assertThat(sql()).containsText("WHERE \"name\" LIKE 'S%'");
        assertThat(page.locator("#sqlLines")).containsText("1");
    }

    @Test
    void s2_editedSqlRebuildsTheCanvasAndGrid() {
        emptyDesign();
        editSql("SELECT \"Orders\".\"status\", \"Customers\".\"name\" FROM " + table("Customers") + " "
                + "INNER JOIN " + table("Orders") + " ON \"Customers\".\"customer_id\" = \"Orders\".\"customer_id\" "
                + "WHERE \"Orders\".\"total\" > 100");
        assertThat(card("Customers")).isVisible();
        assertThat(card("Orders")).isVisible();
        assertThat(page.locator("#connections .join")).hasCount(1);
        // The cards' fields come from the server, keys included.
        assertThat(field("Customers", "customer_id").locator(".field-key .icon")).isVisible();
        assertThat(cell(0, "field").locator("input")).hasValue("status");
        assertThat(cell(1, "field").locator("input")).hasValue("name");
        assertThat(page.locator(".grid-column:not(.blank) [data-row='c0'] input").last()).hasValue("> 100");
    }

    /** Opens the SQL editor on an empty design and types into it, key by key, without applying. */
    Locator typeSql(String text) {
        assertThat(sql()).containsText("type SQL");
        sql().click();
        Locator editor = page.locator("#sqlEditor");
        editor.pressSequentially(text);
        return editor;
    }

    @Test
    void s6_typedSqlFillsTheDesignWithoutCtrlEnter_andTheEditorKeepsTheFocus() {
        emptyDesign();
        Locator editor = typeSql("SELECT \"name\", \"city\" FROM " + table("Customers") + " WHERE \"city\" = 'Seattle'");
        assertThat(card("Customers")).isVisible();
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(2);
        assertThat(cell(0, "field").locator("input")).hasValue("name");
        assertThat(cell(1, "field").locator("input")).hasValue("city");
        assertThat(editor).isVisible();
        assertThat(editor).isFocused();
    }

    @Test
    void s6_unfinishedSqlLeavesTheDesign_andSaysWhatIsWrong() {
        emptyDesign();
        Locator editor = typeSql("SELECT \"name\" FROM " + table("Customers"));
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(1);
        editor.pressSequentially(" WHERE");
        assertThat(page.locator("#sqlNotice")).isVisible();
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(1);
        assertThat(editor).isFocused();
    }

    @Test
    void s6_sqlTheDesignerCannotShowIsKeptAsSqlOnlyOnlyWhenApplied() {
        emptyDesign();
        Locator editor = typeSql("SELECT \"name\" FROM " + table("Customers") + " UNION SELECT \"name\" FROM " + table("Products"));
        assertThat(page.locator("#sqlNotice")).containsText("Ctrl+Enter");
        assertThat(page.locator("#sqlOnlyNotice")).isHidden();
        editor.press("Control+Enter");
        assertThat(page.locator("#sqlOnlyNotice")).isVisible();
    }

    @Test
    void s7_selectStarBecomesTheTablesStarColumn() {
        emptyDesign();
        typeSql("SELECT * FROM " + table("Customers"));
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(1);
        assertThat(cell(0, "field").locator("input")).hasValue("Customers.*");
        assertThat(cell(0, "table")).hasText("Customers");
    }

    @Test
    void s3_sqlTheDesignerCannotShowSwitchesToSqlOnly() {
        emptyDesign();
        editSql("SELECT \"name\" FROM " + table("Customers") + " UNION SELECT \"name\" FROM " + table("Products"));
        assertThat(page.locator("#sqlOnlyNotice")).isVisible();
        assertThat(page.locator("#canvasViewport")).isHidden();
        page.locator("#runQuery").click();
        assertThat(page.locator("#resultsView .result-table")).isVisible();
    }

    @Test
    void s4_copySqlPutsTheCompleteSqlOnTheClipboard() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        assertThat(sql()).containsText("FROM " + table("Customers"));
        page.locator("#copySql").click();
        assertThat(page.locator("#toast")).containsText("copied");
        String clipboard = (String) page.evaluate("navigator.clipboard.readText()");
        assertThat(clipboard).contains("FROM " + table("Customers"));
    }

    @Test
    void s5_exportDownloadsASqlFile() throws Exception {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        assertThat(sql()).containsText("FROM " + table("Customers"));
        Download download = page.waitForDownload(() -> page.locator("#exportSql").click());
        assertThat(download.suggestedFilename()).endsWith(".sql");
        assertThat(Files.readString(download.path())).contains("FROM " + table("Customers"));
    }

    @Test
    void r1_runShowsTheResultsTable() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "customer_id");
        addField("Customers", "name");
        page.locator("#runQuery").click();
        Locator table = page.locator("#resultsView .result-table");
        assertThat(table).isVisible();
        assertThat(table.locator("thead th")).hasText(new String[]{"#", "customer_id", "name"});
        assertThat(table.locator("tbody tr")).hasCount(12);
        assertThat(table.locator("tbody tr").first().locator("td").nth(1)).hasClass(Pattern.compile("num"));
        assertThat(page.locator("#queryStatus")).containsText("12 rows");
        assertThat(page.locator("#resultCount")).hasText("12");
    }

    @Test
    void r2_moreThanAHundredRowsShowsAHundredPlus() {
        emptyDesign();
        addTable("Customers");
        addTable("Products"); // no join: a cross join of 12 × 10 rows
        addField("Customers", "name");
        addField("Products", "name");
        page.locator("#runQuery").click();
        assertThat(page.locator("#resultCount")).hasText("100+");
        assertThat(page.locator("#resultLimit")).containsText("first 100 rows");
    }

    @Test
    void r3_parametersArePromptedOnRunAndRemembered() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "order_id");
        addField("Orders", "total");
        cell(1, "c0").locator("input").fill(">= :MinTotal");
        assertThat(sql()).containsText(":MinTotal");
        page.locator("#runQuery").click();
        Locator value = page.locator("#dialog [data-param='MinTotal']");
        assertThat(value).isVisible();
        value.fill("lots");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Run")).last().click();
        assertThat(page.locator("#resultsView")).containsText("must be a number");
        page.locator("#runQuery").click();
        value.fill("100");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Run")).last().click();
        assertThat(page.locator("#resultsView .result-table")).isVisible();
        page.locator("#runQuery").click();
        assertThat(value).hasValue("100");
    }

    @Test
    void r4_aDesignErrorIsShownInsteadOfResults() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "total");
        cell(0, "c0").locator("input").fill("> 'x' +");
        page.locator("#runQuery").click();
        assertThat(page.locator("#resultsView .error-state")).isVisible();
    }

    @Test
    void r5_changingTheDesignClearsTheResults() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        page.locator("#runQuery").click();
        assertThat(page.locator("#resultsView .result-table")).isVisible();
        addField("Customers", "city");
        assertThat(page.locator("#resultsView .result-table")).hasCount(0);
        assertThat(page.locator("#queryStatus")).containsText("Query changed");
    }

    @Test
    void r6_ctrlEnterRunsTheQuery() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        assertThat(sql()).containsText("FROM " + table("Customers"));
        page.locator("body").press("Control+Enter");
        assertThat(page.locator("#resultsView .result-table")).isVisible();
    }

    @Test
    void r7_resultColumnsAreResizedAtTheirHeadersEdge_byDraggingOrArrowKeys_andKeepTheirWidthOnTheNextRun() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "customer_id");
        addField("Customers", "name");
        addField("Customers", "email");
        page.locator("#runQuery").click();
        Locator headers = page.locator("#resultsView .result-table thead th");
        assertThat(headers).hasCount(4);
        assertThat(headers.first().locator(".col-resize")).hasCount(0);
        Locator handle = headers.nth(2).locator(".col-resize");
        assertThat(handle).hasAttribute("aria-label", "Resize the column name");
        double before = headers.nth(2).boundingBox().width;
        com.microsoft.playwright.options.BoundingBox b = handle.boundingBox();
        page.mouse().move(b.x + b.width / 2, b.y + b.height / 2);
        page.mouse().down();
        page.mouse().move(b.x + b.width / 2 + 80, b.y + b.height / 2, new com.microsoft.playwright.Mouse.MoveOptions().setSteps(5));
        page.mouse().up();
        assertThat(headers.nth(2).boundingBox().width).isCloseTo(before + 80, org.assertj.core.api.Assertions.within(2.0));
        handle.focus();
        page.keyboard().press("ArrowLeft");
        page.keyboard().press("ArrowLeft");
        assertThat(headers.nth(2).boundingBox().width).isCloseTo(before + 60, org.assertj.core.api.Assertions.within(2.0));
        addField("Customers", "city");
        page.locator("#runQuery").click();
        assertThat(headers).hasCount(5);
        assertThat(headers.nth(2).boundingBox().width).isCloseTo(before + 60, org.assertj.core.api.Assertions.within(2.0));
    }
}
