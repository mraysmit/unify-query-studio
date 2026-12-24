package dev.mars.querystudio.testkit.learning;

import org.apache.calcite.plan.Contexts;
import org.apache.calcite.runtime.CalciteContextException;
import org.apache.calcite.sql.SqlNode;
import org.apache.calcite.sql.SqlNodeList;
import org.apache.calcite.sql.SqlSelect;
import org.apache.calcite.sql.parser.SqlParser;
import org.apache.calcite.sql.parser.SqlParserPos;
import org.apache.calcite.tools.Planner;
import org.apache.calcite.tools.ValidationException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * How parser positions survive into validation errors. A grid cell is parsed on its own; the designer
 * assembles the query from the parsed cells. If each cell is parsed on a line of its own, a validation
 * error's position says which cell is at fault and where in it.
 */
class CalcitePositionsLearningTest {

    static SqlNode expression(String sql) throws Exception {
        return SqlParser.create(sql, Fixture.canonicalParser()).parseExpression();
    }

    /** SELECT * FROM "Orders" WHERE condition, assembled from parts as the designer assembles a query. */
    static SqlSelect select(SqlNode condition) throws Exception {
        SqlNode from = expression("\"Orders\"");
        SqlNodeList star = SqlNodeList.of(org.apache.calcite.sql.SqlIdentifier.star(SqlParserPos.ZERO));
        return new SqlSelect(SqlParserPos.ZERO, null, star, from, condition, null, null, null, null, null, null, null, null);
    }

    @Test
    void leadingNewlinesPutEveryPositionOnThatLine_columnsCountFromTheTextItself() throws Exception {
        SqlNode node = expression("\n\n\"total\" > \"nope\"");
        assertThat(node.getParserPosition().getLineNum()).isEqualTo(3);
        assertThat(node.getParserPosition().getColumnNum()).isEqualTo(1);
    }

    @Test
    void aPlannerValidatesOnlyWhatItParsed_soANodeBuiltElsewhereNeedsAParseFirst() throws Exception {
        Planner planner = Fixture.planner(Contexts.empty());
        SqlSelect assembled = select(expression("\"total\" > 1"));
        assertThatThrownBy(() -> planner.validate(assembled)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void afterAnyParse_aPlannerValidatesAnAssembledNode_andTheErrorHasThePositionOfThePartAtFault() throws Exception {
        Planner planner = Fixture.planner(Contexts.empty());
        planner.parse("SELECT 1");
        SqlSelect assembled = select(expression("\n\n\"total\" > \"nope\""));
        ValidationException e = catchThrowableOfType(ValidationException.class, () -> planner.validate(assembled));
        CalciteContextException where = (CalciteContextException) e.getCause();
        assertThat(where.getPosLine()).isEqualTo(3);
        assertThat(where.getPosColumn()).isEqualTo(11);   // "nope" starts at the 11th character
        assertThat(where.getEndPosColumn()).isEqualTo(16);
        assertThat(where.getMessage()).contains("nope");
    }
}
