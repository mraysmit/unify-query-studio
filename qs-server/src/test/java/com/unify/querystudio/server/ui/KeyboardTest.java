package com.unify.querystudio.server.ui;

import com.microsoft.playwright.Locator;
import com.unify.querystudio.server.NorthstarConnection;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.junit.jupiter.api.Test;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/** UI concept specification, "Keyboard and accessibility" (checklist K1–K4). */
@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class KeyboardTest extends BrowserTest {

    @Test
    void k1_f6MovesBetweenTheCanvasTheGridAndTheOutputPanel() {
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
        assertThat(page.locator("#sqlTab")).isFocused();
        page.keyboard().press("F6");
        assertThat(header).isFocused();
        page.keyboard().press("Shift+F6");
        assertThat(page.locator("#sqlTab")).isFocused();
    }

    @Test
    void k1_f6ReturnsToWhereTheFocusWasInAPane() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        Locator criteria = cell(0, "c0").locator("input");
        criteria.focus();
        page.keyboard().press("F6");
        assertThat(page.locator("#sqlTab")).isFocused();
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
              return ['#canvasViewport', '#gridSection', '#outputPanel'].map(id => {
                const s = getComputedStyle(document.querySelector(id));
                return Math.min(ratio(s.borderTopColor, page), ratio(s.borderTopColor, s.backgroundColor));
              });
            }""";

    @Test
    void k2_panelBordersHaveFourAndAHalfToOneContrast() {
        emptyDesign();
        @SuppressWarnings("unchecked")
        java.util.List<Number> ratios = (java.util.List<Number>) page.evaluate(BORDER_CONTRAST);
        org.assertj.core.api.Assertions.assertThat(ratios).hasSize(3)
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
    void k1_f6WithNoCardsGoesToTheCanvas_andShiftF6FromOutsideThePanesToTheOutputPanel() {
        emptyDesign();
        page.locator("#tableSearch").focus();
        page.keyboard().press("F6");
        assertThat(page.locator("#canvasViewport")).isFocused();
        page.locator("#tableSearch").focus();
        page.keyboard().press("Shift+F6");
        assertThat(page.locator("#sqlTab")).isFocused();
    }
}
