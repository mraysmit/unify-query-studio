package dev.mars.querystudio.engine.dialects;

import dev.mars.querystudio.testkit.NorthstarPostgres;
import org.apache.calcite.jdbc.JavaTypeFactoryImpl;
import org.apache.calcite.rel.type.RelDataType;
import org.apache.calcite.rel.type.RelDataTypeFactory;
import org.apache.calcite.sql.type.SqlTypeName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Types;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * PostgreSQL columns have real types, and pgjdbc reports them as standard JDBC type codes with
 * PostgreSQL's type name, except that it reports {@code boolean} as BIT and that unbounded text and
 * numeric come with sizes that mean "no limit" (PostgresDriverLearningTest).
 */
class PostgresqlColumnTypeResolverTest {

    final RelDataTypeFactory types = new JavaTypeFactoryImpl();
    final ColumnTypeResolver resolver = new PostgresqlColumnTypeResolver();

    RelDataType resolve(int jdbcType, String typeName, int size, int digits) {
        return resolver.resolve(new JdbcColumn("c", jdbcType, typeName, size, digits, true), types);
    }

    @Test
    void incompleteJdbcMetadataUsesTheUnconstrainedType() {
        var numeric = resolve(Types.NUMERIC, null, 0, 0);
        assertThat(numeric.getPrecision()).isEqualTo(types.getTypeSystem().getMaxPrecision(SqlTypeName.DECIMAL));
        assertThat(numeric.getScale()).isZero();
        assertThat(resolve(Types.TIMESTAMP, null, 0, 0).getSqlTypeName()).isEqualTo(SqlTypeName.TIMESTAMP);
    }

    @ParameterizedTest
    @CsvSource({
            Types.SMALLINT + ", int2, SMALLINT", Types.INTEGER + ", int4, INTEGER", Types.BIGINT + ", int8, BIGINT",
            Types.REAL + ", float4, REAL", Types.DOUBLE + ", float8, DOUBLE",
            Types.BIT + ", bool, BOOLEAN", Types.BOOLEAN + ", bool, BOOLEAN",
            Types.VARCHAR + ", text, VARCHAR", Types.VARCHAR + ", varchar, VARCHAR", Types.CHAR + ", bpchar, CHAR",
            Types.DATE + ", date, DATE", Types.TIME + ", time, TIME", Types.TIMESTAMP + ", timestamp, TIMESTAMP",
            Types.BINARY + ", bytea, VARBINARY",
            Types.OTHER + ", uuid, ANY", Types.OTHER + ", jsonb, ANY", Types.ARRAY + ", _int4, ANY"})
    void mapsTheReportedTypeCode(int jdbcType, String typeName, SqlTypeName expected) {
        assertThat(resolve(jdbcType, typeName, 0, 0).getSqlTypeName()).isEqualTo(expected);
    }

    @Test
    void aBitStringIsNotABoolean() {
        assertThat(resolve(Types.BIT, "bit", 8, 0).getSqlTypeName()).isEqualTo(SqlTypeName.ANY);
    }

    @Test
    void keepsDeclaredLengthsPrecisionAndScale_butNotTheSizesThatMeanUnbounded() {
        assertThat(resolve(Types.VARCHAR, "varchar", 40, 0).getPrecision()).isEqualTo(40);
        RelDataType text = resolve(Types.VARCHAR, "text", Integer.MAX_VALUE, 0);
        assertThat(text.getPrecision()).isEqualTo(RelDataType.PRECISION_NOT_SPECIFIED);

        RelDataType money = resolve(Types.NUMERIC, "numeric", 10, 2);
        assertThat(money.getSqlTypeName()).isEqualTo(SqlTypeName.DECIMAL);
        assertThat(money.getPrecision()).isEqualTo(10);
        assertThat(money.getScale()).isEqualTo(2);
        // An unconstrained numeric is reported with precision 131089, beyond any DECIMAL Calcite allows.
        RelDataType unconstrained = resolve(Types.NUMERIC, "numeric", 131089, 0);
        assertThat(unconstrained.getSqlTypeName()).isEqualTo(SqlTypeName.DECIMAL);
        assertThat(unconstrained.getPrecision()).isEqualTo(types.getTypeSystem().getMaxPrecision(SqlTypeName.DECIMAL));
    }

    @Test
    void timestampWithTimeZoneIsATimestampWithLocalTimeZone() {
        assertThat(resolve(Types.TIMESTAMP, "timestamptz", 35, 6).getSqlTypeName())
                .isEqualTo(SqlTypeName.TIMESTAMP_WITH_LOCAL_TIME_ZONE);
    }

    @Test
    void keepsNullability() {
        assertThat(resolver.resolve(new JdbcColumn("c", Types.INTEGER, "int4", 10, 0, false), types).isNullable()).isFalse();
        assertThat(resolve(Types.INTEGER, "int4", 10, 0).isNullable()).isTrue();
    }

    @Test
    void resolvesEveryNorthstarColumnAsPostgresqlReportsIt() throws Exception {
        Map<String, SqlTypeName> resolved = new LinkedHashMap<>();
        try (Connection c = DriverManager.getConnection(NorthstarPostgres.create());
             ResultSet rs = c.getMetaData().getColumns(null, "public", "%", "%")) {
            while (rs.next()) {
                JdbcColumn column = new JdbcColumn(rs.getString("COLUMN_NAME"), rs.getInt("DATA_TYPE"),
                        rs.getString("TYPE_NAME"), rs.getInt("COLUMN_SIZE"), rs.getInt("DECIMAL_DIGITS"),
                        rs.getInt("NULLABLE") != java.sql.DatabaseMetaData.columnNoNulls);
                resolved.put(rs.getString("TABLE_NAME") + "." + column.name(), resolver.resolve(column, types).getSqlTypeName());
            }
        }
        assertThat(resolved).containsEntry("Orders.order_id", SqlTypeName.INTEGER)
                .containsEntry("Orders.order_date", SqlTypeName.DATE)
                .containsEntry("Orders.status", SqlTypeName.VARCHAR)
                .containsEntry("Products.in_stock", SqlTypeName.BOOLEAN)
                .doesNotContainValue(SqlTypeName.ANY);
    }
}
