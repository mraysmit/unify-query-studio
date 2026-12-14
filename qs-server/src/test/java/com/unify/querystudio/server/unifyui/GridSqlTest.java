package com.unify.querystudio.server.unifyui;

import com.microsoft.playwright.Locator;
import com.unify.querystudio.design.Crosstab;
import com.unify.querystudio.catalog.CatalogReader;
import com.unify.querystudio.compiler.QueryCompiler;
import com.unify.querystudio.design.DesignCompiler;
import com.unify.querystudio.dialects.DialectSupport;
import com.unify.querystudio.design.DesignView;
import com.unify.querystudio.design.GridColumn;
import com.unify.querystudio.design.JoinLine;
import com.unify.querystudio.design.Source;
import com.unify.querystudio.design.Total;
import com.unify.querystudio.server.NorthstarConnection;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.apache.calcite.rel.RelFieldCollation.Direction;
import org.apache.calcite.sql.JoinType;
import org.apache.calcite.sql.fun.SqlStdOperatorTable;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/**
 * The grid's settings, entered as a user enters them, give the SQL the designer writes for that design: a sample of
 * combinations, each setting's values among them, so the page's own wiring of every setting is covered. Whether that
 * SQL returns what the grid means is DesignMeaningProperties' work, over every combination.
 */
@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class GridSqlTest extends BrowserTest {

    static final Source CUSTOMERS = new Source("Customers", List.of("Customers"));
    static final Source ORDERS = new Source("Orders", List.of("Orders"));
    static final JoinLine CUSTOMER_ORDERS = new JoinLine("Customers", "customer_id", "Orders", "customer_id", JoinType.INNER);

    static QueryCompiler compiler;

    /** Query Studio's compiler for the Northstar connection's database, as the server has it. */
    static synchronized QueryCompiler compiler() throws java.sql.SQLException {
        if (compiler == null) {
            DialectSupport sqlite = DialectSupport.forId("sqlite");
            String url = org.eclipse.microprofile.config.ConfigProvider.getConfig()
                    .getValue("qs.connections.northstar.jdbc-url", String.class);
            try (java.sql.Connection c = java.sql.DriverManager.getConnection(url)) {
                compiler = new QueryCompiler(CatalogReader.read(c, sqlite), sqlite);
            }
        }
        return compiler;
    }

    /** The SQL view shows the SQL the designer writes for the design, for the connection's database, spaces aside. */
    void showsTheSqlOf(DesignView design) throws java.sql.SQLException {
        String expected = DesignCompiler.compile(design, compiler()).query().sql();
        assertThat(sql()).hasText(expected.replaceAll("\\s+", " ").strip());
    }

    void enter(Locator input, String text) {
        input.fill(text);
        input.press("Tab");
    }

    void typeIntoTheEmptyColumn(String text) {
        Locator blank = page.locator(".grid-column.blank input");
        blank.fill(text);
        blank.press("Enter");
    }

    void property(String id, String value) {
        page.locator("#propertiesButton").click();
        Locator control = page.locator("#" + id);
        if ("select".equals(control.evaluate("el => el.tagName.toLowerCase()"))) {
            control.selectOption(value);
        } else {
            enter(control, value);
        }
        page.locator("#closeSheet").click();
    }

    static DesignView design(List<GridColumn> columns, boolean totals) {
        return new DesignView(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), columns, totals, false, null);
    }

    @Test
    void gs1_sortsShowCriteriaOnTwoRowsANamedCalculation_uniqueValuesAndTopValues() throws Exception {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        addField("Customers", "name");
        addField("Customers", "city");
        addField("Orders", "total");
        typeIntoTheEmptyColumn("Twice: \"Orders\".\"total\" * 2");
        cell(0, "sort").locator("select").selectOption("ASC");
        cell(1, "show").locator("input").uncheck();
        enter(cell(1, "c0").locator("input"), "'Seattle'");
        cell(2, "sort").locator("select").selectOption("DESC");
        enter(cell(2, "c1").locator("input"), "> 100");
        property("propUnique", "yes");
        page.locator("#topValues").selectOption("5");
        showsTheSqlOf(new DesignView(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), List.of(
                GridColumn.field("Customers", "name").sort(Direction.ASCENDING),
                GridColumn.field("Customers", "city").show(false).criteria("'Seattle'"),
                GridColumn.field("Orders", "total").sort(Direction.DESCENDING).criteria("", "> 100"),
                GridColumn.expression("\"Orders\".\"total\" * 2").alias("Twice")), false, true, 5));
    }

    @Test
    void gs2_totals_groupBySumWithCriteriaAHiddenWhereCountSortedDown_andTopValuesAsAPercentage() throws Exception {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        addField("Customers", "country");
        addField("Orders", "total");
        addField("Orders", "order_date");
        addField("Orders", "status");
        page.locator("#toggleTotals").click();
        cell(0, "sort").locator("select").selectOption("ASC");
        cell(1, "total").locator("select").selectOption("SUM");
        enter(cell(1, "c0").locator("input"), "> 100");
        cell(2, "show").locator("input").uncheck();
        cell(2, "total").locator("select").selectOption("WHERE");
        enter(cell(2, "c0").locator("input"), ">= DATE '2026-01-01'");
        cell(3, "total").locator("select").selectOption("COUNT");
        cell(3, "sort").locator("select").selectOption("DESC");
        property("propTopValues", "25%");
        showsTheSqlOf(design(List.of(
                GridColumn.field("Customers", "country").sort(Direction.ASCENDING),
                GridColumn.field("Orders", "total").total(Total.aggregate(SqlStdOperatorTable.SUM)).criteria("> 100"),
                GridColumn.field("Orders", "order_date").total(Total.WHERE).show(false).criteria(">= DATE '2026-01-01'"),
                GridColumn.field("Orders", "status").total(Total.aggregate(SqlStdOperatorTable.COUNT)).sort(Direction.DESCENDING)),
                true).withTopPercent(new BigDecimal("25")));
    }

    @Test
    void gs3_totals_everyOtherTotalAnExpressionTotalAHiddenGroupWithOrCriteria_andUniqueValuesWithAPercentage() throws Exception {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        addField("Customers", "city");
        for (int i = 0; i < 5; i++) {
            addField("Orders", "total");
        }
        typeIntoTheEmptyColumn("Doubled: SUM(\"Orders\".\"total\") * 2");
        page.locator("#toggleTotals").click();
        cell(0, "show").locator("input").uncheck();
        enter(cell(0, "c0").locator("input"), "'Seattle'");
        enter(cell(0, "c1").locator("input"), "'London'");
        String[] totals = {"AVG", "MIN", "MAX", "STDEV", "VAR"};
        for (int i = 0; i < totals.length; i++) {
            cell(i + 1, "total").locator("select").selectOption(totals[i]);
        }
        cell(6, "total").locator("select").selectOption("EXPRESSION");
        property("propUnique", "yes");
        property("propTopValues", "10%");
        showsTheSqlOf(design(List.of(
                GridColumn.field("Customers", "city").show(false).criteria("'Seattle'", "'London'"),
                GridColumn.field("Orders", "total").total(Total.aggregate(SqlStdOperatorTable.AVG)),
                GridColumn.field("Orders", "total").total(Total.aggregate(SqlStdOperatorTable.MIN)),
                GridColumn.field("Orders", "total").total(Total.aggregate(SqlStdOperatorTable.MAX)),
                GridColumn.field("Orders", "total").total(Total.aggregate(SqlStdOperatorTable.STDDEV_SAMP)),
                GridColumn.field("Orders", "total").total(Total.aggregate(SqlStdOperatorTable.VAR_SAMP)),
                GridColumn.expression("SUM(\"Orders\".\"total\") * 2").alias("Doubled").total(Total.EXPRESSION)), true)
                .withUniqueValues(true).withTopPercent(BigDecimal.TEN));
    }

    @Test
    void gs4_outputAllFields_withAHiddenCriteriaColumnAHiddenSort_andTopValues() throws Exception {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        addField("Orders", "status");
        addField("Orders", "order_date");
        cell(0, "show").locator("input").uncheck();
        enter(cell(0, "c0").locator("input"), "'Shipped'");
        cell(1, "show").locator("input").uncheck();
        cell(1, "sort").locator("select").selectOption("DESC");
        property("propOutputAll", "yes");
        page.locator("#topValues").selectOption("5");
        showsTheSqlOf(new DesignView(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), List.of(
                GridColumn.field("Orders", "status").show(false).criteria("'Shipped'"),
                GridColumn.field("Orders", "order_date").show(false).sort(Direction.DESCENDING)), false, false, 5, true));
    }

    @Test
    void gs5_aCrosstab_rowHeadingSorted_columnHeadingWithCriteria_valueSummed_andItsColumnHeadings() throws Exception {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        addField("Customers", "country");
        addField("Orders", "status");
        addField("Orders", "total");
        page.locator("#toggleCrosstab").click();
        cell(0, "crosstab").locator("select").selectOption("ROW_HEADING");
        cell(0, "sort").locator("select").selectOption("ASC");
        cell(1, "crosstab").locator("select").selectOption("COLUMN_HEADING");
        enter(cell(1, "c0").locator("input"), "<> 'Cancelled'");
        cell(2, "total").locator("select").selectOption("SUM");
        cell(2, "crosstab").locator("select").selectOption("VALUE");
        property("propColumnHeadings", "'Shipped', 'Completed'");
        showsTheSqlOf(design(List.of(
                GridColumn.field("Customers", "country").crosstab(Crosstab.ROW_HEADING).sort(Direction.ASCENDING),
                GridColumn.field("Orders", "status").crosstab(Crosstab.COLUMN_HEADING).criteria("<> 'Cancelled'"),
                GridColumn.field("Orders", "total").total(Total.aggregate(SqlStdOperatorTable.SUM)).crosstab(Crosstab.VALUE)), true)
                .withCrosstab(true).withColumnHeadings(List.of("'Shipped'", "'Completed'")));
    }

    @Test
    void gs6_uniqueRecords_withAnotherSourceOnlyFiltering() throws Exception {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        addField("Customers", "name");
        addField("Customers", "email");
        addField("Orders", "status");
        cell(0, "sort").locator("select").selectOption("ASC");
        cell(2, "show").locator("input").uncheck();
        enter(cell(2, "c0").locator("input"), "'Shipped'");
        property("propUniqueRecords", "yes");
        showsTheSqlOf(new DesignView(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), List.of(
                GridColumn.field("Customers", "name").sort(Direction.ASCENDING),
                GridColumn.field("Customers", "email"),
                GridColumn.field("Orders", "status").show(false).criteria("'Shipped'")), false, false, null, false, null, true));
    }

    @Test
    void gs7_anOuterJoin_withCriteriaOnItsOptionalSide_andTableNamesOffChangingNothing() throws Exception {
        emptyDesign();
        addTable("Customers");
        addTable("Orders");
        page.locator("#connections .join .join-label").first().dblclick();
        page.locator("#dialog input[name=joinType][value=LEFT]").check();
        page.locator("#applyJoin").click();
        addField("Customers", "name");
        addField("Orders", "order_id");
        cell(0, "sort").locator("select").selectOption("ASC");
        enter(cell(1, "c0").locator("input"), "IS NULL");
        page.locator("#toggleTableNames").click();
        showsTheSqlOf(new DesignView(List.of(CUSTOMERS, ORDERS),
                List.of(new JoinLine("Customers", "customer_id", "Orders", "customer_id", JoinType.LEFT)), List.of(
                GridColumn.field("Customers", "name").sort(Direction.ASCENDING),
                GridColumn.field("Orders", "order_id").criteria("IS NULL")), false, false, null));
    }
}
