package dev.mars.querystudio.server.application.queries;

import dev.mars.querystudio.server.application.Problem;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Rebuild the portable V1 layout. Runtime parameters, credentials and UI handles never belong here. */
final class ProjectLayout {
    private static final Set<String> TYPES = Set.of("VARCHAR", "INTEGER", "BIGINT", "DECIMAL", "DOUBLE",
            "DATE", "TIME", "TIMESTAMP", "BOOLEAN");

    private ProjectLayout() {}

    static Map<String, Object> portable(Map<String, Object> input) {
        if (input == null) return null;
        var result = new LinkedHashMap<String, Object>();
        if (input.containsKey("sources")) {
            var sources = new LinkedHashMap<String, Object>();
            object(input.get("sources")).forEach((name, source) -> {
                var card = object(source);
                var position = new LinkedHashMap<String, Object>();
                position.put("x", dimension(card.get("x"), 0));
                position.put("y", dimension(card.get("y"), 0));
                if (card.containsKey("w") || card.containsKey("h")) {
                    position.put("w", dimension(card.get("w"), 1));
                    position.put("h", dimension(card.get("h"), 1));
                }
                sources.put(text(name), position);
            });
            result.put("sources", sources);
        }
        if (input.containsKey("columns")) {
            result.put("columns", array(input.get("columns")).stream()
                    .map(value -> value == null ? null : dimension(value, 1)).toList());
        }
        if (input.containsKey("columnProps")) {
            result.put("columnProps", array(input.get("columnProps")).stream().map(ProjectLayout::properties).toList());
        }
        if (input.containsKey("parameters")) {
            var parameters = new LinkedHashMap<String, String>();
            object(input.get("parameters")).forEach((name, type) -> {
                if (text(name).isBlank() || !TYPES.contains(text(type))) throw invalid();
                parameters.put(text(name), text(type));
            });
            result.put("parameters", parameters);
        }
        if (input.containsKey("view")) {
            String view = text(input.get("view"));
            if (!view.equals("sql") && !view.equals("design")) throw invalid();
            result.put("view", view);
        }
        if (input.containsKey("headingsFromData")) {
            if (!(input.get("headingsFromData") instanceof Boolean headings)) throw invalid();
            result.put("headingsFromData", headings);
        }
        return result;
    }

    private static Map<String, Object> properties(Object value) {
        if (value == null) return null;
        var source = object(value);
        var result = new LinkedHashMap<String, Object>();
        for (String key : List.of("caption", "description", "format")) {
            if (source.containsKey(key)) result.put(key, text(source.get(key)));
        }
        if (source.containsKey("decimals")) {
            var n = dimension(source.get("decimals"), 0);
            if (n.doubleValue() != n.intValue() || n.intValue() > 20) throw invalid();
            result.put("decimals", n.intValue());
        }
        return result;
    }

    private static Number dimension(Object value, int min) {
        if (value instanceof Number n && n.doubleValue() >= min && n.doubleValue() <= 9007199254740991L) return n;
        throw invalid();
    }

    private static String text(Object value) {
        if (value instanceof String s) return s;
        throw invalid();
    }

    private static Map<?, ?> object(Object value) {
        if (value instanceof Map<?, ?> map) return map;
        throw invalid();
    }

    private static List<?> array(Object value) {
        if (value instanceof List<?> list) return list;
        throw invalid();
    }

    private static Problem invalid() {
        return new Problem(Problem.Reason.INVALID_INPUT, "Invalid project layout.");
    }
}
