package com.unify.querystudio.execution;

import org.apache.calcite.rel.type.RelDataType;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * Converts what the driver returned into the Java type the validated column type calls for, so
 * results do not depend on how a database stores a type (SQLite: booleans as 0/1, dates as text).
 * A value that cannot be converted faithfully is returned as the database stores it: never
 * truncated, never guessed, and never the cause of a failed run, since SQLite lets any column hold
 * any value.
 */
final class Values {

    private Values() {
    }

    static Object typed(Object value, RelDataType type) {
        if (value == null) {
            return null;
        }
        try {
            return switch (type.getSqlTypeName()) {
                case BOOLEAN -> bool(value);
                case TINYINT, SMALLINT, INTEGER, BIGINT -> integer(value);
                case DECIMAL -> value instanceof BigDecimal d ? d : new BigDecimal(value.toString());
                case FLOAT, REAL, DOUBLE -> value instanceof Number n ? n.doubleValue() : Double.parseDouble(value.toString());
                case DATE -> value instanceof java.sql.Date d ? d.toLocalDate() : date(value.toString());
                case TIMESTAMP -> value instanceof java.sql.Timestamp t ? t.toLocalDateTime()
                        : LocalDateTime.parse(value.toString().replace(' ', 'T'));
                case TIME -> value instanceof java.sql.Time t ? t.toLocalTime() : LocalTime.parse(value.toString());
                case CHAR, VARCHAR -> value.toString();
                default -> value;
            };
        } catch (NumberFormatException | ArithmeticException | DateTimeException e) {
            return value;
        }
    }

    /** As SQLite reads a number as a condition: any number but zero is true. Other text is not guessed. */
    private static Object bool(Object value) {
        if (value instanceof Boolean b) {
            return b;
        }
        if (value instanceof Number n) {
            return n.doubleValue() != 0;
        }
        String text = value.toString();
        if (text.equalsIgnoreCase("true") || text.equals("1")) {
            return true;
        }
        if (text.equalsIgnoreCase("false") || text.equals("0")) {
            return false;
        }
        return value;
    }

    /** A Long, only when the value is a whole number in range; a fraction is not truncated. */
    private static long integer(Object value) {
        if (value instanceof Long || value instanceof Integer || value instanceof Short || value instanceof Byte) {
            return ((Number) value).longValue();
        }
        return new BigDecimal(value.toString()).longValueExact();
    }

    /** ISO-8601 text; a time of day after the date is dropped, since the column is a date. */
    private static LocalDate date(String text) {
        return LocalDate.parse(text.length() > 10 ? text.substring(0, 10) : text);
    }
}
