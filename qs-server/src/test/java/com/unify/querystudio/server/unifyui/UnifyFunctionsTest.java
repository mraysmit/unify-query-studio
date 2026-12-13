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
 * the Relationships list (checklist U5).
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
}
