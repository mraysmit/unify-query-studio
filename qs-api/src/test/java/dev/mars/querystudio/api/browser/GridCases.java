package dev.mars.querystudio.api.browser;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;
import org.junit.jupiter.api.Test;

import java.util.regex.Pattern;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/** UI concept specification, "Query design grid" and "Query properties and parameters" (checklist G1–G21). */
public abstract class GridCases extends BrowserTest {

    Locator columns() {
        return page.locator(".grid-column:not(.blank)");
    }

    @Test
    protected void g42_aLostSourceReplyReplaysTheSameCommandAndRestoresOneCard() {
        emptyDesign();
        var requests = new java.util.ArrayList<String>();
        page.route("**/edits", route -> {
            requests.add(route.request().postData());
            if (requests.size() > 1) {
                route.resume();
                return;
            }
            var response = route.fetch();
            org.assertj.core.api.Assertions.assertThat(response.status()).isEqualTo(200);
            response.dispose();
            route.fulfill(new com.microsoft.playwright.Route.FulfillOptions().setStatus(503)
                    .setContentType("application/json").setBody("{}"));
        });
        addSourceFromPane("Customers");
        assertThat(page.locator("#retryDraft")).isVisible();
        page.locator("#retryDraft").click();
        assertThat(card("Customers")).isVisible();
        org.assertj.core.api.Assertions.assertThat(requests).hasSize(2);
        org.assertj.core.api.Assertions.assertThat(requests.getLast()).isEqualTo(requests.getFirst()).contains("ADD_SOURCE");
        assertThat(page.locator(".table-card")).hasCount(1);
        reload();
        assertThat(page.locator(".table-card")).hasCount(1);
        addField("Customers", "city");
        assertThat(sql()).containsText("\"city\"");
    }

    @Test
    protected void g40_keyboardSelectionWaitsForTheFieldListAndEscapeCancelsIt() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        hold("/choices");
        fieldInput(0).focus();
        page.keyboard().press("Alt+ArrowDown");
        waitUntilHeld();
        page.keyboard().press("Escape");
        page.keyboard().press("Alt+ArrowDown");
        page.keyboard().press("ArrowDown");
        page.keyboard().press("ArrowDown");
        page.keyboard().press("Enter");
        release();
        assertThat(fieldInput(0)).hasValue("city");
        assertThat(fieldList()).isHidden();
        assertThat(sql()).containsText("\"city\"");
    }

    @Test
    protected void g41_aFailedTotalsLookupCanBeRetriedWithoutChangingTheDesign() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "total");
        answer("**/choices", 503, "{\"message\":\"Options unavailable\"}");
        page.locator("#toggleTotals").click();
        assertThat(toast()).containsText("Options unavailable");
        cell(0, "total").getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Retry totals"))
                .click(new Locator.ClickOptions().setTimeout(3000));
        var total = cell(0, "total").locator("select");
        assertThat(total).hasValue("GROUP_BY");
        total.selectOption("SUM");
        assertThat(sql()).containsText("SUM(");
    }

    @Test
    protected void g39_fieldMenusRetryAndRecoveredTotalsFollowTheNewFieldType() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "total");
        page.route("**/choices", route -> route.fulfill(new com.microsoft.playwright.Route.FulfillOptions()
                .setStatus(503).setContentType("application/json").setBody("{\"message\":\"Field list unavailable\"}")));
        var drop = cell(0, "field").locator(".field-drop");
        drop.click();
        assertThat(page.locator("#toast")).containsText("Field list unavailable");
        assertThat(fieldList()).isHidden();
        page.unroute("**/choices");
        drop.click();
        assertThat(fieldList()).isVisible();
        page.keyboard().press("Escape");
        page.locator("#toggleTotals").click();
        var total = cell(0, "total").locator("select");
        total.selectOption("SUM");
        assertThat(sql()).containsText("SUM(");
        reload();
        assertThat(total).hasValue("SUM");
        drop.click();
        fieldList().getByText("status").click();
        assertThat(cell(0, "field").locator("input")).hasValue("status");
        assertThat(total).hasValue("GROUP_BY");
        assertThat(total.locator("option[value=SUM]")).hasCount(0);
        assertThat(sql()).containsText("GROUP BY");
    }

    @Test
    protected void g38_sourcesPositionAndQueryPropertiesRecoverWithoutAnotherFieldEdit() {
        emptyDesign();
        page.waitForResponse("**/edits", () -> addTable("Customers"));
        reload();
        assertThat(card("Customers")).isVisible();
        assertThat(columns()).hasCount(0);
        Locator header = card("Customers").locator(".table-head");
        header.focus();
        double x = card("Customers").boundingBox().x;
        page.waitForResponse("**/edits", () -> page.keyboard().press("ArrowRight"));
        reload();
        assertThat(card("Customers")).hasAttribute("style", Pattern.compile("left: 50px; top: 30px"));
        page.keyboard().press("F4");
        Locator description = page.locator("#propDescription");
        page.locator("#canvasViewport").click(new Locator.ClickOptions().setPosition(5, 5));
        assertThat(description).isVisible();
        page.waitForResponse("**/edits", new Page.WaitForResponseOptions().setTimeout(5000),
                () -> description.fill("Customer report"));
        reload();
        assertThat(card("Customers")).isVisible();
        org.assertj.core.api.Assertions.assertThat(card("Customers").boundingBox().x)
                .isCloseTo(x + 10, org.assertj.core.api.Assertions.within(1.0));
        assertThat(columns()).hasCount(0);
        page.keyboard().press("F4");
        assertThat(description).hasValue("Customer report");
        page.locator("#propOutputAll").selectOption("yes");
        assertThat(sql()).containsText("SELECT");
        page.locator("#topValues").selectOption("25%");
        assertThat(page.locator("#propTopValues")).hasValue("25%");
        reload();
        assertThat(page.locator("#topValues")).hasValue("25%");
        assertThat(sql()).containsText("SELECT");
    }

    @Test
    protected void g36_aRecoveredEditSavesANewVersionOfTheOriginalQuery() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "city");
        String name = unique("Recover");
        SavingCases.saveAs(page, name);
        addField("Customers", "name");
        assertThat(sql()).containsText("\"name\"");
        reload();
        assertThat(page.locator("#queryName")).containsText(name);
        assertThat(fieldInput(1)).hasValue("name");
        fromFile("backstageSave");
        assertThat(toast()).containsText("Saved version 2");
        fromFile("historyButton");
        assertThat(page.locator("#dialogBody .version")).hasCount(2);
        reload();
        assertThat(page.locator("#queryName")).hasText(name);
        assertThat(fieldInput(1)).hasValue("name");
        assertThat(page.locator("#queryTabs [role=tab]")).hasAccessibleName(name);
    }

    @Test
    protected void g35_aTemporaryRecoveryFailureLeavesTheDraftAvailableOnTheNextReload() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "city");
        assertThat(sql()).containsText("\"city\"");
        answer("**/api/v1/workspaces/*/editors/*", 503, "{\"message\":\"Temporarily unavailable\"}");
        reload();
        assertThat(toast()).containsText("Reload to retry");
        reload();
        assertThat(fieldInput(0)).hasValue("city");
        assertThat(sql()).containsText("\"city\"");
    }

    @Test
    protected void g34_reloadingRecoversConfirmedFieldsCriteriaAndUnsavedStateUntilDiscarded() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "city");
        cell(0, "c0").locator("input").fill("'Seattle'");
        assertThat(sql()).containsText("Seattle");
        reload();
        assertThat(card("Customers")).isVisible();
        assertThat(fieldInput(0)).hasValue("city");
        assertThat(cell(0, "c0").locator("input")).hasValue("'Seattle'");
        assertThat(sql()).containsText("Seattle");
        closeCurrentQuery();
        page.locator("#dialogFoot [data-close]").click();
        addField("Customers", "name");
        assertThat(sql()).containsText("\"name\"");
        reload();
        assertThat(fieldInput(1)).hasValue("name");
        closeCurrentQuery();
        page.locator("#discardContinue").click();
        assertThat(card("Customers")).hasCount(0);
        reload();
        assertThat(page.locator("#emptyNewQuery")).isVisible();
        assertThat(card("Customers")).hasCount(0);
    }

    @Test
    protected void g19_aDelayedEditPreservesTypingAndCaretInTheNextColumn() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        addField("Customers", "city");
        hold("/edits");
        fieldInput(0).fill("country");
        fieldInput(1).fill("emil");
        fieldInput(1).press("ArrowLeft");
        fieldInput(1).press("ArrowLeft");
        release();
        assertThat(fieldInput(0)).hasAttribute("value", "country");
        assertThat(fieldInput(1)).isFocused();
        assertThat(fieldInput(1)).hasValue("emil");
        page.keyboard().type("a");
        page.keyboard().press("Tab");
        assertThat(fieldInput(1)).hasAttribute("value", "email");
        assertThat(sql()).containsText("\"email\"");
    }

    @Test
    protected void g1_doubleClickingAFieldAddsAColumn() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        assertThat(columns()).hasCount(1);
        assertThat(cell(0, "field").locator("input")).hasValue("name");
        assertThat(cell(0, "table")).hasText("Customers");
        assertThat(sql()).containsText("SELECT \"name\"");
        assertThat(sql()).containsText("FROM " + table("Customers"));
    }

    @Test
    protected void g2_enterOnAFocusedFieldAddsIt() {
        emptyDesign();
        addTable("Customers");
        field("Customers", "city").focus();
        page.keyboard().press("Enter");
        assertThat(cell(0, "field").locator("input")).hasValue("city");
    }

    /** Moves a column one place left with its cell's shortcut menu, the way to move it from the keyboard. */
    void moveLeft(int column) {
        cell(column, "c0").locator("input").focus();
        page.keyboard().press("Shift+F10");
        page.locator("#contextMenu").getByRole(AriaRole.MENUITEM, new Locator.GetByRoleOptions().setName("Move Column Left")).click();
    }

    @Test
    protected void g3_columnsMoveAndAreRemoved() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        addField("Customers", "city");
        moveLeft(1);
        assertThat(cell(0, "field").locator("input")).hasValue("city");
        assertThat(sql()).containsText("SELECT \"city\", \"name\"");
        moveLeft(0); // the first column stays first
        assertThat(cell(0, "field").locator("input")).hasValue("city");
        cell(0, "head").click(); // its selector bar selects it, and Delete removes it
        page.keyboard().press("Delete");
        assertThat(columns()).hasCount(1);
        assertThat(cell(0, "field").locator("input")).hasValue("name");
    }

    @Test
    protected void g4_totalsAddsTheTotalRowAndOffersSumOnlyForNumbers() {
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
    protected void g5_aWhereColumnCannotBeShown() {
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
    protected void g6_criteriaOnARowAreAndedAndRowsAreOred() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        addField("Customers", "city");
        cell(1, "c0").locator("input").fill("'London'");
        cell(1, "c1").locator("input").fill("'Paris'");
        assertThat(sql()).containsText("WHERE \"city\" = 'London' OR \"city\" = 'Paris'");
    }

    @Test
    protected void g7_insertRowAddsACriteriaRow() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "city");
        cell(0, "c1").locator("input").fill("'Paris'");
        cell(0, "c1").locator("input").focus();
        page.locator("#insertRow").click(); // above the row: its criteria move down one
        assertThat(cell(0, "c1").locator("input")).hasValue("");
        assertThat(cell(0, "c2").locator("input")).hasValue("'Paris'");
        page.locator("#deleteRow").click();
        assertThat(cell(0, "c1").locator("input")).hasValue("'Paris'");
    }

    @Test
    protected void g8_anInvalidCellIsOutlinedWithTheMessageOnHover() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "total");
        cell(0, "c0").locator("input").fill(">= 'lots");
        Locator input = cell(0, "c0").locator("input");
        assertThat(input).hasClass(Pattern.compile("criteria-error"));
        assertThat(input).hasAttribute("aria-invalid", "true");
        assertThat(input).hasAttribute("title", Pattern.compile(".+"));
        assertThat(input).hasAttribute("aria-describedby", Pattern.compile(".+"));
        assertThat(input).hasAccessibleDescription(input.getAttribute("title"));
        input.fill(">= 10");
        assertThat(sql()).containsText(">= 10");
        assertThat(input).not().hasAttribute("aria-invalid", "true");
        assertThat(input).not().hasAttribute("aria-describedby", Pattern.compile(".+"));
        assertThat(input).hasAccessibleDescription("");
    }

    @Test
    protected void g16_theCharactersAtFaultAreUnderlined_untilTheCellIsEdited() {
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
    protected void g16_aDelayedDiagnosticCannotUnderlinePastTheShorterFieldBeingTyped() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "total");
        assertThat(sql()).containsText("\"total\"");
        hold("/design:compile");
        Locator blank = page.locator(".grid-column.blank [data-row='field'] input");
        blank.fill("Doubled: \"total\" * * 2");
        blank.press("Enter");
        waitUntilHeld();

        // The server's range refers to '* *' in the previous expression. The new text is still uncommitted.
        Locator field = cell(1, "field").locator("input");
        field.fill("total");
        answerTheHeldCompile();
        assertThat(field).hasAttribute("aria-invalid", "true");
        assertThat(field).hasValue("total");
        assertThat(cell(1, "field").locator(".cell-fault-layer")).hasCount(0);
    }

    @Test
    protected void g16_aNameTheDatabaseDoesNotHaveIsUnderlinedToo() {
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
    protected void g9_typingAnAliasAndExpressionIntoTheBlankColumnAddsIt() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "order_id");
        Locator blank = page.locator(".grid-column.blank [data-row='field'] input");
        blank.fill("Doubled: \"total\" * 2");
        blank.press("Enter");
        assertThat(columns()).hasCount(2);
        assertThat(cell(1, "field").locator("input")).hasValue("Doubled: \"total\" * 2"); // the name stays in the cell, as in Access
        assertThat(sql()).containsText("\"total\" * 2 AS \"Doubled\"");
        // Enter adds it once: the change event that follows must not add it again.
        assertThat(sql()).not().containsText("AS \"Doubled\", \"total\" * 2");
    }

    @Test
    protected void g9_anExpressionTypedWithNoTablesIsASelectWithoutFrom() {
        emptyDesign();
        Locator blank = page.locator(".grid-column.blank [data-row='field'] input");
        blank.fill("mycol: test");
        blank.press("Enter");
        Locator field = cell(0, "field").locator("input");
        assertThat(field).hasValue("mycol: test");
        assertThat(sql()).hasText(java.util.regex.Pattern.compile("^SELECT\\s+\"test\" AS \"mycol\"$"));
        assertThat(page.locator("#designNotice")).isHidden(); // not the server failing
        assertThat(field).hasClass(java.util.regex.Pattern.compile("criteria-error")); // with no tables, no field is called test
        // An expression naming no field runs as it is.
        enter(field, "mycol: 1 + 1");
        assertThat(sql()).hasText(java.util.regex.Pattern.compile("^SELECT\\s+1 \\+ 1 AS \"mycol\"$"));
        page.locator("#runQuery").click();
        Locator rows = page.locator("#resultsView .result-table tbody tr");
        assertThat(rows).hasCount(1);
        assertThat(rows.first().locator("td").nth(1)).hasText("2");
    }

    @Test
    protected void g10_theAllFieldsColumnHasNoSortTotalOrCriteria() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "*");
        assertThat(cell(0, "field").locator("input")).hasValue("Customers.*");
        assertThat(cell(0, "sort").locator("select")).isDisabled();
        assertThat(cell(0, "c0").locator("input")).isDisabled();
        assertThat(sql()).containsText("SELECT *");
    }

    @Test
    protected void g11_uniqueValuesAndTopValuesChangeTheSql() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "country");
        page.locator("#propertiesButton").click();
        page.locator("#propUnique").selectOption("yes");
        page.locator("#closeSheet").click();
        // Calcite writes Unique Values over one field as a GROUP BY.
        assertThat(sql()).containsText("GROUP BY \"country\"");
        page.locator("#topValues").selectOption("5");
        assertThat(sql()).containsText(onEach("LIMIT 5", "FETCH NEXT 5 ROWS ONLY"));
    }

    @Test
    protected void g12_parametersAreListedWithTheirTypes() {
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
    protected void g13_thePropertySheetOpensWithF4() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        page.keyboard().press("F4");
        Locator sheet = page.locator("#propertySheet");
        assertThat(sheet).isVisible();
        sheet.locator("#propOutputAll").selectOption("yes");
        // The output lists every field of the source before the grid's own.
        assertThat(sql()).containsText("SELECT \"customer_id\", \"name\", \"email\", \"city\", \"country\", \"name\" AS");
        page.keyboard().press("F4");
        assertThat(sheet).isHidden();
    }

    @Test
    protected void g14_deleteRemovesTheSelectedColumn() {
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
    protected void g17_aColumnDraggedOntoAnotherTakesItsPlace() {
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
    protected void g18_shiftF2OpensTheZoomBox_okPutsTheTextInTheCell_cancelLeavesIt() {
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

    Locator blank() {
        return page.locator(".grid-column.blank [data-row='field'] input");
    }

    /** Types into a cell and leaves it, as a user commits an edit. */
    void enter(Locator input, String text) {
        input.fill(text);
        input.press("Tab");
    }

    @Test
    protected void g19_aColumnsFieldCellTakesAFieldATableStarOrAnExpression() {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        addField("Customers", "name");
        Locator field = cell(0, "field").locator("input");
        enter(field, "city");
        assertThat(cell(0, "table").locator("select")).hasValue("Customers");
        assertThat(sql()).containsText("SELECT \"Customers\".\"city\"");
        // Both tables have customer_id: the column's own table is meant.
        enter(field, "customer_id");
        assertThat(cell(0, "table").locator("select")).hasValue("Customers");
        assertThat(sql()).containsText("SELECT \"Customers\".\"customer_id\"");
        enter(field, "Orders.total");
        assertThat(cell(0, "table").locator("select")).hasValue("Orders");
        assertThat(sql()).containsText("SELECT \"Orders\".\"total\"");
        enter(field, "Customers.*");
        assertThat(cell(0, "sort").locator("select")).isDisabled();
        enter(cell(0, "field").locator("input"), "Doubled: \"total\" * 2");
        assertThat(sql()).containsText("AS \"Doubled\"");
        assertThat(cell(0, "table").locator("select")).hasValue("");
        assertThat(sql()).containsText("\"total\" * 2 AS \"Doubled\"");
        // Emptying the cell changes nothing.
        enter(cell(0, "field").locator("input"), "");
        assertThat(cell(0, "field").locator("input")).hasValue("Doubled: \"total\" * 2");
    }

    @Test
    protected void g9_aFieldTypedIntoTheEmptyColumnIsAddedWhenTheCellIsLeft_andBlankTextAddsNothing() {
        emptyDesign();
        addTable("Customers");
        blank().press("Enter");
        enter(blank(), "   ");
        assertThat(columns()).hasCount(0);
        enter(blank(), "Customers.city");
        assertThat(columns()).hasCount(1);
        assertThat(cell(0, "table")).hasText("Customers");
        enter(blank(), "Customers.*");
        assertThat(columns()).hasCount(2);
        assertThat(cell(1, "field").locator("input")).hasValue("Customers.*");
    }

    @Test
    protected void g9_aNameTwoSourcesShareTypedIntoTheEmptyColumnIsMarkedAsAmbiguous_andTableFieldChoosesOne() {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        enter(blank(), "customer_id");
        assertThat(columns()).hasCount(1);
        assertThat(cell(0, "table").locator("select")).hasValue("");
        Locator field = cell(0, "field").locator("input");
        assertThat(field).hasValue("customer_id");
        assertThat(field).hasClass(Pattern.compile("criteria-error"));
        assertThat(field).hasAttribute("title", "Column 'customer_id' is ambiguous");
        assertThat(field).hasAttribute("aria-describedby", Pattern.compile(".+"));
        assertThat(field).hasAccessibleDescription("Column 'customer_id' is ambiguous");
        enter(field, "Orders.customer_id");
        assertThat(cell(0, "table").locator("select")).hasValue("Orders");
        assertThat(field).not().hasClass(Pattern.compile("criteria-error"));
        assertThat(field).hasAccessibleDescription("");
        assertThat(sql()).containsText("SELECT \"Orders\".\"customer_id\"");
    }

    @Test
    protected void g20_anOutputNameSortAndShowChangeTheSql() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        addField("Customers", "city");
        enter(cell(0, "field").locator("input"), "Customer: name");
        assertThat(sql()).containsText("\"name\" AS \"Customer\"");
        cell(1, "sort").locator("select").selectOption("DESC");
        assertThat(sql()).containsText("ORDER BY \"city\" DESC");
        cell(1, "show").locator("input").uncheck();
        assertThat(sql()).not().containsText("\"city\" FROM");
        assertThat(sql()).containsText("SELECT \"name\" AS \"Customer\"\nFROM");
        cell(1, "show").locator("input").check();
        assertThat(sql()).containsText("\"city\"\nFROM");
    }

    @Test
    protected void g6_anEmptiedCriteriaCellDropsItsCondition() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "city");
        cell(0, "c0").locator("input").fill("'London'");
        assertThat(sql()).containsText("WHERE");
        cell(0, "c0").locator("input").fill("");
        assertThat(sql()).not().containsText("WHERE");
    }

    @Test
    protected void g7_deleteRowEmptiesARowWhenOnlyTwoAreLeft() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "city");
        cell(0, "c1").locator("input").fill("'Paris'");
        assertThat(sql()).containsText("WHERE");
        cell(0, "c1").locator("input").focus();
        page.locator("#deleteRow").click();
        assertThat(cell(0, "c1").locator("input")).hasValue("");
        assertThat(sql()).not().containsText("WHERE");
    }

    @Test
    protected void g17_aColumnDroppedOnTheEmptyColumnGoesToTheEnd_andOneDroppedOnItselfStays() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        addField("Customers", "city");
        page.locator("#runQuery").click();
        assertThat(page.locator("#resultsView .result-table")).isVisible();
        view("Design View");
        cell(0, "head").dragTo(cell(0, "head"), new Locator.DragToOptions()
                .setSourcePosition(10, 5).setTargetPosition(60, 5)); // within its own selector bar
        assertThat(cell(0, "field").locator("input")).hasValue("name");
        assertThat(page.locator("#queryStatus")).not().containsText("Query changed"); // nothing changed
        cell(0, "head").dragTo(page.locator(".grid-column.blank"));
        assertThat(cell(0, "field").locator("input")).hasValue("city");
        assertThat(cell(1, "field").locator("input")).hasValue("name");
    }

    @Test
    protected void g17_theDropMarkGoesWhenTheColumnIsDraggedOutOfTheGrid() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        addField("Customers", "city");
        page.evaluate("""
                () => {
                  const dataTransfer = new DataTransfer();
                  dataTransfer.setData('application/x-qs-column', 'any');
                  const target = document.querySelectorAll('.grid-column[data-column]')[1];
                  target.dispatchEvent(new DragEvent('dragover', {bubbles: true, cancelable: true, dataTransfer}));
                }""");
        assertThat(column(1)).hasClass(Pattern.compile("drop-target"));
        page.evaluate("""
                () => {
                  const within = document.querySelectorAll('.grid-column[data-column]')[0];
                  within.dispatchEvent(new DragEvent('dragleave', {bubbles: true, relatedTarget: document.querySelector('#designGrid .grid-labels')}));
                }""");
        assertThat(column(1)).hasClass(Pattern.compile("drop-target")); // still over the grid
        page.evaluate("""
                () => {
                  const within = document.querySelectorAll('.grid-column[data-column]')[1];
                  within.dispatchEvent(new DragEvent('dragleave', {bubbles: true, relatedTarget: document.querySelector('#canvasViewport')}));
                }""");
        assertThat(page.locator(".grid-column.drop-target")).hasCount(0);
    }

    @Test
    protected void g1_aFieldDraggedOntoTheGridAddsAColumn() {
        emptyDesign();
        addTable("Customers");
        field("Customers", "city").dragTo(page.locator(".grid-column.blank"));
        assertThat(columns()).hasCount(1);
        assertThat(cell(0, "field").locator("input")).hasValue("city");
    }

    @Test
    protected void g21_theGridTakesOnlyFieldsAndColumns_andTextDraggedFromACellOrACardHeaderMovesNothing() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        @SuppressWarnings("unchecked")
        java.util.List<Object> r = (java.util.List<Object>) page.evaluate("""
                () => {
                  const drag = (type, el, text) => {
                    const dataTransfer = new DataTransfer();
                    if (text) dataTransfer.setData('text/plain', text);
                    const e = new DragEvent(type, {bubbles: true, cancelable: true, dataTransfer});
                    el.dispatchEvent(e);
                    return e;
                  };
                  const over = drag('dragover', document.querySelector('.grid-column.blank input'), 'some text');
                  const fromCell = drag('dragstart', document.querySelector('.grid-column[data-column] [data-row=field] input'));
                  const fromHeader = drag('dragstart', document.querySelector('.table-card .table-head'));
                  return [over.defaultPrevented, fromCell.dataTransfer.types.length, fromHeader.dataTransfer.types.length];
                }""");
        org.assertj.core.api.Assertions.assertThat(r).containsExactly(false, 0, 0);
    }

    @Test
    protected void g8_aProblemStaysMarkedWhileOtherCellsAreEdited_andIsClearedOnceFixed() {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        addTable("OrderItems");
        addField("Customers", "name");
        Locator join = page.locator("#connections .join").first();
        join.locator(".join-hit").dblclick(new Locator.DblclickOptions().setForce(true));
        page.locator("#dialog input[value='LEFT']").check();
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("OK")).click();
        assertThat(card("Orders")).hasClass(Pattern.compile("error"));
        page.waitForResponse("**/design:compile?*", () -> cell(0, "c0").locator("input").fill("'Ann'"));
        assertThat(card("Orders")).hasClass(Pattern.compile("error"));
        assertThat(card("Orders")).hasAttribute("title", Pattern.compile("ambiguous outer joins"));
        join.locator(".join-hit").dblclick(new Locator.DblclickOptions().setForce(true));
        page.locator("#dialog input[value='INNER']").check();
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("OK")).click();
        assertThat(sql()).containsText("'Ann'");
        assertThat(card("Orders")).not().hasClass(Pattern.compile("error"));
        assertThat(card("Orders")).not().hasAttribute("title", Pattern.compile(".*"));
    }

    @Test
    protected void g16_anUnderlineIsKeptOnceWhileAnotherCellIsEdited() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "total");
        addField("Orders", "status");
        cell(0, "c0").locator("input").fill(">= 1 0");
        assertThat(cell(0, "c0").locator(".cell-fault")).hasText("0");
        page.waitForResponse("**/design:compile?*", () -> cell(1, "c0").locator("input").fill("'open'"));
        assertThat(page.locator(".cell-fault-layer")).hasCount(1);
    }

    @Test
    protected void g14_clickingTheRowLabelsKeepsTheSelectedColumn() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        addField("Customers", "city");
        column(0).locator(".column-name").click();
        page.locator(".grid-labels .grid-label").nth(2).click();
        assertThat(column(0)).hasClass(Pattern.compile("selected"));
        page.keyboard().press("Delete");
        assertThat(cell(0, "field").locator("input")).hasValue("city");
    }

    @Test
    protected void g11_topValuesBackToAllRemovesTheLimit() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "country");
        page.locator("#topValues").selectOption("5");
        assertThat(sql()).containsText(onEach("LIMIT 5", "FETCH NEXT 5 ROWS ONLY"));
        page.locator("#topValues").selectOption("");
        assertThat(sql()).not().containsText(onEach("LIMIT", "FETCH"));
    }

    @Test
    protected void g13_thePropertySheetSetsTopAndUniqueValues_andOpensAndClosesWithItsButtons() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "country");
        page.locator("#propertiesButton").click();
        Locator sheet = page.locator("#propertySheet");
        assertThat(sheet).isVisible();
        enter(page.locator("#propTopValues"), "3");
        assertThat(sql()).containsText(onEach("LIMIT 3", "FETCH NEXT 3 ROWS ONLY"));
        assertThat(page.locator("#topValues")).hasValue("3");
        enter(page.locator("#propTopValues"), "0");
        assertThat(sql()).not().containsText(onEach("LIMIT", "FETCH"));
        page.locator("#propUnique").selectOption("yes");
        assertThat(sql()).containsText("GROUP BY \"country\"");
        page.locator("#closeSheet").click();
        assertThat(sheet).isHidden();
    }

    @Test
    protected void g12_aQueryWithoutParametersSaysHowToWriteOne() {
        emptyDesign();
        page.locator("#parametersButton").click();
        assertThat(page.locator("#dialog")).containsText("This query has no parameters. Write one as :name in a criteria cell");
    }

    @Test
    protected void g18_theZoomBoxOfTheEmptyColumnAddsAColumn_enterIsOk_andOkWithoutAChangeLeavesTheCell() {
        page.clock().install();
        emptyDesign();
        addTable("Customers");
        blank().press("Shift+F2");
        page.locator("#zoomText").fill("city");
        page.clock().pauseAt(((Number) page.evaluate("Date.now()")).longValue() + 1_000);
        page.locator("#zoomText").press("Enter");
        assertThat(columns()).hasCount(1);
        assertThat(cell(0, "field").locator("input")).hasValue("city");
        assertThat(blank()).isFocused();
        Locator criteria = cell(0, "c0").locator("input");
        // Move to Criteria before the next paint and type into whichever cell still has focus.
        criteria.focus();
        page.clock().runFor(32);
        page.keyboard().insertText("'Paris'");
        page.clock().resume();
        assertThat(criteria).hasValue("'Paris'");
        page.locator("#runQuery").click();
        // The run's end, not the placeholder Datasheet view shows while it runs.
        assertThat(page.locator("#queryStatus")).containsText(Pattern.compile("rows? ·"));
        view("Design View");
        criteria.press("Shift+F2");
        assertThat(page.locator("#zoomText")).hasValue("'Paris'");
        page.locator("#zoomOk").click();
        assertThat(criteria).hasValue("'Paris'");
        assertThat(page.locator("#queryStatus")).not().containsText("Query changed");
        assertThat(criteria).isFocused();
    }
    Locator fieldInput(int column) {
        return cell(column, "field").locator("input");
    }

    @Test
    protected void g25_aFieldDroppedOnAColumnIsInsertedBeforeIt_andOnTheEmptyColumnAtTheEnd() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        addField("Customers", "city");
        field("Customers", "email").dragTo(column(1));
        assertThat(fieldInput(0)).hasValue("name");
        assertThat(fieldInput(1)).hasValue("email");
        assertThat(fieldInput(2)).hasValue("city");
        field("Customers", "country").dragTo(page.locator(".grid-column.blank"));
        assertThat(fieldInput(3)).hasValue("country");
        // A selection dropped on a column goes before it, in the card's order.
        field("Customers", "customer_id").click();
        field("Customers", "country").click(new Locator.ClickOptions().setModifiers(java.util.List.of(com.microsoft.playwright.options.KeyboardModifier.CONTROL)));
        field("Customers", "country").dragTo(column(0));
        assertThat(fieldInput(0)).hasValue("customer_id");
        assertThat(fieldInput(1)).hasValue("country");
        assertThat(fieldInput(2)).hasValue("name");
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(6);
    }

    @Test
    protected void g24_insertColumnAddsAnEmptyColumnBeforeTheSelectedOne_andDeleteColumnRemovesTheSelectedColumn() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        addField("Customers", "city");
        assertThat(page.locator("#deleteColumn")).isDisabled();
        page.locator("#insertColumn").click(); // nothing selected: at the end
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(3);
        assertThat(fieldInput(2)).hasValue("");
        column(1).locator(".column-name").click();
        assertThat(page.locator("#deleteColumn")).isEnabled();
        page.locator("#insertColumn").click();
        assertThat(fieldInput(1)).hasValue("");
        assertThat(fieldInput(2)).hasValue("city");
        // An empty column is left out of the SQL; typing a field fills it.
        assertThat(sql()).containsText(Pattern.compile("SELECT \"name\", \"city\""));
        fieldInput(1).fill("email");
        fieldInput(1).press("Tab");
        assertThat(sql()).containsText(Pattern.compile("SELECT \"name\", \"email\", \"city\""));
        column(2).locator(".column-name").click();
        page.locator("#deleteColumn").click();
        assertThat(fieldInput(2)).hasValue("");
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(3);
        assertThat(page.locator("#deleteColumn")).isDisabled();
        assertThat(sql()).containsText(Pattern.compile("SELECT \"name\", \"email\"\n"));
    }

    @Test
    protected void g24_aGridOfEmptyColumnsOnlyHasNoSqlYet() {
        emptyDesign();
        addTable("Customers");
        page.locator("#insertColumn").click();
        assertThat(sql()).containsText("Add fields to the grid");
    }

    @Test
    protected void g29_sortsTakePriorityFromLeftToRight_soMovingASortedColumnChangesTheOrderBy() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "country");
        addField("Customers", "name");
        cell(0, "sort").locator("select").selectOption("DESC");
        cell(1, "sort").locator("select").selectOption("ASC");
        assertThat(sql()).containsText("ORDER BY \"country\" DESC, \"name\"");
        moveLeft(1);
        assertThat(sql()).containsText("ORDER BY \"name\", \"country\" DESC");
    }

    @Test
    protected void g28_aGridColumnIsResizedAtItsHeadersEdge_fitsItsContentsOnADoubleClick_andKeepsItsWidth() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        addField("Customers", "city");
        Locator edge = column(0).locator(".col-resize");
        assertThat(edge).hasAttribute("aria-label", "Resize the column name");
        double before = column(0).boundingBox().width;
        var b = edge.boundingBox();
        page.mouse().move(b.x + b.width / 2, b.y + b.height / 2);
        page.mouse().down();
        page.mouse().move(b.x + b.width / 2 + 60, b.y + b.height / 2, new com.microsoft.playwright.Mouse.MoveOptions().setSteps(4));
        page.mouse().up();
        org.assertj.core.api.Assertions.assertThat(column(0).boundingBox().width).isCloseTo(before + 60, org.assertj.core.api.Assertions.within(2.0));
        edge.focus();
        page.keyboard().press("ArrowLeft");
        page.keyboard().press("ArrowLeft");
        org.assertj.core.api.Assertions.assertThat(column(0).boundingBox().width).isCloseTo(before + 40, org.assertj.core.api.Assertions.within(2.0));
        // Double-clicking the edge fits the column to its text.
        String address = "Place: UPPER(city) || ', ' || UPPER(country) || ' (customer address)'";
        fieldInput(1).fill(address);
        fieldInput(1).press("Tab");
        Locator wide = cell(1, "field").locator("input");
        assertThat(wide).hasAttribute("value", address);
        org.assertj.core.api.Assertions.assertThat((Boolean) wide.evaluate("el => el.scrollWidth > el.clientWidth")).isTrue();
        column(1).locator(".col-resize").dblclick();
        org.assertj.core.api.Assertions.assertThat((Boolean) wide.evaluate("el => el.scrollWidth > el.clientWidth")).isFalse();
        double fitted = column(1).boundingBox().width;
        String name = unique("Widths");
        SavingCases.saveAs(page, name);
        reload();
        page.locator("#savedQueries .saved-query", new Page.LocatorOptions().setHasText(name)).click();
        assertThat(fieldInput(1)).hasValue(Pattern.compile("UPPER"));
        org.assertj.core.api.Assertions.assertThat(column(0).boundingBox().width).isCloseTo(before + 40, org.assertj.core.api.Assertions.within(2.0));
        org.assertj.core.api.Assertions.assertThat(column(1).boundingBox().width).isCloseTo(fitted, org.assertj.core.api.Assertions.within(2.0));
    }
    @Test
    protected void g28_otherKeysTheRightButtonAndDoubleClicksElsewhereLeaveAColumnsWidth_andArrowRightWidensIt() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        Locator edge = column(0).locator(".col-resize");
        double before = column(0).boundingBox().width;
        edge.focus();
        page.keyboard().press("Enter");
        var e = edge.boundingBox(); // a drag with the right button resizes nothing
        page.mouse().move(e.x + e.width / 2, e.y + e.height / 2);
        page.mouse().down(new com.microsoft.playwright.Mouse.DownOptions().setButton(com.microsoft.playwright.options.MouseButton.RIGHT));
        page.mouse().move(e.x + 60, e.y + e.height / 2, new com.microsoft.playwright.Mouse.MoveOptions().setSteps(3));
        page.mouse().up(new com.microsoft.playwright.Mouse.UpOptions().setButton(com.microsoft.playwright.options.MouseButton.RIGHT));
        page.keyboard().press("Escape");
        cell(0, "c0").locator("input").dblclick();
        org.assertj.core.api.Assertions.assertThat(column(0).boundingBox().width).isCloseTo(before, org.assertj.core.api.Assertions.within(1.0));
        assertThat(column(0)).not().hasClass(Pattern.compile("selected"));
        edge.focus();
        page.keyboard().press("ArrowRight");
        org.assertj.core.api.Assertions.assertThat(column(0).boundingBox().width).isCloseTo(before + 10, org.assertj.core.api.Assertions.within(1.0));
    }
    @Test
    protected void g26_tableNamesHidesAndShowsTheTableRow() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        Locator toggle = page.locator("#toggleTableNames");
        assertThat(toggle).hasAttribute("aria-pressed", "true");
        assertThat(cell(0, "table")).hasText("Customers");
        toggle.click();
        assertThat(toggle).hasAttribute("aria-pressed", "false");
        assertThat(cell(0, "table")).hasCount(0);
        assertThat(page.locator(".grid-label", new Page.LocatorOptions().setHasText(Pattern.compile("^Table$")))).hasCount(0);
        assertThat(page.locator(".grid-column.blank .grid-cell")).hasCount(page.locator(".grid-label").count());
        toggle.click();
        assertThat(cell(0, "table")).hasText("Customers");
    }

    @Test
    protected void g32_theZoomBoxsFontButtonChangesItsFontAndSize_andTheChoiceIsKeptForTheNextZoom() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        cell(0, "c0").locator("input").focus();
        page.keyboard().press("Shift+F2");
        Locator zoom = page.locator("#zoomText");
        assertThat(zoom).hasCSS("font-size", "14px");
        page.locator("#zoomFont").click();
        page.locator("#zoomFontSize").selectOption("20");
        page.locator("#zoomFontFamily").selectOption("monospace");
        assertThat(zoom).hasCSS("font-size", "20px");
        assertThat(zoom).hasCSS("font-family", "monospace");
        page.keyboard().press("Escape");
        cell(0, "c0").locator("input").focus();
        page.keyboard().press("Shift+F2");
        assertThat(zoom).hasCSS("font-size", "20px");
        page.keyboard().press("Escape");
        reload();
        addSourceFromPane("Customers");
        field("Customers", "name").dblclick();
        cell(0, "c0").locator("input").focus();
        page.keyboard().press("Shift+F2");
        assertThat(zoom).hasCSS("font-family", "monospace");
    }

    @Test
    protected void g34_doubleClickingAPropertySheetValueWithADropDownMovesItToTheNextValue() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        page.keyboard().press("F4");
        Locator outputAll = page.locator("#propOutputAll");
        assertThat(outputAll).hasValue("no");
        outputAll.dblclick();
        assertThat(outputAll).hasValue("yes");
        assertThat(sql()).containsText("\"email\"");
        outputAll.dblclick();
        assertThat(outputAll).hasValue("no");
        assertThat(sql()).not().containsText("\"email\"");
        page.locator("#propUnique").dblclick();
        assertThat(page.locator("#propUnique")).hasValue("yes");
        page.locator("#propUniqueRecords").dblclick();
        assertThat(page.locator("#propUniqueRecords")).hasValue("yes");
        assertThat(page.locator("#propUnique")).hasValue("no");
    }

    @Test
    protected void g35_aCrosstabShowsAColumnPerHeadingReadFromTheData_columnHeadingsFixesThem_andCrosstabAgainEndsIt() {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        addField("Customers", "country");
        addField("Orders", "status");
        addField("Orders", "total");
        page.locator("#toggleCrosstab").click();
        assertThat(page.locator("#toggleCrosstab")).hasAttribute("aria-pressed", "true");
        assertThat(page.locator("#toggleTotals")).hasAttribute("aria-pressed", "true");
        assertThat(page.locator(".grid-label", new Page.LocatorOptions().setHasText("Crosstab"))).hasCount(1);
        assertThat(cell(0, "show")).hasCount(0); // a crosstab has no Show row
        assertThat(page.locator("#designNotice")).containsText("A crosstab needs at least one Row Heading, one Column Heading and one Value.");
        cell(0, "crosstab").locator("select").selectOption("ROW_HEADING");
        cell(1, "crosstab").locator("select").selectOption("COLUMN_HEADING");
        cell(2, "total").locator("select").selectOption("SUM");
        cell(2, "crosstab").locator("select").selectOption("VALUE");
        // Complete, it reads its Column Headings from the data each time it is compiled, as Access reads them each time
        // it runs: the property stays blank, and shows them greyed.
        page.locator("#propertiesButton").click();
        Locator headings = page.locator("#propColumnHeadings");
        assertThat(headings).hasAttribute("placeholder", "'Cancelled', 'Completed', 'Processing', 'Shipped'");
        assertThat(headings).hasValue("");
        assertThat(sql()).containsText("AS \"Shipped\"");
        // Column Headings fixes which columns there are, and their order.
        enter(headings, "'Shipped', 'Completed'");
        page.locator("#closeSheet").click();
        page.locator("#runQuery").click();
        assertThat(page.locator("#resultsView thead th")).hasText(new String[]{"#", "country", "Shipped", "Completed"});
        // Cleared, they are read from the data again; Fill from data puts those in the property, to be edited.
        page.locator("#propertiesButton").click();
        enter(headings, "");
        assertThat(headings).hasAttribute("placeholder", "'Cancelled', 'Completed', 'Processing', 'Shipped'");
        Locator fill = page.locator("#fillHeadings");
        assertThat(fill).hasText("Fill from data");
        enter(headings, "'Shipped'");
        fill.click();
        assertThat(headings).hasValue("'Cancelled', 'Completed', 'Processing', 'Shipped'");
        assertThat(sql()).containsText("AS \"Processing\"");
        enter(headings, "");
        page.locator("#closeSheet").click();
        view("Design View");
        // Criteria with a parameter leave no headings to read, and the designer says so.
        enter(cell(1, "c0").locator("input"), "<> :Not");
        assertThat(page.locator("#designNotice")).containsText(
                "Column Headings can't be read from the data while the criteria have parameters; type the headings in Column Headings.");
        page.locator("#propertiesButton").click();
        assertThat(headings).hasAttribute("placeholder", "Read from the data");
        fill.click();
        assertThat(headings).hasValue("");
        page.locator("#closeSheet").click();
        enter(cell(1, "c0").locator("input"), "");
        assertThat(sql()).containsText("AS \"Cancelled\"");
        // Crosstab again: a totals query, with the Show row back.
        page.locator("#toggleCrosstab").click();
        assertThat(page.locator("#toggleCrosstab")).hasAttribute("aria-pressed", "false");
        assertThat(cell(0, "show")).hasCount(1);
        assertThat(cell(0, "crosstab")).hasCount(0);
        assertThat(sql()).not().containsText("CASE");
        assertThat(sql()).containsText("GROUP BY");
    }

    /** A crosstab of the orders' totals by country and status. */
    void crosstab() {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        addField("Customers", "country");
        addField("Orders", "status");
        addField("Orders", "total");
        page.locator("#toggleCrosstab").click();
        cell(0, "crosstab").locator("select").selectOption("ROW_HEADING");
        cell(1, "crosstab").locator("select").selectOption("COLUMN_HEADING");
        cell(2, "total").locator("select").selectOption("SUM");
    }

    @Test
    protected void g35_aCrosstabSavedWithHeadingsFromTheDataReadsThemAgainWhenOpened_andTypedOnesAreKept() {
        crosstab();
        cell(2, "crosstab").locator("select").selectOption("VALUE");
        assertThat(sql()).containsText("AS \"Shipped\"");
        String name = unique("Crosstab");
        SavingCases.saveAs(page, name);
        reload();
        page.locator("#savedQueries .saved-query", new Page.LocatorOptions().setHasText(name)).click();
        assertThat(sql()).containsText("AS \"Shipped\"");
        page.locator("#propertiesButton").click();
        Locator headings = page.locator("#propColumnHeadings");
        assertThat(headings).hasValue("");
        assertThat(headings).hasAttribute("placeholder", "'Cancelled', 'Completed', 'Processing', 'Shipped'");
        enter(headings, "'Shipped', 'Completed'");
        page.locator("#closeSheet").click();
        page.locator("#saveQuery").click();
        assertThat(toast()).containsText("Saved version 2.");
        reload();
        page.locator("#savedQueries .saved-query", new Page.LocatorOptions().setHasText(name)).click();
        page.locator("#propertiesButton").click();
        assertThat(headings).hasValue("'Shipped', 'Completed'");
    }

    /** Sends the held compile on to the server, and waits until the page has had its answer. */
    void answerTheHeldCompile() {
        page.waitForResponse(r -> r.url().contains("/design:compile"), () -> page.evaluate("() => window.heldCalls.shift()()"));
        page.evaluate("() => fetch('api/connections').then(r => r.text())"); // the page has had the answer
    }

    @Test
    protected void g35_anAnswerLeavesTextBeingTypedInColumnHeadingsAlone() {
        crosstab();
        hold("/design:compile");
        cell(2, "crosstab").locator("select").selectOption("VALUE");
        waitUntilHeld();
        page.locator("#propertiesButton").click();
        Locator headings = page.locator("#propColumnHeadings");
        headings.fill("'Ship"); // not entered yet, so the design is the one the answer is for
        answerTheHeldCompile();
        assertThat(headings).hasAttribute("placeholder", "'Cancelled', 'Completed', 'Processing', 'Shipped'");
        assertThat(headings).hasValue("'Ship");
    }

    @Test
    protected void g35_anEarlierEditsAnswerLeavesTextBeingTypedInThePropertySheetAlone() {
        crosstab();
        page.locator("#propertiesButton").click();
        hold("/edits");
        cell(2, "crosstab").locator("select").selectOption("VALUE");
        waitUntilHeld();
        Locator headings = page.locator("#propColumnHeadings");
        headings.fill("'Ship");
        release();
        assertThat(sql()).containsText("AS \"Cancelled\""); // the edit is in the design
        assertThat(headings).hasValue("'Ship");
        headings.fill("'Shipped','Completed'");
        headings.press("Enter");
        assertThat(headings).hasValue("'Shipped', 'Completed'"); // entered, so it shows what the design has
        assertThat(sql()).not().containsText("AS \"Cancelled\"");
    }

    @Test
    protected void g35_fillFromDataGivesWayToHeadingsTypedWhileItReadsThem() {
        crosstab();
        cell(2, "crosstab").locator("select").selectOption("VALUE");
        assertThat(sql()).containsText("AS \"Processing\"");
        page.locator("#propertiesButton").click();
        Locator headings = page.locator("#propColumnHeadings");
        hold("/design:compile");
        page.locator("#fillHeadings").click();
        waitUntilHeld();
        enter(headings, "'Shipped'");
        assertThat(sql()).not().containsText("Processing");
        answerTheHeldCompile();
        assertThat(headings).hasValue("'Shipped'");
        assertThat(sql()).not().containsText("Processing");
    }

    @Test
    protected void g35_anAnswerForADesignSinceChangedIsNotShown_soHeadingsTypedMeanwhileStand() {
        page.clock().install();
        // Finish setup so the held compile is for the completed crosstab, not an earlier grid edit.
        page.waitForResponse(r -> r.url().contains("/design:compile") && r.request().postData().contains("\"SUM\""),
                this::crosstab).finished();
        // Complete, the crosstab is compiled with its headings read from the data, and the server is slow to answer.
        hold("/design:compile");
        cell(2, "crosstab").locator("select").selectOption("VALUE");
        waitUntilHeld();
        // Force the old compile to answer before the server acknowledges the new headings.
        page.evaluate("() => { window.heldCompile = window.heldCalls.shift(); }");
        hold("/edits");
        page.clock().pauseAt(((Number) page.evaluate("Date.now()")).longValue() + 1_000);
        page.locator("#propertiesButton").click();
        Locator headings = page.locator("#propColumnHeadings");
        enter(headings, "'Shipped','Completed'");
        waitUntilHeld();
        page.evaluate("() => window.heldCalls.unshift(window.heldCompile)");
        answerTheHeldCompile();
        assertThat(sql()).not().containsText("Processing"); // it was for the design before the typing
        release();
        // Normalised spacing confirms the edit has landed before the timer for recompilation runs.
        assertThat(headings).hasValue("'Shipped', 'Completed'");
        assertThat(sql()).not().containsText("Processing");
        page.clock().runFor(1_000);
        assertThat(sql()).containsText("AS \"Completed\"");
        assertThat(sql()).not().containsText("Processing");
    }

    @Test
    protected void g36_uniqueRecordsReturnsEachRowOfTheShownSourceOnce_andItAndUniqueValuesClearEachOther() {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        addField("Customers", "country");
        addField("Orders", "total");
        cell(1, "show").locator("input").uncheck();
        enter(cell(1, "c0").locator("input"), ">= 100");
        page.locator("#propertiesButton").click();
        page.locator("#propUniqueRecords").selectOption("yes");
        assertThat(sql()).containsText("WHERE EXISTS (SELECT");
        page.locator("#closeSheet").click();
        page.locator("#runQuery").click();
        Locator rows = page.locator("#resultsView tbody tr");
        assertThat(rows).hasCount(9); // each customer with an order of 100 or more, once
        page.locator("#propertiesButton").click();
        page.locator("#propUnique").selectOption("yes");
        assertThat(page.locator("#propUniqueRecords")).hasValue("no");
        page.locator("#closeSheet").click();
        page.locator("#runQuery").click();
        assertThat(rows).hasCount(5); // each of their countries, once
        page.locator("#propertiesButton").click();
        page.locator("#propUniqueRecords").selectOption("yes");
        assertThat(page.locator("#propUnique")).hasValue("no");
        // A design Unique Records can't be written as says why.
        view("Design View");
        cell(1, "show").locator("input").check();
        assertThat(page.locator("#designNotice")).containsText(
                "Unique Records needs every shown or sorted field to come from one source; this query has fields from Customers and Orders.");
    }
    Locator fieldList() {
        return page.locator("#fieldList");
    }

    @Test
    protected void g23_theFieldCellsDropDownListsTheColumnsSourcesFields_andEnterChoosesOne() {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        addField("Customers", "name");
        Locator field = cell(0, "field").locator("input");
        field.focus();
        page.keyboard().press("Alt+ArrowDown");
        assertThat(fieldList()).isVisible();
        // The Table row names Customers, so only its fields, with Customers.* first, as in Access.
        assertThat(fieldList().locator("[role=option]")).hasText(new String[] {"Customers.*", "customer_id", "name", "email", "city", "country"});
        // The list opens on the cell's own field, as in Access: two down from name is city.
        page.keyboard().press("ArrowDown");
        page.keyboard().press("ArrowDown");
        page.keyboard().press("Enter");
        assertThat(fieldList()).isHidden();
        assertThat(field).hasValue("city");
        assertThat(sql()).containsText("\"city\"");
        assertThat(field).isFocused();
        // Esc closes the list and changes nothing; the button opens it too.
        cell(0, "field").locator(".field-drop").click();
        assertThat(fieldList()).isVisible();
        page.keyboard().press("ArrowDown");
        page.keyboard().press("Escape");
        assertThat(fieldList()).isHidden();
        assertThat(field).hasValue("city");
        // Clicking an option chooses it.
        cell(0, "field").locator(".field-drop").click();
        fieldList().locator("[role=option]", new Locator.LocatorOptions().setHasText("country")).click();
        assertThat(field).hasValue("country");
    }

    @Test
    protected void g23_theTableRowChoosesASource_whichLimitsTheFieldList_andTheEmptyColumnListsEverySourcesFields() {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        addField("Customers", "name");
        Locator table = cell(0, "table").locator("select");
        assertThat(table).hasValue("Customers");
        table.selectOption("Orders"); // Orders has no field "name": the column waits for a field of Orders
        assertThat(cell(0, "field").locator("input")).hasValue("");
        cell(0, "field").locator(".field-drop").click();
        assertThat(fieldList().locator("[role=option]").first()).hasText("Orders.*");
        fieldList().locator("[role=option]", new Locator.LocatorOptions().setHasText("total")).click();
        assertThat(cell(0, "field").locator("input")).hasValue("total");
        assertThat(sql()).containsText("\"total\"");
        table.selectOption("Customers"); // Customers has no total either
        table.selectOption("Orders");
        // The empty column lists every source's fields, each named with its source.
        Locator blank = page.locator(".grid-column.blank input");
        blank.focus();
        page.keyboard().press("Alt+ArrowDown");
        page.keyboard().press("Enter"); // nothing highlighted yet: Enter only closes the list
        assertThat(fieldList()).isHidden();
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(1);
        page.locator(".grid-column.blank .field-drop").click();
        page.locator("#canvasViewport").click(new Locator.ClickOptions().setPosition(5, 5)); // a click elsewhere closes it
        assertThat(fieldList()).isHidden();
        blank.focus();
        page.keyboard().press("Alt+ArrowDown");
        assertThat(fieldList().locator("[role=option]").first()).hasText("Customers.*");
        assertThat(fieldList().locator("[role=option]", new Locator.LocatorOptions().setHasText(Pattern.compile("^Orders\\.status$")))).hasCount(1);
        fieldList().locator("[role=option]", new Locator.LocatorOptions().setHasText(Pattern.compile("^Orders\\.status$"))).click();
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(2);
        assertThat(cell(1, "field").locator("input")).hasValue("status");
        assertThat(cell(1, "table").locator("select")).hasValue("Orders");
    }
    Locator menuItem(String label) {
        return page.locator("#contextMenu [role^=menuitem][aria-label='" + label + "']"); // Totals and Table Names are checkable
    }

    void rightClick(Locator cell) {
        cell.click(new Locator.ClickOptions().setButton(com.microsoft.playwright.options.MouseButton.RIGHT));
    }

    @Test
    protected void g22_aGridCellsMenuOffersAccesssCommands_andEachActsOnItsCell() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        addField("Customers", "city");
        Locator criteria = cell(1, "c0").locator("input");
        criteria.fill("'Paris'");
        rightClick(criteria);
        assertThat(page.locator("#contextMenu [role^=menuitem]")).hasText(new String[] {"Totals", "Table Names", "Cut", "Copy", "Paste",
                "Build…", "Zoom…", "Properties…", "Move Column Left", "Move Column Right"});
        menuItem("Copy").click();
        rightClick(cell(0, "c1").locator("input"));
        menuItem("Paste").click();
        assertThat(cell(0, "c1").locator("input")).hasValue("'Paris'");
        assertThat(sql()).containsText("OR");
        rightClick(cell(0, "c1").locator("input"));
        menuItem("Cut").click();
        assertThat(cell(0, "c1").locator("input")).hasValue("");
        org.assertj.core.api.Assertions.assertThat((String) page.evaluate("navigator.clipboard.readText()")).isEqualTo("'Paris'");
        rightClick(criteria);
        menuItem("Zoom…").click();
        assertThat(page.locator("#zoomText")).hasValue("'Paris'");
        page.keyboard().press("Escape");
        rightClick(criteria);
        menuItem("Totals").click();
        assertThat(cell(0, "total")).isVisible();
        rightClick(criteria);
        menuItem("Table Names").click();
        assertThat(cell(0, "table")).hasCount(0);
        rightClick(cell(0, "field").locator("input"));
        menuItem("Move Column Right").click();
        assertThat(cell(1, "field").locator("input")).hasValue("name");
        rightClick(cell(0, "field").locator("input"));
        menuItem("Properties…").click();
        assertThat(page.locator("#propertySheet")).isVisible();
    }

    @Test
    protected void g22_aListOrCheckBoxGreysCutCopyAndPaste_theEmptyColumnDoesNotMove_andShiftF10OpensTheMenu() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        rightClick(cell(0, "sort").locator("select"));
        assertThat(menuItem("Cut")).hasAttribute("aria-disabled", "true");
        assertThat(menuItem("Zoom…")).hasAttribute("aria-disabled", "true");
        page.keyboard().press("Escape");
        rightClick(page.locator(".grid-column.blank input"));
        assertThat(menuItem("Move Column Left")).hasCount(0);
        page.keyboard().press("Escape");
        cell(0, "c0").locator("input").focus();
        page.keyboard().press("Shift+F10");
        assertThat(menuItem("Totals")).isFocused();
        page.keyboard().press("Escape");
        assertThat(cell(0, "c0").locator("input")).isFocused();
        // A clipboard the browser refuses is reported.
        page.evaluate("() => { navigator.clipboard.writeText = () => Promise.reject(new Error('denied')); navigator.clipboard.readText = () => Promise.reject(new Error('denied')); }");
        rightClick(cell(0, "c0").locator("input"));
        menuItem("Copy").click();
        assertThat(toast()).hasText("The clipboard is not available here.");
        rightClick(cell(0, "c0").locator("input"));
        menuItem("Paste").click();
        assertThat(toast()).hasText("The clipboard is not available here.");
    }
    @Test
    protected void g33_theOptionsDialogsSettingsApplyToNewQueries_andAreKeptForTheUser() {
        emptyDesign();
        fromFile("optionsButton");
        assertThat(page.locator("#dialogTitle")).hasText("Options");
        assertThat(page.locator("#optShowTableNames")).isChecked();
        assertThat(page.locator("#optAutoJoin")).isChecked();
        assertThat(page.locator("#optOutputAll")).not().isChecked();
        page.locator("#optShowTableNames").uncheck();
        page.locator("#optAutoJoin").uncheck();
        page.locator("#optOutputAll").check();
        page.locator("#saveOptions").click();
        assertThat(page.locator("#toggleTableNames")).hasAttribute("aria-pressed", "true"); // the open query keeps its own
        newDesignFromFile();
        page.keyboard().press("Escape");
        assertThat(page.locator("#toggleTableNames")).hasAttribute("aria-pressed", "false");
        // AutoJoin off: the page asks the server to draw only foreign-key joins.
        com.microsoft.playwright.Request added = page.waitForRequest("**/edits",
                () -> addSourceFromPane("Customers"));
        org.assertj.core.api.Assertions.assertThat(added.postData()).contains("\"autoJoin\":false");
        addField("Customers", "name");
        assertThat(cell(0, "table")).hasCount(0);
        page.keyboard().press("F4");
        assertThat(page.locator("#propOutputAll")).hasValue("yes");
        // Kept for the next visit; Cancel changes nothing.
        reload();
        fromFile("optionsButton");
        assertThat(page.locator("#optShowTableNames")).not().isChecked();
        assertThat(page.locator("#optAutoJoin")).not().isChecked();
        assertThat(page.locator("#optOutputAll")).isChecked();
        page.locator("#optAutoJoin").check();
        page.keyboard().press("Escape");
        fromFile("optionsButton");
        assertThat(page.locator("#optAutoJoin")).not().isChecked();
    }
    @Test
    protected void g37_theParametersDialogDeclaresAType_theSqlShowsItAsACast_runEnforcesIt_andItIsSaved() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "order_id");
        Locator blank = page.locator(".grid-column.blank input");
        blank.fill("Note: :Note");
        blank.press("Enter");
        assertThat(sql()).containsText(":Note");
        page.locator("#parametersButton").click();
        Locator type = page.locator("#dialog [data-param-type='Note']");
        assertThat(type).hasValue(""); // as used: alone in the Field cell, it is text
        assertThat(page.locator("#dialog")).containsText("VARCHAR");
        type.selectOption("INTEGER");
        assertThat(sql()).containsText("CAST(:Note AS INTEGER)");
        page.keyboard().press("Escape");
        page.locator("#runQuery").click();
        page.locator("#dialog [data-param]").fill("abc");
        page.locator("#confirmParameter").click();
        assertThat(page.locator("#dialog")).containsText("The value for :Note must be a number.");
        page.keyboard().press("Escape");
        String name = unique("Typed");
        SavingCases.saveAs(page, name);
        reload();
        page.locator("#savedQueries .saved-query", new Page.LocatorOptions().setHasText(name)).click();
        assertThat(sql()).containsText("CAST(:Note AS INTEGER)");
        page.locator("#parametersButton").click();
        assertThat(type).hasValue("INTEGER");
        type.selectOption(""); // as used again: text
        assertThat(sql()).containsText(onEach("CAST(:Note AS TEXT)", "CAST(:Note AS VARCHAR)"));
    }
    Locator builderList(String id) {
        return page.locator("#" + id + " [role=option]");
    }

    Locator builderItem(String id, String text) {
        // The browser runs the pattern, and JavaScript has no \Q…\E: escape the text by hand.
        String exact = "^" + text.replaceAll("[.*+?^${}()|\\[\\]\\\\]", "\\\\$0") + "$";
        return page.locator("#" + id + " [role=option]", new Page.LocatorOptions().setHasText(Pattern.compile(exact)));
    }

    @Test
    protected void g27_expressionBuilderListsSourcesFunctionsConstantsAndOperators_andOkPutsTheExpressionInTheCell() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        Locator criteria = cell(0, "c0").locator("input");
        criteria.focus();
        page.keyboard().press("Control+F2");
        assertThat(page.locator("#dialogTitle")).hasText("Expression Builder");
        assertThat(builderList("builderElements")).hasText(new String[] {"Customers", "Functions", "Constants", "Operators"});
        builderItem("builderElements", "Customers").click();
        builderItem("builderCategories", "city").dblclick();
        Locator text = page.locator("#builderText");
        assertThat(text).hasValue("\"Customers\".\"city\"");
        page.locator(".builder-ops button", new Page.LocatorOptions().setHasText(Pattern.compile("^=$"))).click();
        builderItem("builderElements", "Functions").click();
        assertThat(builderList("builderCategories")).hasText(new String[] {"Text", "Numbers", "Dates and times", "Conversion and conditions", "Aggregates"});
        builderItem("builderCategories", "Text").click();
        assertThat(builderItem("builderValues", "OVERLAY")).hasCount(onEach("0", "1").equals("0") ? 0 : 1);
        builderItem("builderValues", "UPPER").dblclick();
        assertThat(text).hasValue("\"Customers\".\"city\" = UPPER(«text»)");
        // The placeholder is selected, so typing replaces it.
        page.keyboard().type("'x'");
        assertThat(text).hasValue("\"Customers\".\"city\" = UPPER('x')");
        builderItem("builderElements", "Constants").click();
        builderItem("builderCategories", "Constants").click();
        assertThat(builderList("builderValues")).hasText(new String[] {"TRUE", "FALSE", "NULL"});
        builderItem("builderElements", "Operators").click();
        assertThat(builderList("builderCategories")).hasText(new String[] {"Arithmetic", "Comparison", "Logical", "String"});
        builderItem("builderCategories", "String").click();
        assertThat(builderList("builderValues")).hasText(new String[] {"||", "LIKE"});
        page.locator("#builderOk").click();
        assertThat(criteria).hasValue("\"Customers\".\"city\" = UPPER('x')");
        assertThat(sql()).containsText("UPPER");
    }

    /** Where the text box shows the character at `index`, measured in the page with the box's own font. */
    static double x(Locator box, int index) {
        return ((Number) box.evaluate("(el, i) => { const c = document.createElement('canvas').getContext('2d'); const s = getComputedStyle(el);"
                + " c.font = s.font; return parseFloat(s.paddingLeft) + c.measureText(el.value.slice(0, i)).width + 2; }", index)).doubleValue();
    }

    @Test
    protected void g27_clickingAPlaceholderSelectsIt_theToolbarsBuilderAddsToTheEmptyColumn_andTheGridMenuOpensIt() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        page.locator(".grid-column.blank input").focus();
        page.locator("#builderButton").click();
        assertThat(page.locator("#dialogTitle")).hasText("Expression Builder");
        builderItem("builderElements", "Functions").click();
        builderItem("builderCategories", "Numbers").click();
        builderItem("builderValues", "ROUND").dblclick();
        Locator text = page.locator("#builderText");
        assertThat(text).hasValue("ROUND(«number», «places»)");
        text.click(new Locator.ClickOptions().setPosition(x(text, 19), 10)); // on «places»
        org.assertj.core.api.Assertions.assertThat((String) text.evaluate("el => el.value.slice(el.selectionStart, el.selectionEnd)")).isEqualTo("«places»");
        page.keyboard().type("1");
        text.click(new Locator.ClickOptions().setPosition(x(text, 9), 10)); // on «number»
        page.keyboard().type("\"Customers\".\"customer_id\" / 3");
        page.locator("#builderOk").click();
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(2);
        assertThat(cell(1, "field").locator("input")).hasValue(Pattern.compile("ROUND"));
        // The grid menu has Builder… too; Cancel leaves the cell.
        cell(0, "c0").locator("input").click(new Locator.ClickOptions().setButton(com.microsoft.playwright.options.MouseButton.RIGHT));
        page.locator("#contextMenu").getByRole(AriaRole.MENUITEM, new Locator.GetByRoleOptions().setName("Build…")).click();
        assertThat(page.locator("#dialogTitle")).hasText("Expression Builder");
        page.locator("#builderText").fill("'changed'");
        page.keyboard().press("Escape");
        assertThat(cell(0, "c0").locator("input")).hasValue("");
    }
    @Test
    protected void g27_withNoCellUsedTheToolbarsBuilderUsesTheEmptyColumn_aFunctionListThatCannotBeReadIsEmpty_andOtherClicksSelectNothing() {
        emptyDesign();
        addTable("Customers");
        answer("**/functions", 500, "");
        page.locator("#builderButton").click(); // no cell used yet: the empty column
        builderItem("builderElements", "Functions").click();
        assertThat(builderList("builderCategories")).hasCount(0);
        Locator text = page.locator("#builderText");
        text.fill("ROUND(«number», 1)");
        text.click(new Locator.ClickOptions().setPosition(x(text, 2), 10)); // on ROUND, not a placeholder
        org.assertj.core.api.Assertions.assertThat((Boolean) text.evaluate("el => el.selectionStart === el.selectionEnd")).isTrue();
        page.locator("#builderOk").click();
        assertThat(cell(0, "field").locator("input")).hasValue("ROUND(«number», 1)");
        // A cell used, then drawn anew, is no longer there: the empty column again.
        cell(0, "c0").locator("input").focus();
        addField("Customers", "city");
        page.locator("#builderButton").click();
        assertThat(text).hasValue("");
        page.keyboard().press("Escape");
        assertThat(page.locator(".grid-column.blank input")).isFocused();
    }
    @Test
    protected void g31_aSelectedColumnsPropertiesShowInTheResults_areSaved_andLeaveTheSqlAsItIs() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "status");
        addField("Orders", "total");
        addField("Orders", "order_date");
        page.keyboard().press("F4");
        Locator props = page.locator("#columnProps");
        assertThat(props).isHidden();
        column(1).locator(".column-name").click();
        assertThat(props).isVisible();
        assertThat(page.locator("#propFormat option")).hasText(new String[] {"None", "General Number", "Currency", "Fixed", "Standard", "Percent", "Scientific"});
        assertThat(sql()).containsText("\"order_date\""); // the SQL of all three columns has come back
        String before = sql().textContent();
        page.locator("#propCaption").fill("Amount");
        page.locator("#propCaption").press("Tab");
        page.locator("#propColumnDescription").fill("What they paid");
        page.locator("#propColumnDescription").press("Tab");
        page.locator("#propFormat").selectOption("Standard");
        page.locator("#propDecimals").selectOption("0");
        assertThat(sql()).hasText(before); // the SQL does not change
        column(2).locator(".column-name").click();
        page.locator("#propFormat").selectOption("Medium Date");
        column(0).locator(".column-name").click();
        assertThat(page.locator("#propFormat")).isDisabled(); // text has no format
        page.locator("#closeSheet").click();
        page.locator("#runQuery").click();
        Locator amount = page.locator("#resultsView thead th[data-name='total']");
        assertThat(amount).hasText("Amount");
        assertThat(amount).hasAttribute("title", "What they paid");
        assertThat(page.locator("#resultsView tbody")).containsText("03-Oct-26");
        assertThat(page.locator("#resultsView tbody td.num", new Page.LocatorOptions().setHasText(Pattern.compile("^248$")))).hasCount(1);
        // A change shows in the results; saved and opened again, the properties are kept.
        view("Design View");
        page.keyboard().press("F4");
        column(1).locator(".column-name").click();
        page.locator("#propCaption").fill("Paid");
        page.locator("#propCaption").press("Tab");
        view("Datasheet View");
        assertThat(amount).hasText("Paid");
        page.locator("#closeSheet").click();
        String name = unique("Formatted");
        SavingCases.saveAs(page, name);
        reload();
        page.locator("#savedQueries .saved-query", new Page.LocatorOptions().setHasText(name)).click();
        assertThat(page.locator("#queryName")).hasText(name); // opened
        assertThat(cell(1, "field").locator("input")).hasValue("total");
        page.locator("#runQuery").click();
        assertThat(amount).hasText("Paid");
        view("Design View");
        page.keyboard().press("F4");
        column(1).locator(".column-name").click();
        assertThat(page.locator("#propDecimals")).hasValue("0");
        page.locator("#propDecimals").selectOption(""); // back to Auto
        view("Datasheet View"); // runs again; going back to Design view meanwhile, the user stays there
        assertThat(page.locator("#resultsView tbody td.num", new Page.LocatorOptions().setHasText(Pattern.compile("^248\\.00$")))).hasCount(1);
        // An expression may take any format.
        view("Design View");
        Locator blank = page.locator(".grid-column.blank input");
        blank.fill("Twice: \"Orders\".\"total\" * 2");
        blank.press("Enter");
        column(3).locator(".column-name").click();
        assertThat(page.locator("#propFormat option", new Page.LocatorOptions().setHasText("Yes/No"))).hasCount(1);
        assertThat(page.locator("#propFormat option", new Page.LocatorOptions().setHasText("Currency"))).hasCount(1);
    }
    void runAndExpectRows(int rows) {
        page.locator("#runQuery").click();
        assertThat(page.locator("#resultsView tbody tr")).hasCount(rows);
    }

    @Test
    protected void g30_topValuesTakesAPercentage_andReturnsThatShareOfTheRowsInSortOrder_roundedUp() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "order_id");
        addField("Orders", "total");
        cell(1, "sort").locator("select").selectOption("DESC");
        page.locator("#topValues").selectOption("25%");
        assertThat(sql()).containsText("QualifyExpression");
        runAndExpectRows(5); // 25% of the 20 orders
        page.keyboard().press("F4");
        Locator top = page.locator("#propTopValues");
        top.fill("12%");
        top.press("Enter");
        page.keyboard().press("F4"); // the sheet covers Run
        assertThat(page.locator("#topValues")).hasValue("12%");
        runAndExpectRows(3); // 2.4, rounded up
        page.keyboard().press("F4");
        top.fill("0.5"); // a decimal between 0 and 1 is a percentage, as in Access
        top.press("Enter");
        assertThat(page.locator("#topValues")).hasValue("50%");
        page.keyboard().press("F4");
        runAndExpectRows(10);
        page.keyboard().press("F4");
        top.fill("lots");
        top.press("Enter");
        assertThat(toast()).hasText("Top Values is a number of rows, a percentage such as 25%, or All.");
        assertThat(top).hasValue("50%");
        page.locator("#closeSheet").click();
        String name = unique("Percent");
        SavingCases.saveAs(page, name);
        reload();
        page.locator("#savedQueries .saved-query", new Page.LocatorOptions().setHasText(name)).click();
        assertThat(page.locator("#queryName")).hasText(name);
        assertThat(page.locator("#topValues")).hasValue("50%");
    }
}
