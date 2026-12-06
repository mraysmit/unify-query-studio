package com.unify.querystudio.server.ui;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;
import com.unify.querystudio.server.NorthstarConnection;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import io.restassured.http.ContentType;
import org.eclipse.microprofile.config.ConfigProvider;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static io.restassured.RestAssured.given;

/** UI concept specification, "Saving and opening queries" (checklist Q1–Q7). */
@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class SavingTest extends BrowserTest {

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
    void q1_theFirstSaveAsksForANameAndListsTheQuery() {
        ordersDesign();
        String name = unique("Big orders");
        saveAs(page, name);
        assertThat(page.locator("#queryName")).hasText(name);
        assertThat(savedQuery(name)).hasClass(Pattern.compile("active"));
    }

    @Test
    void q2_openingASavedQueryRestoresItsDesignAndLayout() {
        ordersDesign();
        card("Orders").locator(".table-head").focus();
        page.keyboard().press("ArrowDown");
        page.keyboard().press("ArrowDown");
        String style = card("Orders").getAttribute("style");
        String name = unique("Layout");
        saveAs(page, name);
        page.reload();
        savedQuery(name).click();
        assertThat(card("Orders")).hasAttribute("style", style);
        assertThat(cell(1, "c0").locator("input")).hasValue("> 100");
        assertThat(page.locator("#queryName")).hasText(name);
    }

    @Test
    void q3_unsavedChangesAskBeforeANewQuery() {
        ordersDesign();
        page.locator("#newQuery").click();
        Locator dialog = page.locator("#dialog");
        assertThat(dialog.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Cancel"))).isVisible();
        assertThat(dialog.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Save & continue"))).isVisible();
        dialog.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Cancel")).click();
        assertThat(card("Orders")).isVisible();
        page.locator("#newQuery").click();
        dialog.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Discard & continue")).click();
        assertThat(card("Orders")).hasCount(0);
        assertThat(page.locator("#queryName")).hasText("Untitled query");
        assertThat(page.locator("#addTables")).isVisible();
    }

    @Test
    void q4_aNewerVersionSavedElsewhereIsNeverOverwritten() {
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
        given().auth().oauth2(io.quarkus.test.oidc.server.OidcWiremockTestResource.getAccessToken("alice", Set.of("user")))
                .contentType(ContentType.JSON).body(body).put(root + "api/queries/" + id).then().statusCode(200);
        addField("Customers", "city");
        page.locator("#saveQuery").click();
        Locator dialog = page.locator("#dialog");
        assertThat(dialog).containsText("newer version");
        dialog.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Save as a copy")).click();
        assertThat(savedQuery(name + " (copy)")).isVisible();
    }

    @Test
    void q5_aChangedSchemaIsMarkedWhenTheQueryOpens() throws Exception {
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
        page.reload();
        savedQuery(name).click();
        assertThat(column(1)).hasClass(Pattern.compile("drift"));
        assertThat(column(1)).hasAttribute("title", Pattern.compile("no longer exists"));
        assertThat(page.locator("#driftNotice")).isVisible();
        execute("DROP TABLE \"" + table + "\"");
    }

    @Test
    void q6_theDescriptionIsSavedWithTheQuery() {
        ordersDesign();
        page.keyboard().press("F4");
        page.locator("#propDescription").fill("Customers with big orders");
        page.keyboard().press("F4");
        String name = unique("Described");
        saveAs(page, name);
        page.reload();
        savedQuery(name).click();
        page.keyboard().press("F4");
        assertThat(page.locator("#propDescription")).hasValue("Customers with big orders");
    }

    @Test
    void q7_ctrlSSavesANewVersionOfAnOpenQuery() {
        ordersDesign();
        String name = unique("Versioned");
        saveAs(page, name);
        addField("Customers", "city");
        page.locator("body").press("Control+s");
        assertThat(page.locator("#toast")).containsText("version 2");
        page.locator("#historyButton").click();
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
}
