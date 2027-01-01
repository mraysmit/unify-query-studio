package dev.mars.querystudio.api.browser;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.options.MouseButton;
import org.junit.jupiter.api.Test;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/** UI concept specification, "Shortcut menus" (checklist M1–M5): Access's menus, item for item. */
public abstract class MenuCases extends BrowserTest {

    Locator menu() {
        return page.locator("#contextMenu");
    }

    Locator submenu() {
        return page.locator("#contextSubmenu");
    }

    /** A menu's items, Access's checkable ones (Totals, Table Names) among them. */
    Locator items() {
        return menu().locator("[role^=menuitem]");
    }

    Locator item(String label) {
        return menu().locator("[role^=menuitem][aria-label='" + label + "']");
    }

    Locator subitem(String label) {
        return submenu().getByRole(AriaRole.MENUITEM, new Locator.GetByRoleOptions().setName(label).setExact(true));
    }

    void rightClick(Locator target) {
        target.click(new Locator.ClickOptions().setButton(MouseButton.RIGHT));
    }

    void rightClickUpperPane() {
        page.locator("#canvasViewport").click(new Locator.ClickOptions().setButton(MouseButton.RIGHT).setPosition(600, 20));
    }

    static final java.util.regex.Pattern GREYED = java.util.regex.Pattern.compile("\\bgreyed\\b");

    @Test
    protected void m1_aMenuShowsAccesssSeparatorsAndKeys_greysWhatCannotBeDone_andOpensSubmenus() {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        rightClick(page.locator("#connections .join-label").first());
        assertThat(items()).hasText(new String[] {"Join Properties", "Delete"});
        assertThat(item("Delete")).hasAttribute("data-key", "Del"); // shown at the right, as Access shows it
        assertThat(item("Delete")).hasAttribute("aria-keyshortcuts", "Delete");
        page.keyboard().press("Escape");
        rightClickUpperPane();
        assertThat(menu().locator("[role=separator]")).hasCount(5);
        assertThat(item("Query Type")).hasAttribute("aria-haspopup", "menu");
        // Right opens a submenu on its first item; the arrow keys pass greyed items; Left closes it.
        item("Query Type").focus();
        page.keyboard().press("ArrowRight");
        assertThat(submenu()).isVisible();
        assertThat(submenu().getByRole(AriaRole.MENUITEM)).hasText(new String[] {
                "Select Query", "Crosstab Query", "Make Table Query…", "Update Query", "Append Query…", "Delete Query"});
        assertThat(subitem("Select Query")).isFocused();
        assertThat(subitem("Make Table Query…")).hasAttribute("aria-disabled", "true");
        assertThat(subitem("Make Table Query…")).hasClass(GREYED);
        page.keyboard().press("ArrowDown");
        assertThat(subitem("Crosstab Query")).isFocused();
        page.keyboard().press("ArrowDown"); // past the four greyed items, round to the first
        assertThat(subitem("Select Query")).isFocused();
        page.keyboard().press("ArrowLeft");
        assertThat(submenu()).isHidden();
        assertThat(item("Query Type")).isFocused();
        // A click opens it too; a greyed item does nothing; Esc closes the submenu, then the menu.
        item("Query Type").click();
        subitem("Make Table Query…").click(new Locator.ClickOptions().setForce(true)); // greyed: Playwright would refuse it
        assertThat(submenu()).isVisible();
        page.keyboard().press("Escape");
        assertThat(submenu()).isHidden();
        assertThat(menu()).isVisible();
        page.keyboard().press("Enter"); // Enter on Query Type opens it as well
        subitem("Crosstab Query").click();
        assertThat(menu()).isHidden();
        assertThat(page.locator("#toggleCrosstab")).hasAttribute("aria-pressed", "true");
        rightClickUpperPane();
        item("Query Type").hover();
        assertThat(submenu()).isVisible(); // pointing at it opens it, as in Access
        item("Relationships…").hover(); // and pointing at another item closes it
        assertThat(submenu()).isHidden();
        item("Query Type").hover();
        subitem("Select Query").click();
        assertThat(page.locator("#selectType")).hasAttribute("aria-pressed", "true");
    }

    @Test
    protected void m2_theUpperPanesMenuIsAccesss_andEachOfItsCommandsActs() {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        addField("Customers", "name");
        rightClickUpperPane();
        assertThat(items()).hasText(new String[] {"SQL View", "Datasheet View", "Show Table…", "Parameters…", "Query Type", "SQL Specific",
                "Relationships…", "Properties…", "Close"});
        item("Show Table…").click();
        assertThat(page.locator("#addTables")).isVisible();
        page.locator("#addTables [data-close-pane]").click();
        rightClickUpperPane();
        item("Relationships…").click();
        assertThat(page.locator("#dialogTitle")).hasText("Relationships");
        page.keyboard().press("Escape");
        rightClickUpperPane();
        item("SQL Specific").click();
        assertThat(submenu().getByRole(AriaRole.MENUITEM)).hasText(new String[] {"Union", "Pass-Through", "Data Definition"});
        assertThat(subitem("Pass-Through")).hasClass(GREYED);
        assertThat(subitem("Data Definition")).hasClass(GREYED);
        subitem("Union").click(); // a union is written in SQL view
        assertThat(page.locator("#sqlView")).isVisible();
        view("Design View");
        rightClickUpperPane();
        item("Properties…").click();
        assertThat(page.locator("#propertySheet")).isVisible();
        page.locator("#closeSheet").click();
        rightClickUpperPane();
        item("Close").click();
        assertThat(page.locator("#dialogTitle")).hasText("Unsaved changes");
        page.locator("#discardContinue").click();
        assertThat(page.locator(".table-card")).hasCount(0);
        assertThat(page.locator("#emptyNewQuery")).isVisible();
    }

    @Test
    protected void m2_aCardsTitleBarAndItsFieldsHaveAccesssFieldListMenu() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        String[] fieldList = {"Open", "Design View", "Size to Fit", "Remove Table", "Properties…"};
        rightClick(card("Customers").locator(".table-head"));
        assertThat(items()).hasText(fieldList);
        assertThat(item("Design View")).hasClass(GREYED); // Query Studio does not design tables
        page.keyboard().press("Escape");
        rightClick(field("Customers", "city"));
        assertThat(items()).hasText(fieldList); // the same menu on a field, as in Access
        item("Open").click(); // the table's rows, read-only, in its own tab
        assertThat(page.locator("#tableView .result-table")).isVisible();
        page.locator("#queryTab").click();
        rightClick(card("Customers").locator(".table-head"));
        item("Properties…").click();
        assertThat(page.locator("#selectionType")).hasText("Selection type: Field List Properties");
        page.locator("#closeSheet").click();
        // A saved query's field list opens the query: in Design view, or run.
        String name = unique("Menus");
        SavingCases.saveAs(page, name);
        newDesignFromFile();
        page.keyboard().press("Escape");
        addSavedQuery(name);
        rightClick(card(name).locator(".table-head"));
        assertThat(item("Design View")).not().hasClass(GREYED);
        item("Open").click();
        assertThat(page.locator("#queryTabs [role=tab]")).hasCount(2);
        assertThat(page.locator("#dialog")).isHidden();
        assertThat(page.locator("#queryName")).hasText(name);
        assertThat(page.locator("#resultsView .result-table")).isVisible(); // Open runs it, as Access's opens a query's datasheet
        newDesignFromFile();
        page.keyboard().press("Escape");
        addSavedQuery(name);
        rightClick(card(name).locator(".table-head"));
        item("Design View").click();
        assertThat(page.locator("#queryTabs [role=tab]")).hasCount(3);
        assertThat(page.locator("#queryName")).hasText(name);
        assertThat(page.locator("#designView")).isVisible();
        rightClick(card("Customers").locator(".table-head"));
        item("Remove Table").click();
        assertThat(card("Customers")).hasCount(0);
    }

    @Test
    protected void m2_aGridCellsMenuIsAccesss_greyingWhatAListCannotDo_withMoveColumnAfter() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        rightClick(cell(0, "c0").locator("input"));
        assertThat(items()).hasText(new String[] {"Totals", "Table Names", "Cut", "Copy", "Paste", "Build…", "Zoom…", "Properties…",
                "Move Column Left", "Move Column Right"});
        assertThat(menu().locator("[role=separator]")).hasCount(4);
        assertThat(menu().locator(".greyed")).hasCount(0);
        page.keyboard().press("Escape");
        rightClick(cell(0, "sort").locator("select"));
        for (String greyed : new String[] {"Cut", "Copy", "Paste", "Build…", "Zoom…"}) {
            assertThat(item(greyed)).hasClass(GREYED);
        }
        page.keyboard().press("Escape");
        rightClick(page.locator(".grid-column.blank input"));
        assertThat(item("Move Column Left")).hasCount(0); // the empty column does not move
        item("Build…").click();
        assertThat(page.locator("#dialogTitle")).hasText("Expression Builder");
    }

    @Test
    protected void m3_aPropertysMenu_sqlViewsMenu_andTheDocumentTabsMenusAreAccesss() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        page.locator("#propertiesButton").click();
        Locator description = page.locator("#propDescription");
        description.fill("Who lives where");
        description.selectText();
        rightClick(description);
        assertThat(items()).hasText(new String[] {"Build…", "Zoom…", "Cut", "Copy", "Paste"});
        assertThat(item("Build…")).hasClass(GREYED); // no builder for this property
        item("Copy").click();
        org.assertj.core.api.Assertions.assertThat((String) page.evaluate("navigator.clipboard.readText()")).isEqualTo("Who lives where");
        assertThat(description).isFocused(); // the focus goes back to where the menu was opened
        rightClick(description);
        item("Zoom…").click();
        assertThat(page.locator("#zoomText")).hasValue("Who lives where");
        page.locator("#zoomText").fill("Who lives where, and since when");
        page.locator("#zoomOk").click();
        assertThat(description).hasValue("Who lives where, and since when");
        description.selectText();
        rightClick(description);
        item("Cut").click();
        assertThat(description).hasValue("");
        org.assertj.core.api.Assertions.assertThat(clipboard()).isEqualTo("Who lives where, and since when");
        rightClick(description);
        item("Paste").click(); // what was cut comes back
        assertThat(description).hasValue("Who lives where, and since when");
        rightClick(page.locator("#propUnique")); // a list: nothing here applies
        for (String greyed : new String[] {"Build…", "Zoom…", "Cut", "Copy", "Paste"}) {
            assertThat(item(greyed)).hasClass(GREYED);
        }
        page.keyboard().press("Escape");
        page.locator("#closeSheet").click();
        // SQL view's text: Cut, Copy and Paste; the SQL shown opens in the editor first.
        view("SQL View");
        rightClick(sql());
        assertThat(page.locator("#sqlEditor")).isVisible();
        assertThat(items()).hasText(new String[] {"Cut", "Copy", "Paste"});
        item("Copy").click();
        org.assertj.core.api.Assertions.assertThat((String) page.evaluate("navigator.clipboard.readText()")).contains("SELECT");
        assertThat(page.locator("#sqlEditor")).isFocused(); // the editor stays open, as the menu took the focus only for a moment
        // The query's document tab: Save, Close, Close All, and its views.
        String[] tabMenu = {"Save", "Close", "Close All", "Design View", "SQL View", "Datasheet View"};
        rightClick(page.locator("#queryTab"));
        assertThat(items()).hasText(tabMenu);
        item("Design View").click();
        assertThat(page.locator("#designView")).isVisible();
        rightClick(page.locator("#queryTab"));
        item("Datasheet View").click();
        assertThat(page.locator("#resultsView .result-table")).isVisible();
        rightClick(page.locator("#queryTab"));
        item("SQL View").click();
        assertThat(page.locator("#sqlView")).isVisible();
        rightClick(page.locator("#queryTab"));
        item("Save").click();
        assertThat(page.locator("#dialogTitle")).hasText("Save As");
        page.keyboard().press("Escape");
        // A table's tab: it cannot be saved or designed here.
        page.locator("#catalog [data-table='Orders']").dblclick();
        Locator tab = page.locator(".document-tab.table-doc");
        rightClick(tab.locator(".doc-name"));
        assertThat(items()).hasText(new String[] {"Save", "Close", "Close All", "Design View", "Datasheet View"});
        assertThat(item("Save")).hasClass(GREYED);
        assertThat(item("Design View")).hasClass(GREYED);
        page.keyboard().press("Escape");
        page.locator("#queryTab").click();
        rightClick(tab.locator(".doc-name"));
        item("Datasheet View").click();
        assertThat(page.locator("#tableView")).isVisible();
        rightClick(tab.locator(".doc-name"));
        item("Close").click();
        assertThat(tab).hasCount(0);
        // Close All closes the tables and the query, after the unsaved-changes prompt.
        page.locator("#catalog [data-table='Orders']").dblclick();
        rightClick(tab.locator(".doc-name"));
        item("Close All").click();
        page.locator("#discardContinue").click();
        assertThat(tab).hasCount(0);
        assertThat(page.locator(".table-card")).hasCount(0);
        page.locator("#emptyNewQuery").click();
        assertThat(page.locator("#addTables")).isVisible();
        page.keyboard().press("Escape");
        addTable("Customers");
        rightClick(page.locator("#queryTab"));
        item("Close").click();
        page.locator("#discardContinue").click();
        assertThat(page.locator(".table-card")).hasCount(0);
    }

    /** The clipboard's text, its line ends as written: on Windows the browser gives \\r\\n back for \\n. */
    String clipboard() {
        return ((String) page.evaluate("navigator.clipboard.readText()")).replace("\r\n", "\n");
    }

    @Test
    protected void m4_theDatasheetsMenusAreAccesss_andCopyFieldWidthHideAndUnhideWorkOnThePreview() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        addField("Customers", "city");
        cell(1, "c0").locator("input").fill("'Seattle'");
        page.locator("#runQuery").click();
        Locator city = page.locator("#resultsView thead th[data-name='city']");
        assertThat(city).isVisible();
        // A column heading: its values copied, its width set, hidden and shown again.
        rightClick(city);
        assertThat(items()).hasText(new String[] {"Sort Ascending", "Sort Descending", "Copy", "Paste", "Field Width", "Hide Fields", "Unhide Fields",
                "Freeze Fields", "Unfreeze All Fields"});
        for (String greyed : new String[] {"Sort Ascending", "Sort Descending", "Paste", "Freeze Fields", "Unfreeze All Fields"}) {
            assertThat(item(greyed)).hasClass(GREYED);
        }
        item("Copy").click();
        org.assertj.core.api.Assertions.assertThat(clipboard()).startsWith("city\nSeattle\nSeattle");
        rightClick(city);
        item("Field Width").click();
        assertThat(page.locator("#dialogTitle")).hasText("Column Width");
        page.locator("#fieldWidth").fill("220");
        page.locator("#widthOk").click();
        org.assertj.core.api.Assertions.assertThat(city.boundingBox().width).isCloseTo(220, org.assertj.core.api.Assertions.within(1.0));
        rightClick(city);
        item("Field Width").click();
        page.locator("#bestFit").click(); // as wide as its widest value
        org.assertj.core.api.Assertions.assertThat(city.boundingBox().width).isLessThan(150);
        rightClick(city);
        item("Hide Fields").click();
        assertThat(city).isHidden();
        assertThat(page.locator("#resultsView tbody tr").first().locator("td:visible")).hasCount(2); // # and name
        page.locator("#runQuery").click(); // kept hidden when run again, as widths are
        assertThat(page.locator("#resultsView thead th[data-name='name']")).isVisible();
        assertThat(city).isHidden();
        rightClick(page.locator("#resultsView thead th[data-name='name']"));
        item("Unhide Fields").click();
        assertThat(page.locator("#dialogTitle")).hasText("Unhide Columns");
        assertThat(page.locator("#dialog [data-unhide='name']")).isChecked();
        page.locator("#dialog [data-unhide='city']").check();
        assertThat(city).isVisible();
        page.locator("#dialog [data-unhide='city']").uncheck();
        assertThat(city).isHidden();
        page.locator("#dialog [data-unhide='city']").check();
        page.keyboard().press("Escape");
        // A cell and a row's number: Copy, the rest greyed, as the preview is read-only.
        Locator first = page.locator("#resultsView tbody tr").first();
        rightClick(first.locator("td").nth(1));
        assertThat(items()).hasText(new String[] {"Cut", "Copy", "Paste", "Sort Ascending", "Sort Descending"});
        item("Copy").click();
        org.assertj.core.api.Assertions.assertThat(clipboard()).isEqualTo(first.locator("td").nth(1).textContent());
        rightClick(first.locator("td.row-index"));
        assertThat(items()).hasText(new String[] {"New Record", "Delete Record", "Cut", "Copy", "Paste", "Row Height…"});
        assertThat(item("New Record")).hasAttribute("data-key", "Ctrl++");
        assertThat(item("New Record")).hasClass(GREYED);
        item("Copy").click();
        org.assertj.core.api.Assertions.assertThat(clipboard()).isEqualTo(first.locator("td").nth(1).textContent() + "\tSeattle");
        // The datasheet's empty part.
        page.locator("#resultsView").click(new Locator.ClickOptions().setButton(MouseButton.RIGHT).setPosition(20, 300));
        assertThat(items()).hasText(new String[] {"Query Design", "SQL View", "Cut", "Copy", "Paste", "Font…", "Datasheet…", "Unhide Fields", "Close"});
        item("SQL View").click();
        assertThat(page.locator("#sqlView")).isVisible();
        view("Datasheet View");
        page.locator("#resultsView").click(new Locator.ClickOptions().setButton(MouseButton.RIGHT).setPosition(20, 300));
        item("Unhide Fields").click();
        page.keyboard().press("Escape");
        page.locator("#resultsView").click(new Locator.ClickOptions().setButton(MouseButton.RIGHT).setPosition(20, 300));
        item("Query Design").click();
        assertThat(page.locator("#designView")).isVisible();
        view("Datasheet View");
        page.locator("#resultsView").click(new Locator.ClickOptions().setButton(MouseButton.RIGHT).setPosition(20, 300));
        item("Close").click();
        page.locator("#discardContinue").click();
        assertThat(page.locator(".table-card")).hasCount(0);
    }

    @Test
    protected void m5_theNavigationPanesMenusAreAccesss_forATableASavedQueryAGroupAndItsEmptyPart() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        String name = unique("Pane");
        SavingCases.saveAs(page, name);
        // A table: Open and Object Properties; what would change the database is greyed.
        Locator orders = page.locator("#catalog [data-table='Orders']");
        rightClick(orders);
        assertThat(items()).hasText(new String[] {"Open", "Design View", "Export", "Rename", "Hide in this Group", "Delete", "Cut", "Copy", "Paste",
                "Object Properties"});
        for (String greyed : new String[] {"Design View", "Export", "Rename", "Hide in this Group", "Delete", "Cut", "Copy", "Paste"}) {
            assertThat(item(greyed)).hasClass(GREYED);
        }
        assertThat(item("Paste")).hasAttribute("data-key", "Ctrl+V");
        item("Object Properties").click();
        assertThat(page.locator("#dialogTitle")).hasText("Orders Properties");
        assertThat(page.locator("#dialog")).containsText("Table");
        page.keyboard().press("Escape");
        rightClick(orders);
        item("Open").click();
        assertThat(page.locator("#tableView .result-table")).isVisible();
        page.locator("#queryTab").click();
        // A saved query: Open runs it, Design View and SQL View open it in those views.
        Locator saved = page.locator("#savedQueries .saved-query", new com.microsoft.playwright.Page.LocatorOptions().setHasText(name));
        rightClick(saved);
        assertThat(items()).hasText(new String[] {"Open", "Design View", "SQL View", "Export", "Rename", "Hide in this Group", "Delete", "Cut", "Copy",
                "Paste", "Object Properties"});
        item("Object Properties").click();
        assertThat(page.locator("#dialogTitle")).hasText(name + " Properties");
        assertThat(page.locator("#dialog")).containsText("Query");
        assertThat(page.locator("#dialog")).containsText("Version 1");
        page.keyboard().press("Escape");
        rightClick(saved);
        item("SQL View").click();
        assertThat(page.locator("#sqlView")).isVisible();
        rightClick(saved);
        item("Design View").click();
        assertThat(page.locator("#designView")).isVisible();
        rightClick(saved);
        item("Open").click();
        assertThat(page.locator("#resultsView .result-table")).isVisible();
        // A group's header: sort the pane, and fold the groups up and out.
        Locator tables = page.locator(".pane-group-head").first();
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
        assertThat(page.locator("#catalog")).isHidden();
        assertThat(page.locator("#savedQueries")).isHidden();
        rightClick(tables);
        item("Expand All").click();
        assertThat(page.locator("#savedQueries")).isVisible();
        rightClick(tables);
        item("Sort By").click();
        subitem("Sort Descending").click();
        assertThat(page.locator("#catalog [data-table]").first()).hasAttribute("data-table", "Products");
        // The empty part: Sort By, and Search Bar, which shows or hides the search box.
        rightClick(page.locator(".nav-pane .pane-name")); // the pane itself, outside its groups
        assertThat(items()).hasText(new String[] {"Category", "Sort By", "View By", "Show all groups", "Paste", "Search Bar"});
        item("Sort By").click();
        subitem("Sort Ascending").click();
        assertThat(page.locator("#catalog [data-table]").first()).hasAttribute("data-table", "Customers");
        rightClick(page.locator(".nav-pane .pane-name")); // the pane itself, outside its groups
        item("Search Bar").click();
        assertThat(page.locator("#tableSearch")).isHidden();
        rightClick(page.locator(".nav-pane .pane-name")); // the pane itself, outside its groups
        item("Search Bar").click();
        assertThat(page.locator("#tableSearch")).isVisible();
    }

    /** A saved query's row by its whole name (letters, digits and spaces: the browser runs the pattern, without \\Q…\\E). */
    Locator savedRow(String name) {
        return page.locator("#savedQueries .saved-query", new com.microsoft.playwright.Page.LocatorOptions().setHasText(java.util.regex.Pattern.compile("^" + name + "$")));
    }

    @Test
    protected void m6_aSavedQueryIsRenamedInPlaceOrDeleted_asInAccess() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        String name = unique("Renamed"), other = unique("Other");
        SavingCases.saveAs(page, other);
        newDesignFromFile();
        page.keyboard().press("Escape");
        addTable("Customers");
        addField("Customers", "city");
        SavingCases.saveAs(page, name);
        // Rename edits the name where it is; Enter keeps it, as a new version, and the open query follows.
        rightClick(savedRow(name));
        assertThat(item("Rename")).not().hasClass(GREYED);
        item("Rename").click();
        Locator editing = page.locator("#savedQueries [contenteditable]");
        assertThat(editing).isFocused();
        page.keyboard().type(name + " 2"); // the name was selected, so typing replaces it
        page.keyboard().press("Enter");
        assertThat(savedRow(name + " 2")).isVisible();
        assertThat(page.locator("#queryName")).hasText(name + " 2");
        rightClick(savedRow(name + " 2"));
        item("Object Properties").click();
        assertThat(page.locator("#dialog")).containsText("Version 2");
        page.keyboard().press("Escape");
        // Esc leaves the name as it was; an empty name or another query's is refused with the reason.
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
        page.locator("#tableSearch").click(); // leaving it keeps it, as Enter does
        assertThat(toast()).hasText("There is already a query named " + other + ".");
        assertThat(savedRow(name + " 2")).isVisible();
        answer("**/api/queries/*", 500, "{\"message\":\"The store is down.\"}");
        rightClick(savedRow(name + " 2"));
        item("Rename").click();
        page.keyboard().type(name + " 3");
        page.keyboard().press("Enter");
        assertThat(toast()).hasText("The store is down.");
        page.unroute("**/api/queries/*");
        // Delete asks first, as Access does, and an open query is not deleted.
        rightClick(savedRow(name + " 2"));
        item("Delete").click();
        assertThat(toast()).hasText("You can't delete the query " + name + " 2 while it's open. Close it, and then delete it.");
        newDesignFromFile();
        page.keyboard().press("Escape");
        rightClick(savedRow(name + " 2"));
        item("Delete").click();
        assertThat(toast()).containsText("while it's open");
        page.locator("#queryTabs button[aria-label='Close " + name + " 2']").click();
        assertThat(page.locator("#queryTabs [role=tab]")).hasCount(2);
        rightClick(savedRow(name + " 2"));
        item("Delete").click();
        assertThat(page.locator("#dialogTitle")).hasText("Delete Query");
        assertThat(page.locator("#dialog")).containsText("Do you want to permanently delete the query " + name + " 2?");
        page.locator("#dialog [data-close]").last().click(); // No
        assertThat(savedRow(name + " 2")).isVisible();
        answer("**/api/queries/*", 500, "{\"message\":\"The store is down.\"}"); // a delete that fails says why
        rightClick(savedRow(name + " 2"));
        item("Delete").click();
        page.locator("#confirmDelete").click();
        assertThat(toast()).hasText("The store is down.");
        page.unroute("**/api/queries/*");
        assertThat(savedRow(name + " 2")).isVisible();
        rightClick(savedRow(name + " 2"));
        item("Delete").click();
        page.locator("#confirmDelete").click();
        assertThat(savedRow(name + " 2")).hasCount(0);
        assertThat(toast()).hasText("Deleted " + name + " 2.");
    }

    @Test
    protected void m6_totalsAndTableNamesShowWhenTheyAreOn_andADocumentTabsMenuIsInAccesssGroups() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        rightClick(cell(0, "c0").locator("input"));
        assertThat(item("Totals")).hasAttribute("aria-checked", "false");
        assertThat(item("Table Names")).hasAttribute("aria-checked", "true");
        item("Totals").click();
        rightClick(cell(0, "c0").locator("input"));
        assertThat(item("Totals")).hasAttribute("aria-checked", "true");
        page.keyboard().press("Escape");
        rightClick(page.locator("#queryTab"));
        assertThat(menu().locator("[role=separator]")).hasCount(2); // Save, Close | Close All | the views
    }
}
