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

/** UI concept specification, "Relationships canvas" and the Add Tables pane (checklist V1–V15). */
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
        String left = (String) card.evaluate("c => c.style.left");
        card.locator(".table-head").focus();
        page.keyboard().press("ArrowRight");
        int before = Integer.parseInt(left.replace("px", ""));
        assertThat(card).hasAttribute("style", Pattern.compile("left: " + (before + 10) + "px"));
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
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Run")).last().click();
        assertThat(page.locator("#resultsView .result-table")).isVisible();
    }

    @Test
    void v12_shiftClickingTwoFieldsJoinsThem() {
        emptyDesign();
        addTable("Customers");
        addTable("Products");
        field("Customers", "name").click(new Locator.ClickOptions().setModifiers(java.util.List.of(com.microsoft.playwright.options.KeyboardModifier.SHIFT)));
        assertThat(field("Customers", "name")).hasClass(Pattern.compile("join-source"));
        field("Products", "name").click(new Locator.ClickOptions().setModifiers(java.util.List.of(com.microsoft.playwright.options.KeyboardModifier.SHIFT)));
        assertThat(joins()).hasCount(1);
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
}
