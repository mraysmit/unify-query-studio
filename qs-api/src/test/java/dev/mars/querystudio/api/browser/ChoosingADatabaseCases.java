package dev.mars.querystudio.api.browser;

import com.microsoft.playwright.Locator;
import io.quarkus.test.junit.QuarkusTestProfile;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/**
 * UI concept specification, "Choosing a connection" (C11–C19): File › Open lists the databases as Access's does, and
 * the title bar's database name opens that list. On a server with a second database the user may use.
 */
public abstract class ChoosingADatabaseCases extends BrowserTest {

    public static class TwoDatabases implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of(
                    "qs.connections.copy.name", "Northstar PostgreSQL",
                    "qs.connections.copy.dialect", "postgresql",
                    "qs.connections.copy.jdbc-url", "${qs.connections.northstar-pg.jdbc-url}",
                    "qs.connections.copy.use-roles", "user",
                    "qs.connections.copy.run-roles", "user");
        }
    }

    Locator databases() {
        return page.locator("#openPage .connection");
    }

    Locator database(String name) {
        return databases().filter(new Locator.FilterOptions().setHasText(name));
    }

    @Test
    protected void c11_fileOpenListsTheDatabases_andChoosingAnotherOpensIt_askingFirstOverUnsavedChanges() {
        emptyDesign();
        fromFile("openItem");
        assertThat(page.locator("#openPage h2")).hasText(new String[]{"Databases", "Queries"});
        assertThat(databases()).hasCount(1);
        assertThat(page.locator("#openPage")).not().containsText("Northstar sample");
        assertThat(database("Northstar PostgreSQL")).not().hasAttribute("aria-current", "true");
        assertThat(database("Northstar PostgreSQL")).not().containsText("open now");
        // The open one: nothing changes.
        openSample("northstar");
        assertThat(page.locator("#backstage")).isHidden();
        assertThat(page.locator("#addTables")).isHidden();
        // Over unsaved changes it asks first; Cancel keeps the query and the database.
        addTable("Customers");
        fromFile("openItem");
        database("Northstar PostgreSQL").click();
        assertThat(page.locator("#dialogTitle")).hasText("Unsaved changes");
        page.locator("#dialogFoot [data-close]").click();
        assertThat(page.locator("#databaseName")).hasText("Northstar sample");
        assertThat(card("Customers")).isVisible();
        // Discarded, the other database opens as the start screen opens one, and is the one opened next visit.
        fromFile("openItem");
        database("Northstar PostgreSQL").click();
        page.locator("#discardContinue").click();
        assertThat(page.locator("#databaseName")).hasText("Northstar PostgreSQL");
        assertThat(page.locator("#addTables")).isVisible();
        assertThat(page.locator("#cards .table-card")).hasCount(0);
        assertThat(page.locator("#catalog [data-table='Customers']")).isVisible();
        reload();
        assertThat(page.locator("#databaseName")).hasText("Northstar PostgreSQL");
        fromFile("openItem");
        assertThat(database("Northstar PostgreSQL")).hasAttribute("aria-current", "true");
        assertThat(database("Northstar PostgreSQL")).containsText("open now");
        database("Northstar PostgreSQL").click();
        assertThat(page.locator("#backstage")).isHidden();
    }

    @Test
    protected void c12_theTitleBarsDatabaseNameOpensTheList() {
        emptyDesign();
        Locator name = page.locator(".title-bar #databaseName");
        assertThat(name).hasAttribute("title", "Choose a database (File › Open)");
        name.click();
        assertThat(page.locator("#backstage")).isVisible();
        assertThat(page.locator("#openItem")).hasAttribute("aria-current", "page");
        assertThat(page.locator("#openItem")).isFocused();
        assertThat(databases()).hasCount(1);
        assertThat(page.locator("#openDatabases [data-connection=northstar]")).hasCount(0);
        page.keyboard().press("Escape");
        assertThat(page.locator("#backstage")).isHidden();
    }

    @Test
    protected void c18_allUnsavedChangesActionsFitAt320Pixels() {
        emptyDesign();
        addTable("Customers");
        page.setViewportSize(320, 640);
        choose("Northstar PostgreSQL");
        assertThat(page.locator("#dialogTitle")).hasText("Unsaved changes");
        for (Locator button : page.locator("#dialogFoot button").all()) {
            assertThat(button).isInViewport(new com.microsoft.playwright.assertions.LocatorAssertions.IsInViewportOptions().setRatio(1));
        }
        page.locator("#dialogFoot [data-close]").click();
        assertThat(card("Customers")).isVisible();
    }

    @Test
    protected void c13_leavingThePageAlsoProtectsAnUnfinishedDraft() {
        emptyDesign();
        editSql();
        String draft = "SELECT name FROM Customers WHERE";
        page.locator("#sqlEditor").fill(draft);
        assertThat(page.locator("#sqlNotice")).isVisible();
        var asked = new java.util.concurrent.atomic.AtomicReference<String>();
        page.onDialog(d -> { asked.set(d.type()); d.dismiss(); });
        page.close(new com.microsoft.playwright.Page.CloseOptions().setRunBeforeUnload(true));
        page.waitForCondition(() -> asked.get() != null);
        org.assertj.core.api.Assertions.assertThat(asked.get()).isEqualTo("beforeunload");
        assertThat(page.locator("#sqlEditor")).hasValue(draft);
    }

    private void choose(String name) {
        page.locator("#databaseName").click();
        database(name).click();
    }

    @Test
    protected void c13_unfinishedSqlNeedsAnExplicitDiscard_evenWhileItIsBeingParsed() {
        emptyDesign();
        editSql();
        String draft = "SELECT name FROM Customers WHERE";
        hold("sql:parse");
        page.locator("#sqlEditor").fill(draft);
        page.locator("#databaseName").click();
        waitUntilHeld();
        database("Northstar PostgreSQL").click();
        release();
        assertThat(page.locator("#dialogTitle")).hasText("Unsaved changes");
        assertThat(page.locator("#saveContinue")).isDisabled();
        assertThat(page.locator("#dialogBody")).containsText("SQL");
        page.locator("#dialogFoot [data-close]").click();
        assertThat(page.locator("#sqlEditor")).hasValue(draft);
        assertThat(page.locator("#databaseName")).hasText("Northstar sample");
        choose("Northstar PostgreSQL");
        page.locator("#discardContinue").click();
        assertThat(page.locator("#catalog [data-schema='public']")).not().hasCount(0);
    }

    @Test
    protected void c14_cancellingAnOpeningKeepsTheOldDatabaseAndIgnoresLateTables() {
        emptyDesign();
        hold("/copy/catalog");
        choose("Northstar PostgreSQL");
        waitUntilHeld();
        assertThat(page.locator("#databaseName")).hasText("Northstar sample");
        assertThat(page.locator("#openingDatabase")).containsText("Northstar PostgreSQL");
        page.keyboard().press("Escape");
        addTable("Customers");
        page.waitForResponse("**/copy/catalog", this::release).finished();
        assertThat(page.locator("#catalog [data-table='Customers']")).isVisible();
        assertThat(page.locator("#catalog [data-schema]")).hasCount(0);
        assertThat(card("Customers")).isVisible();
        choose("Northstar PostgreSQL");
        assertThat(page.locator("#dialogTitle")).hasText("Unsaved changes");
    }

    @Test
    protected void c14_cancelAndRetryBeforeTheFirstAnswerArrives() {
        emptyDesign();
        hold("/copy/catalog");
        choose("Northstar PostgreSQL");
        waitUntilHeld();
        assertThat(page.locator("#openingDatabase")).isVisible();
        page.locator("#openingDatabase button").click();
        // Hold the second attempt too. The first must not dismiss the second's progress dialog.
        page.evaluate("() => { window.firstCall = window.heldCalls.shift(); }");
        hold("/copy/catalog");
        choose("Northstar PostgreSQL");
        waitUntilHeld();
        page.waitForResponse("**/copy/catalog", () -> page.evaluate("() => window.firstCall()")).finished();
        assertThat(page.locator("#openingDatabase")).isVisible();
        release();
        assertThat(page.locator("#catalog [data-schema='public']")).not().hasCount(0);
    }

    @Test
    protected void c15_aFailedSwitchKeepsTheQueryDirtyAndRemembersTheWorkingDatabase() {
        emptyDesign();
        addTable("Customers");
        answer("**/copy/catalog", 502, "{\"message\":\"Database unavailable.\"}");
        choose("Northstar PostgreSQL");
        page.locator("#discardContinue").click();
        assertThat(toast()).containsText("Database unavailable.");
        assertThat(page.locator("#databaseName")).hasText("Northstar sample");
        assertThat(card("Customers")).isVisible();
        choose("Northstar PostgreSQL");
        assertThat(page.locator("#dialog")).isVisible();
        cut("**/copy/catalog");
        page.locator("#discardContinue").click();
        assertThat(toast()).containsText("server could not be reached");
        assertThat(page.locator("#openingDatabase")).isHidden();
        assertThat(card("Customers")).isVisible();
        reload();
        assertThat(page.locator("#databaseName")).hasText("Northstar sample");
    }

    @Test
    protected void c15_anUnavailableRememberedDatabaseReturnsToTheChooser() {
        emptyDesign();
        answer("**/northstar/catalog", 502, "{\"message\":\"Database unavailable.\"}");
        reload();
        assertThat(page.locator("#startCard")).isVisible();
        assertThat(toast()).containsText("Database unavailable.");
        reload();
        assertThat(page.locator("#startCard")).isVisible();
        page.locator("#connectionList [data-connection='copy']").click();
        assertThat(page.locator("#catalog [data-schema='public']")).not().hasCount(0);
    }

    @Test
    protected void c16_switchingClearsThePreviousSearchAndLateRefreshCannotReplaceTheNewTables() {
        emptyDesign();
        page.locator("#tableSearch").fill("cust");
        hold("/northstar/catalog");
        page.locator("#refreshCatalog").click();
        waitUntilHeld();
        choose("Northstar PostgreSQL");
        assertThat(page.locator("#catalog [data-schema='public']")).not().hasCount(0);
        assertThat(page.locator("#tableSearch")).hasValue("");
        page.waitForResponse("**/northstar/catalog", this::release).finished();
        assertThat(page.locator("#catalog [data-schema='public'][data-table='Orders']")).isVisible();
    }

    @Test
    protected void c17_tabStaysInFileAndEscapeReturnsToTheTitleButton() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        SavingCases.saveAs(page, unique("Focus"));
        page.locator("#databaseName").click();
        Locator queries = page.locator("#openList .open-query");
        databases().last().focus();
        page.keyboard().press("Tab");
        assertThat(queries.first()).isFocused();
        queries.last().focus();
        page.keyboard().press("Tab");
        assertThat(page.locator("#backstageBack")).isFocused();
        page.keyboard().press("Shift+Tab");
        assertThat(queries.last()).isFocused();
        page.keyboard().press("Escape");
        assertThat(page.locator("#databaseName")).isFocused();

        // With an empty library, the last database is the last control in File.
        fromFile("newProject");
        page.locator("#projectName").fill("Empty library");
        page.locator("#confirmProject").click();
        assertThat(page.locator("#projectTitle")).containsText("Empty library");
        page.locator("#databaseName").click();
        assertThat(queries).hasCount(0);
        databases().last().focus();
        page.keyboard().press("Tab");
        assertThat(page.locator("#backstageBack")).isFocused();
        page.keyboard().press("Shift+Tab");
        assertThat(databases().last()).isFocused();
        page.keyboard().press("Escape");
        assertThat(page.locator("#databaseName")).isFocused();
        page.locator("#databaseName").click();
        openSample("northstar");
        assertThat(page.locator("#databaseName")).isFocused();
    }

    @Test
    protected void c18_savedQueriesAreLegible() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        choose("Northstar PostgreSQL");
        page.locator("#saveContinue").click();
        page.locator("#saveName").fill(unique("Customers"));
        page.locator("#confirmSave").click();
        assertThat(page.locator("#catalog [data-schema='public']")).not().hasCount(0);
        page.locator("#databaseName").click();
        openSample("northstar");
        assertThat(page.locator("#catalog [data-table='Customers']:not([data-schema])")).isVisible();
        fromFile("openItem");
        Locator query = page.locator("#openList .open-query").first();
        assertThat(query).isVisible();
        assertThat(toast()).hasCSS("opacity", "0"); // wait until the save notification has finished fading
        org.assertj.core.api.Assertions.assertThat(page.evaluate(KeyboardCases.TEXT_CONTRAST)).isEqualTo(java.util.List.of());
    }

    @Test
    protected void c18_theDatabaseListFitsAt320Pixels() {
        emptyDesign();
        fromFile("openItem");
        page.setViewportSize(320, 640);
        for (String selector : new String[]{"#openPage", "#openDatabases"}) {
            org.assertj.core.api.Assertions.assertThat(page.locator(selector).evaluate("e => e.scrollWidth <= e.clientWidth")).isEqualTo(true);
        }
        assertThat(database("Northstar PostgreSQL")).isInViewport();
    }

    @Test
    protected void c19_aLateTablePreviewCannotOpenInTheNewDatabase() {
        emptyDesign();
        hold("/runs");
        page.locator("#catalog [data-table='Customers']").dblclick();
        waitUntilHeld();
        choose("Northstar PostgreSQL");
        assertThat(page.locator("#catalog [data-schema='public']")).not().hasCount(0);
        page.waitForResponse("**/runs", this::release).finished();
        assertThat(page.locator("#tableView")).isHidden();
        assertThat(page.locator("#tableTabs")).isEmpty();
    }

    @Test
    protected void c19_aLateRunCannotReplaceTheNewQueryResults() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        hold("/runs");
        page.locator("#runQuery").click();
        waitUntilHeld();
        choose("Northstar PostgreSQL");
        page.locator("#discardContinue").click();
        assertThat(page.locator("#catalog [data-schema='public']")).not().hasCount(0);
        page.waitForResponse("**/runs", this::release).finished();
        assertThat(page.locator("#queryStatus")).hasText("Ready to run");
        assertThat(page.locator("#resultsView table")).hasCount(0);
        assertThat(page.locator("#runLabel")).hasText("Run");
    }

    @Test
    protected void c15_aFailedSavedQueryListAlsoKeepsTheWorkingDatabase() {
        emptyDesign();
        answer("**/api/queries", 503, "{\"message\":\"Saved queries unavailable.\"}");
        choose("Northstar PostgreSQL");
        assertThat(toast()).containsText("Saved queries unavailable.");
        assertThat(page.locator("#databaseName")).hasText("Northstar sample");
        assertThat(page.locator("#catalog [data-table='Customers']")).isVisible();
    }

    @Test
    protected void c13_saveCannotSilentlySubstituteThePreviousDesignForAnInvalidDraft() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        assertThat(sql()).containsText("name");
        editSql();
        String draft = "SELECT name FROM Customers WHERE";
        page.locator("#sqlEditor").fill(draft);
        page.locator("#saveQuery").click();
        assertThat(toast()).containsText("SQL");
        assertThat(page.locator("#dialog")).isHidden();
        assertThat(page.locator("#sqlEditor")).hasValue(draft);
    }

    @Test
    protected void c14_cancelDuringAutomaticReopenReturnsToTheChooserImmediately() {
        emptyDesign();
        page.addInitScript("""
                const send = window.fetch;
                window.fetch = (path, options) => String(path).endsWith('/northstar/catalog')
                  ? new Promise(resolve => { window.resumeCatalog = () => resolve(send(path, options)); })
                  : send(path, options);
                """);
        reload();
        assertThat(page.locator("#openingDatabase")).isVisible();
        page.keyboard().press("Escape");
        assertThat(page.locator("#startCard")).isVisible();
        page.locator("#connectionList [data-connection='copy']").click();
        assertThat(page.locator("#catalog [data-schema='public']")).not().hasCount(0);
        page.waitForResponse("**/northstar/catalog", () -> page.evaluate("() => window.resumeCatalog()")).finished();
        reload();
        assertThat(page.locator("#databaseName")).hasText("Northstar PostgreSQL");
    }

    @Test
    protected void c17_theStartCardKeepsFocusOutOfTheDesigner() {
        signIn();
        page.locator("#databaseName").focus();
        assertThat(page.locator("#databaseName")).not().isFocused();
    }

    @Test
    protected void t7_switchingWithTwoDraftsIsAtomicOnCancelFailureAndSuccess() {
        emptyDesign();
        addTable("Customers");
        newDesignFromFile();
        page.keyboard().press("Escape");
        addTable("Orders");
        Locator tabs = page.locator("#queryTabs [role=tab]");
        for (String outcome : new String[]{"cancel", "failure", "success"}) {
            if (outcome.equals("failure")) answer("**/copy/catalog", 502, "{\"message\":\"Database unavailable.\"}");
            choose("Northstar PostgreSQL");
            assertThat(card("Customers")).isVisible();
            page.locator("#discardContinue").click();
            assertThat(card("Orders")).isVisible();
            if (outcome.equals("cancel")) page.locator("#dialogFoot [data-close]").click();
            else page.locator("#discardContinue").click();
            if (outcome.equals("failure")) assertThat(toast()).containsText("Database unavailable.");
            if (!outcome.equals("success")) {
                assertThat(tabs).hasCount(2);
                assertThat(page.locator("#databaseName")).hasText("Northstar sample");
            }
        }
        assertThat(page.locator("#databaseName")).hasText("Northstar PostgreSQL");
        assertThat(tabs).hasCount(1);
        assertThat(page.locator("#cards .table-card")).hasCount(0);
    }

    @Test
    protected void c19_switchingWaitsForTheSourceCommandAndAnExplicitDiscard() {
        emptyDesign();
        hold("/edits");
        addSourceFromPane("Customers");
        waitUntilHeld();
        choose("Northstar PostgreSQL");
        assertThat(page.locator("#catalog [data-schema='public']")).hasCount(0);
        page.waitForResponse("**/edits", this::release).finished();
        page.locator("#discardContinue").click();
        assertThat(page.locator("#catalog [data-schema='public']")).not().hasCount(0);
        assertThat(card("Customers")).isHidden();
    }

    @Test
    protected void c19_aSavedQueryStillLoadingCannotReplaceTheNewDesign() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        String name = unique("Late query");
        SavingCases.saveAs(page, name);
        closeCurrentQuery();
        assertThat(page.locator("#emptyNewQuery")).isVisible();
        newDesignFromFile();
        assertThat(page.locator("#queryName")).hasText("Untitled query");
        hold("sql:parse");
        page.locator("#savedQueries .open-query").filter(new Locator.FilterOptions().setHasText(name)).click();
        waitUntilHeld();
        choose("Northstar PostgreSQL");
        assertThat(page.locator("#catalog [data-schema='public']")).not().hasCount(0);
        addTable("Orders");
        page.waitForResponse("**/sql:parse", this::release).finished();
        // A new edit must still be applied to the new database's query.
        addTable("Products");
        assertThat(card("Orders")).isVisible();
        assertThat(card("Customers")).isHidden();
    }
}
