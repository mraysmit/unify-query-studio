package com.unify.querystudio.server.unifyui;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.MouseButton;
import com.unify.querystudio.server.NorthstarConnection;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.junit.jupiter.api.Test;

import java.util.regex.Pattern;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/**
 * The Unify page's shortcut menus, brought over from the Access page item for item (checklist U2), with renaming and
 * deleting saved queries (U3) and the results' menus (U4).
 */
@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class UnifyMenuTest extends BrowserTest {

    static final Pattern GREYED = Pattern.compile("\\bgreyed\\b");

    Locator menu() {
        return page.locator("#contextMenu");
    }

    Locator submenu() {
        return page.locator("#contextSubmenu");
    }

    Locator items() {
        return menu().locator("[role^=menuitem]");
    }

    Locator item(String label) {
        return menu().locator("[role^=menuitem][aria-label='" + label + "']");
    }

    Locator subitem(String label) {
        return submenu().locator("[role^=menuitem][aria-label='" + label + "']");
    }

    void rightClick(Locator target) {
        target.click(new Locator.ClickOptions().setButton(MouseButton.RIGHT));
    }

    void rightClickUpperPane() {
        page.locator("#canvasViewport").click(new Locator.ClickOptions().setButton(MouseButton.RIGHT).setPosition(600, 20));
    }

    /** The clipboard's text, its line ends as written: on Windows the browser gives \r\n back for \n. */
    String clipboard() {
        return ((String) page.evaluate("navigator.clipboard.readText()")).replace("\r\n", "\n");
    }

    /** A saved query's row by its whole name (letters, digits and spaces: the browser runs the pattern). */
    Locator savedRow(String name) {
        return page.locator("#savedQueries .saved-query", new Page.LocatorOptions().setHasText(Pattern.compile("^" + name + "$")));
    }

    @Test
    void u2_aMenuShowsAccesssSeparatorsAndKeys_greysWhatCannotBeDone_opensSubmenus_andMarksWhatIsOn() {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        addField("Customers", "name");
        rightClick(page.locator("#connections .join-label").first());
        assertThat(items()).hasText(new String[] {"Join Properties", "Delete"});
        assertThat(item("Delete")).hasAttribute("data-key", "Del");
        page.keyboard().press("Escape");
        rightClickUpperPane();
        assertThat(menu().locator("[role=separator]")).hasCount(5);
        item("Query Type").focus();
        page.keyboard().press("ArrowRight");
        assertThat(submenu().locator("[role^=menuitem]")).hasText(new String[] {
                "Select Query", "Crosstab Query", "Make Table Query…", "Update Query", "Append Query…", "Delete Query"});
        assertThat(subitem("Make Table Query…")).hasClass(GREYED);
        page.keyboard().press("ArrowDown");
        page.keyboard().press("ArrowDown"); // past the greyed items, round to the first
        assertThat(subitem("Select Query")).isFocused();
        page.keyboard().press("ArrowLeft");
        assertThat(submenu()).isHidden();
        item("Query Type").click();
        subitem("Make Table Query…").click(new Locator.ClickOptions().setForce(true)); // greyed: nothing happens
        assertThat(submenu()).isVisible();
        page.keyboard().press("Escape");
        assertThat(submenu()).isHidden();
        page.keyboard().press("Enter");
        subitem("Crosstab Query").click();
        assertThat(page.locator("#toggleCrosstab")).hasAttribute("aria-pressed", "true");
        rightClickUpperPane();
        item("Query Type").hover();
        item("Relationships…").hover(); // pointing at another item closes the submenu
        assertThat(submenu()).isHidden();
        item("Query Type").hover();
        subitem("Select Query").click();
        assertThat(page.locator("#toggleCrosstab")).hasAttribute("aria-pressed", "false");
        rightClick(cell(0, "c0").locator("input"));
        assertThat(item("Totals")).hasAttribute("aria-checked", "true"); // still a totals query, as Select left it
        assertThat(item("Table Names")).hasAttribute("aria-checked", "true");
        item("Totals").click();
        rightClick(cell(0, "c0").locator("input"));
        assertThat(item("Totals")).hasAttribute("aria-checked", "false");
    }

    @Test
    void u2_theUpperPanesMenuIsAccesss_withTheViewsAsTheOutputPanelsTabs() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        rightClickUpperPane();
        assertThat(items()).hasText(new String[] {"SQL View", "Datasheet View", "Show Table…", "Parameters…", "Query Type", "SQL Specific",
                "Relationships…", "Properties…", "Close"});
        item("Datasheet View").click();
        assertThat(page.locator("#resultsView .result-table")).isVisible();
        rightClickUpperPane();
        item("SQL View").click();
        assertThat(page.locator("#sqlView")).isVisible();
        rightClickUpperPane();
        item("Show Table…").click();
        assertThat(page.locator("#addTables")).isVisible();
        page.keyboard().press("Escape");
        rightClickUpperPane();
        item("Parameters…").click();
        assertThat(page.locator("#dialogTitle")).hasText("Query Parameters");
        page.keyboard().press("Escape");
        rightClickUpperPane();
        item("Relationships…").click();
        assertThat(page.locator("#dialogTitle")).hasText("Relationships");
        page.keyboard().press("Escape");
        rightClickUpperPane();
        item("SQL Specific").click();
        assertThat(subitem("Pass-Through")).hasClass(GREYED);
        subitem("Union").click();
        assertThat(page.locator("#sqlView")).isVisible();
        rightClickUpperPane();
        item("Properties…").click();
        assertThat(page.locator("#propertySheet")).isVisible();
        page.locator("#closeSheet").click();
        rightClickUpperPane();
        item("Close").click();
        page.locator("#discardContinue").click();
        assertThat(page.locator(".table-card")).hasCount(0);
    }

    @Test
    void u2_aCardsTitleAndFieldsHaveTheFieldListMenu_openingATableOrASavedQuery() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        String[] fieldList = {"Open", "Design View", "Size to Fit", "Remove Table", "Properties…"};
        rightClick(card("Customers").locator(".table-head"));
        assertThat(items()).hasText(fieldList);
        assertThat(item("Design View")).hasClass(GREYED);
        page.keyboard().press("Escape");
        rightClick(field("Customers", "city"));
        assertThat(items()).hasText(fieldList);
        item("Open").click(); // the table's rows, read-only, in the Results tab
        assertThat(page.locator("#resultsView .table-caption")).containsText("Customers");
        assertThat(page.locator("#resultsView .result-table thead th").nth(1)).hasText(Pattern.compile("customer_id"));
        rightClick(card("Customers").locator(".table-head"));
        item("Properties…").click();
        assertThat(page.locator("#propSourceAlias")).isVisible();
        page.locator("#closeSheet").click();
        String name = unique("Menus");
        SavingTest.saveAs(page, name);
        page.locator("#newQuery").click();
        page.keyboard().press("Escape");
        savedRow(name).locator(".add-source").click();
        assertThat(card(name)).isVisible();
        rightClick(card(name).locator(".table-head"));
        item("Open").click(); // a saved query opens, and runs
        page.locator("#discardContinue").click();
        assertThat(page.locator("#queryName")).hasText(name);
        assertThat(page.locator("#resultsView .result-table")).isVisible();
        page.locator("#newQuery").click();
        page.keyboard().press("Escape");
        savedRow(name).locator(".add-source").click();
        rightClick(card(name).locator(".table-head"));
        item("Design View").click();
        page.locator("#discardContinue").click();
        assertThat(page.locator("#queryName")).hasText(name);
        rightClick(card("Customers").locator(".table-head"));
        item("Size to Fit").click();
        rightClick(card("Customers").locator(".table-head"));
        item("Remove Table").click();
        assertThat(card("Customers")).hasCount(0);
    }

    @Test
    void u2_aGridCellsMenuIsAccesss_greyingWhatAListCannotDo_withMoveColumnAfter() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        addField("Customers", "city");
        Locator criteria = cell(1, "c0").locator("input");
        criteria.fill("'Paris'");
        rightClick(criteria);
        assertThat(items()).hasText(new String[] {"Totals", "Table Names", "Cut", "Copy", "Paste", "Build…", "Zoom…", "Properties…",
                "Move Column Left", "Move Column Right"});
        item("Copy").click();
        rightClick(cell(0, "c1").locator("input"));
        item("Paste").click();
        assertThat(cell(0, "c1").locator("input")).hasValue("'Paris'");
        rightClick(cell(0, "c1").locator("input"));
        item("Cut").click();
        assertThat(cell(0, "c1").locator("input")).hasValue("");
        rightClick(criteria);
        item("Zoom…").click();
        assertThat(page.locator("#zoomText")).hasValue("'Paris'");
        page.keyboard().press("Escape");
        rightClick(criteria);
        item("Table Names").click();
        assertThat(cell(0, "table")).hasCount(0);
        rightClick(cell(0, "field").locator("input"));
        item("Move Column Right").click();
        assertThat(cell(1, "field").locator("input")).hasValue("name");
        rightClick(cell(1, "field").locator("input"));
        item("Move Column Left").click();
        assertThat(cell(0, "field").locator("input")).hasValue("name");
        rightClick(cell(0, "field").locator("input"));
        item("Properties…").click();
        assertThat(page.locator("#propertySheet")).isVisible();
        page.locator("#closeSheet").click();
        rightClick(cell(0, "sort").locator("select"));
        for (String greyed : new String[] {"Cut", "Copy", "Paste", "Build…", "Zoom…"}) {
            assertThat(item(greyed)).hasClass(GREYED);
        }
        page.keyboard().press("Escape");
        rightClick(page.locator(".grid-column.blank input"));
        assertThat(item("Move Column Left")).hasCount(0);
        item("Build…").click();
        assertThat(page.locator("#dialogTitle")).hasText("Expression Builder");
    }

    @Test
    void u2_aPropertysMenuAndTheSqlsMenuAreAccesss() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        page.locator("#propertiesButton").click();
        Locator description = page.locator("#propDescription");
        description.fill("Who lives where");
        description.selectText();
        rightClick(description);
        assertThat(items()).hasText(new String[] {"Build…", "Zoom…", "Cut", "Copy", "Paste"});
        assertThat(item("Build…")).hasClass(GREYED);
        item("Copy").click();
        org.assertj.core.api.Assertions.assertThat(clipboard()).isEqualTo("Who lives where");
        assertThat(description).isFocused(); // the focus goes back to where the menu was opened
        rightClick(description);
        item("Zoom…").click();
        page.locator("#zoomText").fill("Who lives where, and since when");
        page.locator("#zoomOk").click();
        assertThat(description).hasValue("Who lives where, and since when");
        description.selectText();
        rightClick(description);
        item("Cut").click();
        assertThat(description).hasValue("");
        rightClick(description);
        item("Paste").click(); // what was cut comes back
        assertThat(description).hasValue("Who lives where, and since when");
        rightClick(page.locator("#propUnique"));
        for (String greyed : new String[] {"Build…", "Zoom…", "Cut", "Copy", "Paste"}) {
            assertThat(item(greyed)).hasClass(GREYED);
        }
        page.keyboard().press("ArrowDown"); // nothing to move to
        page.keyboard().press("Escape");
        page.locator("#closeSheet").click();
        rightClick(sql()); // the SQL opens in the editor, which keeps it while the menu is open
        assertThat(page.locator("#sqlEditor")).isVisible();
        assertThat(items()).hasText(new String[] {"Cut", "Copy", "Paste"});
        item("Copy").click();
        org.assertj.core.api.Assertions.assertThat(clipboard()).contains("SELECT");
        assertThat(page.locator("#sqlEditor")).isFocused();
    }

    @Test
    void u2_theSidebarsTablesSavedQueriesHeadingsAndEmptyPartHaveAccesssNavigationPaneMenus() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        String name = unique("Pane");
        SavingTest.saveAs(page, name);
        Locator orders = page.locator("#catalog [data-table='Orders']");
        rightClick(orders);
        assertThat(items()).hasText(new String[] {"Open", "Design View", "Export", "Rename", "Hide in this Group", "Delete", "Cut", "Copy", "Paste",
                "Object Properties"});
        assertThat(item("Paste")).hasAttribute("data-key", "Ctrl+V");
        item("Object Properties").click();
        assertThat(page.locator("#dialogTitle")).hasText("Orders Properties");
        assertThat(page.locator("#dialog")).containsText("Table");
        page.keyboard().press("Escape");
        rightClick(orders);
        item("Open").click();
        assertThat(page.locator("#resultsView .table-caption")).containsText("Orders");
        // A table that cannot be read says why, and the Results tab keeps what it showed.
        answer("**/runs", 500, "{\"message\":\"The table cannot be read.\"}");
        rightClick(page.locator("#catalog [data-table='Products']"));
        item("Open").click();
        assertThat(toast()).hasText("The table cannot be read.");
        assertThat(page.locator("#resultsView .table-caption")).containsText("Orders");
        rightClick(savedRow(name));
        assertThat(items()).hasText(new String[] {"Open", "Design View", "SQL View", "Export", "Rename", "Hide in this Group", "Delete", "Cut", "Copy",
                "Paste", "Object Properties"});
        item("Object Properties").click();
        assertThat(page.locator("#dialog")).containsText("Version 1");
        page.keyboard().press("Escape");
        rightClick(savedRow(name));
        item("SQL View").click();
        assertThat(page.locator("#sqlEditor")).isVisible();
        page.keyboard().press("Escape");
        rightClick(savedRow(name));
        item("Design View").click();
        assertThat(page.locator("#queryName")).hasText(name);
        rightClick(savedRow(name));
        item("Open").click();
        assertThat(page.locator("#resultsView .result-table")).isVisible();
        Locator tables = page.locator(".sidebar-heading").first();
        rightClick(tables);
        assertThat(items()).hasText(new String[] {"Sort By", "View By", "Show all groups", "Rename", "Delete", "Expand Group", "Collapse Group",
                "Expand All", "Collapse All", "Show Only This Group", "Hide", "Unhide", "Paste"});
        item("Collapse Group").click();
        assertThat(page.locator("#catalog")).isHidden();
        rightClick(tables);
        item("Expand Group").click();
        assertThat(page.locator("#catalog")).isVisible();
        rightClick(tables);
        item("Collapse All").click();
        assertThat(page.locator("#savedQueries")).isHidden();
        rightClick(tables);
        item("Expand All").click();
        assertThat(page.locator("#savedQueries")).isVisible();
        rightClick(tables);
        item("Sort By").click();
        subitem("Sort Descending").click();
        assertThat(page.locator("#catalog [data-table]").first()).hasAttribute("data-table", "Products");
        rightClick(page.locator(".sidebar .brand"));
        assertThat(items()).hasText(new String[] {"Category", "Sort By", "View By", "Show all groups", "Paste", "Search Bar"});
        item("Sort By").click();
        subitem("Sort Ascending").click();
        assertThat(page.locator("#catalog [data-table]").first()).hasAttribute("data-table", "Customers");
        rightClick(page.locator(".sidebar .brand"));
        item("Search Bar").click();
        assertThat(page.locator("#tableSearch")).isHidden();
        rightClick(page.locator(".sidebar .brand"));
        item("Search Bar").click();
        assertThat(page.locator("#tableSearch")).isVisible();
    }

    @Test
    void u3_aSavedQueryIsRenamedInPlaceOrDeleted() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        String name = unique("Renamed"), other = unique("Other");
        SavingTest.saveAs(page, other);
        page.locator("#newQuery").click();
        page.keyboard().press("Escape");
        addTable("Customers");
        addField("Customers", "city");
        SavingTest.saveAs(page, name);
        rightClick(savedRow(name));
        item("Rename").click();
        assertThat(page.locator("#savedQueries [contenteditable]")).isFocused();
        page.keyboard().type(name + " 2");
        page.keyboard().press("Enter");
        assertThat(savedRow(name + " 2")).isVisible();
        assertThat(page.locator("#queryName")).hasText(name + " 2");
        rightClick(savedRow(name + " 2"));
        item("Rename").click();
        page.keyboard().type("Scrap");
        page.keyboard().press("Escape");
        assertThat(savedRow(name + " 2")).isVisible();
        rightClick(savedRow(name + " 2"));
        item("Rename").click();
        page.keyboard().press("Delete");
        page.keyboard().press("Enter");
        assertThat(toast()).hasText("A query needs a name.");
        rightClick(savedRow(name + " 2"));
        item("Rename").click();
        page.keyboard().type(other);
        page.locator("#tableSearch").click();
        assertThat(toast()).hasText("There is already a query named " + other + ".");
        answer("**/api/queries/*", 500, "{\"message\":\"The store is down.\"}");
        rightClick(savedRow(name + " 2"));
        item("Rename").click();
        page.keyboard().type(name + " 3");
        page.keyboard().press("Enter");
        assertThat(toast()).hasText("The store is down.");
        page.unroute("**/api/queries/*");
        rightClick(savedRow(name + " 2"));
        item("Delete").click();
        assertThat(toast()).hasText("You can't delete the query " + name + " 2 while it's open. Close it, and then delete it.");
        page.locator("#newQuery").click();
        page.keyboard().press("Escape");
        rightClick(savedRow(name + " 2"));
        item("Delete").click();
        assertThat(page.locator("#dialogTitle")).hasText("Delete Query");
        page.locator("#dialog [data-close]").last().click();
        answer("**/api/queries/*", 500, "{\"message\":\"The store is down.\"}");
        rightClick(savedRow(name + " 2"));
        item("Delete").click();
        page.locator("#confirmDelete").click();
        assertThat(toast()).hasText("The store is down.");
        page.unroute("**/api/queries/*");
        rightClick(savedRow(name + " 2"));
        item("Delete").click();
        page.locator("#confirmDelete").click();
        assertThat(savedRow(name + " 2")).hasCount(0);
        assertThat(toast()).hasText("Deleted " + name + " 2.");
    }

    @Test
    void u4_theResultsMenusAreAccesss_andCopyFieldWidthHideAndUnhideWork() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        addField("Customers", "city");
        cell(1, "c0").locator("input").fill("'Seattle'");
        page.locator("#runQuery").click();
        Locator city = page.locator("#resultsView thead th[data-name='city']");
        assertThat(city).isVisible();
        rightClick(city);
        assertThat(items()).hasText(new String[] {"Sort Ascending", "Sort Descending", "Copy", "Paste", "Field Width", "Hide Fields", "Unhide Fields",
                "Freeze Fields", "Unfreeze All Fields"});
        item("Copy").click();
        org.assertj.core.api.Assertions.assertThat(clipboard()).startsWith("city\nSeattle\nSeattle");
        rightClick(city);
        item("Field Width").click();
        page.locator("#fieldWidth").fill("220");
        page.locator("#widthOk").click();
        org.assertj.core.api.Assertions.assertThat(city.boundingBox().width).isCloseTo(220, org.assertj.core.api.Assertions.within(1.0));
        rightClick(city);
        item("Field Width").click();
        page.locator("#bestFit").click();
        org.assertj.core.api.Assertions.assertThat(city.boundingBox().width).isLessThan(150);
        rightClick(city);
        item("Hide Fields").click();
        assertThat(city).isHidden();
        page.locator("#runQuery").click();
        assertThat(page.locator("#resultsView thead th[data-name='name']")).isVisible();
        assertThat(city).isHidden();
        rightClick(page.locator("#resultsView thead th[data-name='name']"));
        item("Unhide Fields").click();
        page.locator("#dialog [data-unhide='city']").check();
        assertThat(city).isVisible();
        page.locator("#dialog [data-unhide='city']").uncheck();
        assertThat(city).isHidden();
        page.locator("#dialog [data-unhide='city']").check();
        page.keyboard().press("Escape");
        Locator first = page.locator("#resultsView tbody tr").first();
        rightClick(first.locator("td").nth(1));
        assertThat(items()).hasText(new String[] {"Cut", "Copy", "Paste", "Sort Ascending", "Sort Descending"});
        item("Copy").click();
        org.assertj.core.api.Assertions.assertThat(clipboard()).isEqualTo(first.locator("td").nth(1).textContent());
        rightClick(first.locator("td.row-index"));
        assertThat(items()).hasText(new String[] {"New Record", "Delete Record", "Cut", "Copy", "Paste", "Row Height…"});
        item("Copy").click();
        org.assertj.core.api.Assertions.assertThat(clipboard()).isEqualTo(first.locator("td").nth(1).textContent() + "\tSeattle");
        rightClickDatasheet();
        assertThat(items()).hasText(new String[] {"Query Design", "SQL View", "Cut", "Copy", "Paste", "Font…", "Datasheet…", "Unhide Fields", "Close"});
        item("Unhide Fields").click();
        page.keyboard().press("Escape");
        rightClickDatasheet();
        item("Query Design").click(); // the design, always shown here: the focus goes to it
        assertThat(page.locator("#canvasViewport")).isFocused();
        page.locator("#resultsTab").click();
        rightClickDatasheet();
        item("SQL View").click();
        assertThat(page.locator("#sqlView")).isVisible();
        page.locator("#resultsTab").click();
        rightClickDatasheet();
        item("Close").click();
        page.locator("#discardContinue").click();
        assertThat(page.locator(".table-card")).hasCount(0);
    }

    /**
     * Right-clicks the results panel itself, outside its table: a fixed point in it can fall under the status bar when
     * the panel is short, so the right-click is sent to the panel.
     */
    void rightClickDatasheet() {
        page.locator("#resultsView").dispatchEvent("contextmenu");
    }
}
