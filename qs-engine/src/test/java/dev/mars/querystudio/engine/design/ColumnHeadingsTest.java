package dev.mars.querystudio.engine.design;

import org.apache.calcite.rel.RelFieldCollation.Direction;
import org.apache.calcite.sql.fun.SqlStdOperatorTable;
import org.apache.calcite.sql.type.SqlTypeName;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.List;

import static dev.mars.querystudio.engine.design.DesignToSqlTest.CUSTOMERS;
import static dev.mars.querystudio.engine.design.DesignToSqlTest.CUSTOMER_ORDERS;
import static dev.mars.querystudio.engine.design.DesignToSqlTest.ORDERS;
import static dev.mars.querystudio.engine.design.DesignToSqlTest.field;
import static dev.mars.querystudio.engine.design.DesignToSqlTest.oneLine;
import static dev.mars.querystudio.engine.design.DesignToSqlTest.run;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A crosstab's Column Headings read from the data (G35): the Column Heading's values the crosstab's rows have,
 * sorted, as literals.
 */
class ColumnHeadingsTest {

    @TempDir
    static Path dir;

    @BeforeAll
    static void setUp() throws Exception {
        DesignToSqlTest.dir = dir;
        DesignToSqlTest.setUp();
    }

    @Test
    void theHeadingsAreTheColumnHeadingsDistinctValues_underTheCrosstabsWhereCriteria_sorted() throws Exception {
        DesignView design = DesignView.of(List.of(CUSTOMERS, ORDERS), List.of(CUSTOMER_ORDERS), List.of(
                        field("Customers", "country").crosstab(Crosstab.ROW_HEADING).criteria("", "'UK'"),
                        field("Orders", "status").crosstab(Crosstab.COLUMN_HEADING).criteria("<> 'Cancelled'"),
                        field("Orders", "total").total(Total.aggregate(SqlStdOperatorTable.SUM)).crosstab(Crosstab.VALUE),
                        field("Orders", "order_date").total(Total.WHERE).criteria("", ">= DATE '2026-11-01'")))
                .withCrosstab(true);
        String sql = ColumnHeadings.query(design);
        // The heading's criteria and the Where column's are the crosstab's WHERE; the row heading's are its HAVING.
        assertThat(oneLine(sql)).isEqualTo(oneLine("""
                SELECT DISTINCT "Orders"."status"
                FROM "Customers" INNER JOIN "Orders" ON "Customers"."customer_id" = "Orders"."customer_id"
                WHERE "Orders"."status" <> 'Cancelled' AND "Orders"."status" IS NOT NULL
                OR "Orders"."order_date" >= DATE '2026-11-01' AND "Orders"."status" IS NOT NULL
                ORDER BY "Orders"."status\""""));
        // A Cancelled order from November comes in by the second row.
        assertThat(run(sql)).extracting(List::getFirst).containsExactly("Cancelled", "Completed", "Processing", "Shipped");
        assertThat(run(ColumnHeadings.query(DesignView.of(design.sources(), design.joins(),
                design.columns().subList(0, 3)).withCrosstab(true))))
                .extracting(List::getFirst).containsExactly("Completed", "Processing", "Shipped");
    }

    @Test
    void withoutCriteriaEveryValueButNullIsAHeading() throws Exception {
        DesignView design = DesignView.of(List.of(ORDERS), List.of(), List.of(
                        field("Orders", "order_id").total(Total.aggregate(SqlStdOperatorTable.COUNT)).crosstab(Crosstab.VALUE),
                        field("Orders", "status").crosstab(Crosstab.COLUMN_HEADING).sort(Direction.DESCENDING),
                        field("Orders", "customer_id").crosstab(Crosstab.ROW_HEADING)))
                .withCrosstab(true);
        assertThat(oneLine(ColumnHeadings.query(design))).isEqualTo(oneLine("""
                SELECT DISTINCT "Orders"."status" FROM "Orders" WHERE "Orders"."status" IS NOT NULL ORDER BY "Orders"."status\""""));
    }

    @Test
    void errorsInAWhereCellKeepTheOriginalColumnRowAndCharacterRange() {
        var design = DesignView.of(List.of(ORDERS), List.of(), List.of(
                field("Orders", "customer_id").crosstab(Crosstab.ROW_HEADING),
                field("Orders", "status").crosstab(Crosstab.COLUMN_HEADING),
                field("Orders", "total").total(Total.aggregate(SqlStdOperatorTable.SUM)).crosstab(Crosstab.VALUE),
                field("Orders", "order_id").total(Total.WHERE).criteria("", ">= 1 0"))).withCrosstab(true);
        assertThatThrownBy(() -> ColumnHeadings.query(design)).isInstanceOfSatisfying(DesignException.class, e -> {
            assertThat(e.column()).isEqualTo(3);
            assertThat(e.criteriaRow()).isEqualTo(1);
            assertThat(e.range()).isEqualTo(new CellRange(5, 6));
        });
    }

    @Test
    void aCrosstabWithoutAColumnHeadingHasNoHeadingsToRead() {
        DesignView design = DesignView.of(List.of(ORDERS), List.of(), List.of(
                field("Orders", "status").crosstab(Crosstab.ROW_HEADING))).withCrosstab(true);
        assertThatThrownBy(() -> ColumnHeadings.query(design)).isInstanceOf(DesignException.class)
                .hasMessage("A crosstab needs at least one Row Heading, one Column Heading and one Value.");
    }

    @Test
    void aValueIsWrittenAsTheLiteralOfItsType() {
        assertThat(ColumnHeadings.literal("It's", SqlTypeName.VARCHAR)).isEqualTo("'It''s'");
        assertThat(ColumnHeadings.literal(3L, SqlTypeName.BIGINT)).isEqualTo("3");
        assertThat(ColumnHeadings.literal(new BigDecimal("4.50"), SqlTypeName.DECIMAL)).isEqualTo("4.5");
        assertThat(ColumnHeadings.literal(100.0, SqlTypeName.DOUBLE)).isEqualTo("100");
        assertThat(ColumnHeadings.literal(-2, SqlTypeName.INTEGER)).isEqualTo("-2");
        assertThat(ColumnHeadings.literal(java.time.LocalDate.of(2026, 11, 1), SqlTypeName.DATE)).isEqualTo("DATE '2026-11-01'");
        assertThat(ColumnHeadings.literal("2026-11-01", SqlTypeName.DATE)).isEqualTo("DATE '2026-11-01'");
        assertThat(ColumnHeadings.literal(true, SqlTypeName.BOOLEAN)).isEqualTo("TRUE");
        assertThat(ColumnHeadings.literal(false, SqlTypeName.BOOLEAN)).isEqualTo("FALSE");
        assertThat(ColumnHeadings.literal(1, SqlTypeName.BOOLEAN)).isEqualTo("TRUE");
        assertThat(ColumnHeadings.literal("2026-11-01 12:30:00", SqlTypeName.TIMESTAMP))
                .isEqualTo("TIMESTAMP '2026-11-01 12:30:00'");
        assertThat(ColumnHeadings.literal(0, SqlTypeName.BOOLEAN)).isEqualTo("FALSE");
        // Each is a heading DesignToSql takes, named by the value.
        assertThat(DesignToSql.heading(ColumnHeadings.literal("It's", SqlTypeName.VARCHAR)).name()).isEqualTo("It's");
        assertThat(DesignToSql.heading(ColumnHeadings.literal(-2, SqlTypeName.INTEGER)).name()).isEqualTo("-2");
    }
}
