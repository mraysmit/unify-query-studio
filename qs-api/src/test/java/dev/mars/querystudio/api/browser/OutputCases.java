package dev.mars.querystudio.api.browser;

import com.microsoft.playwright.Download;
import com.microsoft.playwright.FileChooser;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.assertj.core.api.Assertions.assertThat;

/** UI concept specification, "Output panel" (checklist S1–S10, R1–R12). */
public abstract class OutputCases extends BrowserTest {

    void editSql(String text) {
        editSql();
        Locator editor = page.locator("#sqlEditor");
        assertThat(editor).isVisible();
        editor.fill(text);
        editor.press("Control+Enter");
    }

    @Test
    protected void s12_unfinishedTextReopensOverTheLastDesignAndEscapeDiscardsOnlyTheText() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "city");
        assertThat(sql()).containsText("\"city\"");
        editSql();
        Locator editor = page.locator("#sqlEditor");
        String unfinished = "SELECT \"name\" FROM " + table("Customers") + " WHERE  ";
        page.waitForResponse(r -> r.url().endsWith("/edits") && r.request().postData().contains("pendingSql"),
                new Page.WaitForResponseOptions().setTimeout(5000), () -> editor.fill(unfinished));
        reload();
        assertThat(editor).hasValue(unfinished);
        assertThat(editor).isFocused();
        assertThat(cell(0, "field").locator("input")).hasValue("city");
        page.waitForResponse(r -> r.url().endsWith("/commands") && r.request().postData().contains("REVERT_SQL"),
                () -> editor.press("Escape"));
        reload();
        assertThat(card("Customers")).isVisible();
        assertThat(editor).isHidden();
        assertThat(sql()).containsText("\"city\"");
    }

    @Test
    protected void s12_fileSavePreservesHistoryUntilRecoveredSqlIsCorrected() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "city");
        String name = unique("Draft history");
        SavingCases.saveAs(page, name);
        editSql();
        Locator editor = page.locator("#sqlEditor");
        page.waitForResponse(r -> r.url().endsWith("/edits") && r.request().postData().contains("pendingSql"),
                () -> editor.fill("SELECT * FROM"));
        reload();
        assertThat(editor).hasValue("SELECT * FROM");
        fromFile("backstageSave");
        page.locator("#fixSql").click();
        assertThat(editor).isFocused();
        assertThat(editor).hasValue("SELECT * FROM");
        editor.fill("SELECT \"name\" FROM " + table("Customers"));
        editor.press("Control+Enter");
        assertThat(sql()).containsText("\"name\"");
        fromFile("backstageSave");
        assertThat(toast()).containsText("Saved version 2");
        fromFile("historyButton");
        assertThat(page.locator("#dialogBody .version")).hasCount(2);
    }

    @Test
    protected void s12_anOutageKeepsTheTextAndRetrySendsTheOriginalWriteAgain() {
        emptyDesign();
        String partial = "SELECT city FROM Customers WHERE";
        var requests = new java.util.ArrayList<String>();
        page.route("**/edits", route -> {
            requests.add(route.request().postData());
            if (requests.size() == 1) {
                var response = route.fetch();
                assertThat(response.status()).isEqualTo(200);
                response.dispose();
                route.fulfill(new com.microsoft.playwright.Route.FulfillOptions().setStatus(503)
                        .setContentType("application/json").setBody("{}"));
            } else route.resume();
        });
        Locator editor = typeSql(partial);
        assertThat(page.locator("#retryDraft")).isVisible();
        assertThat(editor).hasValue(partial);
        page.locator("#retryDraft").click();
        assertThat(page.locator("#retryDraft")).isHidden();
        assertThat(requests.get(1)).isEqualTo(requests.getFirst());
        reload();
        assertThat(editor).hasValue(partial);
        editor.fill("SELECT \"name\" FROM " + table("Customers"));
        editor.press("Control+Enter");
        assertThat(sql()).containsText("\"name\"");
        reload();
        assertThat(card("Customers")).isVisible();
        assertThat(editor).isHidden();
        assertThat(sql()).containsText("\"name\"");
    }

    @Test
    protected void s11_appliedSqlAndSqlOnlyQueriesRecoverWithoutAnotherGridEdit() {
        emptyDesign();
        editSql("SELECT \"city\" FROM " + table("Customers"));
        assertThat(sql()).containsText("\"city\"");
        reload();
        assertThat(card("Customers")).isVisible();
        assertThat(sql()).containsText("\"city\"");
        editSql("SELECT \"name\" FROM " + table("Customers") + " UNION SELECT \"name\" FROM " + table("Products"));
        assertThat(page.locator("#sqlOnlyNotice")).isVisible();
        reload();
        assertThat(page.locator("#sqlOnlyNotice")).isVisible();
        assertThat(sql()).containsText("UNION");
    }

    @Test
    protected void s1_theSqlTabShowsTheCompleteSqlWithLineNumbers() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        cell(0, "c0").locator("input").fill("LIKE 'S%'");
        assertThat(sql()).containsText("WHERE \"name\" LIKE 'S%'");
        assertThat(page.locator("#sqlLines")).containsText("1");
    }

    @Test
    protected void s2_editedSqlRebuildsTheCanvasAndGrid() {
        emptyDesign();
        editSql("SELECT \"Orders\".\"status\", \"Customers\".\"name\" FROM " + table("Customers") + " "
                + "INNER JOIN " + table("Orders") + " ON \"Customers\".\"customer_id\" = \"Orders\".\"customer_id\" "
                + "WHERE \"Orders\".\"total\" > 100");
        view("Design View");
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
        editSql();
        Locator editor = page.locator("#sqlEditor");
        editor.pressSequentially(text);
        return editor;
    }

    @Test
    protected void s6_typedSqlFillsTheDesignWithoutCtrlEnter_andTheEditorKeepsTheFocus() {
        emptyDesign();
        Locator editor = typeSql("SELECT \"name\", \"city\" FROM " + table("Customers") + " WHERE \"city\" = 'Seattle'");
        assertThat(card("Customers")).isAttached(); // in Design view, behind SQL view
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(2);
        assertThat(cell(0, "field").locator("input")).hasValue("name");
        assertThat(cell(1, "field").locator("input")).hasValue("city");
        assertThat(editor).isVisible();
        assertThat(editor).isFocused();
    }

    @Test
    protected void s6_unfinishedSqlLeavesTheDesign_andSaysWhatIsWrong() {
        emptyDesign();
        Locator editor = typeSql("SELECT \"name\" FROM " + table("Customers"));
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(1);
        editor.pressSequentially(" WHERE");
        assertThat(page.locator("#sqlNotice")).isVisible();
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(1);
        assertThat(editor).isFocused();
    }

    @Test
    protected void s6_sqlTheDesignerCannotShowIsKeptAsSqlOnlyOnlyWhenApplied() {
        emptyDesign();
        Locator editor = typeSql("SELECT \"name\" FROM " + table("Customers") + " UNION SELECT \"name\" FROM " + table("Products"));
        assertThat(page.locator("#sqlNotice")).containsText("Ctrl+Enter");
        assertThat(page.locator("#sqlOnlyNotice")).isHidden();
        editor.press("Control+Enter");
        assertThat(page.locator("#sqlOnlyNotice")).isVisible();
    }

    @Test
    protected void s7_selectStarBecomesTheTablesStarColumn() {
        emptyDesign();
        typeSql("SELECT * FROM " + table("Customers"));
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(1);
        assertThat(cell(0, "field").locator("input")).hasValue("Customers.*");
        assertThat(cell(0, "table")).hasText("Customers");
    }

    @Test
    protected void s3_sqlTheDesignerCannotShowSwitchesToSqlOnly() {
        emptyDesign();
        editSql("SELECT \"name\" FROM " + table("Customers") + " UNION SELECT \"name\" FROM " + table("Products"));
        assertThat(page.locator("#sqlOnlyNotice")).isVisible();
        assertThat(page.locator("#canvasViewport")).isHidden();
        page.locator("#runQuery").click();
        assertThat(page.locator("#resultsView .result-table")).isVisible();
    }

    @Test
    protected void s4_copySqlPutsTheCompleteSqlOnTheClipboard() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        assertThat(sql()).containsText("FROM " + table("Customers"));
        view("SQL View");
        page.locator("#copySql").click();
        assertThat(page.locator("#toast")).containsText("copied");
        String clipboard = (String) page.evaluate("navigator.clipboard.readText()");
        assertThat(clipboard).contains("FROM " + table("Customers"));
    }

    @Test
    protected void s5_exportDownloadsASqlFile() throws Exception {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        assertThat(sql()).containsText("FROM " + table("Customers"));
        view("SQL View");
        Download download = page.waitForDownload(() -> page.locator("#exportSql").click());
        assertThat(download.suggestedFilename()).endsWith(".sql");
        assertThat(Files.readString(download.path())).contains("FROM " + table("Customers"));
    }

    /** Chooses a file for Import SQL, in a new folder of its own, with `text` in it. */
    void importSql(String fileName, String text) throws Exception {
        Path file = Files.createTempDirectory("import").resolve(fileName);
        Files.writeString(file, text);
        FileChooser chooser = page.waitForFileChooser(() -> page.locator("#importSql").click());
        chooser.setFiles(file);
    }

    String bigOrders() {
        return "SELECT \"Customers\".\"name\", \"Orders\".\"total\"\nFROM " + table("Customers") + "\n"
                + "INNER JOIN " + table("Orders") + " ON \"Customers\".\"customer_id\" = \"Orders\".\"customer_id\"\n"
                + "WHERE \"Orders\".\"total\" > 100;\n";
    }

    @Test
    protected void s10_importSqlOpensASqlFileAsANewUnsavedQueryNamedAfterIt() throws Exception {
        emptyDesign();
        importSql("Big orders.sql", bigOrders());
        assertThat(page.locator("#queryName")).hasText("Big orders");
        assertThat(card("Customers")).isVisible();
        assertThat(card("Orders")).isVisible();
        assertThat(page.locator("#connections .join")).hasCount(1);
        assertThat(cell(0, "field").locator("input")).hasValue("name");
        assertThat(cell(1, "field").locator("input")).hasValue("total");
        assertThat(page.locator(".grid-column:not(.blank) [data-row='c0'] input").last()).hasValue("> 100");
        assertThat(sql()).containsText("> 100");
        closeCurrentQuery();
        assertThat(page.locator("#dialogTitle")).hasText("Unsaved changes"); // it is not saved until Save
    }

    @Test
    protected void s10_importingSqlKeepsTheUnsavedQueryInItsOwnTab() throws Exception {
        emptyDesign();
        addTable("Products");
        addField("Products", "name");
        importSql("Big orders.sql", bigOrders());
        Locator tabs = page.locator("#queryTabs [role=tab]");
        assertThat(tabs).hasCount(2);
        assertThat(page.locator("#dialog")).isHidden();
        assertThat(tabs.last()).hasAccessibleName("Big orders, unsaved");
        tabs.first().click();
        assertThat(card("Products")).isVisible();
        assertThat(page.locator("#queryName")).hasText("Untitled query");
        tabs.last().click();
        assertThat(page.locator("#queryName")).hasText("Big orders");
        assertThat(card("Orders")).isVisible();
        assertThat(card("Products")).hasCount(0);
    }

    @Test
    protected void s10_sqlTheDesignerCannotShowIsImportedAsSqlOnly() throws Exception {
        emptyDesign();
        String union = "SELECT \"name\" FROM " + table("Customers") + " UNION SELECT \"name\" FROM " + table("Products");
        importSql("names.sql", union + ";");
        assertThat(page.locator("#queryName")).hasText("names");
        assertThat(page.locator("#sqlOnlyNotice")).isVisible();
        assertThat(sql()).containsText("UNION");
    }

    @Test
    protected void s10_aFileWithNoSqlOrSqlThatCannotBeReadSaysWhy_andTheQueryStaysAsItWas() throws Exception {
        emptyDesign();
        addTable("Products");
        addField("Products", "name");
        importSql("empty.sql", "  ;\n");
        assertThat(toast()).hasText("empty.sql has no SQL.");
        importSql("broken.sql", "SELECT FROM WHERE");
        assertThat(toast()).containsText("broken.sql could not be read as a query:");
        assertThat(page.locator("#queryName")).hasText("Untitled query");
        assertThat(card("Products")).isVisible();
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(1);
    }

    @Test
    protected void r1_runShowsTheResultsTable() {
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
    protected void r2_moreThanAHundredRowsShowsAHundredPlus() {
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
    protected void r3_parametersArePromptedOnRunAndRemembered() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "order_id");
        addField("Orders", "total");
        cell(1, "c0").locator("input").fill(">= :MinTotal");
        assertThat(sql()).containsText(":MinTotal");
        page.locator("#runQuery").click();
        Locator value = page.locator("#dialog [data-param='MinTotal']");
        assertThat(value).isVisible();
        value.fill("100");
        page.locator("#confirmParameter").click();
        assertThat(page.locator("#resultsView .result-table")).isVisible();
        page.locator("#runQuery").click();
        assertThat(value).hasValue("100");
    }

    @Test
    protected void r4_aDesignErrorIsShownInsteadOfResults() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "total");
        cell(0, "c0").locator("input").fill("> 'x' +");
        page.locator("#runQuery").click();
        assertThat(page.locator("#resultsView .error-state")).isVisible();
    }

    @Test
    protected void r5_changingTheDesignClearsTheResults() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        page.locator("#runQuery").click();
        assertThat(page.locator("#resultsView .result-table")).isVisible();
        view("Design View");
        addField("Customers", "city");
        assertThat(page.locator("#resultsView .result-table")).hasCount(0);
        assertThat(page.locator("#queryStatus")).containsText("Query changed");
    }

    @Test
    protected void r6_ctrlEnterRunsTheQuery() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        assertThat(sql()).containsText("FROM " + table("Customers"));
        page.locator("body").press("Control+Enter");
        assertThat(page.locator("#resultsView .result-table")).isVisible();
    }

    @Test
    protected void r7_resultColumnsAreResizedAtTheirHeadersEdge_byDraggingOrArrowKeys_andKeepTheirWidthOnTheNextRun() {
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
        handle.scrollIntoViewIfNeeded(); // the page may be long: the sidebar lists every saved query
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
        view("Design View");
        addField("Customers", "city");
        page.locator("#runQuery").click();
        assertThat(headers).hasCount(5);
        assertThat(headers.nth(2).boundingBox().width).isCloseTo(before + 60, org.assertj.core.api.Assertions.within(2.0));
    }

    Locator editor() {
        return page.locator("#sqlEditor");
    }

    /**
     * Gives the page time to act on a reply it has just had: before checking that it did nothing, as there
     * is then nothing to wait for.
     */
    void settle() {
        page.waitForTimeout(300);
    }

    /** Counts the calls the page makes to a path ending like this, from now on. */
    java.util.concurrent.atomic.AtomicInteger calls(String ending) {
        var n = new java.util.concurrent.atomic.AtomicInteger();
        page.onRequest(r -> { if (r.url().endsWith(ending)) n.incrementAndGet(); });
        return n;
    }

    @Test
    protected void s8_ctrlEnterOnSqlThatCannotBeReadSaysWhy_andTheEditorStaysOpen() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        assertThat(sql()).containsText("FROM");
        editSql("SELECT FROM WHERE");
        assertThat(page.locator("#sqlNotice")).isVisible();
        assertThat(editor()).isVisible();
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(1);
    }

    @Test
    protected void s8_aServerErrorOnCtrlEnterIsShown_andTheEditorStaysOpen() {
        emptyDesign();
        answer("**/sql:parse", 500, "{\"message\":\"The parser is down.\"}");
        editSql("SELECT \"name\" FROM " + table("Customers"));
        assertThat(page.locator("#sqlNotice")).containsText("The parser is down.");
        assertThat(editor()).isVisible();
    }

    @Test
    protected void s8_sqlNamingAFieldTheTableDoesNotHaveStillFillsTheDesign_andTheFieldIsMarked() {
        emptyDesign();
        editSql("SELECT \"Customers\".\"name\", \"Customers\".\"nope\" FROM " + table("Customers"));
        view("Design View");
        assertThat(card("Customers")).isVisible();
        assertThat(cell(1, "field").locator("input")).hasValue("nope");
        assertThat(cell(1, "field").locator("input")).hasClass(Pattern.compile("criteria-error"));
    }

    @Test
    protected void s2_theEditorOpensOnTheDesignsSql_andEnterEscapeAndLeavingItWorkAsExpected() {
        emptyDesign();
        Locator customers = addTable("Customers");
        addField("Customers", "name");
        customers.locator(".table-head").focus();
        page.keyboard().press("ArrowRight"); // the card is at 50, 30 now
        assertThat(sql()).containsText("FROM");
        var parses = calls("sql:parse");
        // Enter on the SQL opens the editor on the design's SQL; applying it unchanged just closes it.
        view("SQL View");
        sql().focus();
        page.keyboard().press("Enter");
        assertThat(editor()).isVisible();
        assertThat(editor()).hasValue(Pattern.compile("SELECT .*\"name\".*FROM", Pattern.DOTALL));
        editor().press("Control+Enter");
        assertThat(editor()).isHidden();
        // Esc closes it without applying what was typed.
        editSql();
        editor().fill("SELECT \"city\" FROM " + table("Customers"));
        editor().press("Escape");
        assertThat(editor()).isHidden();
        assertThat(cell(0, "field").locator("input")).hasValue("name");
        page.waitForTimeout(600); // the pause after typing has passed, with the editor closed
        org.assertj.core.api.Assertions.assertThat(parses.get()).isZero();
        // Leaving it for Design view applies it, and the card stays where it was.
        editSql();
        editor().fill("SELECT \"city\" FROM " + table("Customers"));
        view("Design View");
        assertThat(cell(0, "field").locator("input")).hasValue("city");
        assertThat(editor()).isHidden();
        assertThat(customers).hasAttribute("style", Pattern.compile("left: 50px; top: 30px"));
    }

    @Test
    protected void s2_aSavedQuerySourceKeepsItsFieldsWhenTheSqlIsApplied() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "total");
        String name = unique("Inner");
        SavingCases.saveAs(page, name);
        newDesignFromFile();
        assertThat(page.locator("#addTables")).isVisible();
        page.keyboard().press("Escape");
        addSavedQuery(name);
        addField(name, "total");
        assertThat(sql()).containsText("FROM");
        editSql();
        editor().fill(editor().inputValue() + "\n");
        editor().press("Control+Enter");
        assertThat(editor()).isHidden();
        view("Design View");
        assertThat(card(name).locator(".table-field[data-field='total']")).isVisible();
    }

    @Test
    protected void s2_aSourceWhoseFieldsCannotBeReadShowsOnlyStar() {
        emptyDesign();
        page.route("**/sql:parse", route -> {
            var response = route.fetch();
            try {
                var json = new tools.jackson.databind.ObjectMapper();
                var parsed = (tools.jackson.databind.node.ObjectNode) json.readTree(response.body());
                parsed.putObject("fields").putArray("Customers");
                route.fulfill(new com.microsoft.playwright.Route.FulfillOptions()
                        .setResponse(response).setBody(json.writeValueAsString(parsed)));
            } finally {
                response.dispose();
            }
        });
        editSql("SELECT \"name\" FROM " + table("Customers"));
        view("Design View");
        assertThat(card("Customers")).isVisible();
        assertThat(card("Customers").locator(".table-field")).hasCount(1);
    }

    @Test
    protected void s6_aReplyToSqlThatHasSinceChangedIsIgnored() {
        emptyDesign();
        hold("/sql:parse");
        Locator editor = typeSql("SELECT \"name\" FROM " + table("Customers") + " WHERE");
        waitUntilHeld();
        // The finished SQL fills the design, which is then compiled (and the compile clears any problem shown).
        page.waitForResponse("**/design:compile?*", () -> editor.pressSequentially(" \"city\" = 'Paris'"));
        assertThat(card("Customers")).isAttached(); // in Design view, behind SQL view
        page.waitForResponse("**/sql:parse", this::release); // the reply to the unfinished SQL comes last
        settle();
        assertThat(page.locator("#sqlNotice")).isHidden();
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(2);
    }

    @Test
    protected void s6_sqlChangedWhileItsFieldsAreReadLeavesTheDesignAsItWas() {
        emptyDesign();
        hold("/sql:parse");
        Locator editor = typeSql("SELECT \"name\" FROM " + table("Customers"));
        waitUntilHeld();
        page.waitForResponse("**/sql:parse", () -> editor.pressSequentially(" WHERE"));
        page.waitForResponse("**/sql:parse", this::release);
        settle();
        editor.press("Escape");
        page.locator("#resetLayout").click(); // draws the cards again
        assertThat(page.locator(".table-card")).hasCount(0);
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(0);
    }

    @Test
    protected void s6_aServerErrorWhileTypingIsShown() {
        emptyDesign();
        answer("**/sql:parse", 500, "");
        typeSql("SELECT");
        assertThat(page.locator("#sqlNotice")).containsText("The server answered 500.");
    }

    @Test
    protected void s3_theEditorCopyAndExportOfASqlOnlyQueryUseItsSql() throws Exception {
        emptyDesign();
        String union = "SELECT \"name\" FROM " + table("Customers") + " UNION SELECT \"name\" FROM " + table("Products");
        editSql(union);
        assertThat(page.locator("#sqlOnlyNotice")).isVisible();
        editSql();
        assertThat(editor()).hasValue(union);
        editor().press("Escape");
        page.locator("#copySql").click();
        assertThat(toast()).containsText("copied");
        assertThat((String) page.evaluate("navigator.clipboard.readText()")).contains("UNION");
        Download download = page.waitForDownload(() -> page.locator("#exportSql").click());
        assertThat(Files.readString(download.path())).contains("UNION");
    }

    @Test
    protected void s4_withNoSqlOrNoClipboardCopySaysWhy() {
        emptyDesign();
        view("SQL View");
        page.locator("#copySql").click();
        assertThat(toast()).hasText("There is no SQL yet: add fields, or fix the marked problems.");
        view("Design View");
        addTable("Customers");
        addField("Customers", "name");
        assertThat(sql()).containsText("FROM");
        view("SQL View");
        page.evaluate("() => { navigator.clipboard.writeText = () => Promise.reject(new Error('denied')); }");
        page.locator("#copySql").click();
        assertThat(toast()).hasText("The clipboard is not available here. Use Export to download the SQL.");
    }

    @Test
    protected void s5_withNoSqlExportSaysWhy_aNameWithoutLettersGivesQuerySql_andTheDownloadIsLetGo() throws Exception {
        emptyDesign();
        view("SQL View");
        page.locator("#exportSql").click();
        assertThat(toast()).hasText("There is no SQL yet: add fields, or fix the marked problems.");
        view("Design View");
        addTable("Customers");
        addField("Customers", "name");
        Locator name = page.locator("#queryName");
        name.click();
        page.keyboard().press("Control+A");
        page.keyboard().type("???");
        page.keyboard().press("Enter");
        assertThat(name).not().isFocused();
        assertThat(name).hasText("???");
        view("SQL View");
        page.evaluate("() => { window.revoked = []; const revoke = URL.revokeObjectURL; URL.revokeObjectURL = url => { window.revoked.push(url); revoke(url); }; }");
        Download download = page.waitForDownload(() -> page.locator("#exportSql").click());
        assertThat(download.suggestedFilename()).isEqualTo("query.sql");
        org.assertj.core.api.Assertions.assertThat(page.evaluate("() => window.revoked.length")).isEqualTo(0);
        page.waitForFunction("() => window.revoked.length === 1"); // a second after the download
    }

    @Test
    protected void s9_anEmptiedQueryNameIsUntitled_andTheShownNameIsTidiedOnLeaving() {
        emptyDesign();
        Locator name = page.locator("#queryName");
        name.click();
        page.keyboard().press("Control+A");
        page.keyboard().type("   ");
        page.keyboard().press("Enter");
        assertThat(name).hasText("Untitled query");
    }

    @Test
    protected void r8_runAgainWhileRunningCancelsTheRun() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        assertThat(sql()).containsText("FROM");
        hold("/runs");
        page.locator("#runQuery").click();
        assertThat(page.locator("#runLabel")).hasText("Cancel");
        com.microsoft.playwright.Request cancel = page.waitForRequest("**/api/runs/*", () -> page.locator("#runQuery").click());
        org.assertj.core.api.Assertions.assertThat(cancel.method()).isEqualTo("DELETE");
        release();
        assertThat(page.locator("#runLabel")).hasText("Run");
    }

    @Test
    protected void r9_runWhileEditingSqlRunsTheEditedSql() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        assertThat(sql()).containsText("FROM");
        editSql();
        editor().fill("SELECT \"city\" FROM " + table("Customers"));
        page.locator("#runQuery").click();
        assertThat(page.locator("#resultsView .result-table thead th")).hasText(new String[]{"#", "city"});
    }

    @Test
    protected void r9_runWithNoFieldsSaysToAddSome() {
        emptyDesign();
        page.locator("#runQuery").click();
        assertThat(page.locator("#resultsView .error-state")).containsText("Add fields to the grid first.");
    }

    @Test
    protected void r10_emptyValuesShowAsNull_oneRowIsOneRow_andNoRowsSaysSo() throws Exception {
        String scratch = "Nulls_" + java.util.UUID.randomUUID().toString().substring(0, 8);
        SavingCases.execute("CREATE TABLE \"" + scratch + "\" (a INTEGER, b VARCHAR(10))", "INSERT INTO \"" + scratch + "\" VALUES (1, NULL)");
        try {
            emptyDesign();
            page.locator("#refreshCatalog").click();
            addTable(scratch);
            addField(scratch, "a");
            addField(scratch, "b");
            page.locator("#runQuery").click();
            assertThat(page.locator("#resultsView tbody td .null-value")).hasText("NULL");
            assertThat(page.locator("#queryStatus")).containsText("1 row ·");
            view("Design View");
            cell(0, "c0").locator("input").fill("2");
            page.locator("#runQuery").click();
            assertThat(page.locator("#resultsView .empty-state")).containsText("No matching rows");
            assertThat(page.locator("#queryStatus")).containsText("0 rows");
        } finally {
            SavingCases.execute("DROP TABLE \"" + scratch + "\"");
        }
    }

    @Test
    protected void r7_otherKeysClicksAndRightButtonsLeaveAColumnsWidth_andArrowRightWidensIt() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        page.locator("#runQuery").click();
        Locator th = page.locator("#resultsView .result-table thead th").nth(1);
        Locator handle = th.locator(".col-resize");
        double before = th.boundingBox().width;
        handle.focus();
        page.keyboard().press("Enter");
        page.locator("#resultsView tbody td").nth(1).click();
        handle.click(new Locator.ClickOptions().setButton(com.microsoft.playwright.options.MouseButton.RIGHT));
        assertThat(th.boundingBox().width).isCloseTo(before, org.assertj.core.api.Assertions.within(1.0));
        handle.focus();
        page.keyboard().press("ArrowRight");
        assertThat(th.boundingBox().width).isCloseTo(before + 10, org.assertj.core.api.Assertions.within(1.0));
        // A kept width waits for a run that has rows.
        view("Design View");
        cell(0, "c0").locator("input").fill("'Nobody'");
        page.locator("#runQuery").click();
        assertThat(page.locator("#resultsView .empty-state")).containsText("No matching rows");
        view("Design View");
        cell(0, "c0").locator("input").fill("");
        page.locator("#runQuery").click();
        assertThat(th).isVisible();
        assertThat(th.boundingBox().width).isCloseTo(before + 10, org.assertj.core.api.Assertions.within(1.0));
    }

    @Test
    protected void r12_aRunStartsOnAPageWithoutRandomUuids_asOverPlainHttp() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        assertThat(sql()).containsText("FROM");
        page.evaluate("() => { Object.defineProperty(Crypto.prototype, 'randomUUID', {value: undefined}); }");
        com.microsoft.playwright.Request run = page.waitForRequest("**/runs", () -> page.locator("#runQuery").click());
        assertThat(run.postData()).containsPattern("\"runId\":\"[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}\"");
        assertThat(page.locator("#resultsView .result-table")).isVisible();
    }
    Locator prompt() {
        return page.locator("#dialog [data-param]");
    }

    @Test
    protected void r13_parametersAreAskedForOneAtATime_andAWrongValueIsAskedForAgain() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "order_id");
        addField("Orders", "total");
        cell(1, "c0").locator("input").fill(">= :Low AND <= :High");
        assertThat(sql()).containsText(":High");
        page.locator("#runQuery").click();
        assertThat(page.locator("#dialogTitle")).hasText("Enter Parameter Value");
        assertThat(prompt()).hasCount(1);
        assertThat(prompt()).hasAttribute("data-param", "Low");
        prompt().fill("lots");
        prompt().press("Enter");
        assertThat(prompt()).hasAttribute("data-param", "High");
        prompt().fill("300");
        page.locator("#confirmParameter").click();
        // The database refused :Low; Access shows the error and asks for that value again.
        assertThat(prompt()).hasAttribute("data-param", "Low");
        assertThat(page.locator("#dialog")).containsText("The value for :Low must be a number.");
        prompt().fill("100");
        page.locator("#confirmParameter").click();
        assertThat(page.locator("#resultsView .result-table")).isVisible();
    }

    @Test
    protected void r13_cancelStopsTheRun_andAValueLeftEmptyIsNull() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "order_id");
        cell(0, "c0").locator("input").fill(">= :Low AND <= :High");
        assertThat(sql()).containsText(":High");
        page.locator("#runQuery").click();
        assertThat(prompt()).hasAttribute("data-param", "Low");
        page.keyboard().press("Escape");
        assertThat(page.locator("#dialog")).isHidden();
        assertThat(page.locator("#queryStatus")).not().containsText("Running");
        // Cancel also stops a run whose value is asked for again.
        page.locator("#runQuery").click();
        prompt().fill("lots");
        page.locator("#confirmParameter").click();
        prompt().fill("1");
        page.locator("#confirmParameter").click();
        assertThat(page.locator("#dialog")).containsText("The value for :Low must be a number.");
        page.keyboard().press("Escape");
        assertThat(page.locator("#dialog")).isHidden();
        page.locator("#runQuery").click();
        prompt().fill("");
        page.locator("#confirmParameter").click();
        prompt().fill("2000");
        page.locator("#confirmParameter").click();
        // order_id >= NULL holds for no row.
        assertThat(page.locator("#resultsView")).containsText("No matching rows");
        // A run refused for another reason shows the message and asks for nothing again.
        answer("**/runs", 500, "{\"message\":\"The database is down.\"}");
        page.locator("#runQuery").click();
        page.locator("#confirmParameter").click();
        page.locator("#confirmParameter").click();
        assertThat(page.locator("#resultsView")).containsText("The database is down.");
        assertThat(page.locator("#dialog")).isHidden();
    }
    @Test
    protected void r14_aParameterAloneInAFieldCellOutputsTheValueEntered_asText() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "order_id");
        Locator blank = page.locator(".grid-column.blank input");
        blank.fill("Note: :Note");
        blank.press("Enter");
        assertThat(sql()).containsText(":Note");
        page.locator("#runQuery").click();
        assertThat(page.locator("#dialog")).containsText("VARCHAR");
        page.locator("#dialog [data-param]").fill("hello");
        page.locator("#confirmParameter").click();
        assertThat(page.locator("#resultsView tbody tr").first()).containsText("hello");
    }
}
