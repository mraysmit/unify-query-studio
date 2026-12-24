package dev.mars.querystudio.engine.execution;

import org.apache.calcite.rel.type.RelDataType;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * Converts what the driver returned into the Java type the validated column type calls for, so
 * results do not depend on how a database stores a type (SQLite: booleans as 0/1, dates as text).
 * A value is never changed on the way: a fraction in a whole-number column keeps its fraction. A value that is not of
 * its column's type (SQLite stores any value in any column) is shown as the database gave it, rather than failing
 * the run.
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
                case TINYINT, SMALLINT, INTEGER, BIGINT -> whole(decimal(value));
                case DECIMAL -> decimal(value);
                case FLOAT, REAL, DOUBLE -> value instanceof Number n ? n.doubleValue() : Double.parseDouble(value.toString());
                case DATE -> value instanceof java.sql.Date d ? d.toLocalDate() : LocalDate.parse(value.toString().substring(0, 10));
                case TIMESTAMP -> value instanceof java.sql.Timestamp t ? t.toLocalDateTime() : timestamp(value.toString());
                case TIME -> value instanceof java.sql.Time t ? t.toLocalTime() : LocalTime.parse(value.toString());
                case CHAR, VARCHAR -> value.toString();
                default -> value;
            };
        } catch (NumberFormatException | ArithmeticException | DateTimeException | IndexOutOfBoundsException e) {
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

    /** Exact: a double's shortest decimal form (0.1, not its binary expansion). */
    private static BigDecimal decimal(Object value) {
        return value instanceof BigDecimal d ? d : new BigDecimal(value.toString());
    }

    /** A whole number as a long; any other number as it is. */
    private static Object whole(BigDecimal d) {
        return d.signum() == 0 || d.stripTrailingZeros().scale() <= 0 ? (Object) d.longValueExact() : d;
    }

    /** Text with a space or a T between date and time; a date alone is midnight. */
    private static LocalDateTime timestamp(String text) {
        return text.length() == 10 ? LocalDate.parse(text).atStartOfDay() : LocalDateTime.parse(text.replace(' ', 'T'));
    }
}
