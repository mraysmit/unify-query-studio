package com.unify.querystudio.server.unifyui;

import com.microsoft.playwright.Locator;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import org.eclipse.microprofile.config.ConfigProvider;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/** The Connecting checklist items on PostgreSQL, and those only a database with schemas has. */
@QuarkusTest
@TestProfile(OnPostgresql.class)
class ConnectingOnPostgresqlTest extends ConnectingTest {

    @Test
    void c7_theTableListNamesEachTablesSchema_andATableIsAddedByItsSchemaAndName() {
        emptyDesign();
        Locator customers = page.locator("#catalog [data-table='Customers']");
        assertThat(customers).hasAttribute("data-schema", "public");
        assertThat(customers).containsText("public.Customers");
        page.locator("#tableSearch").fill("public.cust");
        assertThat(page.locator("#catalog [data-table]")).hasCount(1);
        page.locator("#tableSearch").fill("");
        addTable("Customers");
        addTable("Orders");
        assertThat(page.locator("#connections .join")).hasCount(1);
        addField("Customers", "name");
        assertThat(sql()).containsText("FROM \"public\".\"Customers\"");
    }

    @Test
    void c8_aSchemaNamedQueriesIsLeftOutOfTheTableList_andTheSidebarSaysWhy() throws Exception {
        String url = ConfigProvider.getConfig().getValue("qs.connections.northstar.jdbc-url", String.class);
        try (Connection c = DriverManager.getConnection(url)) {
            c.createStatement().execute("CREATE SCHEMA IF NOT EXISTS queries");
            c.createStatement().execute("CREATE TABLE IF NOT EXISTS queries.\"Reports\" (id integer)");
        }
        emptyDesign();
        assertThat(page.locator("#catalog [data-schema='queries']")).hasCount(0);
        assertThat(page.locator("#catalogNotices")).containsText("saved queries");
    }
}
