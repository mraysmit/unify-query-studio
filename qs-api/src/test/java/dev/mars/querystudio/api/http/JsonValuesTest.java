package dev.mars.querystudio.api.http;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class JsonValuesTest {
    @Test
    void onlyIntegersInTheJavaScriptSafeRangeStayNumbers() {
        long limit = (1L << 53) - 1;
        for (long number : new long[]{-limit, 0, limit})
            assertThat(JsonValues.of(number)).isEqualTo(number);
        for (long number : new long[]{Long.MIN_VALUE, -limit - 1, limit + 1, Long.MAX_VALUE})
            assertThat(JsonValues.of(number)).isEqualTo(Long.toString(number));
    }

    @Test
    void nullAndBinaryValuesStayDistinct() {
        assertThat(JsonValues.of(null)).isNull();
        assertThat(JsonValues.of(new byte[0])).isEqualTo("(0 bytes)");
        assertThat(JsonValues.of(new byte[3])).isEqualTo("(3 bytes)");
    }
}
