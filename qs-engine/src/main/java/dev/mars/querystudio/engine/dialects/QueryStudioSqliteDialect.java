package dev.mars.querystudio.engine.dialects;

import org.apache.calcite.avatica.util.TimeUnitRange;
import org.apache.calcite.rel.type.RelDataType;
import org.apache.calcite.sql.SqlAbstractDateTimeLiteral;
import org.apache.calcite.sql.SqlAlienSystemTypeNameSpec;
import org.apache.calcite.sql.SqlCall;
import org.apache.calcite.sql.SqlDataTypeSpec;
import org.apache.calcite.sql.SqlIntervalQualifier;
import org.apache.calcite.sql.SqlKind;
import org.apache.calcite.sql.SqlLiteral;
import org.apache.calcite.sql.SqlNode;
import org.apache.calcite.sql.SqlWriter;
import org.apache.calcite.sql.dialect.SqliteSqlDialect;
import org.apache.calcite.sql.parser.SqlParserPos;
import org.apache.calcite.sql.type.SqlTypeUtil;
import org.apache.calcite.sql.validate.SqlConformance;
import org.apache.calcite.sql.validate.SqlDelegatingConformance;

/**
 * Calcite's {@link SqliteSqlDialect} with the corrections found in phase 1:
 * <ul>
 *   <li>ORDER BY is written by expression, not ordinal, so sorting on a column that is not
 *       selected never forces the ORDER BY into a subquery;</li>
 *   <li>date and timestamp literals are written as ISO-8601 text, because SQLite rejects
 *       {@code DATE '…'} and stores dates as text;</li>
 *   <li>AVG is declared supported (SQLite has it; Calcite's dialect lists only COUNT, SUM, MIN and
 *       MAX), so the compiler rewrites only the aggregates SQLite really lacks: STDDEV and VAR.</li>
 * </ul>
 * And those found in phase 6 (docs/archive/spike-results.md):
 * <ul>
 *   <li>a cast to a text type is written {@code CAST(x AS TEXT)}: Calcite writes VARCHAR with its
 *       character set, which SQLite cannot parse, and rewrites COALESCE on text into such a cast;</li>
 *   <li>EXTRACT, which SQLite lacks, is written with {@code strftime}.</li>
 * </ul>
 */
public final class QueryStudioSqliteDialect extends SqliteSqlDialect {

    public static final QueryStudioSqliteDialect INSTANCE = new QueryStudioSqliteDialect();

    private final SqlConformance conformance = new SqlDelegatingConformance(super.getConformance()) {
        @Override
        public boolean isSortByOrdinal() {
            return false;
        }
    };

    private QueryStudioSqliteDialect() {
        super(SqliteSqlDialect.DEFAULT_CONTEXT);
    }

    @Override
    public SqlConformance getConformance() {
        return conformance;
    }

    @Override
    public boolean supportsAggregateFunction(SqlKind kind) {
        return kind == SqlKind.AVG || super.supportsAggregateFunction(kind);
    }

    @Override
    public SqlNode getCastSpec(RelDataType type) {
        if (SqlTypeUtil.isCharacter(type)) {
            return new SqlDataTypeSpec(new SqlAlienSystemTypeNameSpec("TEXT", type.getSqlTypeName(), SqlParserPos.ZERO),
                    SqlParserPos.ZERO);
        }
        return super.getCastSpec(type);
    }

    @Override
    public void unparseCall(SqlWriter writer, SqlCall call, int leftPrec, int rightPrec) {
        if (call.getKind() == SqlKind.EXTRACT && unparseExtract(writer, call)) {
            return;
        }
        super.unparseCall(writer, call, leftPrec, rightPrec);
    }

    /**
     * EXTRACT as an integer from {@code strftime}. SQL counts the days of the week from Sunday = 1 and
     * SQLite's {@code %w} from Sunday = 0; SQLite has no quarter, so it is worked out from the month.
     * Other units are left to Calcite, and SQLite reports them when the query runs.
     */
    private static boolean unparseExtract(SqlWriter writer, SqlCall call) {
        // Parsed SQL gives the unit as an interval qualifier; RelToSqlConverter gives it as a symbol.
        SqlNode first = call.operand(0);
        TimeUnitRange unit = first instanceof SqlIntervalQualifier q ? q.timeUnitRange
                : ((SqlLiteral) first).getValueAs(TimeUnitRange.class);
        SqlNode value = call.operand(1);
        switch (unit) {
            case YEAR -> strftime(writer, "%Y", value);
            case MONTH -> strftime(writer, "%m", value);
            case DAY -> strftime(writer, "%d", value);
            case HOUR -> strftime(writer, "%H", value);
            case MINUTE -> strftime(writer, "%M", value);
            case SECOND -> strftime(writer, "%S", value);
            case DOY -> strftime(writer, "%j", value);
            case DOW -> {
                SqlWriter.Frame sum = writer.startList("(", ")");
                strftime(writer, "%w", value);
                writer.sep("+");
                writer.literal("1");
                writer.endList(sum);
            }
            case QUARTER -> {
                SqlWriter.Frame quotient = writer.startList("(", ")");
                SqlWriter.Frame sum = writer.startList("(", ")");
                strftime(writer, "%m", value);
                writer.sep("+");
                writer.literal("2");
                writer.endList(sum);
                writer.sep("/");
                writer.literal("3");
                writer.endList(quotient);
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private static void strftime(SqlWriter writer, String format, SqlNode value) {
        SqlWriter.Frame cast = writer.startFunCall("CAST");
        SqlWriter.Frame call = writer.startFunCall("STRFTIME");
        writer.literal("'" + format + "'");
        writer.sep(",", true);
        value.unparse(writer, 0, 0);
        writer.endFunCall(call);
        writer.sep("AS");
        writer.keyword("INTEGER");
        writer.endFunCall(cast);
    }

    @Override
    public void unparseDateTimeLiteral(SqlWriter writer, SqlAbstractDateTimeLiteral literal, int leftPrec, int rightPrec) {
        writer.literal("'" + literal.toFormattedString() + "'");
    }
}
