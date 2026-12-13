package com.unify.querystudio.server.unifyui;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.options.BoundingBox;
import com.microsoft.playwright.options.MouseButton;
import com.unify.querystudio.server.NorthstarConnection;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.junit.jupiter.api.Test;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/**
 * The Access page's functions the Unify page takes, beside its menus, in its own styles: the join lines' 1 and ∞ and
 * the Relationships list (checklist U5); the grid as Access's (U6); the sidebar's tables selected, added and opened as
 * Access's Navigation Pane's (U7); a property sheet for what is selected (U8); the sidebar's groups
 * folding at their headings, as the Unify project's catalogue groups do (U9).
 */
@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class UnifyFunctionsTest extends BrowserTest {

    Locator item(String label) {
        return page.locator("#contextMenu [role^=menuitem][aria-label='" + label + "']");
    }

    void showRelationships() {
        page.locator("#canvasViewport").click(new Locator.ClickOptions().setButton(MouseButton.RIGHT).setPosition(600, 20));
        item("Relationships…").click();
        assertThat(page.locator("#dialogTitle")).hasText("Relationships");
    }

    @Test
    void u5_aForeignKeysJoinLineShowsOneAndMany_andRelationshipsListsTheKeys() {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        // The foreign key's line keeps its join type label, with 1 at the key's end and ∞ at the other, as Access marks them.
        Locator line = page.locator("#connections .join").first();
        assertThat(line.locator(".join-end")).hasText(new String[] {"1", "∞"});
        assertThat(line.locator(".join-label text")).hasText("INNER");
        BoundingBox one = line.locator(".join-end").first().boundingBox(), many = line.locator(".join-end").last().boundingBox();
        BoundingBox from = card("Customers").boundingBox(), to = card("Orders").boundingBox();
        org.assertj.core.api.Assertions.assertThat(Math.abs(one.x - (from.x + from.width)))
                .as("1 beside Customers").isLessThan(Math.abs(one.x - to.x));
        org.assertj.core.api.Assertions.assertThat(Math.abs(many.x - to.x))
                .as("∞ beside Orders").isLessThan(Math.abs(many.x - (from.x + from.width)));
        // A join no foreign key backs has neither.
        field("Customers", "city").dragTo(field("Orders", "status"));
        assertThat(page.locator("#connections .join")).hasCount(2);
        assertThat(page.locator("#connections .join").last().locator(".join-end")).hasCount(0);
        showRelationships();
        assertThat(page.locator("#dialog .relationship")).hasText(new String[] {"Customers.customer_id → Orders.customer_id, one to many"});
        page.keyboard().press("Escape");
        // Without the table the key refers to, there is nothing to list.
        page.locator("#canvasViewport").click(new Locator.ClickOptions().setPosition(5, 5));
        card("Customers").locator(".table-head strong").click(new Locator.ClickOptions().setButton(MouseButton.RIGHT));
        item("Remove Table").click();
        showRelationships();
        assertThat(page.locator("#dialog .relationship")).hasCount(0);
        assertThat(page.locator("#dialog")).containsText("No foreign keys join this query's tables.");
    }

    @Test
    void u6_theGridIsAccesss_theNameInTheFieldCell_noAliasRow_andNineCriteriaRowsTheFirstTwoLabelled() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "city");
        assertThat(page.locator(".grid-label")).hasText(new String[] {"", "Field", "Table", "Sort", "Show", "Criteria", "or", "", "", "", "", "", "", ""});
        assertThat(page.locator("[data-row='alias']")).hasCount(0);
        // The output name goes before the field, in its cell, as in Access.
        Locator field = cell(0, "field").locator("input");
        field.fill("Town: city");
        field.press("Tab");
        assertThat(sql()).containsText("\"city\" AS \"Town\"");
        assertThat(field).hasValue("Town: city");
        assertThat(column(0).locator(".column-name")).hasText("Town");
        // Criteria typed into an unlabelled row are another alternative; the rows in between stay empty.
        Locator sixth = cell(0, "c5").locator("input");
        sixth.fill("'Paris'");
        sixth.press("Tab");
        assertThat(sql()).containsText("'Paris'");
        cell(0, "c0").locator("input").fill("'Seattle'");
        assertThat(sql()).containsText(java.util.regex.Pattern.compile("'Seattle'.*OR.*'Paris'|'Paris'.*OR.*'Seattle'", java.util.regex.Pattern.DOTALL));
        assertThat(cell(0, "c2").locator("input")).hasValue("");
        assertThat(page.locator(".grid-label")).hasCount(14); // and the grid has no more rows than it showed
        // Delete Row on an empty row below the query's rows deletes nothing.
        cell(0, "c7").locator("input").focus();
        page.locator("#deleteRow").click();
        assertThat(cell(0, "c5").locator("input")).hasValue("'Paris'");
    }

    @Test
    void u7_aClickSelectsASidebarTable_itsMarkAddsIt_andADoubleClickOrEnterOpensItReadOnlyInTheResultsTab() {
        emptyDesign();
        Locator customers = page.locator("#catalog [data-table='Customers']"), orders = page.locator("#catalog [data-table='Orders']");
        customers.click();
        assertThat(customers).hasClass(java.util.regex.Pattern.compile("\\bselected\\b"));
        assertThat(page.locator(".table-card")).hasCount(0); // a click adds nothing, as in Access
        orders.click();
        assertThat(customers).not().hasClass(java.util.regex.Pattern.compile("\\bselected\\b"));
        // A double-click opens the table: its first rows, read-only, in the Results tab.
        customers.dblclick();
        assertThat(page.locator("#resultsTab")).hasAttribute("aria-selected", "true");
        assertThat(page.locator("#resultsView .table-caption")).containsText("Customers");
        assertThat(page.locator("#resultsView thead th").nth(1)).hasText("customer_id");
        assertThat(page.locator(".table-card")).hasCount(0);
        // Enter on a table opens it too.
        orders.focus();
        page.keyboard().press("Enter");
        assertThat(page.locator("#resultsView .table-caption")).containsText("Orders");
        assertThat(page.locator("#resultsView thead th").nth(1)).hasText("order_id");
        // The + beside a table is a button that adds it; it turns to ✓ once the table has a card.
        Locator add = orders.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Add Orders"));
        assertThat(add).hasText("+");
        add.click();
        assertThat(card("Orders")).isVisible();
        assertThat(orders.locator(".plus")).hasText("✓");
    }

    @Test
    void u8_thePropertySheetSaysWhatIsSelected_andShowsOnlyItsProperties_eachWithItsHelp() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        page.locator("#propertiesButton").click();
        Locator selection = page.locator("#selectionType");
        Locator query = page.locator("#propDescription"), field = page.locator("#propCaption"), fieldList = page.locator("#propSourceAlias");
        assertThat(selection).hasText("Query properties");
        assertThat(query).isVisible();
        assertThat(page.locator("#propTopValues")).isVisible();
        assertThat(field).isHidden();
        assertThat(fieldList).isHidden();
        // A column: its own properties alone, as Access's sheet shows a field's.
        column(0).locator(".column-name").click();
        assertThat(selection).hasText("Field properties");
        assertThat(field).isVisible();
        assertThat(query).isHidden();
        assertThat(page.locator("#propTopValues")).isHidden();
        assertThat(page.locator("#columnProps small").first()).isVisible(); // the help stays beneath each property
        // A field list: its alias alone.
        card("Customers").locator(".table-head strong").click();
        assertThat(selection).hasText("Field list properties");
        assertThat(fieldList).isVisible();
        assertThat(page.locator("#sourceProps small")).isVisible();
        assertThat(field).isHidden();
        assertThat(query).isHidden();
        // The canvas's Properties… selects the query again.
        page.locator("#canvasViewport").click(new Locator.ClickOptions().setButton(MouseButton.RIGHT).setPosition(600, 20));
        item("Properties…").click();
        assertThat(selection).hasText("Query properties");
        assertThat(query).isVisible();
        assertThat(fieldList).isHidden();
    }

    @Test
    void u9_theSidebarsHeadingsFoldTheirGroups_aChevronDownWhenOpenAndRightWhenFolded() {
        emptyDesign();
        Locator tables = page.locator(".sidebar-heading[data-group='catalog']"), saved = page.locator(".sidebar-heading[data-group='savedQueries']");
        java.util.regex.Pattern folded = java.util.regex.Pattern.compile("matrix\\([^,]+, -1, 1,"); // rotate(-90deg)
        // Each heading is a button, named for its group, that says whether the group is open.
        assertThat(page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON, new com.microsoft.playwright.Page.GetByRoleOptions()
                .setName(java.util.regex.Pattern.compile("^Tables")))).hasCount(1);
        assertThat(tables).hasAttribute("aria-expanded", "true");
        assertThat(tables.locator(".chevron")).isVisible();
        assertThat(tables.locator(".chevron")).hasCSS("transform", "none");
        // A click folds the whole group, its search too; the other group stays open.
        tables.click();
        assertThat(tables).hasAttribute("aria-expanded", "false");
        assertThat(page.locator("#catalog")).isHidden();
        assertThat(page.locator("#tableSearch")).isHidden();
        assertThat(tables.locator(".chevron")).hasCSS("transform", folded);
        assertThat(page.locator("#savedQueries")).isVisible();
        // Enter and Space work as a click does.
        tables.press("Enter");
        assertThat(tables).hasAttribute("aria-expanded", "true");
        assertThat(page.locator("#catalog [data-table='Customers']")).isVisible();
        assertThat(page.locator("#tableSearch")).isVisible();
        saved.focus();
        page.keyboard().press("Space");
        assertThat(saved).hasAttribute("aria-expanded", "false");
        assertThat(page.locator("#savedQueries")).isHidden();
        // Its menu gives the focus back to the heading, which stays in sight when the group is folded.
        saved.click(new Locator.ClickOptions().setButton(MouseButton.RIGHT));
        page.keyboard().press("Escape");
        assertThat(saved).isFocused();
    }
}
