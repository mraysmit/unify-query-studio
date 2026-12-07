package com.unify.querystudio.server.ui;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;
import com.unify.querystudio.server.NorthstarConnection;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.junit.jupiter.api.Test;

import java.util.regex.Pattern;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/** UI concept specification, "Query design grid" and "Query properties and parameters" (checklist G1–G18). */
@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class GridTest extends BrowserTest {

    Locator columns() {
        return page.locator(".grid-column:not(.blank)");
    }

    @Test
    void g1_doubleClickingAFieldAddsAColumn() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        assertThat(columns()).hasCount(1);
        assertThat(cell(0, "field").locator("input")).hasValue("name");
        assertThat(cell(0, "table")).hasText("Customers");
        assertThat(field("Customers", "name").locator(".selected-dot")).isVisible();
        assertThat(sql()).containsText("SELECT \"name\"");
        assertThat(sql()).containsText("FROM " + table("Customers"));
    }

    @Test
    void g2_enterOnAFocusedFieldAddsIt() {
        emptyDesign();
        addTable("Customers");
        field("Customers", "city").focus();
        page.keyboard().press("Enter");
        assertThat(cell(0, "field").locator("input")).hasValue("city");
    }

    @Test
    void g3_columnsMoveAndAreRemoved() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        addField("Customers", "city");
        column(1).locator("[data-move='-1']").click();
        assertThat(cell(0, "field").locator("input")).hasValue("city");
        assertThat(sql()).containsText("SELECT \"city\", \"name\"");
        column(0).locator("[data-remove]").click();
        assertThat(columns()).hasCount(1);
        assertThat(cell(0, "field").locator("input")).hasValue("name");
    }

    @Test
    void g4_totalsAddsTheTotalRowAndOffersSumOnlyForNumbers() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "status");
        addField("Orders", "total");
        page.locator("#toggleTotals").click();
        assertThat(cell(0, "total").locator("select")).hasValue("GROUP_BY");
        assertThat(cell(0, "total").locator("option[value='SUM']")).hasCount(0);
        cell(1, "total").locator("select").selectOption("SUM");
        assertThat(sql()).containsText("SUM(\"total\") AS \"SumOftotal\"");
        assertThat(sql()).containsText("GROUP BY \"status\"");
    }

    @Test
    void g5_aWhereColumnCannotBeShown() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "status");
        addField("Orders", "total");
        page.locator("#toggleTotals").click();
        cell(1, "total").locator("select").selectOption("WHERE");
        assertThat(cell(1, "show").locator("input")).not().isChecked();
        cell(1, "show").locator("input").click();
        assertThat(cell(1, "show").locator("input")).not().isChecked();
        assertThat(page.locator("#toast")).containsText("can't display the field for which you entered Where in the Total row");
    }

    @Test
    void g6_criteriaOnARowAreAndedAndRowsAreOred() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        addField("Customers", "city");
        cell(1, "c0").locator("input").fill("'London'");
        cell(1, "c1").locator("input").fill("'Paris'");
        assertThat(sql()).containsText("WHERE \"city\" = 'London' OR \"city\" = 'Paris'");
    }

    @Test
    void g7_insertRowAddsACriteriaRow() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "city");
        assertThat(column(0).locator("[data-row^='c']")).hasCount(2);
        cell(0, "c1").locator("input").focus();
        page.locator("#insertRow").click();
        assertThat(column(0).locator("[data-row^='c']")).hasCount(3);
        page.locator("#deleteRow").click();
        assertThat(column(0).locator("[data-row^='c']")).hasCount(2);
    }

    @Test
    void g8_anInvalidCellIsOutlinedWithTheMessageOnHover() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "total");
        cell(0, "c0").locator("input").fill(">= 'lots");
        Locator input = cell(0, "c0").locator("input");
        assertThat(input).hasClass(Pattern.compile("criteria-error"));
        assertThat(input).hasAttribute("aria-invalid", "true");
        assertThat(input).hasAttribute("title", Pattern.compile(".+"));
    }

    @Test
    void g16_theCharactersAtFaultAreUnderlined_untilTheCellIsEdited() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "total");
        Locator input = cell(0, "c0").locator("input");
        input.fill(">= 1 0");
        assertThat(cell(0, "c0").locator(".cell-fault")).hasText("0");
        assertThat(cell(0, "c0").locator(".cell-fault-layer")).hasAttribute("aria-hidden", "true");
        input.fill(">= 10");
        assertThat(cell(0, "c0").locator(".cell-fault")).hasCount(0);

        Locator blank = page.locator(".grid-column.blank [data-row='field'] input");
        blank.fill("\"total\" * * 2");
        blank.press("Enter");
        assertThat(cell(1, "field").locator(".cell-fault")).hasText("* *");
    }

    @Test
    void g16_aNameTheDatabaseDoesNotHaveIsUnderlinedToo() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "total");
        cell(0, "c0").locator("input").fill("> 10 OR = nope");
        assertThat(cell(0, "c0").locator(".cell-fault")).hasText("nope");
        cell(0, "c0").locator("input").fill("> 10");

        Locator blank = page.locator(".grid-column.blank [data-row='field'] input");
        blank.fill("UPPER(\"Orders\".\"nope\")");
        blank.press("Enter");
        assertThat(cell(1, "field").locator(".cell-fault")).hasText("\"nope\"");
    }

    @Test
    void g9_typingAnAliasAndExpressionIntoTheBlankColumnAddsIt() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "order_id");
        Locator blank = page.locator(".grid-column.blank [data-row='field'] input");
        blank.fill("Doubled: \"total\" * 2");
        blank.press("Enter");
        assertThat(columns()).hasCount(2);
        assertThat(cell(1, "alias").locator("input")).hasValue("Doubled");
        assertThat(sql()).containsText("\"total\" * 2 AS \"Doubled\"");
        // Enter adds it once: the change event that follows must not add it again.
        assertThat(page.locator("#fieldCount")).hasText("2 fields");
        assertThat(sql()).not().containsText("AS \"Doubled\", \"total\" * 2");
    }

    @Test
    void g10_theAllFieldsColumnHasNoSortTotalOrCriteria() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "*");
        assertThat(cell(0, "field").locator("input")).hasValue("Customers.*");
        assertThat(cell(0, "sort").locator("select")).isDisabled();
        assertThat(cell(0, "c0").locator("input")).isDisabled();
        assertThat(sql()).containsText("SELECT *");
    }

    @Test
    void g11_uniqueValuesAndTopValuesChangeTheSql() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "country");
        page.locator("#toggleUnique").click();
        // Calcite writes Unique Values over one field as a GROUP BY.
        assertThat(sql()).containsText("GROUP BY \"country\"");
        page.locator("#topValues").selectOption("5");
        assertThat(sql()).containsText(onEach("LIMIT 5", "FETCH NEXT 5 ROWS ONLY"));
    }

    @Test
    void g12_parametersAreListedWithTheirTypes() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "total");
        cell(0, "c0").locator("input").fill(">= :MinTotal");
        assertThat(sql()).containsText(":MinTotal");
        page.locator("#parametersButton").click();
        assertThat(page.locator("#dialog")).containsText("MinTotal");
        // A whole number is BIGINT on SQLite, whose INTEGER affinity holds 64 bits.
        assertThat(page.locator("#dialog")).containsText(onEach("BIGINT", "INTEGER"));
    }

    @Test
    void g13_thePropertySheetOpensWithF4() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        page.keyboard().press("F4");
        Locator sheet = page.locator("#propertySheet");
        assertThat(sheet).isVisible();
        assertThat(sheet.locator("#propUniqueRecords")).isDisabled();
        sheet.locator("#propOutputAll").check();
        // The output lists every field of the source before the grid's own.
        assertThat(sql()).containsText("SELECT \"customer_id\", \"name\", \"email\", \"city\", \"country\", \"name\" AS");
        page.keyboard().press("F4");
        assertThat(sheet).isHidden();
    }

    @Test
    void g14_deleteRemovesTheSelectedColumn() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        addField("Customers", "city");
        column(0).locator(".column-name").click();
        page.keyboard().press("Delete");
        assertThat(columns()).hasCount(1);
        assertThat(cell(0, "field").locator("input")).hasValue("city");
    }

    @Test
    void g15_addFieldOpensADialogToPickASourceAndField() {
        emptyDesign();
        addTable("Customers");
        page.locator("#addFieldButton").click();
        page.locator("#fieldSource").selectOption("Customers");
        page.locator("#fieldName").selectOption("email");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Add field").setExact(true)).last().click();
        assertThat(cell(0, "field").locator("input")).hasValue("email");
    }

    @Test
    void g17_aColumnDraggedOntoAnotherTakesItsPlace() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        addField("Customers", "city");
        addField("Customers", "country");
        cell(0, "head").dragTo(cell(2, "head"));
        assertThat(cell(0, "field").locator("input")).hasValue("city");
        assertThat(cell(1, "field").locator("input")).hasValue("country");
        assertThat(cell(2, "field").locator("input")).hasValue("name");
        assertThat(sql()).containsText("SELECT \"city\", \"country\", \"name\"");
        cell(2, "head").dragTo(cell(0, "head"));
        assertThat(cell(0, "field").locator("input")).hasValue("name");
        assertThat(cell(1, "field").locator("input")).hasValue("city");
    }

    @Test
    void g18_shiftF2OpensTheZoomBox_okPutsTheTextInTheCell_cancelLeavesIt() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "total");
        Locator criteria = cell(0, "c0").locator("input");
        criteria.fill(">= 100");
        criteria.press("Shift+F2");
        assertThat(page.locator("#dialogTitle")).hasText("Zoom");
        Locator zoom = page.locator("#zoomText");
        assertThat(zoom).hasValue(">= 100");
        assertThat(zoom).isFocused();
        zoom.fill(">= 250");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("OK")).click();
        assertThat(page.locator("#dialog")).isHidden();
        assertThat(criteria).hasValue(">= 250");
        assertThat(criteria).isFocused();
        assertThat(sql()).containsText(">= 250");
        criteria.press("Shift+F2");
        zoom.fill("< 5");
        page.keyboard().press("Escape");
        assertThat(page.locator("#dialog")).isHidden();
        assertThat(criteria).hasValue(">= 250");
        assertThat(criteria).isFocused();
    }
}
