package com.unify.querystudio.server.application.design;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Read-only menu data. Alias and field order follow the canvas and the catalog respectively. */
public record GridChoices(List<Source> sources, List<String> qualified, List<String> expression, List<String> other) {
    public record Request(List<DesignJson.SourceJson> sources) {}
    public record Source(String alias, List<String> fields, Map<String, List<String>> totals) {}

    private static final Set<String> NUMERIC = Set.of("TINYINT", "SMALLINT", "INTEGER", "BIGINT", "DECIMAL",
            "NUMERIC", "FLOAT", "REAL", "DOUBLE");
    private static final List<String> ALL = List.of("GROUP_BY", "SUM", "AVG", "MIN", "MAX", "COUNT",
            "STDEV", "VAR", "EXPRESSION", "WHERE");
    private static final List<String> BASIC = List.of("GROUP_BY", "MIN", "MAX", "COUNT", "EXPRESSION", "WHERE");

    private static List<String> totals(String type) {
        return type != null && NUMERIC.contains(type) ? ALL : BASIC;
    }

    static List<String> totals(DesignJson.ColumnJson column, Map<String, Map<String, String>> types) {
        if (column.expression() != null) return ALL;
        var source = column.table() == null ? null : types.get(column.table());
        return totals(source == null || column.field() == null ? null : source.get(column.field()));
    }

    static GridChoices from(Map<String, Map<String, String>> types) {
        var sources = new ArrayList<Source>();
        var qualified = new ArrayList<String>();
        types.forEach((alias, columns) -> {
            var fields = new ArrayList<String>();
            var options = new LinkedHashMap<String, List<String>>();
            fields.add(alias + ".*");
            qualified.add(alias + ".*");
            columns.forEach((field, type) -> {
                fields.add(field);
                qualified.add(alias + "." + field);
                options.put(field, totals(type));
            });
            sources.add(new Source(alias, List.copyOf(fields), Map.copyOf(options)));
        });
        return new GridChoices(List.copyOf(sources), List.copyOf(qualified), ALL, BASIC);
    }
}
