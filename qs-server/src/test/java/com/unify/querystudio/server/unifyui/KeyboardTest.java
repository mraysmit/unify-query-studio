package com.unify.querystudio.server.unifyui;

import com.microsoft.playwright.Locator;
import com.unify.querystudio.server.NorthstarConnection;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.junit.jupiter.api.Test;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/** UI concept specification, "Keyboard and accessibility" (checklist K1–K13). */
@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class KeyboardTest extends BrowserTest {

    @Test
    void k1_f6MovesBetweenTheUpperAndLowerPanes() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        Locator header = card("Customers").locator(".table-head");
        page.locator("#tableSearch").focus();
        page.keyboard().press("F6");
        assertThat(header).isFocused();
        page.keyboard().press("F6");
        assertThat(cell(0, "field").locator("input")).isFocused();
        page.keyboard().press("F6");
        assertThat(header).isFocused();
        page.keyboard().press("Shift+F6");
        assertThat(cell(0, "field").locator("input")).isFocused();
    }

    @Test
    void k1_f6ReturnsToWhereTheFocusWasInAPane() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        Locator criteria = cell(0, "c0").locator("input");
        criteria.focus();
        page.keyboard().press("F6");
        assertThat(card("Customers").locator(".table-head")).isFocused();
        page.keyboard().press("F6");
        assertThat(criteria).isFocused();
    }

    /** WCAG 2.1 contrast ratio of each panel's border against the page and against the panel's own background. */
    static final String BORDER_CONTRAST = """
            () => {
              const rgb = c => c.match(/[\\d.]+/g).slice(0, 3).map(Number);
              const lum = c => { const [r, g, b] = rgb(c).map(v => { v /= 255; return v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4; }); return 0.2126 * r + 0.7152 * g + 0.0722 * b; };
              const ratio = (a, b) => { const [x, y] = [lum(a), lum(b)].sort((p, q) => q - p); return (x + 0.05) / (y + 0.05); };
              const page = getComputedStyle(document.documentElement).backgroundColor;
              return ['#canvasViewport', '#gridSection'].map(id => {
                const s = getComputedStyle(document.querySelector(id));
                return Math.min(ratio(s.borderTopColor, page), ratio(s.borderTopColor, s.backgroundColor));
              });
            }""";

    @Test
    void k2_panelBordersHaveFourAndAHalfToOneContrast() {
        emptyDesign();
        @SuppressWarnings("unchecked")
        java.util.List<Number> ratios = (java.util.List<Number>) page.evaluate(BORDER_CONTRAST);
        org.assertj.core.api.Assertions.assertThat(ratios).hasSize(2)
                .allSatisfy(r -> org.assertj.core.api.Assertions.assertThat(r.doubleValue()).isGreaterThanOrEqualTo(4.5));
    }

    /**
     * Contrast of the grid's lines against the background they are drawn on (the first ancestor with a
     * colour): rows in the label column and in a field column, and the lines between columns.
     */
    static final String GRID_LINE_CONTRAST = """
            () => {
              const rgb = c => c.match(/[\\d.]+/g).map(Number);
              const lum = c => { const [r, g, b] = rgb(c).slice(0, 3).map(v => { v /= 255; return v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4; }); return 0.2126 * r + 0.7152 * g + 0.0722 * b; };
              const ratio = (a, b) => { const [x, y] = [lum(a), lum(b)].sort((p, q) => q - p); return (x + 0.05) / (y + 0.05); };
              const background = el => { for (; el; el = el.parentElement) { const c = getComputedStyle(el).backgroundColor; if (rgb(c)[3] !== 0) return c; } return 'rgb(255, 255, 255)'; };
              return [['.grid-labels .grid-label', 'borderBottomColor'], ['.grid-labels', 'borderRightColor'],
                      ['.grid-column[data-column] [data-row="field"]', 'borderBottomColor'], ['.grid-column[data-column]', 'borderRightColor']]
                .map(([selector, side]) => { const el = document.querySelector(selector); return ratio(getComputedStyle(el)[side], background(el)); });
            }""";

    @Test
    void k3_gridLinesHaveFourToOneContrast() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        @SuppressWarnings("unchecked")
        java.util.List<Number> ratios = (java.util.List<Number>) page.evaluate(GRID_LINE_CONTRAST);
        org.assertj.core.api.Assertions.assertThat(ratios).hasSize(4)
                .allSatisfy(r -> org.assertj.core.api.Assertions.assertThat(r.doubleValue()).isGreaterThanOrEqualTo(4.0));
    }

    /**
     * For each table card: its border against the canvas, the line under each field and under the header
     * against the card, its header against the card's body, and its title against the header.
     */
    static final String CARD_CONTRAST = """
            () => {
              const rgb = c => c.match(/[\\d.]+/g).map(Number);
              const lum = c => { const [r, g, b] = rgb(c).slice(0, 3).map(v => { v /= 255; return v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4; }); return 0.2126 * r + 0.7152 * g + 0.0722 * b; };
              const ratio = (a, b) => { const [x, y] = [lum(a), lum(b)].sort((p, q) => q - p); return (x + 0.05) / (y + 0.05); };
              const background = el => { for (; el; el = el.parentElement) { const c = getComputedStyle(el).backgroundColor; if (rgb(c)[3] !== 0) return c; } return 'rgb(255, 255, 255)'; };
              return [...document.querySelectorAll('.table-card')].map(card => {
                const style = el => getComputedStyle(card.querySelector(el)), body = getComputedStyle(card).backgroundColor, head = style('.table-head');
                return {card: card.dataset.alias,
                  border: ratio(getComputedStyle(card).borderTopColor, background(card.parentElement)),
                  fieldLine: ratio(style('.table-field').borderBottomColor, body),
                  headLine: ratio(head.borderBottomColor, body),
                  header: ratio(head.backgroundColor, body),
                  title: ratio(style('.table-head strong').color, head.backgroundColor)};
              });
            }""";

    @Test
    @SuppressWarnings("unchecked")
    void k4_tableCardsStandOut_bordersLinesAndAHeaderDarkerThanTheBody() {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        addTable("Products");
        java.util.List<java.util.Map<String, Object>> cards = (java.util.List<java.util.Map<String, Object>>) page.evaluate(CARD_CONTRAST);
        org.assertj.core.api.Assertions.assertThat(cards).hasSize(3).allSatisfy(card -> {
            java.util.function.ToDoubleFunction<String> v = key -> ((Number) card.get(key)).doubleValue();
            org.assertj.core.api.Assertions.assertThat(v.applyAsDouble("border")).as("%s border", card.get("card")).isGreaterThanOrEqualTo(4.5);
            org.assertj.core.api.Assertions.assertThat(v.applyAsDouble("fieldLine")).as("%s field line", card.get("card")).isGreaterThanOrEqualTo(4.0);
            org.assertj.core.api.Assertions.assertThat(v.applyAsDouble("headLine")).as("%s header line", card.get("card")).isGreaterThanOrEqualTo(4.0);
            org.assertj.core.api.Assertions.assertThat(v.applyAsDouble("header")).as("%s header", card.get("card")).isGreaterThanOrEqualTo(1.3);
            org.assertj.core.api.Assertions.assertThat(v.applyAsDouble("title")).as("%s title", card.get("card")).isGreaterThanOrEqualTo(4.5);
        });
    }

    @Test
    void k1_f6WithNoCardsGoesToTheUpperPane_shiftF6FromOutsideThePanesToTheGrid_andOutsideDesignViewF6DoesNothing() {
        emptyDesign();
        page.locator("#tableSearch").focus();
        page.keyboard().press("F6");
        assertThat(page.locator("#canvasViewport")).isFocused();
        page.locator("#tableSearch").focus();
        page.keyboard().press("Shift+F6");
        assertThat(cell(0, "field").locator("input")).isFocused();
        view("SQL View");
        sql().focus();
        page.keyboard().press("F6"); // SQL view has no panes
        assertThat(sql()).isFocused();
    }
    /** Whether the whole of an input's text is selected, as when moving between cells. */
    static boolean selectedWhole(Locator input) {
        return (Boolean) input.evaluate("el => el.selectionStart === 0 && el.selectionEnd === el.value.length");
    }

    @Test
    void k5_inTheGridF2SwitchesBetweenEditingAndMovingBetweenCells_andTheArrowKeysMoveWhileMoving() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        addField("Customers", "city");
        Locator name = cell(0, "field").locator("input"), city = cell(1, "field").locator("input");
        name.click();
        page.keyboard().press("End");
        page.keyboard().press("ArrowLeft"); // editing: the arrow keys move within the text
        assertThat(name).isFocused();
        page.keyboard().press("F2");
        org.assertj.core.api.Assertions.assertThat(selectedWhole(name)).isTrue();
        page.keyboard().press("ArrowRight");
        assertThat(city).isFocused();
        org.assertj.core.api.Assertions.assertThat(selectedWhole(city)).isTrue();
        page.keyboard().press("ArrowDown"); // the Table row's drop-down
        assertThat(cell(1, "table").locator("select")).isFocused();
        page.keyboard().press("ArrowDown");
        assertThat(cell(1, "sort").locator("select")).isFocused();
        page.keyboard().press("ArrowLeft");
        assertThat(cell(0, "sort").locator("select")).isFocused();
        page.keyboard().press("ArrowDown"); // a list moves on too, its value unchanged
        assertThat(cell(0, "show").locator("input")).isFocused();
        page.keyboard().press("ArrowDown");
        assertThat(cell(0, "c0").locator("input")).isFocused();
        page.keyboard().type("'Who'"); // typing replaces the selected text, as in Access
        assertThat(cell(0, "c0").locator("input")).hasValue("'Who'");
        page.keyboard().press("F2");
        page.keyboard().press("F2"); // moving again
        page.keyboard().press("ArrowUp");
        assertThat(cell(0, "show").locator("input")).isFocused();
        page.keyboard().press("F2"); // a check box and a list switch too
        page.keyboard().press("F2");
        assertThat(cell(0, "sort").locator("select")).hasValue("");
        page.keyboard().press("ArrowUp");
        page.keyboard().press("ArrowUp");
        page.keyboard().press("ArrowUp");
        assertThat(name).isFocused();
        page.keyboard().press("ArrowUp"); // nowhere to go
        assertThat(name).isFocused();
        org.assertj.core.api.Assertions.assertThat(selectedWhole(name)).isTrue(); // and the text stays selected
        page.keyboard().press("F2");
        org.assertj.core.api.Assertions.assertThat((Boolean) name.evaluate("el => el.selectionStart === el.value.length && el.selectionEnd === el.value.length")).isTrue();
        page.keyboard().press("ArrowRight");
        assertThat(name).isFocused();
    }

    @Test
    void k5_tabMovesAlongARowAndOnToTheNext_shiftTabBack_andCtrlSpaceSelectsTheColumn() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        addField("Customers", "city");
        Locator name = cell(0, "field").locator("input");
        name.click();
        page.keyboard().press("Tab");
        assertThat(cell(1, "field").locator("input")).isFocused();
        org.assertj.core.api.Assertions.assertThat(selectedWhole(cell(1, "field").locator("input"))).isTrue();
        page.keyboard().press("Tab");
        assertThat(page.locator(".grid-column.blank input")).isFocused();
        page.keyboard().press("Tab"); // past the empty column, on to the next row: Table
        assertThat(cell(0, "table").locator("select")).isFocused();
        page.keyboard().press("Shift+Tab");
        assertThat(page.locator(".grid-column.blank input")).isFocused();
        page.keyboard().press("Shift+Tab");
        page.keyboard().press("Shift+Tab");
        assertThat(name).isFocused();
        page.keyboard().press("Control+Space");
        assertThat(column(0)).hasClass(java.util.regex.Pattern.compile("\\bselected\\b"));
        // Tab from the grid's last cell goes to the empty column, where a field is typed; Shift+Tab from the
        // first cell to the column's selector bar, as the browser would.
        cell(1, "c8").locator("input").click();
        page.keyboard().press("Tab");
        assertThat(page.locator(".grid-column.blank input")).isFocused();
        name.click();
        page.keyboard().press("Shift+Tab");
        assertThat(name).not().isFocused();
        org.assertj.core.api.Assertions.assertThat((Boolean) page.evaluate("() => document.activeElement.closest('.grid-cell.head') !== null")).isTrue();
    }

    /**
     * WCAG 1.4.3: every piece of text the page shows, placeholders included, against the background it is
     * drawn on (the colours of its ancestors, laid over each other), with the opacity it is drawn at. Text
     * of a disabled control, marks hidden from assistive technology as decoration, and text not drawn until
     * pointed at (opacity 0, as the grid's ▾), are exempt.
     * Each failure is "ratio | element | colour | background".
     */
    static final String TEXT_CONTRAST = """
            () => {
              const out = [];
              const rgba = c => { const v = c.match(/[\\d.]+/g).map(Number); return v.length === 3 ? [...v, 1] : v; };
              const lum = ([r, g, b]) => { [r, g, b] = [r, g, b].map(v => { v /= 255; return v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4; }); return 0.2126 * r + 0.7152 * g + 0.0722 * b; };
              const ratio = (a, b) => { const [x, y] = [lum(a), lum(b)].sort((p, q) => q - p); return (x + 0.05) / (y + 0.05); };
              const over = (top, under) => [0, 1, 2].map(i => top[i] * top[3] + under[i] * (1 - top[3])).concat(1);
              const background = el => { const layers = []; for (; el; el = el.parentElement) { const c = rgba(getComputedStyle(el).backgroundColor); if (c[3] > 0) { layers.push(c); if (c[3] >= 1) break; } } return layers.reduceRight((bg, c) => over(c, bg), [255, 255, 255, 1]); };
              const opacity = el => { let o = 1; for (; el; el = el.parentElement) o *= Number(getComputedStyle(el).opacity); return o; };
              const shown = el => { const r = el.getBoundingClientRect(); return r.width > 0 && r.height > 0 && getComputedStyle(el).visibility !== 'hidden'; };
              const exempt = el => el.closest(':disabled, [aria-hidden=true], svg, option') !== null || getComputedStyle(el).opacity === '0'; // text not drawn until pointed at
              const name = el => el.tagName.toLowerCase() + (el.id ? '#' + el.id : '') + (typeof el.className === 'string' && el.className ? '.' + el.className.trim().split(/\\s+/).join('.') : '') + ' "' + (el.textContent || el.placeholder || '').trim().slice(0, 25) + '"';
              const check = (el, fg, bg, large, what) => { const r = ratio(fg, bg); if (r < (large ? 3 : 4.5)) out.push(r.toFixed(2) + ' | ' + what + name(el) + ' | ' + fg.slice(0, 3) + ' | ' + bg.slice(0, 3)); };
              const seen = new Set(), walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
              for (let n; (n = walker.nextNode());) {
                const el = n.parentElement;
                if (!n.nodeValue.trim() || seen.has(el) || exempt(el) || !shown(el)) continue;
                seen.add(el);
                const s = getComputedStyle(el), bg = background(el), fg = rgba(s.color), size = parseFloat(s.fontSize);
                check(el, over([...fg.slice(0, 3), fg[3] * opacity(el)], bg), bg, size >= 24 || (Number(s.fontWeight) >= 700 && size >= 18.66), '');
              }
              for (const el of document.querySelectorAll('input[placeholder], textarea[placeholder]')) {
                if (el.value || exempt(el) || !shown(el)) continue;
                const bg = background(el);
                check(el, over(rgba(getComputedStyle(el, '::placeholder').color), bg), bg, false, 'placeholder of ');
              }
              return out;
            }""";

    void assertTextContrast(String state) {
        @SuppressWarnings("unchecked")
        java.util.List<String> failures = (java.util.List<String>) page.evaluate(TEXT_CONTRAST);
        org.assertj.core.api.Assertions.assertThat(failures).as("text below 4.5:1 (3:1 if large) in %s", state).isEmpty();
    }

    @Test
    void k6_allTextHasFourAndAHalfToOneContrast_inTheDesignTheResultsAndTheDialogs() {
        openNorthstar();
        assertTextContrast("Add Tables");
        page.keyboard().press("Escape");
        assertTextContrast("an empty design");
        addTable("Customers");
        addTable("Orders");
        addField("Customers", "name");
        addField("Orders", "total");
        field("Orders", "total").click();
        cell(1, "c0").locator("input").fill(">= 'lots");
        assertThat(cell(1, "c0").locator("input")).hasClass(java.util.regex.Pattern.compile("criteria-error"));
        assertTextContrast("a design with a fault");
        cell(1, "c0").locator("input").fill("> 100");
        page.locator("#toggleTotals").click();
        assertTextContrast("a totals query");
        page.locator("#toggleTotals").click();
        page.locator("#runQuery").click();
        assertThat(page.locator(".result-table")).isVisible();
        assertTextContrast("the results");
        page.keyboard().press("F4");
        assertThat(page.locator("#propertySheet")).isVisible();
        assertTextContrast("the property sheet");
        page.locator("#closeSheet").click();
        view("Design View");
        cell(0, "field").locator("input").click();
        page.locator("#builderButton").click();
        assertThat(page.locator("#dialogTitle")).hasText("Expression Builder");
        assertTextContrast("the Expression Builder");
        page.keyboard().press("Escape");
        page.locator("#addJoin").click();
        assertThat(page.locator("#dialogTitle")).hasText("New join");
        assertTextContrast("the join dialog");
        page.keyboard().press("Escape");
        page.locator("#helpButton").click(); // the title bar's ?
        assertTextContrast("the quick guide");
        page.keyboard().press("Escape");
        fromFile("changeConnection");
        assertThat(page.locator("#dialogTitle")).hasText("Unsaved changes");
        assertTextContrast("the unsaved changes dialog");
        page.locator("#discardContinue").click();
        assertThat(page.locator("#startCard")).isVisible();
        assertTextContrast("the start card");
    }

    @Test
    void k7_noControlIsInsideAnother_soEachIsReachedAndNamedOnItsOwn() {
        emptyDesign();
        addTable("Customers");
        assertThat(page.locator("button button, [role=button] button, [role=button] input, button [role=button], a button")).hasCount(0);
        assertThat(card("Customers").locator(".table-head")).hasAccessibleName("Move Customers");
        // WCAG 2.5.3: a control that shows words has them in its name, so it can be called by what it shows.
        addTable("Orders");
        addField("Customers", "name");
        @SuppressWarnings("unchecked")
        java.util.List<String> mismatched = (java.util.List<String>) page.evaluate("""
                () => [...document.querySelectorAll('button[aria-label], [role=button][aria-label], [role=tab][aria-label], [role=menuitem][aria-label], [role=option][aria-label], a[aria-label]')]
                  .filter(el => el.getBoundingClientRect().width > 0)
                  .map(el => { const own = el.cloneNode(true); own.querySelectorAll('svg, small, .datatype, .kind, [aria-hidden=true]').forEach(x => x.remove());
                               return [el.getAttribute('aria-label'), own.textContent.replace(/\\s+/g, ' ').trim()]; })
                  .filter(([label, text]) => /[A-Za-z0-9]/.test(text) && !label.toLowerCase().includes(text.toLowerCase()))
                  .map(([label, text]) => label + ' | shows ' + text)""");
        org.assertj.core.api.Assertions.assertThat(mismatched).as("names that leave out the words shown").isEmpty();
        card("Customers").locator(".table-head").click();
        page.keyboard().press("Delete");
        assertThat(card("Customers")).hasCount(0);
    }

    /** The element Tab reached, and whether it shows a ring: an outline or a box shadow of 3:1 or more. */
    static final String FOCUS_RING = """
            () => {
              const el = document.activeElement;
              if (el === document.body) return 'away'; // past the page's last control, in the browser's own
              const s = getComputedStyle(el);
              const ring = (s.outlineStyle !== 'none' && parseFloat(s.outlineWidth) >= 1) || s.boxShadow !== 'none';
              const label = el.tagName.toLowerCase() + (el.id ? '#' + el.id : '') + ' "' + (el.getAttribute('aria-label') || el.textContent || '').trim().slice(0, 25) + '"';
              return (ring ? 'ring ' : 'none ') + label;
            }""";

    @Test
    void k8_everyPlaceTabReachesShowsAFocusRing() {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        addField("Customers", "name");
        page.locator("#queryName").click();
        page.keyboard().press("Shift+Tab"); // into the Navigation Pane's last control, then forward through the page
        java.util.Set<String> without = new java.util.LinkedHashSet<>(), reached = new java.util.HashSet<>();
        for (int i = 0; i < 90; i++) {
            page.keyboard().press("Tab");
            String at = (String) page.evaluate(FOCUS_RING);
            if (at.equals("away")) continue;
            reached.add(at.substring(5));
            if (at.startsWith("none")) without.add(at.substring(5));
        }
        org.assertj.core.api.Assertions.assertThat(reached).as("Tab reaches the join line").anyMatch(at -> at.contains("\"INNER join between"));
        editSql();
        assertThat(page.locator("#sqlEditor")).isFocused();
        String editor = (String) page.evaluate(FOCUS_RING);
        if (editor.startsWith("none")) without.add(editor.substring(5));
        page.keyboard().press("Escape");
        page.locator("#addTable").click();
        assertThat(page.locator("#addTables")).isVisible();
        page.keyboard().press("Tab");
        page.keyboard().press("Tab");
        page.keyboard().press("Tab");
        page.keyboard().press("Tab");
        String search = (String) page.evaluate(FOCUS_RING);
        if (search.startsWith("none")) without.add(search.substring(5));
        org.assertj.core.api.Assertions.assertThat(without).as("places Tab reaches without a focus ring").isEmpty();
    }

    @Test
    void k9_at320PixelsWideThePageNeedsNoSidewaysScroll_theCanvasGridAndResultsScrollInTheirPanels() {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        addField("Customers", "name");
        addField("Customers", "city");
        addField("Orders", "total");
        page.setViewportSize(320, 640);
        org.assertj.core.api.Assertions.assertThat(((Number) page.evaluate("() => document.documentElement.scrollWidth")).intValue())
                .as("the page's width at 320 px").isLessThanOrEqualTo(320);
        for (String panel : new String[] {"#canvasViewport", "#gridScroll", ".nav-pane", ".title-bar", "#ribbon", "#runQuery"}) {
            com.microsoft.playwright.options.BoundingBox b = page.locator(panel).first().boundingBox();
            org.assertj.core.api.Assertions.assertThat(b.x + b.width).as("right edge of %s", panel).isLessThanOrEqualTo(320.5);
        }
        page.locator("#runQuery").click();
        assertThat(page.locator(".result-table")).isVisible();
        org.assertj.core.api.Assertions.assertThat(((Number) page.evaluate("() => document.documentElement.scrollWidth")).intValue())
                .as("the page's width with results").isLessThanOrEqualTo(320);
    }

    /**
     * WCAG 1.4.11: what shows where a control is, against what it is drawn on: the border of each text box,
     * list and search box; the grip of each bar that resizes a panel; and the ring of a focused grid cell.
     * Each failure is "ratio | element".
     */
    static final String CONTROL_CONTRAST = """
            () => {
              const out = [];
              const rgba = c => { const v = c.match(/[\\d.]+/g).map(Number); return v.length === 3 ? [...v, 1] : v; };
              const lum = ([r, g, b]) => { [r, g, b] = [r, g, b].map(v => { v /= 255; return v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4; }); return 0.2126 * r + 0.7152 * g + 0.0722 * b; };
              const ratio = (a, b) => { const [x, y] = [lum(a), lum(b)].sort((p, q) => q - p); return (x + 0.05) / (y + 0.05); };
              const background = el => { for (; el; el = el.parentElement) { const c = rgba(getComputedStyle(el).backgroundColor); if (c[3] > 0) return c; } return [255, 255, 255, 1]; };
              const shown = el => { const r = el.getBoundingClientRect(); return r.width > 0 && r.height > 0; };
              const name = el => el.tagName.toLowerCase() + (el.id ? '#' + el.id : '') + (typeof el.className === 'string' && el.className ? '.' + el.className.trim().split(/\\s+/).join('.') : '');
              const check = (r, what) => { if (r < 3) out.push(r.toFixed(2) + ' | ' + what); };
              for (const el of document.querySelectorAll('input:not([type=checkbox]):not([type=radio]), select, textarea, .search')) {
                if (!shown(el) || el.closest('.grid-cell, .search')) continue;
                const s = getComputedStyle(el);
                if (parseFloat(s.borderTopWidth) > 0) check(ratio(rgba(s.borderTopColor), background(el.parentElement)), 'border of ' + name(el));
              }
              for (const el of document.querySelectorAll('.splitter')) if (shown(el)) check(ratio(rgba(getComputedStyle(el, '::before').backgroundColor), background(el.parentElement)), 'grip of ' + name(el) + '[' + el.dataset.resize + ']');
              const cell = document.querySelector('.grid-column[data-column] [data-row="c0"] input');
              if (cell) { cell.focus(); const s = getComputedStyle(cell); check(ratio(rgba(s.outlineColor), background(cell.parentElement)), 'focus ring of a grid cell'); cell.blur(); }
              return out;
            }""";

    void assertControlContrast(String state) {
        @SuppressWarnings("unchecked")
        java.util.List<String> failures = (java.util.List<String>) page.evaluate(CONTROL_CONTRAST);
        org.assertj.core.api.Assertions.assertThat(failures).as("controls below 3:1 in %s", state).isEmpty();
    }

    @Test
    void k10_theBordersOfTextBoxesAndLists_theResizeGrips_andTheGridsFocusRingHaveThreeToOneContrast() {
        openNorthstar();
        assertControlContrast("Add Tables");
        page.keyboard().press("Escape");
        addTable("Customers");
        addTable("Orders");
        addField("Customers", "name");
        assertControlContrast("the design");
        editSql();
        assertThat(page.locator("#sqlEditor")).isVisible();
        assertControlContrast("the SQL editor");
        page.keyboard().press("Escape");
        page.keyboard().press("F4");
        assertThat(page.locator("#propertySheet")).isVisible();
        assertControlContrast("the property sheet");
        page.locator("#closeSheet").click();
        page.locator("#addJoin").click();
        assertThat(page.locator("#dialogTitle")).hasText("New join");
        assertControlContrast("the join dialog");
        page.keyboard().press("Escape");
        page.locator("#parametersButton").click();
        assertControlContrast("the Parameters dialog");
    }

    @Test
    void k11_aMessageStaysUntilTheNextKeyOrClick_asAccesssMessageBoxesDo() {
        page.clock().install();
        emptyDesign();
        page.locator("#addJoin").click();
        assertThat(toast()).hasClass(java.util.regex.Pattern.compile("visible"));
        page.clock().runFor(60_000);
        assertThat(toast()).hasClass(java.util.regex.Pattern.compile("visible"));
        assertThat(toast()).hasText("Add at least two sources to join.");
        page.keyboard().press("Shift");
        assertThat(toast()).not().hasClass(java.util.regex.Pattern.compile("visible"));
        page.locator("#addJoin").click();
        assertThat(toast()).hasClass(java.util.regex.Pattern.compile("visible"));
        page.locator("#canvasViewport").click();
        assertThat(toast()).not().hasClass(java.util.regex.Pattern.compile("visible"));
    }

    @Test
    void k12_ctrlUpAndCtrlDownGoToTheFirstAndLastRow_andAOrDChoosesTheSort() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "status");
        addField("Orders", "total");
        page.locator("#insertRow").click(); // a third criteria row
        Locator criteria = cell(1, "c0").locator("input");
        criteria.click();
        page.keyboard().press("Control+ArrowUp");
        assertThat(cell(1, "field").locator("input")).isFocused();
        page.keyboard().press("Control+ArrowDown"); // the grid's last row, as in Access
        assertThat(cell(1, "c8").locator("input")).isFocused();
        page.keyboard().press("F2"); // moving between cells works the same
        page.keyboard().press("Control+ArrowUp");
        assertThat(cell(1, "field").locator("input")).isFocused();
        Locator sort = cell(0, "sort").locator("select");
        sort.focus();
        page.keyboard().press("d");
        assertThat(sort).hasValue("DESC");
        page.keyboard().press("a");
        assertThat(sort).hasValue("ASC");
        assertThat(sql()).containsText("ORDER BY \"status\"");
    }

    @Test
    void k13_insertSwitchesTypingToOvertypeAndBack_asInAccess_andCtrlZUndoesIt() {
        emptyDesign();
        addTable("Orders");
        addField("Orders", "total");
        Locator criteria = cell(0, "c0").locator("input");
        Locator status = page.locator("#overtypeStatus");
        criteria.fill(">= 500");
        criteria.press("End");
        criteria.press("ArrowLeft");
        criteria.press("ArrowLeft");
        criteria.press("ArrowLeft");
        assertThat(status).hasText("");
        page.keyboard().press("Insert");
        assertThat(status).hasText("Overtype");
        page.keyboard().type("9");
        assertThat(criteria).hasValue(">= 900");
        assertThat(sql()).containsText(">= 900");
        page.keyboard().press("Control+z");
        assertThat(criteria).hasValue(">= 500");
        page.keyboard().press("End");
        page.keyboard().type("1");
        assertThat(criteria).hasValue(">= 5001"); // at the end there is nothing to replace
        page.keyboard().press("Insert");
        assertThat(status).hasText("");
        page.keyboard().press("Home");
        page.keyboard().type("<");
        assertThat(criteria).hasValue("<>= 5001");
        // In the SQL editor, overtype stops at the end of a line.
        editSql();
        Locator editor = page.locator("#sqlEditor");
        editor.fill("SELECT 12\nFROM x");
        page.keyboard().press("Control+Home");
        page.keyboard().press("End");
        page.keyboard().press("Insert");
        page.keyboard().type("3");
        assertThat(editor).hasValue("SELECT 123\nFROM x");
        page.keyboard().press("Insert");
        assertThat(status).hasText("");
    }
}
