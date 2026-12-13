package com.unify.querystudio.server.unifyui;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.options.BoundingBox;
import com.unify.querystudio.server.NorthstarConnection;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.junit.jupiter.api.Test;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** On the Unify-styled page (yesterday's layout, 2f631a2): UI concept specification, "Layout" (checklist L1–L2). */
@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class LayoutTest extends BrowserTest {

    Locator bar(String panel) {
        return page.locator(".splitter[data-resize^='" + panel + "']");
    }

    double height(String id) {
        return page.locator("#" + id).boundingBox().height;
    }

    @Test
    void l1_eachPanelHasABarToResizeIt() {
        emptyDesign();
        assertThat(page.getByRole(AriaRole.SEPARATOR)).hasCount(3);
        assertThat(bar("canvasViewport")).hasAttribute("aria-label", "Resize the relationships canvas");
        assertThat(bar("gridScroll")).hasAttribute("aria-label", "Resize the query design grid");
        assertThat(bar("sqlView")).hasAttribute("aria-label", "Resize the output panel");
    }

    @Test
    void l1_draggingTheBarBelowAPanelResizesIt() {
        emptyDesign();
        addTable("Customers");
        double canvas = height("canvasViewport");
        drag(bar("canvasViewport"), 100);
        org.assertj.core.api.Assertions.assertThat(height("canvasViewport")).isCloseTo(canvas + 100, within(2.0));
        double output = height("sqlView");
        drag(bar("sqlView"), 80);
        org.assertj.core.api.Assertions.assertThat(height("sqlView")).isCloseTo(output + 80, within(2.0));
    }

    @Test
    void l2_gridColumnsSitSideBySideInANormalAndAWideWindow() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        addField("Customers", "city");
        for (int width : new int[]{1440, 1920}) {
            page.setViewportSize(width, 1000);
            Locator columns = page.locator(".grid-column");
            for (int i = 0; i + 1 < columns.count(); i++) {
                BoundingBox column = columns.nth(i).boundingBox(), next = columns.nth(i + 1).boundingBox();
                org.assertj.core.api.Assertions.assertThat(column.x + column.width)
                        .as("right edge of column %d at %d px wide", i, width).isLessThanOrEqualTo(next.x + 0.5);
            }
        }
    }

    /** Drags a bar down (or up, if negative) by this many pixels, with the mouse, once it is scrolled into view. */
    void drag(Locator bar, double by) {
        bar.scrollIntoViewIfNeeded();
        BoundingBox b = bar.boundingBox();
        page.mouse().move(b.x + b.width / 2, b.y + b.height / 2);
        page.mouse().down();
        page.mouse().move(b.x + b.width / 2, b.y + b.height / 2 + by, new com.microsoft.playwright.Mouse.MoveOptions().setSteps(5));
        page.mouse().up();
    }

    @Test
    void l1_arrowKeysOnABarResizeItsPanel_andTheSizeIsKeptForTheNextVisit() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        double grid = height("gridScroll");
        bar("gridScroll").focus();
        page.keyboard().press("ArrowDown");
        page.keyboard().press("ArrowDown");
        page.keyboard().press("ArrowDown");
        org.assertj.core.api.Assertions.assertThat(height("gridScroll")).isCloseTo(grid + 30, within(1.0));
        assertThat(bar("gridScroll")).hasAttribute("aria-valuenow", String.valueOf(Math.round(grid + 30)));
        reload();
        assertThat(page.locator("#gridSection")).isVisible();
        org.assertj.core.api.Assertions.assertThat(height("gridScroll")).isCloseTo(grid + 30, within(1.0));
    }

    @Test
    void l1_arrowUpShrinksAPanel_andOtherKeysOrTheRightButtonLeaveIt() {
        emptyDesign();
        addTable("Customers");
        double canvas = height("canvasViewport");
        bar("canvasViewport").focus();
        page.keyboard().press("Enter");
        bar("canvasViewport").click(new Locator.ClickOptions().setButton(com.microsoft.playwright.options.MouseButton.RIGHT));
        org.assertj.core.api.Assertions.assertThat(height("canvasViewport")).isCloseTo(canvas, within(1.0));
        bar("canvasViewport").focus();
        page.keyboard().press("ArrowUp");
        org.assertj.core.api.Assertions.assertThat(height("canvasViewport")).isCloseTo(canvas - 10, within(1.0));
    }
}
