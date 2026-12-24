package dev.mars.querystudio.testkit.learning;

import org.apache.calcite.rel.RelNode;
import org.apache.calcite.rel.type.RelDataType;
import org.apache.calcite.sql.dialect.SqliteSqlDialect;
import org.apache.calcite.sql.type.SqlTypeName;
import org.apache.calcite.tools.ValidationException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Phase 6 spike: a parameter alone in a Field cell (checklist R14). Access types an undeclared
 * parameter as Text and shows its value as a column. Calcite types a parameter from where it is used,
 * so one alone in the select list has no type; these tests pin that, that a CAST gives it one, and how
 * Calcite's stock SQLite dialect writes the cast.
 */
class CalciteParameterTypingLearningTest {

    @Test
    void aParameterAloneInTheSelectListIsRefused() {
        assertThatThrownBy(() -> Fixture.rel("SELECT ? AS \"p\" FROM \"Customers\""))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("Illegal use of dynamic parameter");
    }

    @Test
    void aCastGivesItTheType() throws Exception {
        RelNode rel = Fixture.rel("SELECT CAST(? AS VARCHAR) AS \"p\", \"name\" FROM \"Customers\"");
        RelDataType p = rel.getRowType().getFieldList().get(0).getType();
        assertThat(p.getSqlTypeName()).isEqualTo(SqlTypeName.VARCHAR);
        rel = Fixture.rel("SELECT CAST(? AS INTEGER) AS \"p\" FROM \"Customers\"");
        assertThat(rel.getRowType().getFieldList().get(0).getType().getSqlTypeName()).isEqualTo(SqlTypeName.INTEGER);
    }

    /**
     * The stock SQLite dialect writes the character set of a VARCHAR cast, which SQLite cannot parse:
     * a Query Studio dialect must write cast types itself (this affects any CAST in a cell, not just
     * parameters).
     */
    @Test
    void theStockSqliteDialectWritesACharacterSetThatSqliteRejects() throws Exception {
        String sql = Fixture.text(Fixture.toSql(Fixture.rel("SELECT CAST(? AS VARCHAR) AS \"p\" FROM \"Customers\""),
                SqliteSqlDialect.DEFAULT));
        assertThat(sql).contains("CAST(? AS VARCHAR CHARACTER SET \"ISO-8859-1\")");
        assertThatThrownBy(() -> Fixture.run(sql, "hello")).hasMessageContaining("syntax error");
        assertThat(Fixture.run("SELECT CAST(? AS TEXT) AS \"p\" FROM \"Customers\"", "hello").get(0).get(0)).isEqualTo("hello");
    }

    /** PostgreSQL types an otherwise untyped select-list parameter as text; Calcite still needs the CAST to validate. */
    @Test
    void postgresqlRunsAnUntypedParameterAsText_andRunsTheCast() throws Exception {
        assertThat(PostgresFixture.run("SELECT ? AS \"p\" FROM \"public\".\"Customers\"", "hello").get(0).get(0)).isEqualTo("hello");
        String sql = PostgresFixture.toSql("SELECT CAST(? AS VARCHAR) AS \"p\" FROM \"public\".\"Customers\"");
        assertThat(PostgresFixture.run(sql, "hello").get(0).get(0)).isEqualTo("hello");
    }
}
