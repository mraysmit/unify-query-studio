package dev.mars.querystudio.engine.execution;

import org.apache.calcite.rel.type.RelDataType;
import org.apache.calcite.rel.type.RelDataTypeSystem;
import org.apache.calcite.sql.type.SqlTypeFactoryImpl;
import org.apache.calcite.sql.type.SqlTypeName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the results show for each value a driver returns: the Java type the column's validated type calls for, so
 * SQLite's 0/1 booleans and text dates read as PostgreSQL's do. A value is never changed on the way, and one that
 * is not of its column's type (SQLite stores any value in any column) is shown as the database gave it, not
 * dropped and not failing the run.
 */
class ValuesTest {

    static final SqlTypeFactoryImpl TYPES = new SqlTypeFactoryImpl(RelDataTypeSystem.DEFAULT);

    static Object typed(Object value, SqlTypeName type) {
        RelDataType t = type == SqlTypeName.DECIMAL ? TYPES.createSqlType(type, 19, 6) : TYPES.createSqlType(type);
        return Values.typed(value, t);
    }

    @Test
    void nullIsNullWhateverTheType() {
        for (SqlTypeName type : new SqlTypeName[] {SqlTypeName.BOOLEAN, SqlTypeName.INTEGER, SqlTypeName.DATE, SqlTypeName.VARCHAR}) {
            assertThat(typed(null, type)).isNull();
        }
    }

    @Test
    void booleansFromNumbersTextAndBooleans() {
        assertThat(typed(1, SqlTypeName.BOOLEAN)).isEqualTo(true);
        assertThat(typed(0L, SqlTypeName.BOOLEAN)).isEqualTo(false);
        assertThat(typed(Boolean.TRUE, SqlTypeName.BOOLEAN)).isEqualTo(true);
        assertThat(typed("true", SqlTypeName.BOOLEAN)).isEqualTo(true);
        assertThat(typed("TRUE", SqlTypeName.BOOLEAN)).isEqualTo(true);
        assertThat(typed("1", SqlTypeName.BOOLEAN)).isEqualTo(true);
        assertThat(typed("0", SqlTypeName.BOOLEAN)).isEqualTo(false);
        assertThat(typed("false", SqlTypeName.BOOLEAN)).isEqualTo(false);
        assertThat(typed("False", SqlTypeName.BOOLEAN)).isEqualTo(false);
    }

    @Test
    void anyNumberButZeroIsTrue() {
        assertThat(typed(2L, SqlTypeName.BOOLEAN)).isEqualTo(true);
        assertThat(typed(0.5, SqlTypeName.BOOLEAN)).isEqualTo(true);
        assertThat(typed(0.0, SqlTypeName.BOOLEAN)).isEqualTo(false);
    }

    @Test
    void textThatIsNotABooleanIsShownAsStored_ratherThanAsFalse() {
        assertThat(typed("abc", SqlTypeName.BOOLEAN)).isEqualTo("abc");
        assertThat(typed("t", SqlTypeName.BOOLEAN)).isEqualTo("t");
        assertThat(typed("N/A", SqlTypeName.BOOLEAN)).isEqualTo("N/A");
    }

    @Test
    void wholeNumbersAreLongs_fromAnyNumberOrText() {
        for (SqlTypeName type : new SqlTypeName[] {SqlTypeName.TINYINT, SqlTypeName.SMALLINT, SqlTypeName.INTEGER, SqlTypeName.BIGINT}) {
            assertThat(typed(3, type)).isEqualTo(3L);
        }
        assertThat(typed(new BigDecimal("42"), SqlTypeName.INTEGER)).isEqualTo(42L);
        assertThat(typed(2.0, SqlTypeName.INTEGER)).isEqualTo(2L);
        assertThat(typed("42", SqlTypeName.BIGINT)).isEqualTo(42L);
        assertThat(typed(Long.MAX_VALUE, SqlTypeName.BIGINT)).isEqualTo(Long.MAX_VALUE);
    }

    @Test
    void aFractionInAWholeNumberColumnKeepsItsFraction() {
        // SQLite keeps 2.5 in an INTEGER column; showing 2 would be wrong data.
        assertThat(typed(2.5, SqlTypeName.INTEGER)).isEqualTo(new BigDecimal("2.5"));
        assertThat(typed("2.5", SqlTypeName.INTEGER)).isEqualTo(new BigDecimal("2.5"));
        assertThat(typed(new BigDecimal("1E+30"), SqlTypeName.BIGINT)).isEqualTo(new BigDecimal("1E+30"));
    }

    @Test
    void aNumberTooLargeForALongIsShownAsStored_ratherThanClamped() {
        assertThat(typed(1e20, SqlTypeName.BIGINT)).isEqualTo(1e20);
    }

    @Test
    void aWholeNumberWithTrailingZerosIsALong() {
        assertThat(typed(new BigDecimal("248.00"), SqlTypeName.BIGINT)).isEqualTo(248L);
    }

    @Test
    void decimalsAreExact() {
        BigDecimal d = new BigDecimal("1.50");
        assertThat(typed(d, SqlTypeName.DECIMAL)).isSameAs(d);
        assertThat(typed(248L, SqlTypeName.DECIMAL)).isEqualTo(new BigDecimal("248"));
        // The double 0.1 is shown as 0.1, not as its binary expansion 0.1000000000000000055511151231257827…
        assertThat(typed(0.1, SqlTypeName.DECIMAL)).isEqualTo(new BigDecimal("0.1"));
        assertThat(typed("19.99", SqlTypeName.DECIMAL)).isEqualTo(new BigDecimal("19.99"));
    }

    @Test
    void approximateNumbersAreDoubles() {
        assertThat(typed(1.5f, SqlTypeName.REAL)).isEqualTo(1.5);
        assertThat(typed(3, SqlTypeName.DOUBLE)).isEqualTo(3.0);
        assertThat(typed("2.25", SqlTypeName.FLOAT)).isEqualTo(2.25);
    }

    @Test
    void datesFromTheDriversDateOrText_withOrWithoutATime() {
        assertThat(typed(java.sql.Date.valueOf("2026-11-01"), SqlTypeName.DATE)).isEqualTo(LocalDate.of(2026, 11, 1));
        assertThat(typed("2026-11-01", SqlTypeName.DATE)).isEqualTo(LocalDate.of(2026, 11, 1));
        assertThat(typed("2026-11-01 10:15:00", SqlTypeName.DATE)).isEqualTo(LocalDate.of(2026, 11, 1));
        assertThat(typed(LocalDate.of(2026, 11, 1), SqlTypeName.DATE)).isEqualTo(LocalDate.of(2026, 11, 1));
    }

    @Test
    void timestampsFromTheDriversTimestampOrText_andADateAloneIsMidnight() {
        LocalDateTime t = LocalDateTime.of(2026, 11, 1, 10, 15, 30);
        assertThat(typed(java.sql.Timestamp.valueOf(t), SqlTypeName.TIMESTAMP)).isEqualTo(t);
        assertThat(typed("2026-11-01 10:15:30", SqlTypeName.TIMESTAMP)).isEqualTo(t);
        assertThat(typed("2026-11-01T10:15:30.5", SqlTypeName.TIMESTAMP)).isEqualTo(t.withNano(500_000_000));
        assertThat(typed("2026-11-01", SqlTypeName.TIMESTAMP)).isEqualTo(LocalDateTime.of(2026, 11, 1, 0, 0));
    }

    @Test
    void timesFromTheDriversTimeOrText() {
        assertThat(typed(java.sql.Time.valueOf("10:15:30"), SqlTypeName.TIME)).isEqualTo(LocalTime.of(10, 15, 30));
        assertThat(typed("10:15:30", SqlTypeName.TIME)).isEqualTo(LocalTime.of(10, 15, 30));
    }

    @Test
    void textIsText_whateverTheDriverReturned() {
        assertThat(typed(5, SqlTypeName.VARCHAR)).isEqualTo("5");
        assertThat(typed("A", SqlTypeName.CHAR)).isEqualTo("A");
    }

    @Test
    void aValueNotOfItsColumnsTypeIsShownAsTheDatabaseGaveIt_ratherThanFailingTheRun() {
        assertThat(typed("n/a", SqlTypeName.INTEGER)).isEqualTo("n/a");
        assertThat(typed("n/a", SqlTypeName.DECIMAL)).isEqualTo("n/a");
        assertThat(typed("n/a", SqlTypeName.DOUBLE)).isEqualTo("n/a");
        assertThat(typed(Double.NaN, SqlTypeName.DECIMAL)).isEqualTo(Double.NaN);
        assertThat(typed("soon", SqlTypeName.DATE)).isEqualTo("soon");
        assertThat(typed("later", SqlTypeName.TIMESTAMP)).isEqualTo("later");
        assertThat(typed("noon", SqlTypeName.TIME)).isEqualTo("noon");
        assertThat(typed(1_700_000_000_000L, SqlTypeName.DATE)).isEqualTo(1_700_000_000_000L);
        assertThat(typed(1759449600L, SqlTypeName.TIMESTAMP)).isEqualTo(1759449600L);
        assertThat(typed("", SqlTypeName.INTEGER)).isEqualTo("");
        assertThat(typed("", SqlTypeName.DATE)).isEqualTo("");
    }

    @Test
    void otherTypesArePassedThrough() {
        byte[] bytes = {1, 2};
        assertThat(typed(bytes, SqlTypeName.VARBINARY)).isSameAs(bytes);
    }
}
