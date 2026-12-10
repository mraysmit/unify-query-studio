package com.unify.querystudio.execution;

import org.apache.calcite.jdbc.JavaTypeFactoryImpl;
import org.apache.calcite.rel.type.RelDataType;
import org.apache.calcite.sql.type.SqlTypeName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A value is converted to the Java type its validated column type calls for. A value that cannot be
 * converted faithfully is shown as the database stores it: never truncated, never guessed, and never
 * the cause of a failed run (SQLite lets any column hold any value).
 */
class ValuesTest {

    static final JavaTypeFactoryImpl TYPES = new JavaTypeFactoryImpl();

    static Object typed(Object value, SqlTypeName type) {
        RelDataType t = TYPES.createSqlType(type);
        return Values.typed(value, t);
    }

    @ParameterizedTest
    @EnumSource(value = SqlTypeName.class, names = {"BOOLEAN", "BIGINT", "DECIMAL", "DOUBLE", "DATE", "TIMESTAMP", "TIME", "VARCHAR", "ANY"})
    void nullStaysNullForEveryType(SqlTypeName type) {
        assertThat(typed(null, type)).isNull();
    }

    // BOOLEAN: SQLite stores 0/1; PostgreSQL's driver returns Boolean.

    @Test
    void booleansFromTheDriverPassThrough() {
        assertThat(typed(Boolean.TRUE, SqlTypeName.BOOLEAN)).isEqualTo(true);
        assertThat(typed(Boolean.FALSE, SqlTypeName.BOOLEAN)).isEqualTo(false);
    }

    @Test
    void numbersAreTrueWhenNotZero() {
        assertThat(typed(1, SqlTypeName.BOOLEAN)).isEqualTo(true);
        assertThat(typed(2L, SqlTypeName.BOOLEAN)).isEqualTo(true);
        assertThat(typed(0.5d, SqlTypeName.BOOLEAN)).isEqualTo(true);
        assertThat(typed(0, SqlTypeName.BOOLEAN)).isEqualTo(false);
        assertThat(typed(0.0d, SqlTypeName.BOOLEAN)).isEqualTo(false);
    }

    @Test
    void booleanTextIsReadInEitherCase() {
        assertThat(typed("true", SqlTypeName.BOOLEAN)).isEqualTo(true);
        assertThat(typed("TRUE", SqlTypeName.BOOLEAN)).isEqualTo(true);
        assertThat(typed("1", SqlTypeName.BOOLEAN)).isEqualTo(true);
        assertThat(typed("false", SqlTypeName.BOOLEAN)).isEqualTo(false);
        assertThat(typed("False", SqlTypeName.BOOLEAN)).isEqualTo(false);
        assertThat(typed("0", SqlTypeName.BOOLEAN)).isEqualTo(false);
    }

    @Test
    void textThatIsNotABooleanIsShownAsStoredRatherThanAsFalse() {
        assertThat(typed("abc", SqlTypeName.BOOLEAN)).isEqualTo("abc");
        assertThat(typed("t", SqlTypeName.BOOLEAN)).isEqualTo("t");
    }

    // Integers: every integer type comes back as a Long.

    @ParameterizedTest
    @EnumSource(value = SqlTypeName.class, names = {"TINYINT", "SMALLINT", "INTEGER", "BIGINT"})
    void integerTypesBecomeLongs(SqlTypeName type) {
        assertThat(typed(7, type)).isEqualTo(7L);
        assertThat(typed(7L, type)).isEqualTo(7L);
        assertThat(typed((short) 7, type)).isEqualTo(7L);
        assertThat(typed((byte) 7, type)).isEqualTo(7L);
        assertThat(typed("7", type)).isEqualTo(7L);
    }

    @Test
    void wholeNumbersOfOtherKindsBecomeLongs() {
        assertThat(typed(3.0d, SqlTypeName.BIGINT)).isEqualTo(3L);
        assertThat(typed(new BigDecimal("248.00"), SqlTypeName.BIGINT)).isEqualTo(248L);
        assertThat(typed(Long.MAX_VALUE, SqlTypeName.BIGINT)).isEqualTo(Long.MAX_VALUE);
    }

    @Test
    void aFractionInAnIntegerColumnIsShownAsStoredRatherThanTruncated() {
        assertThat(typed(2.5d, SqlTypeName.BIGINT)).isEqualTo(2.5d);
        assertThat(typed(new BigDecimal("2.5"), SqlTypeName.INTEGER)).isEqualTo(new BigDecimal("2.5"));
        assertThat(typed("2.5", SqlTypeName.BIGINT)).isEqualTo("2.5");
    }

    @Test
    void aNumberTooLargeForALongIsShownAsStoredRatherThanClamped() {
        assertThat(typed(1e20d, SqlTypeName.BIGINT)).isEqualTo(1e20d);
    }

    @Test
    void textThatIsNotAnIntegerIsShownAsStored() {
        assertThat(typed("abc", SqlTypeName.BIGINT)).isEqualTo("abc");
        assertThat(typed("", SqlTypeName.INTEGER)).isEqualTo("");
    }

    // DECIMAL: exact, as BigDecimal.

    @Test
    void decimalsFromTheDriverPassThrough() {
        BigDecimal d = new BigDecimal("12.50");
        assertThat(typed(d, SqlTypeName.DECIMAL)).isSameAs(d);
    }

    @Test
    void otherNumbersAndTextBecomeDecimals() {
        assertThat(typed(248L, SqlTypeName.DECIMAL)).isEqualTo(new BigDecimal("248"));
        assertThat(typed(12.5d, SqlTypeName.DECIMAL)).isEqualTo(new BigDecimal("12.5"));
        assertThat(typed("12.50", SqlTypeName.DECIMAL)).isEqualTo(new BigDecimal("12.50"));
    }

    @Test
    void valuesThatAreNotDecimalsAreShownAsStored() {
        assertThat(typed("abc", SqlTypeName.DECIMAL)).isEqualTo("abc");
        assertThat(typed(Double.NaN, SqlTypeName.DECIMAL)).isEqualTo(Double.NaN);
    }

    // Approximate numbers: as Double.

    @ParameterizedTest
    @EnumSource(value = SqlTypeName.class, names = {"FLOAT", "REAL", "DOUBLE"})
    void approximateTypesBecomeDoubles(SqlTypeName type) {
        assertThat(typed(1.5f, type)).isEqualTo(1.5d);
        assertThat(typed(3L, type)).isEqualTo(3.0d);
        assertThat(typed("2.25", type)).isEqualTo(2.25d);
    }

    @Test
    void textThatIsNotANumberIsShownAsStoredInADoubleColumn() {
        assertThat(typed("abc", SqlTypeName.DOUBLE)).isEqualTo("abc");
    }

    // DATE: PostgreSQL returns java.sql.Date; SQLite stores ISO-8601 text.

    @Test
    void datesFromTheDriverBecomeLocalDates() {
        assertThat(typed(Date.valueOf("2026-10-03"), SqlTypeName.DATE)).isEqualTo(LocalDate.of(2026, 10, 3));
    }

    @Test
    void isoTextBecomesALocalDateAndATimeOfDayIsDropped() {
        assertThat(typed("2026-10-03", SqlTypeName.DATE)).isEqualTo(LocalDate.of(2026, 10, 3));
        assertThat(typed("2026-10-03 14:30:00", SqlTypeName.DATE)).isEqualTo(LocalDate.of(2026, 10, 3));
    }

    @Test
    void aDateThatIsNotIsoTextIsShownAsStored() {
        assertThat(typed("N/A", SqlTypeName.DATE)).isEqualTo("N/A");
        assertThat(typed("", SqlTypeName.DATE)).isEqualTo("");
        assertThat(typed("03/10/2026", SqlTypeName.DATE)).isEqualTo("03/10/2026");
        // Unix time: seconds or milliseconds cannot be told apart, so it is not guessed.
        assertThat(typed(1759449600L, SqlTypeName.DATE)).isEqualTo(1759449600L);
    }

    // TIMESTAMP

    @Test
    void timestampsFromTheDriverBecomeLocalDateTimes() {
        assertThat(typed(Timestamp.valueOf("2026-10-03 14:30:00"), SqlTypeName.TIMESTAMP))
                .isEqualTo(LocalDateTime.of(2026, 10, 3, 14, 30));
    }

    @Test
    void isoTextBecomesALocalDateTimeWithASpaceOrAT() {
        assertThat(typed("2026-10-03 14:30:00", SqlTypeName.TIMESTAMP)).isEqualTo(LocalDateTime.of(2026, 10, 3, 14, 30));
        assertThat(typed("2026-10-03T14:30:00", SqlTypeName.TIMESTAMP)).isEqualTo(LocalDateTime.of(2026, 10, 3, 14, 30));
        assertThat(typed("2026-10-03 14:30:00.250", SqlTypeName.TIMESTAMP))
                .isEqualTo(LocalDateTime.of(2026, 10, 3, 14, 30, 0, 250_000_000));
    }

    @Test
    void aTimestampThatIsNotIsoDateTimeTextIsShownAsStored() {
        assertThat(typed("2026-10-03", SqlTypeName.TIMESTAMP)).isEqualTo("2026-10-03");
        assertThat(typed("yesterday", SqlTypeName.TIMESTAMP)).isEqualTo("yesterday");
        assertThat(typed(1759449600L, SqlTypeName.TIMESTAMP)).isEqualTo(1759449600L);
    }

    // TIME

    @Test
    void timesFromTheDriverBecomeLocalTimes() {
        assertThat(typed(Time.valueOf("14:30:00"), SqlTypeName.TIME)).isEqualTo(LocalTime.of(14, 30));
    }

    @Test
    void isoTextBecomesALocalTime() {
        assertThat(typed("14:30:00", SqlTypeName.TIME)).isEqualTo(LocalTime.of(14, 30));
        assertThat(typed("14:30", SqlTypeName.TIME)).isEqualTo(LocalTime.of(14, 30));
    }

    @Test
    void aTimeThatIsNotIsoTextIsShownAsStored() {
        assertThat(typed("teatime", SqlTypeName.TIME)).isEqualTo("teatime");
    }

    // Text and everything else

    @Test
    void textColumnsGiveText() {
        assertThat(typed("Completed", SqlTypeName.VARCHAR)).isEqualTo("Completed");
        assertThat(typed("A", SqlTypeName.CHAR)).isEqualTo("A");
        assertThat(typed(42L, SqlTypeName.VARCHAR)).isEqualTo("42");
    }

    @Test
    void otherTypesPassThroughUnchanged() {
        byte[] bytes = {1, 2, 3};
        assertThat(typed(bytes, SqlTypeName.VARBINARY)).isSameAs(bytes);
        Object any = new Object();
        assertThat(typed(any, SqlTypeName.ANY)).isSameAs(any);
    }
}
