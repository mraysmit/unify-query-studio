package dev.mars.querystudio.engine.design;

import org.apache.calcite.sql.JoinType;
import org.apache.calcite.sql.fun.SqlStdOperatorTable;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DesignViewTest {
    private final DesignView blank = DesignView.of(List.of(), List.of(), List.of());

    @Test
    void turningOffACrosstabKeepsTotalsButTurningOffTotalsEndsTheCrosstab() {
        var pivot = blank.withCrosstab(true);
        assertThat(pivot.withTotals(true)).isEqualTo(pivot);
        assertThat(pivot.withTotals(false)).isEqualTo(blank);
        assertThat(pivot.withCrosstab(false)).isEqualTo(blank.withTotals(true));
        assertThat(blank.withCrosstab(false)).isEqualTo(blank);
    }

    @Test
    void turningOffUniqueRecordsPreservesUniqueValues() {
        var distinct = blank.withUniqueValues(true);
        assertThat(distinct.withUniqueRecords(false)).isEqualTo(distinct);
        assertThat(distinct.withUniqueRecords(true)).isEqualTo(blank.withUniqueRecords(true));
    }

    @Test
    void switchingTopValuesUnitsClearsTheOldLimit() {
        var limited = blank.withTopValues(5);
        var percent = limited.withTopPercent(BigDecimal.TEN);
        assertThat(percent.topValues()).isNull();
        assertThat(percent.withTopValues(5)).isEqualTo(limited);
        assertThatThrownBy(() -> new DesignView(List.of(), List.of(), List.of(), false, false,
                5, false, BigDecimal.TEN)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Top Values");
    }

    @Test
    void unsupportedJoinAndAggregateKindsCannotEnterTheGrid() {
        assertThatThrownBy(() -> new JoinLine("a", "id", "b", "id", JoinType.FULL))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("FULL");
        assertThatThrownBy(() -> Total.aggregate(SqlStdOperatorTable.VAR_POP))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("VAR_POP");
    }
}
