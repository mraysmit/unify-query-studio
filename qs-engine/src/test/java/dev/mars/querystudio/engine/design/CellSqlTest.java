package dev.mars.querystudio.engine.design;

import org.apache.calcite.sql.SqlIdentifier;
import org.apache.calcite.sql.SqlNode;
import org.apache.calcite.sql.dialect.CalciteSqlDialect;
import org.apache.calcite.sql.parser.SqlParserPos;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Grid cells hold standard SQL. A criteria cell may leave out its left operand, which is the cell's
 * column: {@code >= 100} means "this column >= 100", and a bare value means equality.
 */
class CellSqlTest {

    static final SqlIdentifier TOTAL = column("Orders", "total");
    static final SqlIdentifier STATUS = column("Orders", "status");
    static final SqlIdentifier ORDER_DATE = column("Orders", "order_date");
    static final SqlIdentifier NAME = column("Customers", "name");

    static SqlIdentifier column(String table, String field) {
        return new SqlIdentifier(List.of(table, field), SqlParserPos.ZERO);
    }

    static String sql(SqlNode node) {
        return node.toSqlString(c -> c.withDialect(CalciteSqlDialect.DEFAULT)).getSql();
    }

    static SqlIdentifier columnNamed(String key) {
        return switch (key) {
            case "total" -> TOTAL;
            case "status" -> STATUS;
            case "date" -> ORDER_DATE;
            default -> NAME;
        };
    }

    @ParameterizedTest(name = "{1}")
    @CsvSource(delimiter = '~', quoteCharacter = '`', value = {
            // implied operand
            "total  ~ >= 100                          ~ \"Orders\".\"total\" >= 100",
            "total  ~ <>5                             ~ \"Orders\".\"total\" <> 5",
            "total  ~ <= .5                           ~ \"Orders\".\"total\" <= 0.5",
            "total  ~ _minimum IS NULL                ~ \"_minimum\" IS NULL",
            "total  ~ BETWEEN 150 AND 300             ~ \"Orders\".\"total\" BETWEEN ASYMMETRIC 150 AND 300",
            "total  ~ NOT BETWEEN 150 AND 300         ~ \"Orders\".\"total\" NOT BETWEEN ASYMMETRIC 150 AND 300",
            "total  ~ between 150 and 300             ~ \"Orders\".\"total\" BETWEEN ASYMMETRIC 150 AND 300",
            "status ~ IN ('Completed', 'Shipped')     ~ \"Orders\".\"status\" IN ('Completed', 'Shipped')",
            "status ~ NOT IN ('Completed')            ~ \"Orders\".\"status\" NOT IN ('Completed')",
            "status ~ IS NULL                         ~ \"Orders\".\"status\" IS NULL",
            "status ~ IS NOT NULL                     ~ \"Orders\".\"status\" IS NOT NULL",
            "name   ~ LIKE 'A%'                       ~ \"Customers\".\"name\" LIKE 'A%'",
            "name   ~ NOT LIKE 'A%'                   ~ \"Customers\".\"name\" NOT LIKE 'A%'",
            // a bare value means equality
            "total  ~ 248                             ~ \"Orders\".\"total\" = 248",
            "status ~ 'Completed'                     ~ \"Orders\".\"status\" = 'Completed'",
            "date   ~ DATE '2026-11-01'               ~ \"Orders\".\"order_date\" = DATE '2026-11-01'",
            // the implied operand applies to every top-level AND/OR segment
            "total  ~ > 100 AND < 300                 ~ \"Orders\".\"total\" > 100 AND \"Orders\".\"total\" < 300",
            "status ~ 'O''Brien' OR 'Smith'           ~ \"Orders\".\"status\" = 'O''Brien' OR \"Orders\".\"status\" = 'Smith'",
            "total  ~ BETWEEN 1 AND 5 OR > 300        ~ \"Orders\".\"total\" BETWEEN ASYMMETRIC 1 AND 5 OR \"Orders\".\"total\" > 300",
            // standard SQL values and functions
            "date   ~ >= CURRENT_DATE                 ~ \"Orders\".\"order_date\" >= CURRENT_DATE",
            "status ~ 'Comp' || 'leted'               ~ \"Orders\".\"status\" = 'Comp' || 'leted'",
            // double quotes name a column, as in standard SQL
            "total  ~ > \"Orders\".\"order_id\"       ~ \"Orders\".\"total\" > \"Orders\".\"order_id\"",
            // a cell may be a complete predicate naming other fields
            "name   ~ CHAR_LENGTH(\"Customers\".\"name\") > 10 ~ CHAR_LENGTH(\"Customers\".\"name\") > 10"})
    void cellBecomesAPredicateOnItsColumn(String columnKey, String cell, String expected) {
        assertThat(sql(CellSql.predicate(cell, columnNamed(columnKey)))).isEqualTo(expected);
    }

    @Test
    void aLineCommentCannotSwallowTheNextCondition() {
        var bounded = CellSql.predicate("> 1 -- lower bound\n AND < 3", TOTAL);
        assertThat(sql(bounded)).isEqualTo(sql(CellSql.predicate("> 1 AND < 3", TOTAL)));
    }

    @Test
    void blockCommentsCannotSupplyOperatorsOrStartQuotedText() {
        var bounded = CellSql.predicate("/* today's */ >= 1 /* OR ( */ AND < 3", TOTAL);
        assertThat(sql(bounded)).isEqualTo(sql(CellSql.predicate(">= 1 AND < 3", TOTAL)));
        assertThat(sql(CellSql.predicate("'/* AND */ -- OR'", STATUS))).endsWith("= '/* AND */ -- OR'");
    }

    @Test
    void parametersNamedAfterLogicalOperatorsStayInTheirOwnSegment() {
        var predicate = CellSql.predicate(">= :And OR < :Or", TOTAL);
        assertThat(sql(predicate)).isEqualTo("\"Orders\".\"total\" >= :And OR \"Orders\".\"total\" < :Or");
    }

    @Test
    void aRealFieldNamedLikeTheImpliedOperandKeepsItsName() {
        var predicate = CellSql.predicate("> \"$operand$\" AND < \"$operand$1\"", TOTAL);
        assertThat(sql(predicate)).isEqualTo("\"Orders\".\"total\" > \"$operand$\" AND \"Orders\".\"total\" < \"$operand$1\"");
    }

    @Test
    void aDollarPrefixedFieldIsAnIdentifier() {
        assertThat(sql(CellSql.predicate(">= $price", TOTAL))).isEqualTo("\"Orders\".\"total\" >= \"$price\"");
    }

    @Test
    void aCommentCannotReplaceAMissingCriterion() {
        String cell = "> 1 OR /* missing */";
        assertThat(underlined(cell, error(() -> CellSql.predicate(cell, TOTAL)))).isEqualTo("OR");
        String unfinished = "> 1 /* still typing";
        assertThat(underlined(unfinished, error(() -> CellSql.predicate(unfinished, TOTAL)))).isEqualTo("/* still typing");
        assertThat(error(() -> CellSql.predicate("-- only a comment", TOTAL)).getMessage()).contains("comment");
        assertThat(sql(CellSql.predicate("> 1 -- ignore this AND", TOTAL))).isEqualTo("\"Orders\".\"total\" > 1");
    }

    @Test
    void renamingPreservesCommentsAndOnlyChangesRealFieldReferences() {
        String cell = "> 1 -- Orders.id\r\n AND < Orders.total /* Orders.total */";
        assertThat(CellSql.renameSource(cell, true, "Orders", "Sales"))
                .isEqualTo("> 1 -- Orders.id\r\n AND < \"Sales\".total /* Orders.total */");
    }

    @Test
    void textInsideStringsIsNeverSplit() {
        assertThat(sql(CellSql.predicate("'Yes AND No OR maybe'", STATUS)))
                .isEqualTo("\"Orders\".\"status\" = 'Yes AND No OR maybe'");
    }

    @Test
    void anEmptyCellHasNoCriterion() {
        assertThat(CellSql.predicate("   ", STATUS)).isNull();
        assertThat(CellSql.predicate(null, STATUS)).isNull();
        assertThat(error(() -> CellSql.expression(null))).hasMessage("The Field cell is empty.");
    }

    @Test
    void unbalancedInputIsReportedNotGuessed() {
        assertThatThrownBy(() -> CellSql.predicate(">= (100", TOTAL)).isInstanceOf(CriteriaException.class);
        assertThatThrownBy(() -> CellSql.predicate("BETWEEN 1 OR 5", TOTAL)).isInstanceOf(CriteriaException.class);
        assertThatThrownBy(() -> CellSql.predicate("'unclosed", STATUS))
                .isInstanceOf(CriteriaException.class)
                .hasMessageContaining("quote");
    }

    @Test
    void aFieldCellExpressionIsStandardSql() {
        assertThat(sql(CellSql.expression("\"Orders\".\"total\" * 2"))).isEqualTo("\"Orders\".\"total\" * 2");
        assertThat(sql(CellSql.expression("UPPER(\"Customers\".\"name\") || ' ' || \"Customers\".\"city\"")))
                .isEqualTo("UPPER(\"Customers\".\"name\") || ' ' || \"Customers\".\"city\"");
    }

    @Test
    void sqlIsWrittenBackAsCellText() {
        assertThat(CellSql.text(CellSql.expression("\"Orders\".\"total\"   *  2"))).isEqualTo("\"Orders\".\"total\" * 2");
        assertThat(CellSql.text(CellSql.expression("DATE '2026-11-01'"))).isEqualTo("DATE '2026-11-01'");
    }
    // ---------------- where in the cell the problem is ----------------

    static CriteriaException error(Runnable parse) {
        try {
            parse.run();
        } catch (CriteriaException e) {
            return e;
        }
        throw new AssertionError("expected the cell to be refused");
    }

    static String underlined(String cell, CriteriaException e) {
        assertThat(e.range()).as("a range for: %s", e.getMessage()).isNotNull();
        return cell.substring(e.range().start(), e.range().end());
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '~', quoteCharacter = '`', value = {
            "`>= 1 0`          ~ `0`",
            "`>= :Min 0`       ~ `0`",       // a parameter does not shift the position
            "`   >= 1 0`       ~ `0`",       // nor do leading spaces
            "`'abc`            ~ `'abc`",    // an unclosed quote, to the end of the cell
            "`> 1 AND`         ~ `AND`",     // nothing after AND
            "`OR > 1`          ~ `OR`",      // nothing before OR
            "`IN (1, 2`        ~ `2`",       // the end of the cell, where something is missing
            "`= 1 2`           ~ `2`",
            "`IN (1,, 2)`      ~ `,`",
            "`>= )`            ~ `>= )`",    // every token the parser names
            "`>=   )`          ~ `>=   )`",
            "`>=   `           ~ `>=`",      // nothing after the comparison: its end, without the spaces
            "`\"Orders.total  ` ~ `\"Orders.total`", // an unclosed quoted name, to its last character
            "`>= 1\n  0`       ~ `0`",       // a fault on the cell's second line
    })
    void aCriteriaCellThatCannotBeReadNamesTheCharactersAtFault(String cell, String atFault) {
        CriteriaException e = error(() -> CellSql.predicate(cell, TOTAL));
        assertThat(underlined(cell, e)).isEqualTo(atFault);
    }

    @Test
    void anEmptyFieldCell_aBareQuestionMark_andAnUnclosedNameAreRefusedWithTheReason() {
        assertThat(error(() -> CellSql.expression("  ")).getMessage()).isEqualTo("The Field cell is empty.");
        assertThat(error(() -> CellSql.predicate("?", TOTAL)).getMessage()).contains(":name");
        assertThat(error(() -> CellSql.predicate("= \"Orders", TOTAL)).getMessage()).isEqualTo("Close the quote around the name.");
        // A cell with a bare ? cannot be read, so no position is in it.
        assertThat(CellSql.range("?", true, 1, new SqlParserPos(1, 1))).isNull();
    }

    @Test
    void anUnderlineMustHaveANonNegativeStartAndIncludeAtLeastOneCharacter() {
        assertThatThrownBy(() -> new CellRange(-1, 2)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CellRange(2, 2)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CellRange(3, 2)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theNonstandardNotEqualOperatorIsReportedInTheOriginalCell() {
        String cell = "  != 5";
        var e = error(() -> CellSql.predicate(cell, TOTAL));
        assertThat(e.getMessage()).contains("!=");
        assertThat(underlined(cell, e)).isEqualTo("!=");
    }

    @Test
    void aFieldCellThatCannotBeReadNamesTheCharactersAtFault() {
        String cell = "\"Orders\".\"total\" * * 2";
        assertThat(underlined(cell, error(() -> CellSql.expression(cell)))).isEqualTo("* *");
        assertThat(error(() -> CellSql.expression(cell)).range().start()).isEqualTo(17);
    }

    @Test
    void theMessageLeavesOutPositionsInSqlTheUserNeverTyped() {
        assertThat(error(() -> CellSql.predicate(">= 1 0", TOTAL)).getMessage())
                .doesNotContain("line 1").doesNotContain("column").doesNotContain("$operand$");
    }
    // ---------------- positions the validator reports ----------------

    /** Where the identifier {@code name} was parsed. */
    static SqlParserPos positionOf(SqlNode node, String name) {
        SqlParserPos[] found = {null};
        node.accept(new org.apache.calcite.sql.util.SqlBasicVisitor<Void>() {
            @Override
            public Void visit(SqlIdentifier id) {
                if (id.names.getLast().equals(name)) found[0] = id.getParserPosition();
                return null;
            }
        });
        assertThat(found[0]).as("an identifier %s", name).isNotNull();
        return found[0];
    }

    @Test
    void aCellParsedOnALineOfItsOwnHasEveryPositionOnThatLine() {
        assertThat(positionOf(CellSql.predicate("= \"nope\"", TOTAL, 4), "nope").getLineNum()).isEqualTo(4);
        assertThat(positionOf(CellSql.expression("UPPER(\"nope\")", 7), "nope").getLineNum()).isEqualTo(7);
    }

    @Test
    void aPositionInACriteriaCellMapsBackToItsCharacters_pastTheImpliedColumnAndParameters() {
        String cell = "<> :Min OR \"nope\"";
        SqlParserPos pos = positionOf(CellSql.predicate(cell, TOTAL, 3), "nope");
        CellRange range = CellSql.range(cell, true, 3, pos);
        assertThat(cell.substring(range.start(), range.end())).isEqualTo("\"nope\"");
    }

    @Test
    void aPositionInAFieldCellMapsBackToItsCharacters() {
        String cell = "UPPER(\"Orders\".\"nope\")";
        SqlParserPos pos = positionOf(CellSql.expression(cell, 2), "nope");
        CellRange range = CellSql.range(cell, false, 2, pos);
        assertThat(cell.substring(range.start(), range.end())).isEqualTo("\"Orders\".\"nope\"");
    }

    @Test
    void aPositionOnAnotherLineOrNoneIsNotInTheCell() {
        String cell = "= \"nope\"";
        SqlParserPos pos = positionOf(CellSql.predicate(cell, TOTAL, 3), "nope");
        assertThat(CellSql.range(cell, true, 2, pos)).isNull();
        assertThat(CellSql.range(cell, true, 3, SqlParserPos.ZERO)).isNull();
        assertThat(CellSql.range(cell, true, 3, null)).isNull();
        assertThat(CellSql.range(null, true, 3, pos)).isNull();
        assertThat(CellSql.range("  ", false, 3, pos)).isNull();
    }

    @Test
    void aPositionOnTheImpliedOperandPointsToTheFirstTypedCharacter() {
        assertThat(CellSql.range("  >= :Min", true, 1, new SqlParserPos(1, 1))).isEqualTo(new CellRange(2, 3));
    }

    @Test
    void aPositionPastTheEndPointsToTheLastNonBlankCharacter() {
        assertThat(CellSql.range("x   ", false, 1, new SqlParserPos(1, 5))).isEqualTo(new CellRange(0, 1));
        assertThat(CellSql.range("  x   ", false, 1, new SqlParserPos(1, 7))).isEqualTo(new CellRange(2, 3));
        // The criteria parser joins the segments on one line.
        assertThat(CellSql.range("> 1 OR\n < 3", true, 4, new SqlParserPos(5, 2))).isEqualTo(new CellRange(10, 11));
    }

    @Test
    void aMultilineFieldKeepsItsOffsetsAfterANamedParameter() {
        String cell = ":minimum +\n  \"Orders\".\"total\"";
        var pos = positionOf(CellSql.expression(cell, 3), "total");
        var range = CellSql.range(cell, false, 3, pos);
        assertThat(cell.substring(range.start(), range.end())).isEqualTo("\"Orders\".\"total\"");
    }

    @Test
    void aCellParsedOnALineOfItsOwnStillNamesTheCharactersOfASyntaxError() {
        assertThat(underlined(">= 1 0", error(() -> CellSql.predicate(">= 1 0", TOTAL, 5)))).isEqualTo("0");
    }
    @Test
    void renamingASourceRewritesOnlyTheNamesThatAreItsInACell() {
        assertThat(CellSql.renameSource("\"Customers\".\"city\" = 'Paris'", true, "Customers", "Buyers"))
                .isEqualTo("\"Buyers\".\"city\" = 'Paris'");
        assertThat(CellSql.renameSource(">= Customers.customer_id AND < 10", true, "Customers", "Buyers"))
                .isEqualTo(">= \"Buyers\".customer_id AND < 10");
        // Text in a string, another source's names and a lone field name stay as typed.
        assertThat(CellSql.renameSource("'Customers.city' OR \"Orders\".\"status\" = city", true, "Customers", "Buyers"))
                .isEqualTo("'Customers.city' OR \"Orders\".\"status\" = city");
        assertThat(CellSql.renameSource("UPPER(\"Customers\".\"name\") || :Suffix", false, "Customers", "Buyers"))
                .isEqualTo("UPPER(\"Buyers\".\"name\") || :Suffix");
        assertThat(CellSql.renameSource("\"Customers\".\"a\" + \"Customers\".\"b\"", false, "Customers", "Customer \"X\""))
                .isEqualTo("\"Customer \"\"X\"\"\".\"a\" + \"Customer \"\"X\"\"\".\"b\"");
        // A cell that cannot be read, or that is empty, is left as it is.
        assertThat(CellSql.renameSource("> Customers.city +", true, "Customers", "Buyers")).isEqualTo("> Customers.city +");
        assertThat(CellSql.renameSource("", true, "Customers", "Buyers")).isEqualTo("");
        assertThat(CellSql.renameSource(null, false, "Customers", "Buyers")).isNull();
    }
}
