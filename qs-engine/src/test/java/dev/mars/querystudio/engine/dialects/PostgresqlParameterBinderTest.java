package dev.mars.querystudio.engine.dialects;

import dev.mars.querystudio.testkit.NorthstarPostgres;
import org.apache.calcite.jdbc.JavaTypeFactoryImpl;
import org.apache.calcite.rel.type.RelDataTypeFactory;
import org.apache.calcite.sql.type.SqlTypeName;
import org.apache.calcite.util.DateString;
import org.apache.calcite.util.NlsString;
import org.apache.calcite.util.TimeString;
import org.apache.calcite.util.TimestampString;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Binds the values Calcite literals carry with PostgreSQL's own types: a parameter must arrive with
 * a type PostgreSQL can compare with the column (a text parameter does not compare with a date
 * column). Checked against a real PostgreSQL with {@code pg_typeof}.
 */
class PostgresqlParameterBinderTest {

    static String url;
    final RelDataTypeFactory types = new JavaTypeFactoryImpl();
    final ParameterBinder binder = new PostgresqlParameterBinder();

    @BeforeAll
    static void northstar() {
        url = NorthstarPostgres.create();
    }

    /** The type PostgreSQL gave the bound value. */
    String typeOf(Object value, SqlTypeName type) throws Exception {
        try (Connection c = DriverManager.getConnection(url);
             PreparedStatement ps = c.prepareStatement("SELECT pg_typeof(?)::text")) {
            binder.bind(ps, 1, value, type == null ? null : types.createSqlType(type));
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getString(1);
            }
        }
    }

    /** How many rows match {@code where}, with one value bound. */
    long count(String where, Object value, SqlTypeName type) throws Exception {
        try (Connection c = DriverManager.getConnection(url);
             PreparedStatement ps = c.prepareStatement("SELECT count(*) FROM \"Orders\" WHERE " + where)) {
            binder.bind(ps, 1, value, types.createSqlType(type));
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    @Test
    void numbersBindAsNumbers() throws Exception {
        assertThat(typeOf(7, SqlTypeName.INTEGER)).isEqualTo("bigint");
        assertThat(typeOf(new BigDecimal("3.75"), SqlTypeName.INTEGER)).isEqualTo("numeric");
        assertThat(typeOf(new BigDecimal("3"), null)).isEqualTo("numeric");
        assertThat(typeOf(new BigDecimal("2.5"), SqlTypeName.DECIMAL)).isEqualTo("numeric");
        assertThat(typeOf(9_000_000_000L, SqlTypeName.BIGINT)).isEqualTo("bigint");
        assertThat(typeOf(2.5d, SqlTypeName.DOUBLE)).isEqualTo("double precision");
        assertThat(count("total >= ?", new BigDecimal("400"), SqlTypeName.DECIMAL)).isPositive()
                .isEqualTo(count("total >= ?", 400L, SqlTypeName.BIGINT));
    }

    @Test
    void wholeNumbersOfAnIntegerTypeBindAsIntegers_soFunctionsTakingThemAcceptThem() throws Exception {
        // Calcite gives an INTEGER literal's value as a BigDecimal; as numeric, SUBSTRING's position is refused.
        assertThat(typeOf(new BigDecimal("3"), SqlTypeName.INTEGER)).isEqualTo("integer");
        assertThat(typeOf(new BigDecimal("9000000000"), SqlTypeName.BIGINT)).isEqualTo("bigint");
        assertThat(count("SUBSTRING(status FROM ? FOR 4) = 'Comp'", new BigDecimal("1"), SqlTypeName.INTEGER)).isPositive();
        assertThat(typeOf(new BigDecimal("2.5"), SqlTypeName.DECIMAL)).isEqualTo("numeric"); // a decimal stays a decimal
    }

    @Test
    void textAndBooleansBindAsTextAndBoolean() throws Exception {
        assertThat(typeOf(new NlsString("O'Brien", null, null), SqlTypeName.VARCHAR)).isEqualTo("character varying");
        assertThat(typeOf(true, SqlTypeName.BOOLEAN)).isEqualTo("boolean");
        assertThat(count("status = ?", new NlsString("Completed", null, null), SqlTypeName.VARCHAR)).isPositive();
    }

    @Test
    void datesAndTimesBindAsDatesAndTimes_soTheyCompareWithDateColumns() throws Exception {
        assertThat(typeOf(new DateString("2026-11-01"), SqlTypeName.DATE)).isEqualTo("date");
        assertThat(typeOf(new TimeString("13:45:00"), SqlTypeName.TIME)).isEqualTo("time without time zone");
        assertThat(typeOf(new TimestampString("2026-11-01 13:45:00"), SqlTypeName.TIMESTAMP))
                .isEqualTo("timestamp without time zone");
        assertThat(count("order_date >= ?", new DateString("2026-11-01"), SqlTypeName.DATE)).isEqualTo(12);
    }

    @Test
    void nullBindsAsNull_andMatchesNothing() throws Exception {
        assertThat(count("total >= ?", null, SqlTypeName.INTEGER)).isZero();
        assertThat(count("order_date >= ?", null, SqlTypeName.DATE)).isZero();
    }
}
