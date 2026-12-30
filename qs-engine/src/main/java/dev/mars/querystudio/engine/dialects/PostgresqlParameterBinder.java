package dev.mars.querystudio.engine.dialects;

import org.apache.calcite.avatica.util.ByteString;
import org.apache.calcite.rel.type.RelDataType;
import org.apache.calcite.sql.type.SqlTypeName;
import org.apache.calcite.util.DateString;
import org.apache.calcite.util.NlsString;
import org.apache.calcite.util.TimeString;
import org.apache.calcite.util.TimestampString;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * PostgreSQL: each value with its own type, so it compares with the column it meets. Numbers as
 * numbers, booleans as booleans, and dates and times as {@code java.time} values (a text parameter
 * does not compare with a date column).
 */
public final class PostgresqlParameterBinder implements ParameterBinder {

    @Override
    public void bind(PreparedStatement statement, int index, Object value, RelDataType type) throws SQLException {
        switch (value) {
            case null -> statement.setNull(index, Types.NULL);
            case ByteString bytes -> statement.setBytes(index, bytes.getBytes());
            case NlsString s -> statement.setString(index, s.getValue());
            case Boolean b -> statement.setBoolean(index, b);
            // A whole number of an integer type as an integer: functions such as SUBSTRING take integers, not numeric.
            case BigDecimal d when integer(type) && d.stripTrailingZeros().scale() <= 0 -> {
                if (type.getSqlTypeName() == SqlTypeName.BIGINT) statement.setLong(index, d.longValueExact());
                else statement.setInt(index, d.intValueExact());
            }
            case BigDecimal d -> statement.setBigDecimal(index, d);
            case Long l -> statement.setLong(index, l);
            case Integer i -> statement.setLong(index, i);
            case Number n -> statement.setDouble(index, n.doubleValue());
            case DateString d -> statement.setObject(index, LocalDate.parse(d.toString()));
            case TimeString t -> statement.setObject(index, LocalTime.parse(t.toString()));
            case TimestampString t -> statement.setObject(index, LocalDateTime.parse(t.toString().replace(' ', 'T')));
            default -> statement.setString(index, value.toString());
        }
    }

    private static boolean integer(RelDataType type) {
        return type != null && switch (type.getSqlTypeName()) {
            case TINYINT, SMALLINT, INTEGER, BIGINT -> true;
            default -> false;
        };
    }
}
