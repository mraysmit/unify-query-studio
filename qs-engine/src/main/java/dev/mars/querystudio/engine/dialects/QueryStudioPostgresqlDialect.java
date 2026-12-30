package dev.mars.querystudio.engine.dialects;

import org.apache.calcite.avatica.util.ByteString;
import org.apache.calcite.rex.RexBuilder;
import org.apache.calcite.rex.RexLiteral;
import org.apache.calcite.rex.RexNode;
import org.apache.calcite.sql.SqlBasicFunction;
import org.apache.calcite.sql.SqlKind;
import org.apache.calcite.sql.dialect.PostgresqlSqlDialect;
import org.apache.calcite.sql.type.OperandTypes;
import org.apache.calcite.sql.type.ReturnTypes;
import org.apache.calcite.sql.validate.SqlConformance;
import org.apache.calcite.sql.validate.SqlDelegatingConformance;

/**
 * Calcite's {@link PostgresqlSqlDialect} with these corrections (the first two found in phase 5):
 * <ul>
 *   <li>ORDER BY is written by expression, not ordinal, so sorting on an aggregate that is not
 *       selected never forces the query into a subquery (as for SQLite);</li>
 *   <li>AVG, STDDEV and VAR are declared supported (PostgreSQL has them; Calcite's dialect lists only
 *       COUNT, SUM, MIN and MAX), so the compiler rewrites none of them.</li>
 *   <li>VALUES is not written with a table alias and column names, so a query without FROM (a grid with no field
 *       lists) is written as PostgreSQL takes it, {@code SELECT 1 + 1 AS "mycol"}, not over Calcite's one-row
 *       {@code (VALUES (0)) AS "t" ("ZERO")}. Other VALUES are written as SELECTs joined by UNION ALL, which PostgreSQL also runs.</li>
 * </ul>
 */
public final class QueryStudioPostgresqlDialect extends PostgresqlSqlDialect {

    public static final QueryStudioPostgresqlDialect INSTANCE = new QueryStudioPostgresqlDialect();
    private static final SqlBasicFunction DECODE =
            SqlBasicFunction.create("DECODE", ReturnTypes.VARBINARY, OperandTypes.STRING_STRING);

    private final SqlConformance conformance = new SqlDelegatingConformance(super.getConformance()) {
        @Override
        public boolean isSortByOrdinal() {
            return false;
        }
    };

    private QueryStudioPostgresqlDialect() {
        super(PostgresqlSqlDialect.DEFAULT_CONTEXT);
    }

    @Override
    public SqlConformance getConformance() {
        return conformance;
    }

    @Override
    public RexNode prepareUnparse(RexNode node) {
        // PostgreSQL reads X'...' as a bit string. DECODE returns bytea, matching the JDBC binding.
        if (node instanceof RexLiteral literal && literal.getValue2() instanceof ByteString bytes) {
            var builder = RexBuilder.DEFAULT;
            return builder.makeCall(DECODE, builder.makeLiteral(bytes.toString(16)), builder.makeLiteral("hex"));
        }
        return super.prepareUnparse(node);
    }

    @Override
    public boolean supportsAliasedValues() {
        return false;
    }

    @Override
    public boolean supportsAggregateFunction(SqlKind kind) {
        return switch (kind) {
            case AVG, STDDEV_SAMP, STDDEV_POP, VAR_SAMP, VAR_POP -> true;
            default -> super.supportsAggregateFunction(kind);
        };
    }
}
