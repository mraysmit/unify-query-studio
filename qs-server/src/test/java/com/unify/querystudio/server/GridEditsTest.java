package com.unify.querystudio.server;

import com.unify.querystudio.server.application.Problem;
import com.unify.querystudio.server.application.design.DesignEdits;
import com.unify.querystudio.server.application.design.DesignJson;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;

class GridEditsTest {
    private final ObjectMapper json = new ObjectMapper();
    private DesignJson grid = new DesignJson(
            List.of(new DesignJson.SourceJson("C", List.of("Customers")), new DesignJson.SourceJson("O", List.of("Orders"))),
            List.of(), List.of(), List.of(Map.of(), Map.of()), false, false, null, false, Map.of(), null, false, false, List.of());

    private void apply(String text) {
        var edit = json.readValue(text, DesignEdits.Edit.class);
        grid = DesignEdits.apply(new DesignEdits.Request(0L, grid, edit), Map.of(
                "C", Map.of("name", "VARCHAR", "city", "VARCHAR", "customer_id", "INTEGER"),
                "O", Map.of("total", "DECIMAL", "customer_id", "INTEGER"))).design();
    }

    @Test
    void changingTheFieldRetainsCompatibleTotalsAndClearsIncompatibleOnes() {
        apply("""
                {"action":"TYPE","text":"O.total"}
                """);
        apply("""
                {"action":"TOTALS"}
                """);
        apply("""
                {"action":"TOTAL","column":"k1","text":"SUM"}
                """);
        apply("""
                {"action":"FIELD","column":"k1","text":"O.total * 2"}
                """);
        assertThat(grid.columns().getFirst().total()).isEqualTo("SUM");
        apply("""
                {"action":"FIELD","column":"k1","text":"C.name"}
                """);
        assertThat(grid.columns().getFirst().total()).isEqualTo("GROUP_BY");
        apply("""
                {"action":"TOTAL","column":"k1","text":"COUNT"}
                """);
        apply("""
                {"action":"TABLE","column":"k1","text":"O"}
                """);
        assertThat(grid.columns().getFirst().total()).isEqualTo("COUNT");
    }

    @Test
    void optionsAreParsedInJavaAndBadLimitsLeaveTheLastSelectionIntact() {
        apply("""
                {"action":"TOP_VALUES","text":" 12.5 % "}
                """);
        assertThat(grid.topPercent()).isEqualByComparingTo("12.5");
        apply("""
                {"action":"TOP_VALUES","text":".07"}
                """);
        assertThat(grid.topPercent()).isEqualByComparingTo("7");
        apply("""
                {"action":"TOP_VALUES","text":"3"}
                """);
        assertThat(grid.topValues()).isEqualTo(3);
        assertThat(grid.topPercent()).isNull();
        for (var value : List.of("lots","-3","150%","0%","1.5","9999999999999")) {
            assertThatThrownBy(() -> apply(json.writeValueAsString(Map.of("action","TOP_VALUES","text",value))))
                    .isInstanceOf(Problem.class);
            assertThat(grid.topValues()).isEqualTo(3);
        }
        for (var all : List.of("All","0","")) {
            apply(json.writeValueAsString(Map.of("action","TOP_VALUES","text",all)));
            assertThat(grid.topValues()).isNull();
            assertThat(grid.topPercent()).isNull();
        }
        apply("""
                {"action":"HEADINGS","text":" 'Completed', 'It''s, here',3 ,, DATE '2026-11-01' "}
                """);
        assertThat(grid.columnHeadings()).containsExactly("'Completed'", "'It''s, here'", "3", "DATE '2026-11-01'");
        apply("""
                {"action":"OUTPUT_ALL","enabled":true}
                """);
        assertThat(grid.outputAllFields()).isTrue();
        assertThat(grid.columnHeadings()).hasSize(4);
    }

    @Test
    void typedColumnsUseUnambiguousFieldsAndPreserveAliasesCriteriaAndIdentity() {
        apply("""
                {"action":"TYPE","text":"Home: C.city"}
                """);
        apply("""
                {"action":"TYPE","text":"customer_id"}
                """);
        assertThat(grid.columns().getFirst().field()).isEqualTo("city");
        assertThat(grid.columns().getFirst().alias()).isEqualTo("Home");
        assertThat(grid.columns().getLast().expression()).isEqualTo("customer_id");
        apply("""
                {"action":"CRITERIA","row":0,"column":"k1","text":"Seattle"}
                """);
        apply("""
                {"action":"MOVE","column":"k1","step":1}
                """);
        assertThat(grid.columns().getLast().id()).isEqualTo("k1");
        assertThat(grid.criteria().getFirst()).containsEntry("k1", "Seattle");
        apply("""
                {"action":"TABLE","column":"k1","text":"O"}
                """);
        assertThat(grid.columns().getLast().field()).isNull();
        apply("""
                {"action":"REMOVE_COLUMN","column":"k1"}
                """);
        assertThat(grid.criteria().getFirst()).isEmpty();
    }

    @Test
    void aggregateModesUniqueOptionsAndParameterDeclarationsAreServerDecisions() {
        apply("""
                {"action":"TYPE","text":"total"}
                """);
        apply("""
                {"action":"CROSSTAB"}
                """);
        assertThat(grid.totals()).isTrue();
        apply("""
                {"action":"TOTAL","column":"k1","text":"WHERE"}
                """);
        assertThat(grid.columns().getFirst().show()).isFalse();
        assertThatThrownBy(() -> apply("""
                {"action":"SHOW","column":"k1","enabled":true}
                """)).isInstanceOf(Problem.class);
        apply("""
                {"action":"TOTALS"}
                """);
        assertThat(grid.crosstab()).isFalse();
        apply("""
                {"action":"UNIQUE_VALUES","enabled":true}
                """);
        apply("""
                {"action":"UNIQUE_RECORDS","enabled":true}
                """);
        assertThat(grid.uniqueValues()).isFalse();
        apply("""
                {"action":"PARAMETER","source":"amount","text":"DECIMAL"}
                """);
        assertThat(grid.parameterTypes()).containsEntry("amount","DECIMAL");
    }

    @Test
    void joinsAreBoundToDistinctSourcesAndRemovedAlongWithTheirSource() {
        String join = """
                {"action":"JOIN","left":{"source":"C","column":"customer_id"},
                "right":{"source":"O","column":"customer_id"},"text":"INNER"}
                """;
        assertThatThrownBy(() -> apply(join.replace("\"O\"", "\"C\""))).isInstanceOf(Problem.class);
        apply(join);
        assertThat(grid.joins()).hasSize(1);
        apply("""
                {"action":"REMOVE_SOURCE","source":"C"}
                """);
        assertThat(grid.joins()).isEmpty();
        assertThat(grid.sources()).hasSize(1);
    }

    @Test
    void removingTheLastColumnDoesNotAllowALateEditToReachItsReplacement() {
        apply("""
                {"action":"ADD_FIELDS","source":"C","fields":["city","name"]}
                """);
        apply("""
                {"action":"REMOVE_COLUMN","column":"k2"}
                """);
        apply("""
                {"action":"ADD_FIELDS","source":"O","fields":["total"],"lastColumn":2}
                """);
        assertThat(grid.columns().getLast().id()).isEqualTo("k3");
        assertThatThrownBy(() -> apply("""
                {"action":"CRITERIA","column":"k2","row":0,"text":"Seattle"}
                """)).isInstanceOf(Problem.class);
    }

    @Test
    void droppingAColumnOnItselfDoesNotInvalidateResultsOrAdvanceTheRevision() {
        apply("""
                {"action":"ADD_FIELDS","source":"C","fields":["name","city"]}
                """);
        var edit = json.readValue("""
                {"action":"MOVE","column":"k1","before":"k1"}
                """, DesignEdits.Edit.class);
        var unchanged = DesignEdits.apply(new DesignEdits.Request(6L, grid, edit), Map.of());
        assertThat(unchanged.revision()).isEqualTo(6);
        assertThat(unchanged.design()).isEqualTo(grid);
    }

    @Test
    void replayTheSameBrowserTraceAgainstJava() throws java.io.IOException {
        try (var stream = getClass().getResourceAsStream("/grid-trace.json")) {
            assertThat(stream).isNotNull();
            for (var step : json.readTree(stream)) apply(step.path("command").toString());
        }
        assertThat(grid.columns()).extracting(DesignJson.ColumnJson::id).containsExactly("k1","k3","k2");
        assertThat(grid.columns()).extracting(DesignJson.ColumnJson::field).containsExactly("city","total","name");
        assertThat(grid.columns().get(1).alias()).isEqualTo("Revenue");
        assertThat(grid.criteria().get(1)).containsEntry("k1","'Seattle'");
        assertThat(grid.parameterTypes()).containsEntry("amount","DECIMAL");
        assertThat(grid.totals() && grid.uniqueRecords() && !grid.uniqueValues()).isTrue();
        assertThat(grid.joins().getFirst().right().source()).isEqualTo("O");
    }
}
