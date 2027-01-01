package dev.mars.querystudio.api.browser;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.options.MouseButton;
import org.junit.jupiter.api.Test;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

public abstract class QueryTabsCases extends BrowserTest {
    private Locator tabs() {
        return page.locator("#queryTabs [role=tab]");
    }

    private void start() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "city");
        assertThat(sql()).containsText("city");
        assertThat(tabs()).hasCount(1);
        assertThat(tabs().first()).hasAccessibleName("Untitled query, unsaved");
        newDesignFromFile();
        assertThat(tabs()).hasCount(2);
        assertThat(page.locator("#dialog")).isHidden();
        assertThat(page.locator("#queryName")).hasText("Untitled query 2");
        assertThat(card("Customers")).hasCount(0);
        page.keyboard().press("Escape");
    }

    @Test
    protected void newQueryPreservesDesignAndReloadRestoresSelection() {
        start();
        tabs().last().press("Home");
        assertThat(tabs().first()).isFocused();
        assertThat(card("Customers")).isVisible();
        assertThat(sql()).containsText("city");
        tabs().first().press("End");
        assertThat(tabs().last()).isFocused();
        reload();
        assertThat(tabs()).hasCount(2);
        assertThat(tabs().last()).hasAttribute("aria-selected", "true");
        tabs().last().press("ArrowLeft");
        assertThat(sql()).containsText("city");
        page.locator("button[aria-label='Close Untitled query']").click();
        page.locator("#dialogFoot [data-close]").click();
        assertThat(tabs()).hasCount(2);
        page.locator("button[aria-label='Close Untitled query']").click();
        page.locator("#discardContinue").click();
        assertThat(tabs()).hasCount(1);
        page.locator("button[aria-label='Close Untitled query 2']").click();
        assertThat(tabs()).hasCount(0);
        assertThat(page.locator("#runQuery")).isDisabled();
        page.locator("#emptyNewQuery").click();
        assertThat(tabs()).hasCount(1);
    }

    @Test
    protected void cancelCloseAllRetainsBothDraftsIncludingUnfinishedSql() {
        start();
        editSql();
        String unfinished = "SELECT" + "\n".repeat(8) + "name FROM Customers" + "\n".repeat(50) + "WHERE";
        Locator editor = page.locator("#sqlEditor");
        editor.fill(unfinished);
        editor.evaluate("e => { const i = e.value.indexOf('name'); e.setSelectionRange(i, i + 4); e.scrollTop = 60; }");
        editor.evaluate("() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(() => resolve())))");
        String selection = "e => e.value.slice(e.selectionStart, e.selectionEnd)";
        org.assertj.core.api.Assertions.assertThat(editor.evaluate(selection)).isEqualTo("name");
        org.assertj.core.api.Assertions.assertThat(editor.evaluate("e => e.scrollTop")).isEqualTo(60);
        assertThat(tabs().last()).hasAccessibleName("Untitled query 2, unsaved");
        tabs().first().click();
        assertThat(card("Customers")).isVisible();
        page.locator("#queryTab").click(new Locator.ClickOptions().setButton(MouseButton.RIGHT));
        page.locator("#contextMenu [aria-label='Close All']").click();
        assertThat(page.locator("#dialogBody")).containsText("Untitled query");
        page.locator("#discardContinue").click();
        assertThat(page.locator("#dialogBody")).containsText("Untitled query 2");
        page.locator("#dialogFoot [data-close]").click();
        assertThat(tabs()).hasCount(2);
        assertThat(page.locator("#sqlEditor")).hasValue(unfinished);
        org.assertj.core.api.Assertions.assertThat(editor.evaluate(selection)).isEqualTo("name");
        org.assertj.core.api.Assertions.assertThat(editor.evaluate("e => e.scrollTop")).isEqualTo(60);
        reload();
        assertThat(page.locator("#sqlEditor")).hasValue(unfinished);
        tabs().first().click();
        assertThat(sql()).containsText("city");
        assertThat(tabs()).hasCount(2);
    }

    @Test
    protected void aLatePreviewBelongsToItsOwnTab() {
        start();
        tabs().first().click();
        assertThat(card("Customers")).isVisible();
        hold("/runs");
        page.locator("#runQuery").click();
        waitUntilHeld();
        tabs().last().click();
        assertThat(page.locator("#queryName")).hasText("Untitled query 2");
        page.waitForResponse("**/runs", this::release).finished();
        assertThat(page.locator("#resultCount")).hasText("—");
        tabs().first().click();
        assertThat(page.locator("#datasheetView")).isVisible();
        assertThat(page.locator("#resultCount")).hasText("12");
    }

    @Test
    protected void reopeningASavedSourceSelectsItsTabAndSavingRefreshesDependentFields() {
        start();
        tabs().first().click();
        assertThat(card("Customers")).isVisible();
        String name = unique("Cities");
        SavingCases.saveAs(page, name);
        tabs().last().click();
        assertThat(card("Customers")).hasCount(0);
        addSavedQuery(name);
        assertThat(field(name, "city")).isVisible();
        page.locator("#savedQueries .open-query").filter(new Locator.FilterOptions().setHasText(name)).click();
        assertThat(tabs()).hasCount(2);
        assertThat(card("Customers")).isVisible();
        addField("Customers", "name");
        page.keyboard().press("Control+s");
        assertThat(toast()).containsText("Saved version 2");
        tabs().last().click();
        assertThat(field(name, "name")).isVisible();
        assertThat(tabs().last()).hasAccessibleName("Untitled query 2, unsaved");
    }

    @Test
    protected void renamingAnInactiveTabKeepsItsChangesAndAdvancesItsVersion() {
        start();
        tabs().first().click();
        assertThat(card("Customers")).isVisible();
        String name = unique("Cities");
        SavingCases.saveAs(page, name);
        addField("Customers", "name");
        tabs().last().click();
        assertThat(card("Customers")).hasCount(0);
        Locator row = page.locator("#savedQueries .saved-query").filter(new Locator.FilterOptions().setHasText(name));
        row.click(new Locator.ClickOptions().setButton(MouseButton.RIGHT));
        page.locator("#contextMenu [aria-label='Delete']").click();
        assertThat(toast()).containsText("while it's open");
        assertThat(row).isVisible();
        row.click(new Locator.ClickOptions().setButton(MouseButton.RIGHT));
        page.locator("#contextMenu [aria-label='Rename']").click();
        page.keyboard().type(name + " renamed");
        page.keyboard().press("Enter");
        assertThat(tabs().first()).hasAccessibleName(name + " renamed, unsaved");
        tabs().first().click();
        assertThat(page.locator("#queryName")).hasText(name + " renamed");
        assertThat(cell(1, "field").locator("input")).hasValue("name");
        page.locator("#saveQuery").click();
        assertThat(toast()).containsText("Saved version 3");
    }

    @Test
    protected void overflowListsEveryQueryAndPreservesKeyboardFocus() {
        start();
        for (int i = 0; i < 3; i++) newDesignFromFile();
        page.setViewportSize(320, 640);
        page.locator("[aria-label='All open queries']").click();
        Locator choices = page.locator(".ant-dropdown [role=menuitem]");
        assertThat(choices).hasCount(5);
        choices.first().click();
        assertThat(tabs().first()).isFocused();
        tabs().first().press("ArrowLeft");
        assertThat(tabs().last()).isFocused();
        tabs().last().press("ArrowRight");
        assertThat(tabs().first()).isFocused();
        org.assertj.core.api.Assertions.assertThat(page.evaluate("document.documentElement.scrollWidth <= innerWidth")).isEqualTo(true);
    }
}
