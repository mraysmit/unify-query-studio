package dev.mars.querystudio.server;

import dev.mars.querystudio.server.application.Problem;
import dev.mars.querystudio.server.application.design.DesignEdits;
import dev.mars.querystudio.server.application.design.DesignJson;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;

class GridEditsTest {
    private final ObjectMapper json = new ObjectMapper();
    private DesignJson grid = new DesignJson(
            List.of(new DesignJson.SourceJson("C", List.of("Customers")), new DesignJson.SourceJson("O", List.of("Orders"))),
            List.of(), List.of(), List.of(Map.of(), Map.of()), false, false, null, false, Map.of(), null, false, false, List.of());

    private DesignEdits.Result apply(String text) {
        var edit = json.readValue(text, DesignEdits.Edit.class);
        var result = DesignEdits.apply(new DesignEdits.Request(0L, grid, edit), Map.of(
                "C", Map.of("name", "VARCHAR", "city", "VARCHAR", "customer_id", "INTEGER"),
                "O", Map.of("total", "DECIMAL", "customer_id", "INTEGER")));
        grid = result.design();
        return result;
    }

    private void refused(String edit, String message) {
        assertThatExceptionOfType(Problem.class).isThrownBy(() -> apply(edit))
                .withMessage(message).satisfies(p -> assertThat(p.reason).isEqualTo(Problem.Reason.INVALID_INPUT));
    }

    @Test
    void aRequestNeedsADesignAnEditAndRoomToAdvanceTheRevision() {
        assertThatExceptionOfType(Problem.class).isThrownBy(() -> DesignEdits.validate(null, null))
                .withMessage("Invalid design.");
        var totals = json.readValue("{\"action\":\"TOTALS\"}", DesignEdits.Edit.class);
        long maximum = 9_007_199_254_740_991L;
        var valid = new DesignEdits.Request(maximum - 1, grid, totals);
        assertThat(DesignEdits.apply(valid, Map.of()).revision()).isEqualTo(maximum);
        for (var request : new DesignEdits.Request[]{
                null, new DesignEdits.Request(null, grid, totals), new DesignEdits.Request(-1L, grid, totals),
                new DesignEdits.Request(maximum, grid, totals), new DesignEdits.Request(0L, null, totals),
                new DesignEdits.Request(0L, grid, null), new DesignEdits.Request(0L, grid, json.readValue("{}", DesignEdits.Edit.class))}) {
            assertThatExceptionOfType(Problem.class).isThrownBy(() -> DesignEdits.apply(request, Map.of()))
                    .withMessage("Supply a design, revision and edit.");
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            joins    | null
            joins    | [null]
            joins    | [{}]
            joins    | [{"left":{}}]
            columns  | null
            columns  | [null]
            columns  | [{}]
            columns  | [{"id":"a"},{"id":"a"}]
            sources  | null
            sources  | [null]
            sources  | [{}]
            sources  | [{"alias":"C"}]
            sources  | [{"alias":"C","table":[]}]
            sources  | [{"alias":"C","table":[null]}]
            criteria | null
            criteria | [null]
            criteria | [{"k1":null}]
            """)
    void incompleteDesignsAreRefusedBeforeEditing(String property, String value) {
        var design = (ObjectNode) json.valueToTree(grid);
        design.set(property, json.readTree(value));
        var malformed = json.treeToValue(design, DesignJson.class);
        assertThatExceptionOfType(Problem.class).isThrownBy(() -> DesignEdits.validate(malformed, null))
                .withMessage("Invalid design.");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            {"action":"TYPE","lastColumn":-1}                      | Invalid column sequence.
            {"action":"TYPE","lastColumn":2147483647}              | Invalid column sequence.
            {"action":"ADD_SOURCE"}                                | Unknown grid action.
            {"action":"ADD_FIELDS","source":"C"}                   | Choose a source and its fields.
            {"action":"ADD_FIELDS","source":"C","fields":[]}       | Choose a source and its fields.
            {"action":"ADD_FIELDS","source":"X","fields":["name"]} | Choose a source and its fields.
            {"action":"ADD_FIELDS","source":"C","fields":["name",null]} | Choose a field.
            {"action":"ADD_FIELDS","source":"C","fields":[""]}     | Choose a field.
            {"action":"PARAMETER"}                                 | Supply a parameter name.
            {"action":"PARAMETER","source":"  "}                   | Supply a parameter name.
            """)
    void invalidGridCommandsAreRefused(String edit, String message) {
        refused(edit, message);
    }

    @Test
    void columnSequencesIgnoreLegacyAndOutOfRangeIds() {
        var legacy = json.readValue("""
                {"columns":[{"id":"legacy"},{"id":"k2147483648"},{"id":"k12"}]}
                """, DesignJson.class);
        assertThat(legacy.sequence(0)).isEqualTo(12);
        assertThat(legacy.sequence(19)).isEqualTo(19);
    }

    @Test
    void totalsKeepTheirGridNamesAcrossConversionToTheEngine() {
        var totals = List.of("GROUP_BY", "WHERE", "EXPRESSION", "SUM", "AVG", "MIN", "MAX", "COUNT", "STDEV", "VAR");
        var columns = totals.stream().map(total -> new DesignJson.ColumnJson(total, "O", "total", null,
                null, total, null, !total.equals("WHERE"), null)).toList();
        var design = new DesignJson(grid.sources(), grid.joins(), columns, grid.criteria(), true, false,
                null, false, Map.of(), null, false, false, List.of());
        assertThat(DesignJson.from(design.toDesignView()).columns()).extracting(DesignJson.ColumnJson::total)
                .containsExactlyElementsOf(totals);
        assertThat(design.withSaved(Map.of(), true).crosstab()).isFalse();
    }

    @Test
    void emptyAndPartiallySpecifiedColumnsCannotBeSummed() {
        grid = json.readValue("""
                {"sources":[{"alias":"O","table":["Orders"]}],"joins":[],"criteria":[{}],"totals":true,
                 "columns":[{"id":"k1"},{"id":"k2","table":"O"}]}
                """, DesignJson.class);
        for (String id : List.of("k1", "k2")) {
            refused("""
                    {"action":"TOTAL","column":"%s","text":"SUM"}
                    """.formatted(id), "Choose a total available for this field.");
        }
    }

    @Test
    void totalsApplyToEveryFieldInTheBatch() {
        apply("{\"action\":\"TOTALS\"}");
        apply("{\"action\":\"ADD_FIELDS\",\"source\":\"C\",\"fields\":[\"city\",\"name\"]}");
        assertThat(grid.columns()).extracting(DesignJson.ColumnJson::total).containsExactly("GROUP_BY", "GROUP_BY");
        assertThat(grid.columns()).extracting(DesignJson.ColumnJson::id).containsExactly("k1", "k2");
    }

    @Test
    void criteriaHaveABoundedRowNumberAndClearingTheLastRowKeepsEarlierValues() {
        apply("{\"action\":\"TYPE\",\"text\":\"C.city\"}");
        for (var action : List.of("CRITERIA", "INSERT_ROW", "DELETE_ROW")) {
            refused(json.writeValueAsString(Map.of("action", action, "column", "k1")), "Invalid criteria row.");
            refused(json.writeValueAsString(Map.of("action", action, "column", "k1", "row", 1024)), "Invalid criteria row.");
        }
        assertThat(apply("{\"action\":\"DELETE_ROW\",\"row\":1023}").changed()).isFalse();
        apply("{\"action\":\"CRITERIA\",\"column\":\"k1\",\"row\":0,\"text\":\"Paris\"}");
        apply("{\"action\":\"CRITERIA\",\"column\":\"k1\",\"row\":1023,\"text\":\"Lyon\"}");
        assertThat(grid.criteria()).hasSize(1024);
        assertThat(grid.criteria().getLast()).containsEntry("k1", "Lyon");
        apply("{\"action\":\"CRITERIA\",\"column\":\"k1\",\"row\":1023}");
        assertThat(grid.criteria().getLast()).isEmpty();
        assertThat(grid.criteria().getFirst()).containsEntry("k1", "Paris");
    }

    @Test
    void joinsNeedCompleteEndpointsAndValidSourcesAndTypes() {
        for (var incomplete : List.of("null", "{\"column\":\"customer_id\"}", "{\"source\":\"C\"}")) {
            String complete = "{\"source\":\"O\",\"column\":\"customer_id\"}";
            String join = "{\"action\":\"JOIN\",\"left\":%s,\"right\":%s}";
            refused(join.formatted(incomplete, complete), "Choose both ends of the join.");
            refused(join.formatted(complete, incomplete), "Choose both ends of the join.");
        }
        String join = """
                {"action":"JOIN","left":{"source":"C","column":"customer_id"},
                "right":{"source":"O","column":"customer_id"}}
                """;
        refused(join.replace("\"O\"", "\"X\""), "Choose a source.");
        refused("{\"action\":\"REMOVE_SOURCE\",\"source\":\"X\"}", "Choose a source.");
        apply(join);
        refused("{\"action\":\"REMOVE_JOIN\",\"row\":-1}", "Choose a join.");
        refused("{\"action\":\"JOIN_TYPE\",\"row\":1}", "Choose a join.");
        refused("{\"action\":\"JOIN_TYPE\",\"row\":0,\"text\":\"CROSS\"}", "Invalid join type.");
        assertThat(grid.joins().getFirst().type()).isEqualTo("INNER");
        apply("{\"action\":\"REMOVE_SOURCE\",\"source\":\"O\"}");
        assertThat(grid.joins()).isEmpty();
    }

    @Test
    void emptyEditsAndMovingPastEitherEndDoNotAdvanceTheRevision() {
        assertThat(apply("{\"action\":\"TYPE\",\"text\":\"   \"}").changed()).isFalse();
        apply("{\"action\":\"TYPE\",\"text\":\"C.city\"}");
        for (int step : new int[]{-1, 1}) {
            var result = apply(json.writeValueAsString(Map.of("action", "MOVE", "column", "k1", "step", step)));
            assertThat(result.changed()).isFalse();
            assertThat(result.revision()).isZero();
        }
    }

    @Test
    void tableChangesPreserveWildcardsAndExpressionsAndAnAliasDoesNotChangeTheExpression() {
        apply("{\"action\":\"TYPE\",\"text\":\"C.*\"}");
        apply("{\"action\":\"TABLE\",\"column\":\"k1\",\"text\":\"O\"}");
        assertThat(grid.columns().getFirst().field()).isEqualTo("*");
        apply("{\"action\":\"TYPE\",\"text\":\"X.name\"}");
        apply("{\"action\":\"TABLE\",\"column\":\"k2\",\"text\":\"C\"}");
        apply("{\"action\":\"ALIAS\",\"column\":\"k2\",\"text\":\"Label\"}");
        var expression = grid.columns().getLast();
        assertThat(expression.field()).isNull();
        assertThat(expression.expression()).isEqualTo("X.name");
        assertThat(expression.alias()).isEqualTo("Label");
        apply("{\"action\":\"TYPE\",\"text\":\"C.customer_id\"}");
        apply("{\"action\":\"TABLE\",\"column\":\"k3\",\"text\":\"O\"}");
        assertThat(grid.columns().getLast().table()).isEqualTo("O");
        assertThat(grid.columns().getLast().field()).isEqualTo("customer_id");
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
        for (var value : List.of("lots","-3","150%","0%","1.5","00","2147483648","9999999999999","1".repeat(65))) {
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
        apply("{\"action\":\"SHOW\",\"column\":\"k1\",\"enabled\":false}");
        apply("{\"action\":\"SHOW\",\"column\":\"k1\",\"enabled\":true}");
        assertThat(grid.columns().getFirst().show()).isTrue();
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
        apply("{\"action\":\"UNIQUE_VALUES\",\"enabled\":false}");
        assertThat(grid.uniqueRecords()).isTrue();
        apply("{\"action\":\"UNIQUE_RECORDS\",\"enabled\":false}");
        assertThat(grid.uniqueRecords()).isFalse();
        apply("""
                {"action":"PARAMETER","source":"amount","text":"DECIMAL"}
                """);
        assertThat(grid.parameterTypes()).containsEntry("amount","DECIMAL");
    }

    @Test
    void joinsAreBoundToDistinctSourcesAndRemovedAlongWithTheirSource() {
        grid = new DesignJson(List.of(grid.sources().getFirst(), grid.sources().getLast(),
                new DesignJson.SourceJson("O2", List.of("Orders"))), grid.joins(), grid.columns(), grid.criteria(),
                false, false, null, false, Map.of(), null, false, false, List.of());
        String join = """
                {"action":"JOIN","left":{"source":"C","column":"customer_id"},
                "right":{"source":"O","column":"customer_id"},"text":"INNER"}
                """;
        assertThatThrownBy(() -> apply(join.replace("\"O\"", "\"C\""))).isInstanceOf(Problem.class);
        apply(join);
        apply(join.replace("\"C\"", "\"O2\""));
        var unrelated = grid.joins().getLast();
        apply("""
                {"action":"REMOVE_SOURCE","source":"C"}
                """);
        assertThat(grid.joins()).containsExactly(unrelated);
        assertThat(grid.sources()).extracting(DesignJson.SourceJson::alias).containsExactly("O", "O2");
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
