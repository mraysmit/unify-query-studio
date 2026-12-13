package com.unify.querystudio.server.ui;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.options.MouseButton;
import com.unify.querystudio.server.NorthstarConnection;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.junit.jupiter.api.Test;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/** UI concept specification, "Shortcut menus" (checklist M1–M5): Access's menus, item for item. */
@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class MenuTest extends BrowserTest {

    Locator menu() {
        return page.locator("#contextMenu");
    }

    Locator submenu() {
        return page.locator("#contextSubmenu");
    }

    Locator items() {
        return menu().getByRole(AriaRole.MENUITEM);
    }

    Locator item(String label) {
        return menu().getByRole(AriaRole.MENUITEM, new Locator.GetByRoleOptions().setName(label).setExact(true));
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
    void m1_aMenuShowsAccesssSeparatorsAndKeys_greysWhatCannotBeDone_andOpensSubmenus() {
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
    void m2_theUpperPanesMenuIsAccesss_andEachOfItsCommandsActs() {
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
        item("Close").click(); // the query closes, after the unsaved-changes prompt; a new one takes its place
        assertThat(page.locator("#dialogTitle")).hasText("Unsaved changes");
        page.locator("#discardContinue").click();
        assertThat(page.locator(".table-card")).hasCount(0);
        assertThat(page.locator("#queryName")).hasText("Untitled query");
    }

    @Test
    void m2_aCardsTitleBarAndItsFieldsHaveAccesssFieldListMenu() {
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
        SavingTest.saveAs(page, name);
        fromFile("newQuery");
        page.keyboard().press("Escape");
        addSavedQuery(name);
        rightClick(card(name).locator(".table-head"));
        assertThat(item("Design View")).not().hasClass(GREYED);
        item("Open").click();
        assertThat(page.locator("#dialogTitle")).hasText("Unsaved changes");
        page.locator("#discardContinue").click();
        assertThat(page.locator("#queryName")).hasText(name);
        assertThat(page.locator("#resultsView .result-table")).isVisible(); // Open runs it, as Access's opens a query's datasheet
        fromFile("newQuery");
        page.keyboard().press("Escape");
        addSavedQuery(name);
        rightClick(card(name).locator(".table-head"));
        item("Design View").click();
        page.locator("#discardContinue").click();
        assertThat(page.locator("#queryName")).hasText(name);
        assertThat(page.locator("#designView")).isVisible();
        rightClick(card("Customers").locator(".table-head"));
        item("Remove Table").click();
        assertThat(card("Customers")).hasCount(0);
    }

    @Test
    void m2_aGridCellsMenuIsAccesss_greyingWhatAListCannotDo_withMoveColumnAfter() {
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
}
