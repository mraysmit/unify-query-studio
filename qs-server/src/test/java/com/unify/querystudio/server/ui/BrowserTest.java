package com.unify.querystudio.server.ui;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.options.AriaRole;
import io.quarkus.test.common.http.TestHTTPResource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;

import java.net.URL;
import java.util.UUID;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/**
 * Drives the designer page in a real browser (Chromium, through Playwright). Each test gets a fresh
 * browser context, so no cookies or local storage carry over, and signs in through the test identity
 * provider's login page as a user would.
 */
abstract class BrowserTest {

    static Playwright playwright;
    static Browser browser;

    @TestHTTPResource("/")
    URL root;

    BrowserContext context;
    Page page;

    @BeforeAll
    static void launch() {
        playwright = Playwright.create();
        browser = playwright.chromium().launch();
    }

    @AfterAll
    static void close() {
        if (playwright != null) {
            playwright.close();
        }
    }

    @BeforeEach
    void open() {
        context = browser.newContext(new Browser.NewContextOptions().setViewportSize(1440, 1000)
                .setPermissions(java.util.List.of("clipboard-read", "clipboard-write")));
        context.setDefaultTimeout(10_000);
        page = context.newPage();
    }

    @AfterEach
    void closeContext() {
        context.close();
    }

    /** Opens the designer and signs in on the identity provider's page; the start card shows. */
    void signIn() {
        page.navigate(root.toString());
        page.locator("#login").click();
        assertThat(page.locator("#startCard")).isVisible();
    }

    /** Signs in and picks the Northstar connection; a new query opens with the Add Tables pane. */
    void openNorthstar() {
        signIn();
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Northstar sample")).click();
        assertThat(page.locator("#addTables")).isVisible();
    }

    /** Opens Northstar and closes the Add Tables pane, leaving an empty design. */
    void emptyDesign() {
        openNorthstar();
        page.keyboard().press("Escape");
        assertThat(page.locator("#addTables")).isHidden();
    }

    /** Adds a table from the sidebar list and waits for its card. */
    Locator addTable(String table) {
        page.locator("#catalog [data-table='" + table + "']").click();
        Locator card = card(table);
        assertThat(card).isVisible();
        return card;
    }

    Locator card(String alias) {
        return page.locator(".table-card[data-alias='" + alias + "']");
    }

    Locator field(String alias, String field) {
        return card(alias).locator(".table-field[data-field='" + field + "']");
    }

    /** Double-clicks a field so it becomes a grid column. */
    void addField(String alias, String field) {
        field(alias, field).dblclick();
    }

    /** The grid column at this position (0-based). */
    Locator column(int index) {
        return page.locator(".grid-column").nth(index);
    }

    Locator cell(int column, String row) {
        return column(column).locator("[data-row='" + row + "']");
    }

    /** The SQL tab's text once the design has compiled. */
    Locator sql() {
        return page.locator("#sqlCode");
    }

    /** The Northstar connection's database: sqlite, or postgresql under {@link OnPostgresql}. */
    static String dialect() {
        return org.eclipse.microprofile.config.ConfigProvider.getConfig()
                .getValue("qs.connections.northstar.dialect", String.class);
    }

    /** A table as the connection's SQL names it: {@code "Orders"}, or {@code "public"."Orders"} on PostgreSQL. */
    static String table(String name) {
        return (dialect().equals("postgresql") ? "\"public\"." : "") + "\"" + name + "\"";
    }

    /** What the database under test writes or reports, where SQLite and PostgreSQL differ. */
    static String onEach(String sqlite, String postgresql) {
        return dialect().equals("postgresql") ? postgresql : sqlite;
    }

    static String unique(String name) {
        return name + " " + UUID.randomUUID().toString().substring(0, 8);
    }
}
