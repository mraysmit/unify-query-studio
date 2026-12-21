package com.unify.querystudio.server.application.design;

import com.unify.querystudio.server.application.Problem;
import com.unify.querystudio.server.application.design.DesignJson.ColumnJson;

import java.util.*;

/** Immutable grid transitions. Cell references use stable column IDs, independent of visual order. */
public final class DesignEdits {
    private DesignEdits() {}

    public static DesignJson addFields(DesignJson d, String alias, List<String> fields, String before) {
        if (fields == null || fields.isEmpty() || d.sources().stream().noneMatch(s -> s.alias().equals(alias)))
            throw invalid("Choose a source and its fields.");
        var columns = new ArrayList<>(d.columns());
        int at = before == null ? columns.size() : index(d, before);
        var ids = new HashSet<String>();
        columns.forEach(c -> ids.add(c.id()));
        int number = 0;
        for (String field : fields) {
            if (field == null || field.isEmpty()) throw invalid("Choose a field.");
            while (!ids.add("k" + ++number)) { /* skip IDs in use */ }
            columns.add(at++, new ColumnJson("k" + number, alias, field, null, null,
                    Boolean.TRUE.equals(d.totals()) ? "GROUP_BY" : null, null, true, null));
        }
        return copy(d, columns, d.criteria(), d.totals(), d.crosstab());
    }

    public static DesignJson totals(DesignJson d) {
        boolean enabled = !Boolean.TRUE.equals(d.totals());
        var columns = d.columns().stream().map(c -> new ColumnJson(c.id(), c.table(), c.field(), c.expression(),
                c.alias(), enabled ? "GROUP_BY" : null, c.sort(), c.show(), null)).toList();
        return copy(d, columns, d.criteria(), enabled, false);
    }

    public static DesignJson criteria(DesignJson d, int row, String id, String text) {
        index(d, id);
        if (row < 0 || row > 1023) throw invalid("Invalid criteria row.");
        var rows = new ArrayList<>(d.criteria());
        while (rows.size() <= row) rows.add(Map.of());
        var cells = new LinkedHashMap<>(rows.get(row));
        if (text == null || text.isEmpty()) cells.remove(id);
        else cells.put(id, text);
        rows.set(row, Map.copyOf(cells));
        return copy(d, d.columns(), rows, d.totals(), d.crosstab());
    }

    private static int index(DesignJson design, String id) {
        for (int i = 0; i < design.columns().size(); i++)
            if (design.columns().get(i).id().equals(id)) return i;
        throw invalid("Choose a grid column.");
    }

    private static Problem invalid(String message) {
        return new Problem(Problem.Reason.INVALID_INPUT, message);
    }

    private static DesignJson copy(DesignJson d, List<ColumnJson> columns, List<Map<String,String>> rows,
                                   Boolean totals, Boolean crosstab) {
        return new DesignJson(d.sources(), d.joins(), List.copyOf(columns), List.copyOf(rows), totals,
                d.uniqueValues(), d.topValues(), d.outputAllFields(), d.parameterTypes(), d.topPercent(),
                d.uniqueRecords(), crosstab, d.columnHeadings());
    }
}
