package dev.mars.querystudio.engine.compiler;

import org.apache.calcite.jdbc.JavaTypeFactoryImpl;
import org.apache.calcite.sql.type.SqlTypeName;
import org.apache.calcite.util.TimeString;
import org.apache.calcite.util.TimestampString;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class QueryParameterTest {
    private static QueryParameter parameter(SqlTypeName type) {
        return new QueryParameter("input", new JavaTypeFactoryImpl().createSqlType(type));
    }

    @Test
    void booleansAcceptJsonAndTrimmedText() {
        var flag = parameter(SqlTypeName.BOOLEAN);
        assertThat(flag.convert(true)).isEqualTo(true);
        assertThat(flag.convert(" FaLsE ")).isEqualTo(false);
        assertThat(flag.convert(null)).isNull();
    }

    @Test
    void timesKeepSecondsEvenWhenTheyAreZero() {
        var time = parameter(SqlTypeName.TIME);
        assertThat(time.convert("14:30:00")).isEqualTo(new TimeString("14:30:00"));
        assertThat(time.convert("14:30:01.125")).isEqualTo(new TimeString("14:30:01.125"));
    }

    @Test
    void timestampsAcceptBothIsoAndSqlSeparators() {
        var stamp = parameter(SqlTypeName.TIMESTAMP);
        assertThat(stamp.convert("2026-12-01T00:00")).isEqualTo(new TimestampString("2026-12-01 00:00:00"));
        assertThat(stamp.convert("2026-12-01 09:08:07.123")).isEqualTo(new TimestampString("2026-12-01 09:08:07.123"));
    }

    @ParameterizedTest
    @CsvSource({"BOOLEAN,yes,true or false", "DATE,2026-02-29,a date", "TIME,24:01,a time",
            "TIMESTAMP,2026-01-01,a date and time"})
    void invalidInputNamesTheParameterAndExpectedType(SqlTypeName type, String input, String expected) {
        assertThatThrownBy(() -> parameter(type).convert(input)).isInstanceOfSatisfying(ParameterException.class,
                e -> assertThat(e.parameter()).isEqualTo("input")).hasMessageContaining(expected);
    }
}
