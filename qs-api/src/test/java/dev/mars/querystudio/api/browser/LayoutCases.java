package dev.mars.querystudio.api.browser;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.options.BoundingBox;
import org.junit.jupiter.api.Test;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** UI concept specification, "Layout" (checklist L1–L2). */
public abstract class LayoutCases extends BrowserTest {

    Locator bar(String panel) {
        return page.locator(".splitter[data-resize^='" + panel + "']");
    }

    double height(String id) {
        return page.locator("#" + id).boundingBox().height;
    }

    @Test
    protected void l1_oneSplitBarBetweenTheUpperAndLowerPanes() {
        emptyDesign();
        assertThat(page.getByRole(AriaRole.SEPARATOR)).hasCount(1);
        assertThat(bar("canvasViewport")).hasAttribute("aria-label", "Resize the upper and lower panes");
    }

    @Test
    protected void l1_draggingTheSplitBarMovesSpaceBetweenThePanes() {
        emptyDesign();
        addTable("Customers");
        double canvas = height("canvasViewport"), grid = height("gridSection");
        drag(bar("canvasViewport"), 100);
        org.assertj.core.api.Assertions.assertThat(height("canvasViewport")).isCloseTo(canvas + 100, within(2.0));
        org.assertj.core.api.Assertions.assertThat(height("gridSection")).isCloseTo(grid - 100, within(2.0));
    }

    @Test
    protected void l2_gridColumnsSitSideBySideInANormalAndAWideWindow() {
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
    protected void l1_arrowKeysOnTheSplitBarResizeTheUpperPane_andTheSizeIsKeptForTheNextVisit() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        double canvas = height("canvasViewport");
        bar("canvasViewport").focus();
        page.keyboard().press("ArrowDown");
        page.keyboard().press("ArrowDown");
        page.keyboard().press("ArrowDown");
        org.assertj.core.api.Assertions.assertThat(height("canvasViewport")).isCloseTo(canvas + 30, within(1.0));
        assertThat(bar("canvasViewport")).hasAttribute("aria-valuenow", String.valueOf(Math.round(canvas + 30)));
        reload();
        assertThat(page.locator("#gridSection")).isVisible();
        org.assertj.core.api.Assertions.assertThat(height("canvasViewport")).isCloseTo(canvas + 30, within(1.0));
    }

    Locator group(String name) {
        return page.locator("#ribbon [role=group][aria-label='" + name + "']");
    }

    @Test
    protected void l3_theWorkspaceIsAccesss_titleBarRibbonNavigationPaneQueryWindowAndStatusBar() {
        page.setViewportSize(1440, 900);
        emptyDesign();
        Locator titleBar = page.locator("header.title-bar");
        assertThat(titleBar.locator("#saveQuery")).isVisible();
        assertThat(titleBar).containsText("Query Studio");
        assertThat(titleBar).containsText("Northstar sample");

        assertThat(page.getByRole(AriaRole.TAB, new com.microsoft.playwright.Page.GetByRoleOptions().setName("Query Design")))
                .hasAttribute("aria-selected", "true");
        assertThat(page.locator("#designRibbon .group-name")).hasText(new String[] {"Results", "Query Type", "Query Setup", "Show/Hide"});
        assertThat(group("Results").getByRole(AriaRole.BUTTON)).hasText(new String[] {"View", "", "Run"}); // View is split, its arrow below
        assertThat(group("Query Type").getByRole(AriaRole.BUTTON)).hasText(new String[] {"Select", "Crosstab"});
        assertThat(group("Query Type").getByRole(AriaRole.BUTTON).first()).hasAttribute("aria-pressed", "true");
        assertThat(group("Query Setup").getByRole(AriaRole.BUTTON)).hasText(new String[] {
                "Add Tables", "Join", "Insert Rows", "Delete Rows", "Builder", "Insert Columns", "Delete Columns", "Arrange", "Import SQL"});
        assertThat(group("Query Setup").getByLabel("Return")).isVisible();
        assertThat(group("Show/Hide").getByRole(AriaRole.BUTTON)).hasText(new String[] {"Totals", "Parameters", "Property Sheet", "Table Names"});
        assertThat(page.locator("#ribbon").getByText("Unique Values")).hasCount(0); // a property in Access, not a ribbon command
        page.locator("#toggleCrosstab").click(); // the query type in use is pressed, as on Access's ribbon
        assertThat(page.locator("#toggleCrosstab")).hasAttribute("aria-pressed", "true");
        assertThat(page.locator("#selectType")).hasAttribute("aria-pressed", "false");
        page.locator("#selectType").click();
        assertThat(page.locator("#selectType")).hasAttribute("aria-pressed", "true");
        assertThat(page.locator("#toggleCrosstab")).hasAttribute("aria-pressed", "false");
        page.locator("#selectType").click(); // already a select query: nothing changes
        assertThat(page.locator("#selectType")).hasAttribute("aria-pressed", "true");

        Locator pane = page.locator("aside[aria-label='Navigation Pane']");
        assertThat(pane.locator("#tableSearch")).isVisible();
        assertThat(pane.locator(".pane-group-head")).hasText(new String[] {"Tables", "Queries"});

        assertThat(page.locator("#queryWindow .document-tab #queryName")).hasText("Untitled query");
        assertThat(page.locator(".breadcrumb, .topbar .badge, .section-label")).hasCount(0);

        BoundingBox status = page.locator("footer.statusbar").boundingBox();
        org.assertj.core.api.Assertions.assertThat(status.y + status.height).isCloseTo(900, within(1.0));
        assertThat(page.locator("footer.statusbar #dialectLabel")).hasText(dialect());
        org.assertj.core.api.Assertions.assertThat((Boolean) page.evaluate("document.documentElement.scrollHeight <= innerHeight"))
                .as("the page itself does not scroll").isTrue();
    }

    Locator viewButton(String view) {
        return page.locator("footer.statusbar [aria-label='" + view + "']");
    }

    @Test
    protected void l4_designSqlAndDatasheetViewsReplaceOneAnotherInTheQueryWindow() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        Locator design = page.locator("#designView"), sqlView = page.locator("#sqlView"), datasheet = page.locator("#resultsView");
        assertThat(design).isVisible();
        assertThat(sqlView).isHidden();
        assertThat(datasheet).isHidden();
        assertThat(viewButton("Design View")).hasAttribute("aria-pressed", "true");
        page.locator("#viewMenu").click();
        assertThat(page.locator("#contextMenu").getByRole(AriaRole.MENUITEM)).hasText(new String[] {"Design View", "SQL View", "Datasheet View"});
        page.locator("#contextMenu").getByRole(AriaRole.MENUITEM, new Locator.GetByRoleOptions().setName("SQL View")).click();
        assertThat(sqlView).isVisible();
        assertThat(design).isHidden();
        assertThat(sql()).containsText("\"name\"");
        assertThat(viewButton("SQL View")).hasAttribute("aria-pressed", "true");
        assertThat(viewButton("Design View")).hasAttribute("aria-pressed", "false");
        viewButton("Datasheet View").click();
        assertThat(datasheet.locator(".result-table")).isVisible();
        assertThat(sqlView).isHidden();
        viewButton("Design View").click();
        assertThat(design).isVisible();
        assertThat(datasheet).isHidden();
        page.locator("#runQuery").click(); // Run shows Datasheet view, as in Access
        assertThat(datasheet.locator(".result-table")).isVisible();
        assertThat(design).isHidden();
        page.locator("#viewMenu").click();
        page.locator("#contextMenu").getByRole(AriaRole.MENUITEM, new Locator.GetByRoleOptions().setName("Design View")).click();
        assertThat(design).isVisible();
    }

    @Test
    protected void l4_runShowsDatasheetViewAsItStarts_andARunThatEndsAfterGoingBackToDesignViewLeavesTheUserThere() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        hold("/runs");
        page.locator("#runQuery").click();
        waitUntilHeld();
        assertThat(page.locator("#datasheetView")).isVisible();
        viewButton("Design View").click();
        release();
        assertThat(page.locator("#queryStatus")).containsText("rows");
        assertThat(page.locator("#designView")).isVisible();
        assertThat(page.locator("#datasheetView")).isHidden();
        viewButton("Datasheet View").click();
        assertThat(page.locator("#resultsView .result-table")).isVisible();
    }

    @Test
    protected void l4_designViewIsTheTwoPanesFillingTheWindow_withNoHeadingsOrCaptions() {
        page.setViewportSize(1440, 900);
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        assertThat(page.locator("#designView .splitter")).hasCount(1);
        assertThat(page.locator(".field-panel-top, .canvas-footer, .panel-footnote, .canvas-hint, #outputPanel, #fieldCount")).hasCount(0);
        BoundingBox grid = page.locator("#gridSection").boundingBox(), status = page.locator("footer.statusbar").boundingBox();
        org.assertj.core.api.Assertions.assertThat(grid.y + grid.height).as("the lower pane reaches the status bar").isCloseTo(status.y, within(24.0));
    }

    @Test
    protected void l5_theGridIsAccesss_labelsWithColons_aBlankSelectorBar_blankCells_andEmptyColumnsToItsEdge() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        assertThat(page.locator(".grid-label")).hasText(new String[] {"", "Field:", "Table:", "Sort:", "Show:", "Criteria:", "or:", "", "", "", "", "", "", ""});
        assertThat(page.locator(".grid-label").nth(1)).hasCSS("text-align", "right");
        // Above each column, a thin bar with nothing on it: clicking it selects the column.
        assertThat(cell(0, "head")).hasText("");
        assertThat(cell(0, "head").locator("button")).hasCount(0); // no ‹, › or ×
        org.assertj.core.api.Assertions.assertThat(cell(0, "head").boundingBox().height).isLessThanOrEqualTo(14);
        cell(0, "head").click();
        assertThat(column(0)).hasClass(java.util.regex.Pattern.compile("\\bselected\\b"));
        // Cells are blank until filled: no hints, and Sort is blank rather than "Not sorted".
        assertThat(page.locator("#designGrid [placeholder]")).hasCount(0);
        assertThat(cell(0, "sort").locator("select option:checked")).hasText("");
        assertThat(page.locator("[data-row='alias'], #addFieldButton")).hasCount(0);
        // The Show box sits in the middle of its cell.
        BoundingBox box = cell(0, "show").locator("input").boundingBox(), show = cell(0, "show").boundingBox();
        org.assertj.core.api.Assertions.assertThat(box.x + box.width / 2).isCloseTo(show.x + show.width / 2, within(2.0));
        // Empty columns go on to the grid's right edge.
        BoundingBox filler = page.locator("#designGrid .grid-filler").boundingBox(), pane = page.locator("#gridScroll").boundingBox();
        org.assertj.core.api.Assertions.assertThat(filler.x + filler.width).isGreaterThanOrEqualTo(pane.x + pane.width - 20);
        // An output name is typed before the expression, Name: expression, and stays there.
        Locator blank = page.locator(".grid-column.blank input");
        blank.fill("Shout: UPPER(\"name\")");
        blank.press("Enter");
        assertThat(cell(1, "field").locator("input")).hasValue("Shout: UPPER(\"name\")");
        assertThat(sql()).containsText("AS \"Shout\"");
    }

    @Test
    protected void l6_aFieldListIsAccesss_andAJoinLineHasNoLabel_butOneAndManyAtAForeignKeysEnds() {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        Locator list = card("Customers");
        // A title bar with the name, centred; then *, and the field names, a key beside the primary key.
        assertThat(list.locator(".table-head")).hasText("Customers");
        assertThat(list.locator(".table-head")).hasCSS("justify-content", "center");
        assertThat(list.locator(".table-field").first()).hasText("*");
        assertThat(field("Customers", "customer_id").locator(".field-key .icon")).isVisible();
        assertThat(field("Customers", "name")).hasText("name");
        // No close button, type badge or icon; and no dot on a field in the grid.
        assertThat(list.locator("button, .datatype, .table-head svg")).hasCount(0);
        addField("Customers", "name");
        assertThat(list.locator(".selected-dot")).hasCount(0);
        // The foreign key's line: no label, but 1 at the key's end and ∞ at the other.
        Locator line = page.locator("#connections .join").first();
        assertThat(line.locator(".join-end")).hasText(new String[] {"1", "∞"});
        BoundingBox one = line.locator(".join-end").first().boundingBox(), many = line.locator(".join-end").last().boundingBox();
        BoundingBox customers = list.boundingBox(), orders = card("Orders").boundingBox();
        org.assertj.core.api.Assertions.assertThat(Math.abs(one.x - (customers.x + customers.width)))
                .as("1 beside Customers").isLessThan(Math.abs(one.x - orders.x));
        org.assertj.core.api.Assertions.assertThat(Math.abs(many.x - orders.x))
                .as("∞ beside Orders").isLessThan(Math.abs(many.x - (customers.x + customers.width)));
        assertThat(line.locator(".join-label text")).hasCount(0);
        // A join no foreign key backs has neither, as in Access.
        field("Customers", "city").dragTo(field("Orders", "status"));
        assertThat(page.locator("#connections .join")).hasCount(2);
        assertThat(page.locator("#connections .join").last().locator(".join-end")).hasCount(0);
    }

    /** Whether a pane sits beside the query window, at the window's right edge, rather than over it. */
    void docked(Locator pane, double before) {
        BoundingBox p = pane.boundingBox(), w = page.locator("#queryWindow").boundingBox(), ribbon = page.locator("#ribbon").boundingBox();
        org.assertj.core.api.Assertions.assertThat(p.x).as("beside the query window").isGreaterThanOrEqualTo(w.x + w.width - 1);
        org.assertj.core.api.Assertions.assertThat(p.x + p.width).as("at the right edge").isCloseTo(1440, within(1.0));
        org.assertj.core.api.Assertions.assertThat(p.y).as("below the ribbon").isGreaterThanOrEqualTo(ribbon.y + ribbon.height - 1);
        org.assertj.core.api.Assertions.assertThat(w.width).as("the window narrows").isLessThan(before - 150);
    }

    @Test
    protected void l7_addTablesIsAPaneDockedAtTheRight_thatStaysOpenWhileTheDesignIsWorkedOn() {
        page.setViewportSize(1440, 900);
        emptyDesign();
        addTable("Customers");
        double full = page.locator("#queryWindow").boundingBox().width;
        page.locator("#addTable").click();
        Locator pane = page.locator("#addTables");
        assertThat(pane).isVisible();
        docked(pane, full);
        assertThat(pane.locator("[role=tab]")).hasText(new String[] {"Tables", "Links", "Queries", "All"});
        assertThat(page.locator("#addPicked")).hasText("Add Selected Tables");
        // Not a dialog: the design goes on being worked on, and the pane stays.
        addField("Customers", "name");
        assertThat(cell(0, "field").locator("input")).hasValue("name");
        assertThat(pane).isVisible();
        // A table is dragged from the pane into the upper pane, as in Access.
        pane.locator(".pick", new Locator.LocatorOptions().setHasText("Products")).dragTo(page.locator("#canvasViewport"),
                new Locator.DragToOptions().setTargetPosition(600, 60));
        assertThat(card("Products")).isVisible();
        // Esc in the pane closes it, and the window has its width back.
        page.locator("#pickSearch").focus();
        page.keyboard().press("Escape");
        assertThat(pane).isHidden();
        org.assertj.core.api.Assertions.assertThat(page.locator("#queryWindow").boundingBox().width).isCloseTo(full, within(1.0));
    }

    @Test
    protected void l7_thePropertySheetIsDocked_saysWhatIsSelected_listsPropertiesInTwoColumns_andExplainsThemInTheStatusBar() {
        page.setViewportSize(1440, 900);
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        double full = page.locator("#queryWindow").boundingBox().width;
        page.locator("#propertiesButton").click();
        Locator sheet = page.locator("#propertySheet");
        assertThat(sheet).isVisible();
        docked(sheet, full);
        assertThat(sheet.locator("h2")).hasText("Property Sheet");
        assertThat(page.locator("#selectionType")).hasText("Selection type: Query Properties");
        // A name and its value on one line, the name on the left.
        BoundingBox name = sheet.getByText("Top Values", new Locator.GetByTextOptions().setExact(true)).boundingBox(),
                value = page.locator("#propTopValues").boundingBox();
        org.assertj.core.api.Assertions.assertThat(name.x + name.width).isLessThanOrEqualTo(value.x);
        org.assertj.core.api.Assertions.assertThat(Math.abs((name.y + name.height / 2) - (value.y + value.height / 2))).isLessThan(6);
        // What a property does is said in the status bar while it has the focus, as Access does.
        page.locator("#propTopValues").focus();
        assertThat(page.locator("footer.statusbar")).containsText("A number of rows, a percentage such as 25%, or nothing for All.");
        // The sheet shows what is selected: a column's field properties, a field list's own.
        cell(0, "head").click();
        assertThat(page.locator("#selectionType")).hasText("Selection type: Field Properties");
        assertThat(page.locator("#propCaption")).isVisible();
        assertThat(page.locator("#propTopValues")).isHidden();
        card("Customers").locator(".table-head").click();
        assertThat(page.locator("#selectionType")).hasText("Selection type: Field List Properties");
        assertThat(page.locator("#propSourceAlias")).isVisible();
        assertThat(page.locator("#propCaption")).isHidden();
        page.locator("#canvasViewport").click(new Locator.ClickOptions().setPosition(700, 200));
        assertThat(page.locator("#selectionType")).hasText("Selection type: Query Properties");
    }

    @Test
    protected void l8_theNavigationPanesGroupsFoldUp_itShutsToANarrowBar_andItsRowsAreAnIconAndANameAlone() {
        page.setViewportSize(1440, 900);
        emptyDesign();
        Locator tables = page.locator(".pane-group-head").first(), catalog = page.locator("#catalog");
        assertThat(tables).hasAttribute("aria-expanded", "true");
        tables.click();
        assertThat(tables).hasAttribute("aria-expanded", "false");
        assertThat(catalog).isHidden();
        tables.press("Enter");
        assertThat(catalog).isVisible();
        // A row is an icon and a name, as Access's are: nothing says whether the table is in the query.
        addTable("Customers");
        assertThat(page.locator("#catalog [data-table='Customers']")).hasText(java.util.regex.Pattern.compile("^(public\\.)?Customers$")); // the schema first, where there is one
        assertThat(page.locator("#catalog .plus")).hasCount(0);
        // « shuts the pane to a narrow bar named Navigation Pane, and the window widens; it stays shut next time.
        double before = page.locator("#queryWindow").boundingBox().width;
        page.locator("#shutter").click();
        Locator pane = page.locator("aside.nav-pane");
        org.assertj.core.api.Assertions.assertThat(pane.boundingBox().width).isLessThan(40);
        assertThat(pane).containsText("Navigation Pane");
        assertThat(page.locator("#tableSearch")).isHidden();
        org.assertj.core.api.Assertions.assertThat(page.locator("#queryWindow").boundingBox().width).isGreaterThan(before + 150);
        assertThat(page.locator("#shutter")).hasAttribute("aria-expanded", "false");
        reload();
        assertThat(page.locator("#catalog [data-table='Customers']")).isAttached(); // the connection has opened again
        assertThat(page.locator("#tableSearch")).isHidden();
        page.locator("#shutter").click();
        assertThat(page.locator("#tableSearch")).isVisible();
        assertThat(page.locator("#shutter")).hasAttribute("aria-expanded", "true");
    }

    @Test
    protected void l8_aSavedQueryIsDraggedFromTheNavigationPaneIntoTheUpperPane_toBeASource() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        String name = unique("Names");
        SavingCases.saveAs(page, name);
        newDesignFromFile();
        page.keyboard().press("Escape");
        Locator row = page.locator("#savedQueries .saved-query", new com.microsoft.playwright.Page.LocatorOptions().setHasText(name));
        assertThat(row.locator(".add-source")).hasCount(0);
        row.dragTo(page.locator("#canvasViewport"), new Locator.DragToOptions().setTargetPosition(400, 60));
        assertThat(card(name)).isVisible();
        assertThat(field(name, "name")).isVisible();
    }

    Locator ribbonTab(String name) {
        return page.getByRole(AriaRole.TAB, new com.microsoft.playwright.Page.GetByRoleOptions().setName(name).setExact(true));
    }

    Locator command(String panel, String name) {
        return page.locator(panel).getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName(name).setExact(true));
    }

    @Test
    protected void l9_theRibbonHasAccesssTabs_andMovesBetweenThemByClickOrArrowKeys() {
        emptyDesign();
        assertThat(page.locator("#ribbon [role=tab]")).hasText(new String[] {"Home", "Create", "External Data", "Database Tools", "Query Design"});
        assertThat(ribbonTab("Query Design")).hasAttribute("aria-selected", "true");
        ribbonTab("Home").click();
        assertThat(ribbonTab("Home")).hasAttribute("aria-selected", "true");
        assertThat(ribbonTab("Query Design")).hasAttribute("aria-selected", "false");
        assertThat(page.locator("#designRibbon")).isHidden();
        assertThat(page.locator("#homeRibbon .group-name")).hasText(new String[] {"Views", "Clipboard", "Records"});
        page.keyboard().press("ArrowRight");
        assertThat(ribbonTab("Create")).isFocused();
        assertThat(ribbonTab("Create")).hasAttribute("aria-selected", "true");
        assertThat(page.locator("#createRibbon .group-name")).hasText(new String[] {"Queries"});
        page.keyboard().press("ArrowRight");
        assertThat(page.locator("#externalRibbon .group-name")).hasText(new String[] {"Export"});
        page.keyboard().press("ArrowRight");
        assertThat(page.locator("#toolsRibbon .group-name")).hasText(new String[] {"Relationships"});
        page.keyboard().press("ArrowRight");
        page.keyboard().press("ArrowRight"); // round from the last to the first
        assertThat(ribbonTab("Home")).isFocused();
        page.keyboard().press("ArrowLeft");
        assertThat(ribbonTab("Query Design")).hasAttribute("aria-selected", "true");
        assertThat(page.locator("#designRibbon")).isVisible();
        ribbonTab("Create").focus();
        page.keyboard().press("Enter"); // a tab is a button: Enter chooses it, and other keys leave the arrows' work alone
        assertThat(ribbonTab("Create")).hasAttribute("aria-selected", "true");
    }

    @Test
    protected void l9_homesClipboardWorksOnTheTextBoxLastUsed_andItsRecordsRefreshAndSave() {
        emptyDesign();
        reload(); // no text box used yet: the Clipboard says what to do
        ribbonTab("Home").click();
        command("#homeRibbon", "Copy").click();
        assertThat(toast()).hasText("Click in a text box first, then choose the command.");
        ribbonTab("Query Design").click();
        addTable("Customers");
        addField("Customers", "city");
        Locator first = cell(0, "c0").locator("input"), second = cell(0, "c1").locator("input");
        first.fill("'Paris'");
        first.selectText();
        ribbonTab("Home").click();
        command("#homeRibbon", "Copy").click();
        org.assertj.core.api.Assertions.assertThat((String) page.evaluate("navigator.clipboard.readText()")).isEqualTo("'Paris'");
        second.click();
        command("#homeRibbon", "Paste").click();
        assertThat(second).hasValue("'Paris'");
        assertThat(sql()).containsText("OR");
        first.selectText();
        command("#homeRibbon", "Cut").click();
        assertThat(first).hasValue("");
        page.waitForRequest("**/catalog", () -> command("#homeRibbon", "Refresh All").click());
        command("#homeRibbon", "Save").click();
        assertThat(page.locator("#dialogTitle")).hasText("Save As");
        page.keyboard().press("Escape");
        command("#homeRibbon", "View").click();
        assertThat(page.locator("#datasheetView")).isVisible();
    }

    @Test
    protected void l9_createsQueryDesign_externalDatasSqlFile_andDatabaseToolsRelationships() throws Exception {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        addField("Customers", "name");
        ribbonTab("Database Tools").click();
        command("#toolsRibbon", "Relationships").click();
        assertThat(page.locator("#dialogTitle")).hasText("Relationships");
        assertThat(page.locator("#dialog .relationship")).hasText(new String[] {"Customers.customer_id → Orders.customer_id, one to many"});
        page.keyboard().press("Escape");
        ribbonTab("External Data").click();
        com.microsoft.playwright.Download download = page.waitForDownload(() -> command("#externalRibbon", "SQL File").click());
        org.assertj.core.api.Assertions.assertThat(java.nio.file.Files.readString(download.path())).contains("\"name\"");
        ribbonTab("Create").click();
        command("#createRibbon", "Query Design").click();
        assertThat(page.locator("#queryTabs [role=tab]")).hasCount(2);
        assertThat(page.locator("#queryTabs [role=tab]").first()).hasAccessibleName("Untitled query, unsaved");
        assertThat(page.locator("#dialog")).isHidden();
        assertThat(page.locator("#addTables")).isVisible();
        assertThat(page.locator(".table-card")).hasCount(0);
        assertThat(ribbonTab("Query Design")).hasAttribute("aria-selected", "true"); // a query is open again
        ribbonTab("Database Tools").click();
        command("#toolsRibbon", "Relationships").click();
        assertThat(page.locator("#dialog")).containsText("No foreign keys join this query's tables.");
    }

    @Test
    protected void l10_fileOpensBackstageViewOverTheWorkspace_onInfo_andBackOrEscReturns() {
        page.setViewportSize(1440, 900);
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        String name = unique("Backstage");
        SavingCases.saveAs(page, name);
        page.locator("#fileTab").click();
        Locator backstage = page.locator("#backstage");
        assertThat(backstage).isVisible();
        BoundingBox b = backstage.boundingBox();
        org.assertj.core.api.Assertions.assertThat(b.width).isCloseTo(1440, within(1.0));
        org.assertj.core.api.Assertions.assertThat(b.height).isCloseTo(900, within(1.0));
        assertThat(backstage.locator(".backstage-nav button:visible")).hasText(new String[] {"", "Query info", "New project", "Open", "Save project", "New query", "Save query", "Close database", "Options"});
        assertThat(page.locator("#backstageBack")).hasAccessibleName("Back");
        // It opens on Info: the query's name, its connection, and its versions.
        assertThat(page.locator("#infoPage")).isVisible();
        assertThat(page.locator("#infoPage h2")).hasText(name);
        assertThat(page.locator("#infoPage")).containsText("Northstar sample");
        page.locator("#historyButton").click();
        assertThat(page.locator("#dialogTitle")).hasText("History");
        page.keyboard().press("Escape");
        assertThat(backstage).isVisible();
        page.keyboard().press("Escape"); // Esc leaves Backstage, and the focus is on File again
        assertThat(backstage).isHidden();
        assertThat(page.locator("#fileTab")).isFocused();
        // Back returns too; Save saves and returns.
        page.locator("#fileTab").click();
        page.locator("#backstageBack").click();
        assertThat(backstage).isHidden();
        page.locator("#fileTab").click();
        page.locator("#backstageSave").click();
        assertThat(backstage).isHidden();
        assertThat(toast()).containsText("Saved version 2");
        // Open lists the saved queries; choosing one opens it and leaves Backstage.
        newDesignFromFile();
        page.keyboard().press("Escape");
        page.locator("#fileTab").click();
        page.locator("#openItem").click();
        assertThat(page.locator("#openPage")).isVisible();
        assertThat(page.locator("#infoPage")).isHidden();
        page.locator("#openPage .open-query", new com.microsoft.playwright.Page.LocatorOptions().setHasText(name)).click();
        assertThat(backstage).isHidden();
        assertThat(page.locator("#queryName")).hasText(name);
        // The quick guide is the title bar's ?, where Access has its help.
        page.locator("header.title-bar #helpButton").click();
        assertThat(page.locator("#dialogTitle")).hasText("Make a query");
    }

    Locator fileAction(String text) {
        return page.locator(".backstage-nav").getByRole(AriaRole.BUTTON,
                new Locator.GetByRoleOptions().setName(text).setExact(true));
    }

    @Test
    protected void l10_emptyQueriesExplainWhatToDoAndLetYouStartDesigning() {
        emptyDesign();
        page.locator("#fileTab").click();
        assertThat(fileAction("Save query")).isEnabled();
        assertThat(page.locator("#infoPage")).containsText("Add a field or enter SQL");
        assertThat(page.locator("#historyButton")).isHidden();
        fileAction("Open").click();
        assertThat(page.locator("#openPage")).isVisible();
        page.locator("#openPage [data-new-connection]").click();
        assertThat(page.locator("#connectionType")).isFocused();
        org.assertj.core.api.Assertions.assertThat(page.locator("#connectionType").evaluate(
                "e => getComputedStyle(e).appearance !== 'none' || getComputedStyle(e).backgroundImage !== 'none'")).isEqualTo(true);
        page.locator("#cancelConnection").click();
        assertThat(page.locator("#openPage [data-new-connection]")).isFocused();
        fileAction("Query info").click();
        fileAction("New query").click();
        assertThat(page.locator("#dialogTitle")).hasText("New query");
        page.locator("#startDesign").click();
        assertThat(page.locator("#pickSearch")).isFocused();
        fromFile("backstageSave");
        assertThat(page.locator("#dialogTitle")).hasText("Save query");
        page.locator("#addTablesToSave").click();
        assertThat(page.locator("#pickSearch")).isFocused();
        page.keyboard().press("Escape");
        addTable("Customers");
        fromFile("backstageSave");
        assertThat(page.locator("#dialogBody")).containsText("Double-click a field");
        page.locator("#chooseFields").click();
        assertThat(card("Customers")).isVisible();
        fromFile("changeConnection");
        assertThat(page.locator("#saveContinue")).isDisabled();
        assertThat(page.locator("#dialogBody")).containsText("Add a field");
        page.locator("#dialogFoot [data-close]").click();
        assertThat(card("Customers")).isVisible();
    }

    @Test
    protected void l10_theFileCommandsActOnTheNamedQueryAndDatabase() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "city");
        String name = unique("File commands");
        page.locator("#fileTab").click();
        assertThat(page.locator("#infoPage")).containsText("Unsaved changes");
        fileAction("Save query").press("Enter");
        page.locator("#saveName").fill(name);
        page.locator("#confirmSave").click();
        assertThat(page.locator("#queryName")).hasText(name);
        page.locator("#fileTab").click();
        assertThat(page.locator("#infoPage")).containsText("Version 1");
        assertThat(page.locator("#historyButton")).isEnabled();
        fileAction("New query").click();
        page.locator("#startDesign").click();
        assertThat(page.locator("#queryName")).hasText("Untitled query");
        assertThat(page.locator("#cards .table-card")).hasCount(0);
        fromFile("openItem");
        page.locator("#openList .open-query").filter(new Locator.FilterOptions().setHasText(name)).click();
        assertThat(page.locator("#queryName")).hasText(name);
        assertThat(card("Customers")).isVisible();
        page.locator("#fileTab").click();
        fileAction("Options").click();
        assertThat(page.locator("#optAutoJoin")).isVisible();
        page.keyboard().press("Escape");
        assertThat(page.locator("#fileTab")).isFocused();
        page.locator("#fileTab").click();
        fileAction("Close database").click();
        assertThat(page.locator("#startCard")).isVisible();
        assertThat(page.locator("#startCard [data-new-connection]")).isFocused();
    }

    @Test
    protected void l10_fileSaveFollowsAllFieldsAndSqlEdits() {
        emptyDesign();
        fromFile("optionsButton");
        page.locator("#optOutputAll").check();
        page.locator("#saveOptions").click();
        newDesignFromFile();
        page.keyboard().press("Escape");
        page.locator("#fileTab").click();
        fileAction("Save query").click();
        assertThat(page.locator("#addTablesToSave")).isVisible();
        page.keyboard().press("Escape");
        addTable("Customers");
        fromFile("backstageSave");
        assertThat(page.locator("#saveName")).isVisible();
        page.keyboard().press("Escape");
        editSql();
        page.locator("#sqlEditor").fill("SELECT * FROM");
        page.locator("#fileTab").click();
        assertThat(page.locator("#infoPage")).containsText("Finish your SQL edits");
        fileAction("Save query").click();
        page.locator("#fixSql").click();
        assertThat(page.locator("#sqlEditor")).isFocused();
        assertThat(page.locator("#sqlEditor")).hasValue("SELECT * FROM");
        hold("sql:parse");
        page.locator("#sqlEditor").fill("SELECT 1");
        page.locator("#fileTab").click();
        waitUntilHeld();
        fileAction("Save query").click();
        release();
        assertThat(page.locator("#saveName")).isVisible();
    }

    @Test
    protected void l10_newAndSaveFromTheInitialScreenSurviveReloadAndReturnTheSavedResult() {
        openNorthstar(); // Leave Add Tables open, exactly as the user first sees the designer.
        String name = unique("File persistence");
        page.locator("#fileTab").click();
        fileAction("New query").click();
        assertThat(page.locator("#dialogTitle")).hasText("New query");
        assertThat(page.locator("#dialogBody")).containsText(page.locator("#databaseName").textContent());
        page.locator("#startSql").click();
        assertThat(page.locator("#sqlEditor")).isFocused();
        page.locator("#sqlEditor").fill("SELECT 42 AS answer");
        page.locator("#fileTab").click();
        fileAction("Save query").click();
        assertThat(page.locator("#saveName")).isFocused();
        page.locator("#saveName").fill("   ");
        page.locator("#confirmSave").click();
        assertThat(page.locator("#dialogBody")).containsText("Enter a query name");
        page.locator("#saveName").fill(name);
        page.locator("#confirmSave").click();
        assertThat(toast()).hasText("Saved " + name + ".");
        page.locator("#sqlEditor").fill("SELECT 73 AS answer");
        page.locator("#fileTab").click();
        fileAction("Save query").click();
        assertThat(toast()).hasText("Saved version 2.");
        reload();
        page.locator("#fileTab").click();
        fileAction("Open").click();
        page.locator("#openList .open-query").filter(new Locator.FilterOptions().setHasText(name)).click();
        assertThat(page.locator("#queryName")).hasText(name);
        assertThat(page.locator("#sqlEditor")).hasValue(java.util.regex.Pattern.compile("SELECT.*73", java.util.regex.Pattern.DOTALL));
        page.locator("#runQuery").click();
        assertThat(page.locator("#resultsView td").last()).hasText("73");
        fromFile("historyButton");
        assertThat(page.locator("#dialogBody .version")).hasCount(2);
    }

    @Test
    protected void l10_saveOnAnEmptyQueryOffersASqlEditorAndNewCanBeCancelled() {
        openNorthstar();
        fromFile("backstageSave");
        assertThat(page.locator("#dialogTitle")).hasText("Save query");
        page.locator("#writeSqlToSave").click();
        assertThat(page.locator("#sqlEditor")).isFocused();
        page.locator("#sqlEditor").fill("SELECT 17");
        page.locator("#fileTab").click();
        fileAction("New query").click();
        assertThat(page.locator("#dialogTitle")).hasText("New query");
        page.locator("#dialogFoot [data-close]").click();
        assertThat(page.locator("#queryName")).hasText("Untitled query");
        assertThat(sql()).containsText("17");
    }

    @Test
    protected void l10_idleDemoCannotCoverFileCommandsOrTheStartScreen() {
        emptyDesign();
        page.setViewportSize(800, 600);
        page.locator("#demoButton").click();
        assertThat(page.locator(".demo-panel")).isVisible();
        page.locator("#fileTab").click();
        assertThat(page.locator(".demo-panel")).isHidden();
        page.locator("#optionsButton").click();
        assertThat(page.locator("#dialogTitle")).hasText("Options");
        page.keyboard().press("Escape");
        page.locator("#demoButton").click();
        page.locator("#databaseName").click();
        assertThat(page.locator(".demo-panel")).isHidden();
        page.locator("#changeConnection").click();
        assertThat(page.locator("#startCard")).isVisible();
    }

    @Test
    protected void l11_theViewButtonIsSplit_aClickSwitchesBetweenDesignAndDatasheet_andItsArrowListsTheViews() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        page.locator("#viewButton").click(); // from Design view, to Datasheet view
        assertThat(page.locator("#resultsView .result-table")).isVisible();
        page.locator("#viewButton").click(); // and back
        assertThat(page.locator("#designView")).isVisible();
        viewButton("SQL View").click();
        page.locator("#viewButton").click(); // from SQL view, to Design view
        assertThat(page.locator("#designView")).isVisible();
        assertThat(page.locator("#viewMenu")).hasAccessibleName("Views");
        page.locator("#viewMenu").click();
        page.locator("#contextMenu").getByRole(AriaRole.MENUITEM, new Locator.GetByRoleOptions().setName("SQL View")).click();
        assertThat(page.locator("#sqlView")).isVisible();
        // Home's View is the same split button.
        ribbonTab("Home").click();
        page.locator("#homeRibbon button[aria-label='Views']").click();
        assertThat(page.locator("#contextMenu").getByRole(AriaRole.MENUITEM)).hasText(new String[] {"Design View", "SQL View", "Datasheet View"});
        page.keyboard().press("Escape");
        assertThat(page.locator("#homeRibbon button[aria-label='Views']")).isFocused();
    }

    @Test
    protected void l12_thePropertySheetHasAccesssTabs_GeneralAndForAFieldLookup_andAddTablesHasALinksTab() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        page.locator("#propertiesButton").click();
        Locator tabs = page.locator("#propertySheet [role=tab]:visible");
        assertThat(tabs).hasText(new String[] {"General"});
        assertThat(tabs.first()).hasAttribute("aria-selected", "true");
        cell(0, "head").click();
        assertThat(tabs).hasText(new String[] {"General", "Lookup"});
        tabs.nth(1).click();
        assertThat(tabs.nth(1)).hasAttribute("aria-selected", "true");
        assertThat(page.locator("#propDisplayControl")).hasValue("Text Box");
        assertThat(page.locator("#propDisplayControl")).isDisabled(); // the preview is read-only
        assertThat(page.locator("#propCaption")).isHidden();
        tabs.first().click();
        assertThat(page.locator("#propCaption")).isVisible();
        tabs.nth(1).click();
        card("Customers").locator(".table-head").click(); // a field list has General only, and shows it
        assertThat(tabs).hasText(new String[] {"General"});
        assertThat(page.locator("#propSourceAlias")).isVisible();
        page.locator("#addTable").click();
        Locator pickTabs = page.locator("#addTables [role=tab]");
        assertThat(pickTabs).hasText(new String[] {"Tables", "Links", "Queries", "All"});
        pickTabs.nth(1).click();
        assertThat(page.locator("#pickList")).hasText("This connection has no linked tables: Query Studio reads one database.");
    }

    @Test
    protected void l13_theGridShowsEmptyRowsBelowOr_unlabelled_andCriteriaTypedIntoAnyOfThemAreAnotherAlternative() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "city");
        assertThat(page.locator(".grid-label")).hasText(new String[] {"", "Field:", "Table:", "Sort:", "Show:", "Criteria:", "or:", "", "", "", "", "", "", ""});
        Locator sixth = cell(0, "c5").locator("input");
        sixth.fill("'Paris'");
        sixth.press("Tab");
        assertThat(sql()).containsText("'Paris'");
        cell(0, "c0").locator("input").fill("'Seattle'");
        assertThat(sql()).containsText(java.util.regex.Pattern.compile("'Seattle'.*OR.*'Paris'|'Paris'.*OR.*'Seattle'", java.util.regex.Pattern.DOTALL));
        assertThat(cell(0, "c2").locator("input")).hasValue(""); // the rows in between stay empty
        assertThat(page.locator(".grid-label")).hasCount(14); // and the grid has no more rows than it showed
    }

    @Test
    protected void l14_aClickSelectsATableInTheNavigationPane_andADoubleClickOrEnterOpensItReadOnlyInItsOwnTab() {
        emptyDesign();
        Locator customers = page.locator("#catalog [data-table='Customers']"), orders = page.locator("#catalog [data-table='Orders']");
        customers.click();
        assertThat(customers).hasClass(java.util.regex.Pattern.compile("\\bselected\\b"));
        assertThat(page.locator(".table-card")).hasCount(0); // a click adds nothing, as in Access
        customers.dblclick();
        Locator tabs = page.locator(".document-tab.table-doc");
        assertThat(tabs).hasCount(1);
        assertThat(tabs.first().locator(".doc-name")).hasText("Customers");
        assertThat(page.locator("#tableView .result-table")).isVisible();
        assertThat(page.locator("#tableView thead th").nth(1)).hasText("customer_id");
        assertThat(page.locator("#designView")).isHidden();
        // The query's tab shows the query again; the table's shows the table.
        page.locator("#queryTab").click();
        assertThat(page.locator("#designView")).isVisible();
        assertThat(page.locator("#tableView")).isHidden();
        tabs.first().locator(".doc-name").click();
        assertThat(page.locator("#tableView .result-table")).isVisible();
        // Enter opens a table too; one already open is shown, not opened twice.
        customers.press("Enter");
        assertThat(tabs).hasCount(1);
        orders.press("Enter");
        assertThat(tabs).hasCount(2);
        assertThat(page.locator("#tableView thead th").nth(1)).hasText("order_id");
        // Its × closes it; closing the table shown shows the query.
        tabs.nth(1).getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Close Orders")).click();
        assertThat(tabs).hasCount(1);
        assertThat(page.locator("#designView")).isVisible();
        tabs.first().getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Close Customers")).click();
        assertThat(tabs).hasCount(0);
        // A table that cannot be read says why.
        answer("**/runs", 500, "{\"message\":\"The table cannot be read.\"}");
        page.locator("#catalog [data-table='Products']").dblclick();
        assertThat(toast()).hasText("The table cannot be read.");
        assertThat(tabs).hasCount(0);
        // A table joins the query when it is dragged onto the upper pane.
        customers.dragTo(page.locator("#canvasViewport"), new Locator.DragToOptions().setTargetPosition(300, 60));
        assertThat(card("Customers")).isVisible();
    }

    @Test
    protected void l1_arrowUpShrinksAPanel_andOtherKeysOrTheRightButtonLeaveIt() {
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
