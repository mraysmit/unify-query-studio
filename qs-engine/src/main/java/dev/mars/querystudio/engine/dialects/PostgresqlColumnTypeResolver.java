package dev.mars.querystudio.engine.dialects;

import org.apache.calcite.rel.type.RelDataType;
import org.apache.calcite.rel.type.RelDataTypeFactory;
import org.apache.calcite.sql.type.SqlTypeName;

import java.sql.Types;

/**
 * PostgreSQL: columns have real types, which pgjdbc reports as standard JDBC type codes. Corrected
 * here: {@code boolean} arrives as BIT, {@code timestamptz} as TIMESTAMP, and unbounded text and
 * numeric come with sizes that mean "no limit". Types Calcite has no equivalent for (uuid, json,
 * arrays, bit strings…) are ANY: they can be selected but not compared.
 */
public final class PostgresqlColumnTypeResolver implements ColumnTypeResolver {

    @Override
    public RelDataType resolve(JdbcColumn column, RelDataTypeFactory typeFactory) {
        return typeFactory.createTypeWithNullability(baseType(column, typeFactory), column.nullable());
    }

    private static RelDataType baseType(JdbcColumn column, RelDataTypeFactory f) {
        String name = column.typeName() == null ? "" : column.typeName();
        return switch (column.jdbcType()) {
            case Types.SMALLINT -> f.createSqlType(SqlTypeName.SMALLINT);
            case Types.INTEGER -> f.createSqlType(SqlTypeName.INTEGER);
            case Types.BIGINT -> f.createSqlType(SqlTypeName.BIGINT);
            case Types.REAL -> f.createSqlType(SqlTypeName.REAL);
            case Types.DOUBLE, Types.FLOAT -> f.createSqlType(SqlTypeName.DOUBLE);
            case Types.NUMERIC, Types.DECIMAL -> decimal(column, f);
            case Types.BOOLEAN -> f.createSqlType(SqlTypeName.BOOLEAN);
            case Types.BIT -> name.equals("bool") ? f.createSqlType(SqlTypeName.BOOLEAN) : f.createSqlType(SqlTypeName.ANY);
            case Types.CHAR -> sized(SqlTypeName.CHAR, column, f);
            case Types.VARCHAR -> sized(SqlTypeName.VARCHAR, column, f);
            case Types.DATE -> f.createSqlType(SqlTypeName.DATE);
            case Types.TIME -> f.createSqlType(SqlTypeName.TIME);
            case Types.TIMESTAMP -> f.createSqlType(name.equals("timestamptz")
                    ? SqlTypeName.TIMESTAMP_WITH_LOCAL_TIME_ZONE : SqlTypeName.TIMESTAMP);
            case Types.BINARY, Types.VARBINARY -> f.createSqlType(SqlTypeName.VARBINARY);
            default -> f.createSqlType(SqlTypeName.ANY);
        };
    }

    /** A declared length; text and unbounded varchar are reported as Integer.MAX_VALUE. */
    private static RelDataType sized(SqlTypeName type, JdbcColumn column, RelDataTypeFactory f) {
        int size = column.columnSize();
        return size > 0 && size < Integer.MAX_VALUE ? f.createSqlType(type, size) : f.createSqlType(type);
    }

    /** A declared precision and scale; an unconstrained numeric is reported with precision 131089. */
    private static RelDataType decimal(JdbcColumn column, RelDataTypeFactory f) {
        int max = f.getTypeSystem().getMaxPrecision(SqlTypeName.DECIMAL);
        return column.columnSize() > 0 && column.columnSize() <= max
                ? f.createSqlType(SqlTypeName.DECIMAL, column.columnSize(), column.decimalDigits())
                : f.createSqlType(SqlTypeName.DECIMAL, max, 0);
    }
}
