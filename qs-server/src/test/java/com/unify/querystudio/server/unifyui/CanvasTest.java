package com.unify.querystudio.server.unifyui;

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

/** On the Unify-styled page (yesterday's layout, 2f631a2): UI concept specification, "Relationships canvas" and the Add Tables pane (checklist V1–V21). */
@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class CanvasTest extends BrowserTest {

    Locator joins() {
        return page.locator("#connections .join");
    }

    @Test
    void v1_aCardShowsTheFieldsWithKeysAndTypeBadges() {
        emptyDesign();
        Locator card = addTable("Customers");
        assertThat(card.locator(".table-head")).containsText("Customers");
        assertThat(card.locator(".table-field")).hasCount(6); // * then five fields
        assertThat(field("Customers", "*")).isVisible();
        assertThat(field("Customers", "customer_id").locator(".field-key .icon")).isVisible();
        assertThat(field("Customers", "customer_id").locator(".datatype")).hasText("123");
        assertThat(field("Customers", "name").locator(".datatype")).hasText("abc");
        assertThat(field("Customers", "name")).hasAttribute("title", Pattern.compile("VARCHAR"));
    }

    @Test
    void v2_aSecondCopyOfATableIsNamedWithASuffix() {
        emptyDesign();
        addTable("Customers");
        page.locator("#catalog [data-table='Customers']").click();
        assertThat(card("Customers_1")).isVisible();
        // Calcite writes the output from the relational plan and names the second copy itself.
        assertThat(sqlAfterAddingAField("Customers_1", "name")).containsText(Pattern.compile(
                // The browser runs the pattern, and JavaScript has no \Q…\E: escape the dot by hand.
                "FROM " + table("Customers").replace(".", "\\.") + ",\\s*" + table("Customers").replace(".", "\\.") + " AS \"\\w+\""));
    }

    private Locator sqlAfterAddingAField(String alias, String field) {
        addField(alias, field);
        return sql();
    }

    @Test
    void v3_foreignKeysDrawJoinLinesWhenASourceIsAdded() {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        assertThat(joins()).hasCount(1);
        assertThat(joins().first().locator(".join-label")).hasText("INNER");
        assertThat(page.locator("#relationshipCount")).hasText("2 tables · 1 join");
    }

    @Test
    void v4_removingASourceRemovesItsColumnsAndJoins() {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        addField("Orders", "total");
        addField("Customers", "name");
        card("Orders").locator(".remove-table").click();
        assertThat(card("Orders")).hasCount(0);
        assertThat(joins()).hasCount(0);
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(1);
    }

    @Test
    void v5_draggingAFieldOntoAnotherSourcesFieldJoinsThem() {
        emptyDesign();
        addTable("Customers");
        addTable("Products");
        assertThat(joins()).hasCount(0);
        field("Customers", "name").dragTo(field("Products", "name"));
        assertThat(joins()).hasCount(1);
        addField("Customers", "name");
        assertThat(sql()).containsText("INNER JOIN " + table("Products") + " ON \"Customers\".\"name\" = \"Products\".\"name\"");
    }

    @Test
    void v6_joinPropertiesOffersAccessOptionsAndAnOuterJoinShowsAnArrow() {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        addField("Customers", "name");
        joins().first().locator(".join-hit").dblclick(new Locator.DblclickOptions().setForce(true));
        Locator dialog = page.locator("#dialog");
        assertThat(dialog.locator("h2")).hasText("Join Properties");
        assertThat(dialog).containsText("Only include rows where the joined fields from both tables are equal.");
        assertThat(dialog).containsText("Include ALL records from 'Customers' and only those records from 'Orders' where the joined fields are equal.");
        dialog.locator("input[value='LEFT']").check();
        dialog.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("OK")).click();
        assertThat(joins().first().locator(".join-label")).hasText("LEFT");
        assertThat(joins().first().locator(".join-arrow")).hasCount(1);
        assertThat(sql()).containsText("LEFT JOIN " + table("Orders"));
    }

    @Test
    void v6b_removeJoinInJoinPropertiesDeletesTheLine() {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        joins().first().locator(".join-hit").dblclick(new Locator.DblclickOptions().setForce(true));
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Remove join")).click();
        assertThat(joins()).hasCount(0);
    }

    @Test
    void v6c_aSelectedJoinLineIsDeletedWithTheDeleteKey() {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        joins().first().locator(".join-label").click();
        page.keyboard().press("Delete");
        assertThat(joins()).hasCount(0);
    }

    @Test
    void v7_joiningFieldsOfDifferentTypesIsRefused() {
        emptyDesign();
        addTable("Customers");
        addTable("Products");
        field("Customers", "name").dragTo(field("Products", "price"));
        assertThat(joins()).hasCount(1); // the drag made the join, before anything else
        addField("Customers", "name");
        assertThat(joins().first()).hasClass(Pattern.compile("error"));
        assertThat(page.locator("#sqlNotice")).containsText("Type mismatch in expression.");
    }

    @Test
    void v8_ambiguousOuterJoinsAreReportedInAccessWords() {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        addTable("OrderItems");
        addField("Customers", "name");
        // Customers --> Orders (LEFT) and Orders -- OrderItems (INNER): an outer join pointing at an inner one.
        joins().first().locator(".join-hit").dblclick(new Locator.DblclickOptions().setForce(true));
        page.locator("#dialog input[value='LEFT']").check();
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("OK")).click();
        assertThat(page.locator("#sqlNotice")).containsText("ambiguous outer joins");
        assertThat(card("Orders")).hasClass(Pattern.compile("error"));
    }

    @Test
    void v9_arrowKeysOnACardHeaderMoveItTenPixels() {
        emptyDesign();
        Locator card = addTable("Customers");
        assertThat(card).hasAttribute("style", "left: 40px; top: 30px;");
        card.locator(".table-head").focus();
        page.keyboard().press("ArrowRight");
        assertThat(card).hasAttribute("style", Pattern.compile("left: 50px; top: 30px"));
        page.keyboard().press("ArrowDown");
        assertThat(card).hasAttribute("style", Pattern.compile("left: 50px; top: 40px"));
        page.keyboard().press("ArrowLeft");
        assertThat(card).hasAttribute("style", Pattern.compile("left: 40px; top: 40px"));
        page.keyboard().press("ArrowUp");
        assertThat(card).hasAttribute("style", Pattern.compile("left: 40px; top: 30px"));
    }

    @Test
    void v10_theAddTablesPaneAddsSeveralSourcesAtOnce() {
        openNorthstar();
        Locator pane = page.locator("#addTables");
        assertThat(pane.getByRole(AriaRole.TAB)).hasText(new String[]{"Tables", "Queries", "All"});
        pane.locator("[data-pick='Customers']").check();
        pane.locator("[data-pick='Orders']").check();
        pane.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Add selected")).click();
        assertThat(card("Customers")).isVisible();
        assertThat(card("Orders")).isVisible();
        assertThat(joins()).hasCount(1);
    }

    @Test
    void v11_aSavedQueryIsAddedAsASource() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "order_id");
        addField("Orders", "total");
        String name = unique("Order totals");
        SavingTest.saveAs(page, name);
        page.locator("#newQuery").click();
        page.keyboard().press("Escape");
        page.locator("#savedQueries .saved-query", new Page.LocatorOptions().setHasText(name)).locator(".add-source").click();
        Locator card = card(name);
        assertThat(card).isVisible();
        assertThat(card.locator(".table-field[data-field='total']")).isVisible();
        addField(name, "total");
        // The saved query is written out in full, so the SQL handed on stands alone.
        assertThat(sql()).containsText("FROM " + table("Orders"));
    }

    @Test
    void v13_aSavedQueryThatAsksForParametersIsASource_andRunAsksForThem() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "order_id");
        addField("Orders", "total");
        cell(1, "c0").locator("input").fill(">= :MinTotal");
        assertThat(sql()).containsText(":MinTotal");
        String name = unique("Orders over");
        SavingTest.saveAs(page, name);
        page.locator("#newQuery").click();
        page.keyboard().press("Escape");
        page.locator("#savedQueries .saved-query", new Page.LocatorOptions().setHasText(name)).locator(".add-source").click();
        addField(name, "total");
        assertThat(sql()).containsText(">= :MinTotal");
        page.locator("#runQuery").click();
        Locator value = page.locator("#dialog [data-param='MinTotal']");
        assertThat(value).isVisible();
        value.fill("300");
        page.locator("#confirmParameter").click();
        assertThat(page.locator("#resultsView .result-table")).isVisible();
    }

    Locator picked(String alias) {
        return card(alias).locator(".table-field.picked");
    }

    @Test
    void v14_doubleClickingACardHeaderSelectsAllItsFields_andDraggingThemAddsThemAll() {
        emptyDesign();
        addTable("Customers");
        card("Customers").locator(".table-head strong").dblclick();
        assertThat(picked("Customers")).hasCount(5);
        assertThat(field("Customers", "*")).not().hasClass(Pattern.compile("picked"));
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(0);
        field("Customers", "city").dragTo(page.locator(".grid-column.blank"));
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(5);
        assertThat(cell(0, "field").locator("input")).hasValue("customer_id");
        assertThat(cell(4, "field").locator("input")).hasValue("country");
        // Every field in table order: Calcite's plan writes it as SELECT *.
        assertThat(sql()).containsText("FROM " + table("Customers"));
    }

    @Test
    void v14_enterOnAHeaderSelectsTheFields_enterOnOneAddsThemAll_andClickingAFieldSelectsOnlyIt() {
        emptyDesign();
        addTable("Customers");
        card("Customers").locator(".table-head").focus();
        page.keyboard().press("Enter");
        assertThat(picked("Customers")).hasCount(5);
        field("Customers", "email").focus();
        page.keyboard().press("Enter");
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(5);
        field("Customers", "name").click();
        assertThat(picked("Customers")).hasCount(1);
        assertThat(field("Customers", "name")).hasClass(Pattern.compile("picked"));
    }

    static final Locator.ClickOptions CTRL = new Locator.ClickOptions()
            .setModifiers(java.util.List.of(com.microsoft.playwright.options.KeyboardModifier.CONTROL));
    static final Locator.ClickOptions SHIFT = new Locator.ClickOptions()
            .setModifiers(java.util.List.of(com.microsoft.playwright.options.KeyboardModifier.SHIFT));

    @Test
    void v27_ctrlClickTogglesAField_shiftClickSelectsARange_andDraggingTheSelectionAddsThemInCardOrder() {
        emptyDesign();
        addTable("Customers");
        field("Customers", "name").click();
        field("Customers", "country").click(CTRL);
        assertThat(picked("Customers")).hasCount(2);
        field("Customers", "name").click(CTRL);
        assertThat(picked("Customers")).hasCount(1);
        assertThat(field("Customers", "country")).hasClass(Pattern.compile("picked"));
        field("Customers", "email").click();
        field("Customers", "country").click(SHIFT);
        assertThat(picked("Customers")).hasCount(3);
        field("Customers", "customer_id").click(SHIFT);
        assertThat(picked("Customers")).hasCount(3); // customer_id, name, email: the range runs from email, the last field clicked
        field("Customers", "country").click(SHIFT);
        field("Customers", "city").dragTo(page.locator(".grid-column.blank"));
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(3);
        assertThat(cell(0, "field").locator("input")).hasValue("email");
        assertThat(cell(1, "field").locator("input")).hasValue("city");
        assertThat(cell(2, "field").locator("input")).hasValue("country");
    }

    @Test
    void v27_shiftClickJoinsNothing_andDraggingASelectionOntoAnotherSourcesFieldJoinsOnlyTheFieldDragged() {
        emptyDesign();
        addTable("Customers");
        addTable("Products");
        field("Customers", "name").click(SHIFT);
        field("Products", "name").click(SHIFT);
        assertThat(joins()).hasCount(0);
        assertThat(page.locator("#cancelJoin")).hasCount(0);
        addField("Products", "category");
        field("Customers", "name").click();
        field("Customers", "city").click(CTRL);
        field("Customers", "city").dragTo(field("Products", "name"));
        assertThat(joins()).hasCount(1);
        assertThat(sql()).containsText(Pattern.compile("\"city\" = \\S*\"name\""));
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(1);
    }

    Locator pick(String table) {
        return page.locator("#pickList .pick:has([data-pick='" + table + "'])");
    }

    @Test
    void v28_doubleClickingASourceInTheAddTablesPaneAddsIt_andThePaneStaysOpen() {
        emptyDesign();
        page.locator("#addTable").click();
        pick("Orders").dblclick();
        assertThat(card("Orders")).isVisible();
        assertThat(page.locator("#addTables")).isVisible();
        pick("Customers").dblclick();
        assertThat(card("Customers")).isVisible();
        assertThat(joins()).hasCount(1);
        // Double-clicking where there is no source adds nothing.
        page.locator("#pickSearch").fill("zzz");
        page.locator("#pickList p").dblclick();
        assertThat(page.locator(".table-card")).hasCount(2);
        page.locator("#pickSearch").fill("");
        // A double-click ticks and clears the box, so Add adds nothing more.
        page.locator("#addPicked").click();
        assertThat(page.locator("#addTables")).isHidden();
        assertThat(page.locator(".table-card")).hasCount(2);
    }

    @Test
    void v26_clickingACardHeaderSelectsTheCard_andDeleteRemovesTheSourceWithItsColumnsAndJoins() {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        addField("Customers", "name");
        addField("Orders", "total");
        card("Orders").locator(".table-head strong").click();
        assertThat(card("Orders")).hasClass(Pattern.compile("\\bselected\\b"));
        page.keyboard().press("Delete");
        assertThat(card("Orders")).hasCount(0);
        assertThat(joins()).hasCount(0);
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(1);
        // Selecting a column lets go of the card, and Delete then removes the column.
        card("Customers").locator(".table-head strong").click();
        assertThat(card("Customers")).hasClass(Pattern.compile("\\bselected\\b"));
        page.locator(".grid-column .column-name").first().click();
        assertThat(card("Customers")).not().hasClass(Pattern.compile("\\bselected\\b"));
        page.keyboard().press("Delete");
        assertThat(card("Customers")).isVisible();
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(0);
    }

    /** A card's resize handle, scrolled into view first, as a user would scroll the canvas to reach it. */
    com.microsoft.playwright.options.BoundingBox handle(Locator card, String handle) {
        card.locator(handle).scrollIntoViewIfNeeded();
        return card.locator(handle).boundingBox();
    }

    @Test
    void v25_aCardIsResizedByItsCornerAndEdgesOrTheKeyboard_andKeepsItsSizeWhenSavedAndOpened() {
        emptyDesign();
        Locator customers = addTable("Customers");
        addField("Customers", "name");
        var before = customers.boundingBox();
        var corner = handle(customers, ".resize-se");
        page.mouse().move(corner.x + corner.width / 2, corner.y + corner.height / 2);
        page.mouse().down();
        page.mouse().move(corner.x + corner.width / 2 + 60, corner.y + corner.height / 2 + 40, new com.microsoft.playwright.Mouse.MoveOptions().setSteps(4));
        page.mouse().up();
        var after = customers.boundingBox();
        org.assertj.core.api.Assertions.assertThat(after.width).isCloseTo(before.width + 60, org.assertj.core.data.Offset.offset(2.0));
        org.assertj.core.api.Assertions.assertThat(after.height).isCloseTo(before.height + 40, org.assertj.core.data.Offset.offset(2.0));
        var right = handle(customers, ".resize-e");
        page.mouse().move(right.x + right.width / 2, right.y + right.height / 2);
        page.mouse().down();
        page.mouse().move(right.x + right.width / 2 - 30, right.y + right.height / 2, new com.microsoft.playwright.Mouse.MoveOptions().setSteps(4));
        page.mouse().up();
        org.assertj.core.api.Assertions.assertThat(customers.boundingBox().width).isCloseTo(before.width + 30, org.assertj.core.data.Offset.offset(2.0));
        var bottom = handle(customers, ".resize-s");
        page.mouse().move(bottom.x + bottom.width / 2, bottom.y + bottom.height / 2);
        page.mouse().down();
        page.mouse().move(bottom.x + bottom.width / 2, bottom.y + bottom.height / 2 - 20, new com.microsoft.playwright.Mouse.MoveOptions().setSteps(4));
        page.mouse().up();
        org.assertj.core.api.Assertions.assertThat(customers.boundingBox().height).isCloseTo(before.height + 20, org.assertj.core.data.Offset.offset(2.0));
        customers.locator(".table-head").focus();
        page.keyboard().press("Shift+ArrowRight");
        page.keyboard().press("Shift+ArrowDown");
        var sized = customers.boundingBox();
        org.assertj.core.api.Assertions.assertThat(sized.width).isCloseTo(before.width + 40, org.assertj.core.data.Offset.offset(2.0));
        org.assertj.core.api.Assertions.assertThat(sized.height).isCloseTo(before.height + 30, org.assertj.core.data.Offset.offset(2.0));
        String style = customers.getAttribute("style");
        String name = unique("Sized");
        SavingTest.saveAs(page, name);
        reload();
        page.locator("#savedQueries .saved-query", new Page.LocatorOptions().setHasText(name)).click();
        assertThat(card("Customers")).hasAttribute("style", style);
    }

    @Test
    void v25_aClickOrTheRightButtonOnAResizeHandleChangesNothing() {
        emptyDesign();
        Locator customers = addTable("Customers");
        addField("Customers", "name");
        SavingTest.saveAs(page, unique("Unsized"));
        String style = customers.getAttribute("style");
        var corner = handle(customers, ".resize-se");
        page.mouse().click(corner.x + corner.width / 2, corner.y + corner.height / 2);
        page.mouse().move(corner.x + corner.width / 2, corner.y + corner.height / 2);
        page.mouse().down(new com.microsoft.playwright.Mouse.DownOptions().setButton(com.microsoft.playwright.options.MouseButton.RIGHT));
        page.mouse().move(corner.x + 50, corner.y + 50, new com.microsoft.playwright.Mouse.MoveOptions().setSteps(3));
        page.mouse().up(new com.microsoft.playwright.Mouse.UpOptions().setButton(com.microsoft.playwright.options.MouseButton.RIGHT));
        page.keyboard().press("Escape");
        assertThat(customers).hasAttribute("style", style);
        page.locator("#newQuery").click();
        assertThat(page.locator("#addTables")).isVisible();
    }

    @Test
    void v15_pointingAtACardShowsTheArrowOverItsFields_andTheGrabHandOverItsHeader() {
        emptyDesign();
        addTable("Customers");
        String cursor = "el => getComputedStyle(el).cursor";
        org.assertj.core.api.Assertions.assertThat((String) field("Customers", "*").evaluate(cursor)).isEqualTo("default");
        org.assertj.core.api.Assertions.assertThat((String) field("Customers", "name").evaluate(cursor)).isEqualTo("default");
        org.assertj.core.api.Assertions.assertThat((String) card("Customers").evaluate(cursor)).isEqualTo("default");
        org.assertj.core.api.Assertions.assertThat((String) card("Customers").locator(".table-head").evaluate(cursor)).isEqualTo("grab");
    }

    @Test
    void v4_aRemovedSourceTakesItsSelectedFieldsWithIt() {
        emptyDesign();
        addTable("Orders");
        field("Orders", "total").click();
        assertThat(picked("Orders")).hasCount(1);
        card("Orders").locator(".remove-table").click();
        addTable("Orders");
        assertThat(picked("Orders")).hasCount(0);
    }

    @Test
    void v6_enterOrSpaceOnAJoinLineOpensJoinProperties() {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        joins().first().locator(".join-label").focus();
        page.keyboard().press("Enter");
        assertThat(page.locator("#dialogTitle")).hasText("Join Properties");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Cancel")).click();
        joins().first().locator(".join-label").focus();
        page.keyboard().press(" ");
        assertThat(page.locator("#dialogTitle")).hasText("Join Properties");
    }

    @Test
    void v5_aFieldDraggedOntoAFieldOfItsOwnSourceIsNotJoined() {
        emptyDesign();
        addTable("Customers");
        field("Customers", "name").dragTo(field("Customers", "city"));
        assertThat(toast()).containsText("Join two different sources. Add a second copy of a table to join it to itself.");
        assertThat(joins()).hasCount(0);
    }

    @Test
    void v15_draggingACardsHeaderMovesTheCard_andTheQueryThenHasUnsavedChanges() {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        addField("Customers", "name");
        String name = unique("Moved");
        SavingTest.saveAs(page, name);
        String line = joins().first().locator(".join-path").getAttribute("d");
        card("Orders").locator(".table-head strong").click(); // a click alone moves nothing
        page.locator("#newQuery").click();
        assertThat(page.locator("#addTables")).isVisible();
        page.keyboard().press("Escape");
        page.locator("#savedQueries .saved-query", new Page.LocatorOptions().setHasText(name)).locator(".open-query").click();
        assertThat(card("Orders")).hasAttribute("style", Pattern.compile("left: 340px; top: 30px"));
        assertThat(sql()).containsText("Orders"); // opened through to its SQL: no redraw comes to cut the drag short
        // This layout scrolls as a page: a long list of saved queries may have scrolled the card away.
        card("Orders").locator(".table-head strong").scrollIntoViewIfNeeded();
        com.microsoft.playwright.options.BoundingBox b = card("Orders").locator(".table-head strong").boundingBox();
        page.mouse().move(b.x + b.width / 2, b.y + b.height / 2);
        page.mouse().down();
        page.mouse().move(b.x + b.width / 2 + 120, b.y + b.height / 2 + 60, new com.microsoft.playwright.Mouse.MoveOptions().setSteps(5));
        page.mouse().up();
        assertThat(card("Orders")).hasAttribute("style", Pattern.compile("left: 460px; top: 90px"));
        assertThat(joins().first().locator(".join-path")).not().hasAttribute("d", line);
        page.locator("#newQuery").click();
        assertThat(page.locator("#dialogTitle")).hasText("Unsaved changes");
    }

    @Test
    void v16_theToolbarsJoinPicksBothFieldsInADialog() {
        emptyDesign();
        addTable("Customers");
        page.locator("#addJoin").click();
        assertThat(toast()).containsText("Add at least two sources to join.");
        addTable("Products");
        page.locator("#addJoin").click();
        assertThat(page.locator("#dialogTitle")).hasText("New join");
        assertThat(page.locator("#joinLeft")).hasValue("Customers");
        assertThat(page.locator("#joinRight")).hasValue("Products");
        assertThat(page.locator("#joinRightField option[value='price'], #joinRightField option:text-is('price')")).hasCount(1);
        page.locator("#joinLeft").selectOption("Products");
        assertThat(page.locator("#joinLeftField option:text-is('price')")).hasCount(1);
        page.locator("#joinLeft").selectOption("Customers");
        assertThat(page.locator("#joinLeftField option:text-is('city')")).hasCount(1);
        page.locator("#joinRight").selectOption("Customers");
        page.locator("#joinRight").selectOption("Products");
        page.locator("#joinLeftField").selectOption("name");
        page.locator("#joinRightField").selectOption("name");
        page.locator("#dialog input[value='LEFT']").check();
        page.locator("#createJoin").click();
        assertThat(joins()).hasCount(1);
        assertThat(joins().first().locator(".join-label")).hasText("LEFT");
        addField("Customers", "name");
        assertThat(sql()).containsText("LEFT JOIN " + table("Products") + " ON \"Customers\".\"name\" = \"Products\".\"name\"");

        page.locator("#addJoin").click();
        page.locator("#joinRight").selectOption("Customers");
        page.locator("#createJoin").click();
        assertThat(toast()).containsText("Join two different sources.");
        assertThat(joins()).hasCount(1);
    }

    @Test
    void v17_aTableDraggedFromTheListOntoTheCanvasIsAddedWhereItIsDropped() {
        emptyDesign();
        com.microsoft.playwright.options.BoundingBox viewport = page.locator("#canvasViewport").boundingBox();
        com.microsoft.playwright.options.BoundingBox canvas = page.locator("#canvas").boundingBox();
        page.locator("#catalog [data-table='Customers']").dragTo(page.locator("#canvasViewport"),
                new Locator.DragToOptions().setTargetPosition(400, 200));
        assertThat(card("Customers")).isVisible();
        // Dropped 400, 200 into the viewport; the card's header is held 80, 15 from its corner.
        double left = viewport.x + 400 - canvas.x - 80, top = viewport.y + 200 - canvas.y - 15;
        org.assertj.core.api.Assertions.assertThat(px(card("Customers"), "left")).isCloseTo(left, org.assertj.core.api.Assertions.within(1.0));
        org.assertj.core.api.Assertions.assertThat(px(card("Customers"), "top")).isCloseTo(top, org.assertj.core.api.Assertions.within(1.0));
    }

    /** A card's place on the canvas, from its style. */
    static double px(Locator card, String side) {
        return Double.parseDouble(((String) card.evaluate("(c, side) => c.style[side]", side)).replace("px", ""));
    }

    @Test
    void v18_resetLayoutPutsTheCardsBackInRowsOfThree() {
        emptyDesign();
        Locator card = addTable("Customers");
        card.locator(".table-head").focus();
        page.keyboard().press("ArrowRight");
        page.keyboard().press("ArrowDown");
        assertThat(card).hasAttribute("style", Pattern.compile("left: 50px; top: 40px"));
        page.locator("#resetLayout").click();
        assertThat(card).hasAttribute("style", Pattern.compile("left: 40px; top: 30px"));
    }

    @Test
    void v19_aViewIsListedAndAddedAsAView() throws Exception {
        String view = "View_" + java.util.UUID.randomUUID().toString().substring(0, 8);
        SavingTest.execute("CREATE VIEW \"" + view + "\" AS SELECT \"name\" FROM \"Customers\"");
        try {
            emptyDesign();
            page.locator("#refreshCatalog").click();
            assertThat(page.locator("#catalog [data-table='" + view + "'] small")).hasText("view");
            page.locator("#addTable").click();
            Locator pick = page.locator("#pickList .pick", new Page.LocatorOptions().setHas(page.locator("[data-pick='" + view + "']")));
            assertThat(pick.locator("small")).hasText("view");
            pick.locator("input").check();
            page.locator("#addPicked").click();
            assertThat(card(view).locator(".table-head .kind")).hasText("view");
        } finally {
            SavingTest.execute("DROP VIEW \"" + view + "\"");
        }
    }

    @Test
    void v10_theQueriesTabListsSavedQueries_allListsBoth_andTheSearchFiltersThem() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "total");
        String name = unique("Picked");
        SavingTest.saveAs(page, name);
        page.locator("#newQuery").click();
        Locator pane = page.locator("#addTables");
        pane.locator("[data-pick-tab='queries']").click();
        assertThat(pane.locator("[data-pick-tab='queries']")).hasAttribute("aria-selected", "true");
        assertThat(pane.locator("[data-pick]")).hasCount(0);
        assertThat(pane.locator(".pick", new Locator.LocatorOptions().setHasText(name)).locator("small")).hasText("query");
        pane.locator("[data-pick-tab='all']").click();
        assertThat(pane.locator("[data-pick='Customers']")).hasCount(1);
        assertThat(pane.locator(".pick", new Locator.LocatorOptions().setHasText(name))).hasCount(1);
        page.locator("#pickSearch").fill("no such table or query");
        assertThat(page.locator("#pickList")).hasText("Nothing to add here.");
        page.locator("#pickSearch").fill(name.toLowerCase());
        pane.locator(".pick", new Locator.LocatorOptions().setHasText(name)).locator("input").check();
        page.locator("#addPicked").click();
        assertThat(card(name)).isVisible();
    }

    @Test
    void v20_aSourceThatCannotBeAddedIsReported() {
        emptyDesign();
        answer("**/design:add-source", 422, "{\"message\":\"The table is not there.\"}");
        page.locator("#catalog [data-table='Customers']").click();
        assertThat(toast()).hasText("The table is not there.");
        assertThat(page.locator(".table-card")).hasCount(0);
    }

    @Test
    void v21_helpAndTheCanvasLinkShowTheQuickGuide() {
        emptyDesign();
        page.locator("#helpButton").click();
        assertThat(page.locator("#dialogTitle")).hasText("Make a query");
        assertThat(page.locator("#dialog .help-list li")).hasCount(5);
        page.keyboard().press("Escape");
        page.locator("#canvasHelp").click();
        assertThat(page.locator("#dialogTitle")).hasText("Make a query");
    }
    @Test
    void v29_joinPropertiesNewPicksTwoSourcesAndFields_andTwoSourcesAlreadyJoinedGetACompoundJoin() {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        addField("Customers", "name");
        joins().first().locator(".join-label").dblclick();
        assertThat(page.locator("#dialogTitle")).hasText("Join Properties");
        page.locator("#newJoin").click();
        assertThat(page.locator("#dialogTitle")).hasText("New join");
        // It starts from the two sources of the join it was opened from.
        assertThat(page.locator("#joinLeft")).hasValue("Customers");
        assertThat(page.locator("#joinRight")).hasValue("Orders");
        page.locator("#joinLeftField").selectOption("city");
        page.locator("#joinRightField").selectOption("status");
        page.locator("#createJoin").click();
        assertThat(joins()).hasCount(2);
        assertThat(sql()).containsText(Pattern.compile("\"customer_id\" = \\S*\"customer_id\" AND \\S*\"city\" = \\S*\"status\""));
    }
    Locator menu() {
        return page.locator("#contextMenu");
    }

    Locator menuItem(String label) {
        return menu().getByRole(AriaRole.MENUITEM, new Locator.GetByRoleOptions().setName(label).setExact(true));
    }

    static final Locator.ClickOptions RIGHT = new Locator.ClickOptions().setButton(com.microsoft.playwright.options.MouseButton.RIGHT);

    @Test
    void v22_rightClickingAJoinLineOffersJoinPropertiesAndDelete() {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        joins().first().locator(".join-label").click(RIGHT);
        assertThat(menu()).isVisible();
        assertThat(menu().getByRole(AriaRole.MENUITEM)).hasText(new String[] {"Join Properties…", "Delete"});
        menuItem("Join Properties…").click();
        assertThat(menu()).isHidden();
        assertThat(page.locator("#dialogTitle")).hasText("Join Properties");
        assertThat(page.locator("#dialog input[name=joinType][value=INNER]")).isChecked();
        page.keyboard().press("Escape");
        // From the keyboard: Shift+F10 on the focused line; the arrow keys move, Esc gives the focus back.
        Locator label = joins().first().locator(".join-label");
        label.focus();
        page.keyboard().press("Shift+F10");
        assertThat(menuItem("Join Properties…")).isFocused();
        page.keyboard().press("ArrowDown");
        assertThat(menuItem("Delete")).isFocused();
        page.keyboard().press("ArrowDown"); // round to the first
        assertThat(menuItem("Join Properties…")).isFocused();
        page.keyboard().press("ArrowUp");
        assertThat(menuItem("Delete")).isFocused();
        page.keyboard().press("Escape");
        assertThat(menu()).isHidden();
        assertThat(label).isFocused();
        page.keyboard().press("ContextMenu");
        page.keyboard().press("ArrowDown");
        page.keyboard().press("Enter");
        assertThat(joins()).hasCount(0);
    }

    @Test
    void v23_aCardsHeaderOffersSizeToFitRemoveTableAndProperties_aFieldAddToGridAndProperties() {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        field("Customers", "email").click(RIGHT);
        assertThat(menu().getByRole(AriaRole.MENUITEM)).hasText(new String[] {"Add to grid", "Properties"});
        menuItem("Add to grid").click();
        assertThat(cell(0, "field").locator("input")).hasValue("email");
        field("Customers", "email").click(RIGHT);
        menuItem("Properties").click();
        assertThat(page.locator("#dialogTitle")).hasText("Field Properties");
        assertThat(page.locator("#dialog")).containsText("Customers.email");
        assertThat(page.locator("#dialog")).containsText("VARCHAR");
        page.keyboard().press("Escape");
        field("Customers", "*").click(RIGHT); // all fields: nothing to show the properties of
        assertThat(menu().getByRole(AriaRole.MENUITEM)).hasText(new String[] {"Add to grid"});
        page.keyboard().press("Escape");
        // As Access's field list menu, less Open and Design View: Query Studio has no table datasheet or design.
        Locator orders = card("Orders");
        orders.locator(".table-head").focus();
        for (int i = 0; i < 8; i++) {
            page.keyboard().press("Shift+ArrowUp");
        }
        double small = orders.boundingBox().height;
        orders.locator(".table-head strong").click(RIGHT);
        assertThat(menu().getByRole(AriaRole.MENUITEM)).hasText(new String[] {"Size to Fit", "Remove table", "Properties"});
        menuItem("Size to Fit").click();
        org.assertj.core.api.Assertions.assertThat(orders.boundingBox().height).isGreaterThan(small + 50);
        org.assertj.core.api.Assertions.assertThat(orders.getAttribute("style")).doesNotContain("height");
        assertThat(field("Orders", "total")).isInViewport();
        orders.locator(".table-head strong").click(RIGHT);
        menuItem("Properties").click();
        assertThat(page.locator("#propertySheet")).isVisible();
        page.keyboard().press("F4");
        card("Orders").locator(".table-head strong").click(RIGHT);
        menuItem("Remove table").click();
        assertThat(card("Orders")).hasCount(0);
        // A click elsewhere closes a menu and chooses nothing.
        field("Customers", "city").click(RIGHT);
        page.locator("#canvasViewport").click(new Locator.ClickOptions().setPosition(5, 5));
        assertThat(menu()).isHidden();
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(1);
    }

    @Test
    void v23_theEmptyCanvasOffersSqlViewDatasheetViewAddTableParametersAndProperties() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        Locator empty = page.locator("#canvasViewport");
        empty.click(new Locator.ClickOptions().setButton(com.microsoft.playwright.options.MouseButton.RIGHT).setPosition(600, 20));
        // As Access's upper pane menu, in its order, less Query Type, SQL Specific, Relationships and Close.
        assertThat(menu().getByRole(AriaRole.MENUITEM)).hasText(new String[] {"SQL View", "Datasheet View", "Add table…", "Parameters…", "Properties"});
        menuItem("Datasheet View").click();
        assertThat(page.locator("#resultsView .result-table")).isVisible();
        empty.click(new Locator.ClickOptions().setButton(com.microsoft.playwright.options.MouseButton.RIGHT).setPosition(600, 20));
        menuItem("Add table…").click();
        assertThat(page.locator("#addTables")).isVisible();
        page.keyboard().press("Escape");
        empty.click(new Locator.ClickOptions().setButton(com.microsoft.playwright.options.MouseButton.RIGHT).setPosition(600, 20));
        menuItem("Parameters…").click();
        assertThat(page.locator("#dialogTitle")).hasText("Query Parameters");
        page.keyboard().press("Escape");
        empty.click(new Locator.ClickOptions().setButton(com.microsoft.playwright.options.MouseButton.RIGHT).setPosition(600, 20));
        menuItem("Properties").click();
        assertThat(page.locator("#propertySheet")).isVisible();
        page.keyboard().press("F4");
        page.locator("#resultsTab").click();
        empty.click(new Locator.ClickOptions().setButton(com.microsoft.playwright.options.MouseButton.RIGHT).setPosition(600, 20));
        menuItem("SQL View").click();
        assertThat(page.locator("#sqlView")).isVisible();
        // Shift+F10 on the canvas itself opens its menu too.
        empty.focus();
        page.keyboard().press("Shift+F10");
        assertThat(menuItem("SQL View")).isFocused();
        page.keyboard().press("Escape");
    }
    @Test
    void v24_aSelectedCardsAliasPropertyRenamesTheSource_andItsColumnsAndCriteriaFollow() {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        addField("Customers", "name");
        cell(0, "c0").locator("input").fill("<> \"Customers\".\"city\"");
        assertThat(sql()).containsText("<>");
        page.keyboard().press("F4");
        Locator alias = page.locator("#propSourceAlias");
        assertThat(alias).isHidden(); // no card selected
        card("Customers").locator(".table-head strong").click();
        assertThat(alias).hasValue("Customers");
        alias.fill("Buyers");
        alias.press("Enter");
        assertThat(card("Buyers")).isVisible();
        assertThat(card("Customers")).hasCount(0);
        assertThat(joins()).hasCount(1);
        assertThat(cell(0, "table").locator("select")).hasValue("Buyers");
        assertThat(cell(0, "c0").locator("input")).hasValue("<> \"Buyers\".\"city\"");
        assertThat(sql()).containsText("<>");
        // In use, or not a name: refused, and the alias stays.
        alias.fill("Orders");
        alias.press("Enter");
        assertThat(toast()).hasText("Another source is already named Orders.");
        assertThat(alias).hasValue("Buyers");
        alias.fill("a.b");
        alias.press("Enter");
        assertThat(toast()).hasText("An alias is a name without a dot, a double quote, or spaces at either end.");
        // Saved and opened again, the source keeps its name.
        page.locator("#closeSheet").click();
        String name = unique("Renamed");
        SavingTest.saveAs(page, name);
        reload();
        page.locator("#savedQueries .saved-query", new Page.LocatorOptions().setHasText(name)).click();
        assertThat(card("Buyers")).isVisible();
        assertThat(cell(0, "c0").locator("input")).hasValue("<> \"Buyers\".\"city\"");
        // Selecting a column lets go of the card, and the sheet no longer shows an alias.
        page.keyboard().press("F4");
        card("Buyers").locator(".table-head strong").click();
        assertThat(alias).isVisible();
        page.locator(".grid-column .column-name").first().click();
        assertThat(alias).isHidden();
    }
}
