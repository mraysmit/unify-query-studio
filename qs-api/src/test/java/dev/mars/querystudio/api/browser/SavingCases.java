package dev.mars.querystudio.api.browser;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;
import io.restassured.http.ContentType;
import org.eclipse.microprofile.config.ConfigProvider;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static io.restassured.RestAssured.given;

/** UI concept specification, "Saving and opening queries" (checklist Q1–Q14). */
public abstract class SavingCases extends BrowserTest {

    /** Saves the open untitled query under this name and waits until it is listed. */
    static void saveAs(Page page, String name) {
        page.locator("#saveQuery").click();
        page.locator("#saveName").fill(name);
        page.locator("#confirmSave").click();
        assertThat(page.locator("#savedQueries .saved-query", new Page.LocatorOptions().setHasText(name))).isVisible();
    }

    Locator savedQuery(String name) {
        return page.locator("#savedQueries .saved-query", new Page.LocatorOptions().setHasText(name));
    }

    void ordersDesign() {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        addField("Customers", "name");
        addField("Orders", "total");
        cell(1, "c0").locator("input").fill("> 100");
        assertThat(sql()).containsText("> 100");
    }

    @Test
    protected void q1_aLostCreateAcknowledgementIsReconciledByWriteId() {
        ordersDesign();
        var name = unique("Receipt");
        var posted = new java.util.ArrayList<String>();
        page.route("**/api/v1/workspaces/*/editors/*/commands", route -> {
            var body = new tools.jackson.databind.ObjectMapper().readValue(route.request().postData(), java.util.Map.class);
            if (!"SAVE".equals(body.get("action")) || body.get("decision") == null) {
                route.resume();
                return;
            }
            posted.add((String) body.get("id"));
            var response = route.fetch();
            org.assertj.core.api.Assertions.assertThat(response.status()).isEqualTo(200);
            response.dispose();
            route.abort();
        });
        saveAs(page, name);
        assertThat(savedQuery(name)).hasCount(1);
        org.assertj.core.api.Assertions.assertThat(posted).hasSize(1).doesNotContainNull();
        fromFile("historyButton");
        assertThat(page.locator("#dialogBody .version")).hasCount(1);
    }

    @Test
    protected void q1_theFirstSaveAsksForANameAndListsTheQuery() {
        ordersDesign();
        String name = unique("Big orders");
        saveAs(page, name);
        assertThat(page.locator("#queryName")).hasText(name);
        assertThat(savedQuery(name)).hasClass(Pattern.compile("active"));
    }

    @Test
    protected void q2_openingASavedQueryRestoresItsDesignAndLayout() {
        ordersDesign();
        card("Orders").locator(".table-head").focus();
        page.keyboard().press("ArrowDown");
        page.keyboard().press("ArrowDown");
        String style = card("Orders").getAttribute("style");
        String name = unique("Layout");
        saveAs(page, name);
        reload();
        savedQuery(name).click();
        assertThat(card("Orders")).hasAttribute("style", style);
        assertThat(cell(1, "c0").locator("input")).hasValue("> 100");
        assertThat(page.locator("#queryName")).hasText(name);
    }

    @Test
    protected void q3_closingAnUnsavedTabAsksBeforeDiscardingIt() {
        ordersDesign();
        closeCurrentQuery();
        Locator dialog = page.locator("#dialog");
        assertThat(dialog.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Cancel"))).isVisible();
        assertThat(dialog.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Save & continue"))).isVisible();
        dialog.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Cancel")).click();
        assertThat(card("Orders")).isVisible();
        closeCurrentQuery();
        dialog.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Discard & continue")).click();
        assertThat(card("Orders")).hasCount(0);
        assertThat(page.locator("#emptyNewQuery")).isVisible();
    }

    @Test
    protected void q4_aNewerVersionSavedElsewhereIsNeverOverwritten() {
        ordersDesign();
        String name = unique("Contended");
        saveAs(page, name);
        String id = savedQuery(name).getAttribute("data-query");
        // Someone saves version 2 through the API meanwhile.
        Map<String, Object> body = new HashMap<>();
        body.put("name", name);
        body.put("connectionId", "northstar");
        body.put("sql", "SELECT \"Orders\".\"order_id\" FROM " + table("Orders"));
        body.put("baseVersion", 1);
        given().auth().oauth2(dev.mars.querystudio.api.Users.token("alice"))
                .contentType(ContentType.JSON).body(body).put(server + "api/queries/" + id).then().statusCode(200);
        addField("Customers", "city");
        page.locator("#saveQuery").click();
        Locator dialog = page.locator("#dialog");
        assertThat(dialog).containsText("newer version");
        dialog.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Save as a copy")).click();
        assertThat(savedQuery(name + " (copy)")).isVisible();
    }

    @Test
    protected void q5_aChangedSchemaIsMarkedWhenTheQueryOpens() throws Exception {
        String table = "Scratch_" + UUID.randomUUID().toString().substring(0, 8);
        execute("CREATE TABLE \"" + table + "\" (a INTEGER, b TEXT)");
        emptyDesign();
        page.locator("#refreshCatalog").click();
        addTable(table);
        addField(table, "a");
        addField(table, "b");
        String name = unique("Drifting");
        saveAs(page, name);
        execute("DROP TABLE \"" + table + "\"", "CREATE TABLE \"" + table + "\" (a INTEGER, c TEXT)");
        reload();
        savedQuery(name).click();
        assertThat(column(1)).hasClass(Pattern.compile("drift"));
        assertThat(column(1)).hasAttribute("title", Pattern.compile("no longer exists"));
        assertThat(page.locator("#driftNotice")).isVisible();
        execute("DROP TABLE \"" + table + "\"");
    }

    @Test
    protected void q6_theDescriptionIsSavedWithTheQuery() {
        ordersDesign();
        page.keyboard().press("F4");
        page.locator("#propDescription").fill("Customers with big orders");
        page.keyboard().press("F4");
        String name = unique("Described");
        saveAs(page, name);
        reload();
        savedQuery(name).click();
        page.keyboard().press("F4");
        assertThat(page.locator("#propDescription")).hasValue("Customers with big orders");
    }

    @Test
    protected void q7_ctrlSSavesANewVersionOfAnOpenQuery() {
        ordersDesign();
        String name = unique("Versioned");
        saveAs(page, name);
        addField("Customers", "city");
        page.locator("body").press("Control+s");
        assertThat(page.locator("#toast")).containsText("version 2");
        fromFile("historyButton");
        assertThat(page.locator("#dialog .version")).hasCount(2);
    }

    /** Changes the test database directly; the server's own connections are read-only. */
    static void execute(String... statements) throws Exception {
        String url = ConfigProvider.getConfig().getValue("qs.connections.northstar.jdbc-url", String.class);
        try (Connection c = DriverManager.getConnection(url); Statement s = c.createStatement()) {
            for (String sql : statements) {
                s.execute(sql);
            }
        }
    }

    Locator dialog() {
        return page.locator("#dialog");
    }

    Locator button(String name) {
        return dialog().getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName(name).setExact(true));
    }

    @Test
    protected void q8_ctrlSWhileEditingSqlSavesTheEditedSql() {
        ordersDesign();
        editSql();
        page.locator("#sqlEditor").fill("SELECT \"city\" FROM " + table("Customers"));
        page.locator("#sqlEditor").press("Control+s");
        String name = unique("Edited");
        page.locator("#saveName").fill(name);
        page.locator("#confirmSave").click();
        assertThat(savedQuery(name)).isVisible();
        reload();
        savedQuery(name).locator(".open-query").click();
        assertThat(cell(0, "field").locator("input")).hasValue("city");
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(1);
    }

    @Test
    protected void q8_saveClickedWhileEditingSqlSavesTheEditedSql() {
        ordersDesign();
        editSql();
        page.locator("#sqlEditor").fill("SELECT \"city\" FROM " + table("Customers"));
        page.locator("#saveQuery").click(); // leaving the editor starts applying the SQL; Save waits for it
        String name = unique("Clicked");
        page.locator("#saveName").fill(name);
        page.locator("#confirmSave").click();
        assertThat(savedQuery(name)).isVisible();
        reload();
        savedQuery(name).locator(".open-query").click();
        assertThat(cell(0, "field").locator("input")).hasValue("city");
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(1);
    }

    @Test
    protected void q15_aQuerySavedInSqlViewOpensInSqlView_andSavedFromTheDesignOpensInTheDesign() {
        ordersDesign();
        editSql();
        assertThat(page.locator("#sqlEditor")).isVisible();
        page.locator("#sqlEditor").press("Control+s");
        String name = unique("In SQL view");
        page.locator("#saveName").fill(name);
        page.locator("#confirmSave").click();
        assertThat(savedQuery(name)).isVisible();
        assertThat(page.locator("#sqlEditor")).isVisible(); // saving in SQL view stays in it
        reload();
        savedQuery(name).locator(".open-query").click();
        assertThat(page.locator("#sqlEditor")).isVisible();
        assertThat(page.locator("#sqlEditor")).hasValue(Pattern.compile("^SELECT .+\\sFROM .+", Pattern.DOTALL));
        assertThat(page.locator("#sqlEditor")).isFocused();
        page.keyboard().press("Escape");
        assertThat(page.locator("#sqlEditor")).isHidden();
        view("Design View");
        assertThat(cell(0, "field").locator("input")).isVisible();
        page.locator("#saveQuery").click();
        assertThat(toast()).containsText("Saved version 2.");
        reload();
        savedQuery(name).locator(".open-query").click();
        assertThat(cell(0, "field").locator("input")).isVisible();
        assertThat(page.locator("#sqlEditor")).isHidden();
    }

    @Test
    protected void q9_aSqlOnlyQueryIsSavedAndOpensAsSqlOnly() {
        emptyDesign();
        editSql();
        page.locator("#sqlEditor").fill("SELECT \"name\" FROM " + table("Customers") + " UNION SELECT \"name\" FROM " + table("Products"));
        page.locator("#sqlEditor").press("Control+Enter");
        assertThat(page.locator("#sqlOnlyNotice")).isVisible();
        String name = unique("Union");
        saveAs(page, name);
        reload();
        savedQuery(name).locator(".open-query").click();
        assertThat(page.locator("#sqlOnlyNotice")).isVisible();
        assertThat(page.locator("#sqlOnlyNotice")).containsText("SQL only.");
        assertThat(sql()).containsText("UNION");
    }

    @Test
    protected void q9_aSqlOnlyQueryWhoseSqlNoLongerReadsOpensAsSqlOnlyWithTheReason() throws Exception {
        String scratch = "Gone_" + UUID.randomUUID().toString().substring(0, 8);
        execute("CREATE TABLE \"" + scratch + "\" (a INTEGER)");
        emptyDesign();
        page.locator("#refreshCatalog").click();
        editSql();
        page.locator("#sqlEditor").fill("SELECT \"a\" FROM " + table(scratch) + " UNION SELECT \"a\" FROM " + table(scratch));
        page.locator("#sqlEditor").press("Control+Enter");
        assertThat(page.locator("#sqlOnlyNotice")).isVisible();
        String name = unique("Orphan");
        saveAs(page, name);
        execute("DROP TABLE \"" + scratch + "\"");
        reload();
        savedQuery(name).locator(".open-query").click();
        assertThat(page.locator("#queryName")).hasText(name);
        assertThat(page.locator("#sqlOnlyNotice")).containsText(scratch);
    }

    @Test
    protected void q10_saveSaysWhyItCannotSave() {
        emptyDesign();
        page.locator("body").press("Control+s");
        assertThat(toast()).hasText("Add fields to the grid before saving.");
        addTable("Orders");
        addField("Orders", "total");
        cell(0, "c0").locator("input").fill(">= 'lots");
        assertThat(cell(0, "c0").locator("input")).hasClass(Pattern.compile("criteria-error"));
        page.locator("#saveQuery").click();
        assertThat(toast()).hasText("Fix the marked problems before saving.");
    }

    @Test
    protected void q1_theNameAsksForIsTheQuerysOwn_anEmptyNameIsRefused_andEnterSaves() {
        ordersDesign();
        String name = unique("Named");
        Locator title = page.locator("#queryName");
        title.click();
        page.keyboard().press("Control+A");
        page.keyboard().type(name);
        page.keyboard().press("Enter");
        page.locator("#saveQuery").click();
        assertThat(page.locator("#saveName")).hasValue(name);
        page.locator("#saveName").fill("  ");
        page.locator("#confirmSave").click();
        assertThat(page.locator("#saveName")).isFocused();
        page.locator("#saveName").fill(name);
        page.locator("#saveName").press("Enter");
        assertThat(savedQuery(name)).isVisible();
    }

    @Test
    protected void q11_aSaveTheServerRefusesIsReported() {
        ordersDesign();
        page.locator("#saveQuery").click();
        page.locator("#saveName").fill(unique("Refused"));
        answer("**/api/v1/workspaces/*/editors/*/commands", 500, "{\"message\":\"The store is full.\"}");
        page.locator("#confirmSave").click();
        assertThat(toast()).hasText("The store is full.");
        assertThat(page.locator("#historyButton")).isDisabled();
        String name = unique("Accepted");
        saveAs(page, name);
        addField("Customers", "city");
        page.route("**/api/v1/workspaces/*/editors/*/commands", route -> {
            var input = new tools.jackson.databind.ObjectMapper().readTree(route.request().postData());
            if ("SAVE".equals(input.path("action").asString())) {
                route.fulfill(new com.microsoft.playwright.Route.FulfillOptions().setStatus(500)
                        .setContentType("application/json").setBody("{\"message\":\"The store is still full.\"}"));
            } else route.resume();
        });
        page.locator("body").press("Control+s");
        assertThat(toast()).hasText("The store is still full.");
    }

    @Test
    protected void q3_saveAndContinueSavesFirst_aNewQueryAsksForItsName() {
        ordersDesign();
        closeCurrentQuery();
        button("Save & continue").click();
        String name = unique("Continued");
        page.locator("#saveName").fill(name);
        page.locator("#confirmSave").click();
        assertThat(page.locator("#emptyNewQuery")).isVisible();
        assertThat(savedQuery(name)).isVisible();
        page.keyboard().press("Escape");
        // A saved query with changes is saved as a new version before the tab closes.
        savedQuery(name).locator(".open-query").click();
        assertThat(page.locator("#queryName")).hasText(name);
        addField("Customers", "city");
        closeCurrentQuery();
        button("Save & continue").click();
        assertThat(page.locator("#emptyNewQuery")).isVisible();
        page.keyboard().press("Escape");
        savedQuery(name).locator(".open-query").click();
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(3);
    }

    @Test
    protected void q4_openNewerVersionOpensTheVersionSavedElsewhere() {
        ordersDesign();
        String name = unique("Contended");
        saveAs(page, name);
        String id = savedQuery(name).getAttribute("data-query");
        Map<String, Object> body = new HashMap<>();
        body.put("name", name);
        body.put("connectionId", "northstar");
        body.put("sql", "SELECT \"Orders\".\"order_id\" FROM " + table("Orders"));
        body.put("baseVersion", 1);
        given().auth().oauth2(dev.mars.querystudio.api.Users.token("alice"))
                .contentType(ContentType.JSON).body(body).put(server + "api/queries/" + id).then().statusCode(200);
        addField("Customers", "city");
        page.locator("#saveQuery").click();
        button("Open newer version").click();
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(1);
        assertThat(cell(0, "field").locator("input")).hasValue("order_id");
    }

    @Test
    protected void q7_anOlderVersionOpensFromHistory_andSavingItRestoresIt() {
        ordersDesign();
        String name = unique("Restored");
        saveAs(page, name);
        addField("Customers", "city");
        page.locator("body").press("Control+s");
        assertThat(toast()).containsText("version 2");
        fromFile("historyButton");
        page.locator("#dialogBody").click(new Locator.ClickOptions().setPosition(2, 2)); // not on a version
        assertThat(dialog()).isVisible();
        page.locator("#dialog .version[data-version='1']").click();
        assertThat(toast()).hasText("Version 1 is open. Save to restore it as the newest version.");
        assertThat(page.locator("#queryTabs [role=tab]")).hasCount(1);
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(2);
        page.locator("body").press("Control+s");
        assertThat(toast()).hasText("Saved version 3.");
        fromFile("historyButton");
        assertThat(page.locator("#dialog .version")).hasCount(3);
    }

    @Test
    protected void q12_fileHistoryKeepsTheCurrentQueryWhenAChosenVersionIsUnavailable() {
        ordersDesign();
        String name = unique("History retry");
        saveAs(page, name);
        addField("Customers", "city");
        fromFile("backstageSave");
        assertThat(toast()).containsText("version 2");
        fromFile("historyButton");
        Locator first = page.locator("#dialog .version[data-version='1']");
        assertThat(first).isVisible();
        answer("**/editors/*/commands", 503, "{\"message\":\"Please retry history.\"}");
        first.click();
        assertThat(toast()).hasText("Please retry history.");
        assertThat(page.locator("#infoPage")).isVisible();
        assertThat(page.locator("#historyButton")).isFocused();
        page.locator("#historyButton").click();
        assertThat(first).isVisible();
        answer("**/editors/*/commands", 404, "{\"message\":\"Version 1 is no longer available.\"}");
        first.click();
        assertThat(toast()).containsText("Version 1 is no longer available");
        page.locator("#backstageBack").click();
        assertThat(page.locator("#queryName")).hasText(name);
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(3);
    }

    @Test
    protected void q12_fileHistoryCannotCoverAnotherFilePageAfterNavigatingAway() {
        ordersDesign();
        saveAs(page, unique("History navigation"));
        hold("/versions");
        fromFile("historyButton");
        waitUntilHeld();
        assertThat(page.locator("#historyButton")).isDisabled();
        page.locator("#openItem").click();
        page.waitForResponse("**/api/queries/*/versions", this::release).finished();
        assertThat(page.locator("#historyButton")).isEnabled();
        assertThat(dialog()).isHidden();
        assertThat(page.locator("#openPage")).isVisible();
        page.locator("#infoItem").click();
        page.locator("#historyButton").click();
        assertThat(page.locator("#dialog .version")).hasCount(1);
    }

    @Test
    protected void q12_aQueryOrHistoryThatCannotBeReadIsReported() {
        ordersDesign();
        String name = unique("Unreadable");
        saveAs(page, name);
        answer("**/api/queries/*/versions", 500, "{\"message\":\"The history is unavailable.\"}");
        fromFile("historyButton");
        assertThat(toast()).hasText("The history is unavailable.");
        page.keyboard().press("Escape");
        closeCurrentQuery();
        assertThat(page.locator("#emptyNewQuery")).isVisible();
        newDesignFromFile();
        page.keyboard().press("Escape");
        answer("**/api/v1/workspaces/*/editors/*/commands", 404, "");
        savedQuery(name).locator(".open-query").click();
        assertThat(toast()).hasText("The saved query could not be opened.");
        assertThat(page.locator("#queryName")).hasText("Untitled query");
    }

    @Test
    protected void q13_leavingThePageWithUnsavedChangesAsksFirst() {
        ordersDesign();
        var asked = new java.util.concurrent.atomic.AtomicReference<String>();
        page.onDialog(d -> { asked.set(d.type()); d.dismiss(); });
        page.close(new Page.CloseOptions().setRunBeforeUnload(true));
        page.waitForCondition(() -> asked.get() != null);
        org.assertj.core.api.Assertions.assertThat(asked.get()).isEqualTo("beforeunload");
        org.assertj.core.api.Assertions.assertThat(page.isClosed()).isFalse();
    }

    @Test
    protected void q14_clickingTheSavedQueryListOutsideAQueryOpensNothing() {
        ordersDesign();
        page.locator("#savedQueries").dispatchEvent("click");
        assertThat(dialog()).isHidden();
        assertThat(page.locator("#queryName")).hasText("Untitled query");
    }

    @Test
    protected void q5_aDroppedTableAndAChangedTypeAreMarkedWithTheReason() throws Exception {
        String table = "Scratch_" + UUID.randomUUID().toString().substring(0, 8);
        execute("CREATE TABLE \"" + table + "\" (a INTEGER, b INTEGER)");
        emptyDesign();
        page.locator("#refreshCatalog").click();
        addTable(table);
        addField(table, "a");
        addField(table, "b");
        String name = unique("Typed");
        saveAs(page, name);
        execute("DROP TABLE \"" + table + "\"", "CREATE TABLE \"" + table + "\" (a INTEGER, b VARCHAR(10))");
        reload();
        savedQuery(name).locator(".open-query").click();
        assertThat(column(1)).hasAttribute("title", Pattern.compile("was " + onEach("BIGINT", "INTEGER") + " when the query was saved and is now VARCHAR"));
        execute("DROP TABLE \"" + table + "\"");
        reload();
        savedQuery(name).locator(".open-query").click();
        assertThat(card(table)).hasClass(Pattern.compile("drift"));
        assertThat(page.locator("#driftNotice")).containsText("The table " + onEach("", "public.") + table + " no longer exists.");
    }
}
