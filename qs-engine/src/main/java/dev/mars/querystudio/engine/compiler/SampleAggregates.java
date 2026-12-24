package dev.mars.querystudio.engine.compiler;

import org.apache.calcite.rel.type.RelDataType;
import org.apache.calcite.sql.SqlKind;
import org.apache.calcite.sql.SqlOperatorBinding;
import org.apache.calcite.sql.SqlOperatorTable;
import org.apache.calcite.sql.fun.SqlAvgAggFunction;
import org.apache.calcite.sql.fun.SqlStdOperatorTable;
import org.apache.calcite.sql.SqlFunctionCategory;
import org.apache.calcite.sql.SqlIdentifier;
import org.apache.calcite.sql.SqlOperator;
import org.apache.calcite.sql.SqlSyntax;
import org.apache.calcite.sql.validate.SqlNameMatcher;
import org.checkerframework.checker.nullness.qual.Nullable;

import java.util.List;

/**
 * Calcite's operators, except that VAR_SAMP and STDDEV_SAMP may be NULL even over a column that has no NULLs: a group
 * of one row has no sample variance or deviation, and the databases return NULL for it. Calcite types them as its AVG,
 * NOT NULL over a NOT NULL column in a GROUP BY, and its simplifier then rewrites {@code IS NULL} on them as FALSE (F8).
 * The table is Calcite's own with these two in place of its: one operator of each name, so the validator binds to it.
 */
final class SampleAggregates {

    private static final SqlAvgAggFunction VAR_SAMP = new Sample(SqlKind.VAR_SAMP);
    private static final SqlAvgAggFunction STDDEV_SAMP = new Sample(SqlKind.STDDEV_SAMP);

    static final SqlOperatorTable OPERATORS = new SqlOperatorTable() {
        @Override
        public void lookupOperatorOverloads(SqlIdentifier name, @Nullable SqlFunctionCategory category, SqlSyntax syntax,
                List<SqlOperator> operators, SqlNameMatcher nameMatcher) {
            SqlStdOperatorTable.instance().lookupOperatorOverloads(name, category, syntax, operators, nameMatcher);
            operators.replaceAll(SampleAggregates::ours);
        }

        @Override
        public List<SqlOperator> getOperatorList() {
            return SqlStdOperatorTable.instance().getOperatorList().stream().map(SampleAggregates::ours).toList();
        }
    };

    private static SqlOperator ours(SqlOperator operator) {
        return operator == SqlStdOperatorTable.VAR_SAMP ? VAR_SAMP : operator == SqlStdOperatorTable.STDDEV_SAMP ? STDDEV_SAMP : operator;
    }

    private SampleAggregates() {
    }

    /** VAR_SAMP or STDDEV_SAMP, as Calcite's, typed nullable. */
    private static final class Sample extends SqlAvgAggFunction {
        Sample(SqlKind kind) {
            super(kind);
        }

        @Override
        public RelDataType inferReturnType(SqlOperatorBinding binding) {
            return binding.getTypeFactory().createTypeWithNullability(super.inferReturnType(binding), true);
        }
    }
}
