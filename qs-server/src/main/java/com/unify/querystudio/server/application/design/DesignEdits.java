package com.unify.querystudio.server.application.design;

import com.unify.querystudio.server.application.Problem;
import com.unify.querystudio.server.application.design.DesignJson.ColumnJson;

import com.unify.querystudio.server.application.design.DesignJson.EndJson;
import com.unify.querystudio.server.application.design.DesignJson.JoinJson;
import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Pattern;

/** Immutable grid transitions. Cell references use stable column IDs, independent of visual order. */
public final class DesignEdits {
    private DesignEdits() {}

    public enum Action {
        ADD_SOURCE, RENAME_SOURCE, ADD_FIELDS, TOTALS, CRITERIA, TYPE, FIELD, TABLE, TOTAL, SHOW, SORT, ROLE, ALIAS, CROSSTAB,
        UNIQUE_VALUES, UNIQUE_RECORDS, PARAMETER, INSERT_ROW, DELETE_ROW, INSERT_COLUMN, REMOVE_COLUMN, MOVE,
        JOIN, JOIN_TYPE, REMOVE_JOIN, REMOVE_SOURCE, TOP_VALUES, HEADINGS, OUTPUT_ALL
    }
    public record Addition(List<String> table, String query, Boolean autoJoin, Integer x, Integer y) {}
    public record Card(String alias, List<DesignService.FieldInfo> fields) {}
    public record Edit(Action action, String source, List<String> fields, String column, Integer row, String text,
                       Boolean enabled, EndJson left, EndJson right, String before, Integer step, Integer lastColumn,
                       @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                       Addition add) {
        public Edit withLastColumn(int sequence) {
            return new Edit(action, source, fields, column, row, text, enabled, left, right, before, step, sequence, add);
        }
    }
    public record Request(Long revision, DesignJson design, Edit edit) {}
    public record Result(long revision, DesignJson design, boolean changed, Card added, int lastColumn) {}

    static Result result(Request request, DesignJson next, Card added) {
        boolean changed = !next.equals(request.design());
        int last = request.design().sequence(Objects.requireNonNullElse(request.edit().lastColumn(), 0));
        return new Result(request.revision() + (changed ? 1 : 0), next, changed, added, next.sequence(last));
    }

    static void validate(Request request) {
        if (request == null || request.revision() == null || request.revision() < 0
                || request.revision() >= 9007199254740991L || request.design() == null
                || request.edit() == null || request.edit().action() == null)
            throw invalid("Supply a design, revision and edit.");
        validate(request.design(), request.edit().lastColumn());
    }

    public static Result apply(Request request, Map<String, Map<String, String>> types) {
        validate(request);
        var d = request.design();
        var e = request.edit();
        DesignJson next = switch (e.action()) {
            case ADD_FIELDS -> addFields(d, e.source(), e.fields(), e.column(), e.lastColumn());
            case TOTALS -> totals(d);
            case CRITERIA -> criteria(d, e.row() == null ? -1 : e.row(), e.column(), e.text());
            default -> change(d, e, types);
        };
        return result(request, next, null);
    }

    public static void validate(DesignJson d, Integer lastColumn) {
        if (d == null || d.joins() == null || d.joins().stream().anyMatch(j -> j == null || j.left() == null || j.right() == null)
                || d.columns() == null || d.sources() == null || d.criteria() == null
                || d.columns().stream().anyMatch(c -> c == null || c.id() == null)
                || d.sources().stream().anyMatch(s -> s == null || s.alias() == null || s.table() == null
                        || s.table().isEmpty() || s.table().stream().anyMatch(Objects::isNull))
                || d.criteria().stream().anyMatch(row -> row == null || row.values().stream().anyMatch(Objects::isNull))
                || d.columns().stream().map(ColumnJson::id).distinct().count() != d.columns().size())
            throw invalid("Invalid design.");
        validateSequence(lastColumn);
    }

    static void validateSequence(Integer lastColumn) {
        if (lastColumn != null && (lastColumn < 0 || lastColumn > Integer.MAX_VALUE - 262144))
            throw invalid("Invalid column sequence.");
    }

    public static DesignJson addFields(DesignJson d, String alias, List<String> fields, String before) {
        return addFields(d, alias, fields, before, null);
    }

    private static DesignJson addFields(DesignJson d, String alias, List<String> fields, String before, Integer last) {
        if (fields == null || fields.isEmpty() || d.sources().stream().noneMatch(s -> s.alias().equals(alias)))
            throw invalid("Choose a source and its fields.");
        var columns = new ArrayList<>(d.columns());
        int at = before == null ? columns.size() : index(d, before);
        var ids = new HashSet<String>();
        columns.forEach(c -> ids.add(c.id()));
        int number = last == null ? 0 : last;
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

    private static DesignJson change(DesignJson d, Edit e, Map<String, Map<String, String>> types) {
        var columns = new ArrayList<>(d.columns());
        var sources = new ArrayList<>(d.sources());
        var rows = new ArrayList<>(d.criteria());
        var joins = new ArrayList<>(d.joins());
        var parameters = new LinkedHashMap<>(d.declaredTypes());
        boolean values = Boolean.TRUE.equals(d.uniqueValues()), records = Boolean.TRUE.equals(d.uniqueRecords());
        boolean totals = Boolean.TRUE.equals(d.totals()), cross = Boolean.TRUE.equals(d.crosstab());
        boolean on = Boolean.TRUE.equals(e.enabled());
        String text = Objects.requireNonNullElse(e.text(), "");
        int row = e.row() == null ? -1 : e.row();
        var limit = new Limit(d.topValues(), d.topPercent());
        var headings = d.columnHeadings();
        var output = d.outputAllFields();
        switch (e.action()) {
            case TOP_VALUES -> limit = limit(text.strip());
            case HEADINGS -> headings = headings(text);
            case OUTPUT_ALL -> output = on;
            case UNIQUE_VALUES -> { values = on; if (on) records = false; }
            case UNIQUE_RECORDS -> { records = on; if (on) values = false; }
            case PARAMETER -> {
                if (e.source() == null || e.source().isBlank()) throw invalid("Supply a parameter name.");
                if (text.isEmpty()) parameters.remove(e.source());
                else parameters.put(e.source(), text);
            }
            case CROSSTAB -> {
                if (!totals) columns = new ArrayList<>(totals(d).columns());
                totals = true;
                cross = !cross;
            }
            case INSERT_ROW, DELETE_ROW -> {
                if (row < 0 || row > 1023) throw invalid("Invalid criteria row.");
                if (e.action() == Action.INSERT_ROW) rows.add(Math.min(row, rows.size()), Map.of());
                else if (row < rows.size()) {
                    if (rows.size() > 2) rows.remove(row);
                    else rows.set(row, Map.of());
                }
            }
            case REMOVE_SOURCE -> {
                if (!sources.removeIf(s -> s.alias().equals(e.source()))) throw invalid("Choose a source.");
                joins.removeIf(j -> e.source().equals(j.left().source()) || e.source().equals(j.right().source()));
                columns.removeIf(c -> e.source().equals(c.table()));
            }
            case JOIN -> {
                if (e.left() == null || e.right() == null || e.left().source() == null || e.right().source() == null
                        || e.left().column() == null || e.right().column() == null)
                    throw invalid("Choose both ends of the join.");
                if (e.left().source().equals(e.right().source()))
                    throw invalid("Join two different sources. Add a second copy of a table to join it to itself.");
                for (var end : List.of(e.left(), e.right())) {
                    if (sources.stream().noneMatch(s -> s.alias().equals(end.source()))) throw invalid("Choose a source.");
                }
                joins.add(new JoinJson(joinType(text), e.left(), e.right()));
            }
            case REMOVE_JOIN, JOIN_TYPE -> {
                if (row < 0 || row >= joins.size()) throw invalid("Choose a join.");
                var line = joins.remove(row);
                if (e.action() == Action.JOIN_TYPE) joins.add(row, new JoinJson(joinType(text), line.left(), line.right()));
            }
            case REMOVE_COLUMN -> columns.remove(index(d, e.column()));
            case MOVE -> {
                int from = index(d, e.column());
                int to = e.step() != null ? from + e.step() : e.before() == null ? columns.size()-1 : index(d, e.before());
                if (to < 0 || to >= columns.size() || from == to) return d;
                columns.add(to, columns.remove(from));
            }
            case TYPE, INSERT_COLUMN -> {
                if (e.action() == Action.TYPE && text.isBlank()) return d;
                int at = e.column() == null ? columns.size() : index(d, e.column());
                int next = e.lastColumn() == null ? 1 : e.lastColumn() + 1;
                var used = new HashSet<String>();
                columns.forEach(c -> used.add(c.id()));
                while (used.contains("k" + next)) next++;
                var blank = new ColumnJson("k" + next, null, null, null, null, "GROUP_BY", null, true, null);
                columns.add(at, e.action() == Action.TYPE ? field(blank, text, types) : blank);
            }
            case FIELD, TABLE, TOTAL, SHOW, SORT, ROLE, ALIAS -> {
                int at = index(d, e.column());
                var c = columns.get(at);
                if (e.action() == Action.SHOW && on && totals && "WHERE".equals(c.total()))
                    throw invalid("Query Studio can't display the field for which you entered Where in the Total row. To show the field, add it to the grid a second time.");
                if (e.action() == Action.TOTAL && !GridChoices.totals(c, types).contains(text))
                    throw invalid("Choose a total available for this field.");
                var updated = cell(c, e.action(), text, on, types);
                if ((e.action() == Action.FIELD || e.action() == Action.TABLE) && updated.total() != null
                        && !GridChoices.totals(updated, types).contains(updated.total()))
                    updated = cell(updated, Action.TOTAL, "GROUP_BY", false, types);
                columns.set(at, updated);
            }
            default -> throw invalid("Unknown grid action.");
        }
        if (e.action() == Action.REMOVE_COLUMN || e.action() == Action.REMOVE_SOURCE) {
            var remaining = new HashSet<String>();
            columns.forEach(c -> remaining.add(c.id()));
            rows.replaceAll(old -> {
                var rowCells = new LinkedHashMap<>(old);
                rowCells.keySet().retainAll(remaining);
                return Map.copyOf(rowCells);
            });
        }
        return new DesignJson(sources, joins, columns, rows, totals, values, limit.rows(), output,
                parameters, limit.percent(), records, cross, headings);
    }

    private record Limit(Integer rows, BigDecimal percent) {}

    private static Limit limit(String value) {
        if (value.isEmpty() || value.equals("All") || value.equals("0")) return new Limit(null, null);
        if (value.matches("[0-9]{1,10}")) {
            long rows = Long.parseLong(value);
            if (rows > 0 && rows <= Integer.MAX_VALUE) return new Limit((int) rows, null);
        }
        if (value.length() <= 64) {
            BigDecimal percent = null;
            if (value.matches("[0-9]+(?:\\.[0-9]+)?\\s*%"))
                percent = new BigDecimal(value.substring(0, value.length() - 1).strip());
            else if (value.matches("0?\\.[0-9]+"))
                percent = new BigDecimal(value).movePointRight(2);
            if (percent != null && percent.signum() > 0 && percent.compareTo(BigDecimal.valueOf(100)) <= 0)
                return new Limit(null, percent);
        }
        throw invalid("Top Values is a number of rows, a percentage such as 25%, or All.");
    }

    /** Commas in SQL string literals belong to the heading, including after an escaped quote. */
    private static List<String> headings(String text) {
        List<String> parts = new ArrayList<>();
        boolean quoted = false;
        int start = 0;
        for (int i = 0; i <= text.length(); i++) {
            if (i == text.length() || (!quoted && text.charAt(i) == ',')) {
                String part = text.substring(start, i).strip();
                if (!part.isEmpty()) parts.add(part);
                start = i + 1;
            } else if (text.charAt(i) == '\'') {
                quoted = !quoted;
            }
        }
        return List.copyOf(parts);
    }

    private static String joinType(String type) {
        if (type.isEmpty()) return "INNER";
        if (!Set.of("INNER", "LEFT", "RIGHT").contains(type)) throw invalid("Invalid join type.");
        return type;
    }

    private static ColumnJson cell(ColumnJson c, Action action, String text, boolean enabled,
                                   Map<String, Map<String, String>> types) {
        if (action == Action.FIELD) return field(c, text, types);
        String table = action == Action.TABLE ? text : c.table();
        String field = c.field();
        if (action == Action.TABLE && !"*".equals(field)
                && (field == null || !types.getOrDefault(table, Map.of()).containsKey(field))) field = null;
        boolean where = action == Action.TOTAL && "WHERE".equals(text);
        return new ColumnJson(c.id(), table, field, c.expression(), action == Action.ALIAS ? text : c.alias(),
                action == Action.TOTAL ? text : c.total(), action == Action.SORT ? text : c.sort(),
                where ? Boolean.FALSE : action == Action.SHOW ? Boolean.valueOf(enabled) : c.show(),
                where ? null : action == Action.ROLE ? text : c.crosstab());
    }

    private static final Pattern ALIAS = Pattern.compile("^\\s*([A-Za-z_][A-Za-z0-9_ ]*?)\\s*:(?!:)\\s*(.+)$", Pattern.DOTALL);
    private static final Pattern QUALIFIED = Pattern.compile("^\"?([^\".]+)\"?\\.\"?([^\".]+)\"?$");

    private static ColumnJson field(ColumnJson c, String text, Map<String, Map<String, String>> types) {
        if (text.isBlank()) return c;
        var match = ALIAS.matcher(text);
        String alias = match.matches() ? match.group(1) : null;
        String body = (alias == null ? text : match.group(2)).strip();
        String table = null, field = body;
        var qualified = QUALIFIED.matcher(body);
        if (qualified.matches() && types.containsKey(qualified.group(1))
                && ("*".equals(qualified.group(2)) || types.get(qualified.group(1)).containsKey(qualified.group(2)))) {
            table = qualified.group(1);
            field = qualified.group(2);
        } else if (c.table() != null && types.getOrDefault(c.table(), Map.of()).containsKey(body)) {
            table = c.table();
        } else {
            var owners = types.entrySet().stream().filter(s -> s.getValue().containsKey(body)).toList();
            if (owners.size() == 1) table = owners.getFirst().getKey();
        }
        return new ColumnJson(c.id(), table, table == null ? null : field, table == null ? body : null,
                alias, c.total(), c.sort(), c.show(), c.crosstab());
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
