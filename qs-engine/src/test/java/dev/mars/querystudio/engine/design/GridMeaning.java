package dev.mars.querystudio.engine.design;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.calcite.rel.RelFieldCollation.Direction;
import org.apache.calcite.sql.JoinType;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a design's grid means: the rows it should return, worked out from the Northstar sample's data
 * ({@code testkit/northstar.json}) by the rules of the Access query designer's grid, without the designer's SQL.
 * {@link DesignMeaningProperties} runs the SQL the designer writes for a design and compares its rows with these.
 *
 * <p>The rules, as Access's grid and standard SQL have them:
 * <ul>
 *   <li>the canvas: sources joined by inner lines, the groups cross-joined, then each outer join's optional source
 *       attached to the rows, null where nothing matches (Access refuses the ambiguous rest);</li>
 *   <li>criteria: the cells of a row ANDed, the rows ORed; with Totals on, the cells on Where columns filter rows and
 *       the others groups, each built independently, as Access does; in a crosstab the Column Heading's filter rows;</li>
 *   <li>totals: grouped by every Group By column, shown or not (not a crosstab's Column Heading), with Count, Min,
 *       Max, Sum, Avg, StDev and Var over each group's non-null values; a crosstab's Value totalled per heading;</li>
 *   <li>Unique Records: each row of the one source the shown fields come from, once, where the rest of the query has
 *       a match; Unique Values: no two rows alike;</li>
 *   <li>sorts left to right, nulls where the database puts them (decided 2026-12-14: each database's own order;
 *       SQLite's, first when ascending, is Access's, PostgreSQL's last); Top Values the first n rows in that order,
 *       or ceil(rows × p / 100) of them.</li>
 * </ul>
 * Criteria cells and calculated fields are read in the forms {@link NorthstarDesigns} writes them, with SQL's three
 * valued logic: a comparison with null is unknown, and a row or group is kept only where its criteria are true.
 */
final class GridMeaning {

    /** Values of a named parameter, as the property binds them. */
    static final Map<String, Object> PARAMETERS = Map.of(
            "MinValue", new BigDecimal("50"), "TextValue", "Seattle", "DateValue", LocalDate.parse("2026-11-10"));

    /** The parameters' values as text, as a user types them. */
    static final Map<String, Object> PARAMETER_INPUT = Map.of("MinValue", "50", "TextValue", "Seattle", "DateValue", "2026-11-10");

    /** More rows than this before grouping, and the design is left out: its meaning is too slow to work out here. */
    static final int MOST_ROWS = 100_000;

    static final class TooLarge extends RuntimeException {
        TooLarge() {
            super(null, null, false, false);
        }
    }

    /** A table of the sample: its field names in order, and its rows, each a map of field to value. */
    record Table(List<String> fields, List<Map<String, Object>> rows) {
    }

    /**
     * The rows a design means.
     *
     * @param aliases   each output column's alias, or null where the design leaves its name to the designer
     * @param starWidth how many columns Output All Fields puts first (their order is the designer's to choose)
     * @param blocks    the rows in sort order, in blocks of rows whose sort values are the same (one block if unsorted)
     * @param limit     how many of those rows Top Values keeps, or null for all
     */
    record Expected(List<String> aliases, int starWidth, List<List<List<Object>>> blocks, Integer limit) {

        int rowCount() {
            return blocks.stream().mapToInt(List::size).sum();
        }
    }

    static final Map<String, Table> NORTHSTAR = read();

    private static Map<String, Table> read() {
        try (InputStream in = GridMeaning.class.getResourceAsStream("/testkit/northstar.json")) {
            JsonNode data = new ObjectMapper().readTree(in);
            Map<String, Table> tables = new LinkedHashMap<>();
            for (JsonNode table : data.get("tables")) {
                List<String> fields = new ArrayList<>();
                Map<String, String> types = new HashMap<>();
                for (JsonNode f : table.get("fields")) {
                    fields.add(f.get("name").asText());
                    types.put(f.get("name").asText(), f.get("type").asText());
                }
                List<Map<String, Object>> rows = new ArrayList<>();
                for (JsonNode r : table.get("rows")) {
                    Map<String, Object> row = new HashMap<>();
                    for (String f : fields) {
                        JsonNode v = r.get(f);
                        row.put(f, v == null || v.isNull() ? null : switch (types.get(f)) {
                            case "number" -> new BigDecimal(v.asText());
                            case "date" -> LocalDate.parse(v.asText());
                            case "boolean" -> v.asBoolean();
                            default -> v.asText();
                        });
                    }
                    rows.add(Collections.unmodifiableMap(row));
                }
                tables.put(table.get("name").asText(), new Table(List.copyOf(fields), List.copyOf(rows)));
            }
            return tables;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private GridMeaning() {
    }

    /** A row of the canvas: each source's row by alias, null where an outer join found none. */
    private static final class Row extends HashMap<String, Map<String, Object>> {
        Row() {
        }

        Row(Row other) {
            super(other);
        }
    }

    // ------------------------------------------------------------------ the whole query

    /**
     * The rows the design means on a database that sorts nulls first when ascending (SQLite, as Access does) or last
     * (PostgreSQL): each database's own order, as decided.
     */
    static Expected rows(DesignView design, boolean nullsFirstAscending) {
        List<Row> from = from(design.sources(), design.joins());
        if (design.uniqueRecords()) {
            return uniqueRecords(design, from, nullsFirstAscending);
        }
        return design.totals() ? totals(design, from, nullsFirstAscending) : details(design, from, nullsFirstAscending);
    }

    /** A query without totals: each row of the canvas its criteria keep. */
    private static Expected details(DesignView design, List<Row> from, boolean nullsFirst) {
        List<GridColumn> columns = design.columns();
        List<Output> out = new ArrayList<>();
        for (Row row : from) {
            if (!criteria(columns, c -> true, c -> value(c, row))) {
                continue;
            }
            out.add(new Output(outputRow(design, row), sortKey(columns, c -> value(c, row))));
        }
        return finish(design, aliases(design), starWidth(design), out, nullsFirst);
    }

    /** Unique Records: each row of the shown source once, where the rest of the query has a match. */
    private static Expected uniqueRecords(DesignView design, List<Row> from, boolean nullsFirst) {
        List<GridColumn> columns = design.columns();
        String shown = columns.stream().filter(c -> c.expression() == null && (c.show() || c.sort() != null))
                .map(GridColumn::table).findFirst().orElseThrow();
        Set<Map<String, Object>> kept = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Output> out = new ArrayList<>();
        for (Row row : from) {
            Map<String, Object> source = row.get(shown);
            if (source == null || kept.contains(source) || !criteria(columns, c -> true, c -> value(c, row))) {
                continue;
            }
            kept.add(source);
            Row own = new Row();
            own.put(shown, source);
            out.add(new Output(outputRow(design, own), sortKey(columns, c -> value(c, own))));
        }
        return finish(design, aliases(design), 0, out, nullsFirst);
    }

    /** A totals query, or a crosstab: a row per group the criteria keep. */
    private static Expected totals(DesignView design, List<Row> from, boolean nullsFirst) {
        List<GridColumn> columns = design.columns();
        boolean crosstab = design.crosstab();
        Function<GridColumn, Boolean> rowCriterion = c -> c.total() instanceof Total.Where
                || crosstab && c.crosstab() == Crosstab.COLUMN_HEADING;
        List<GridColumn> keys = columns.stream().filter(c -> c.total() instanceof Total.GroupBy
                && !(crosstab && c.crosstab() == Crosstab.COLUMN_HEADING)).toList();
        Map<List<String>, List<Row>> groups = new LinkedHashMap<>();
        for (Row row : from) {
            if (criteria(columns, rowCriterion, c -> value(c, row))) {
                groups.computeIfAbsent(keys.stream().map(c -> norm(value(c, row))).toList(), k -> new ArrayList<>()).add(row);
            }
        }
        if (keys.isEmpty() && groups.isEmpty()) {
            groups.put(List.of(), List.of()); // totals over no rows: one row, as SQL gives it
        }
        GridColumn heading = crosstab ? columns.stream().filter(c -> c.crosstab() == Crosstab.COLUMN_HEADING).findFirst().orElseThrow() : null;
        GridColumn total = crosstab ? columns.stream().filter(c -> c.crosstab() == Crosstab.VALUE).findFirst().orElseThrow() : null;
        List<Output> out = new ArrayList<>();
        for (List<Row> group : groups.values()) {
            Function<GridColumn, Object> grouped = c -> groupValue(c, group);
            if (!criteria(columns, c -> !rowCriterion.apply(c) && !(crosstab && c.crosstab() == Crosstab.VALUE), grouped)) {
                continue;
            }
            List<Object> row = new ArrayList<>();
            for (GridColumn c : columns) {
                if (crosstab ? c.crosstab() == Crosstab.ROW_HEADING : c.show()) {
                    row.add(grouped.apply(c));
                }
            }
            if (crosstab) {
                for (String h : design.columnHeadings()) {
                    Object v = literal(h);
                    List<Row> under = group.stream().filter(r -> Boolean.TRUE.equals(equal(value(heading, r), v))).toList();
                    row.add(aggregate(((Total.Aggregate) total.total()), under.stream().map(r -> value(total, r)).toList()));
                }
            }
            out.add(new Output(row, sortKey(columns, grouped)));
        }
        List<String> aliases = new ArrayList<>();
        for (GridColumn c : columns) {
            if (crosstab ? c.crosstab() == Crosstab.ROW_HEADING : c.show()) {
                aliases.add(c.alias());
            }
        }
        if (crosstab) {
            design.columnHeadings().forEach(h -> aliases.add(null));
        }
        return finish(design, aliases, 0, out, nullsFirst);
    }

    private record Output(List<Object> row, List<Object> sortKey) {
    }

    /** Unique Values, then the sort, then Top Values. */
    private static Expected finish(DesignView design, List<String> aliases, int starWidth, List<Output> rows, boolean nullsFirst) {
        List<Output> out = rows;
        if (design.uniqueValues()) {
            Map<List<String>, Output> distinct = new LinkedHashMap<>();
            for (Output o : rows) {
                // Alike column by column: the order-free form the comparison uses would make rows alike that are not.
                distinct.putIfAbsent(o.row().stream().map(GridMeaning::norm).toList(), o);
            }
            out = new ArrayList<>(distinct.values());
        }
        List<Direction> directions = design.columns().stream().map(GridColumn::sort).filter(java.util.Objects::nonNull).toList();
        out = new ArrayList<>(out);
        out.sort((a, b) -> compareKeys(a.sortKey(), b.sortKey(), directions, nullsFirst));
        List<List<List<Object>>> blocks = new ArrayList<>();
        List<String> last = null;
        for (Output o : out) {
            List<String> key = o.sortKey().stream().map(GridMeaning::norm).toList();
            if (blocks.isEmpty() || !directions.isEmpty() && !key.equals(last)) {
                blocks.add(new ArrayList<>());
            }
            blocks.getLast().add(o.row());
            last = key;
        }
        Integer limit = design.topValues();
        if (design.topPercent() != null) {
            limit = new BigDecimal(out.size()).multiply(design.topPercent())
                    .divide(BigDecimal.valueOf(100), 0, RoundingMode.CEILING).intValueExact();
        }
        return new Expected(aliases, starWidth, blocks, limit);
    }

    private static List<String> aliases(DesignView design) {
        List<String> aliases = new ArrayList<>();
        for (int i = 0; i < starWidth(design); i++) {
            aliases.add(null);
        }
        for (GridColumn c : design.columns()) {
            if (!c.show()) {
                continue;
            }
            if (c.allFields()) {
                fieldsOf(design, c.table()).forEach(f -> aliases.add(null));
            } else {
                aliases.add(c.alias());
            }
        }
        return aliases;
    }

    private static int starWidth(DesignView design) {
        return design.outputAllFields()
                ? design.sources().stream().mapToInt(s -> table(s).fields().size()).sum() : 0;
    }

    private static List<String> fieldsOf(DesignView design, String alias) {
        return table(design.sources().stream().filter(s -> s.alias().equals(alias)).findFirst().orElseThrow()).fields();
    }

    private static Table table(Source source) {
        return NORTHSTAR.get(source.table().getLast());
    }

    /** A canvas row's output: Output All Fields' fields, then the shown columns, Table.* as its fields. */
    private static List<Object> outputRow(DesignView design, Row row) {
        List<Object> out = new ArrayList<>();
        if (design.outputAllFields()) {
            for (Source s : design.sources()) {
                Map<String, Object> r = row.get(s.alias());
                table(s).fields().forEach(f -> out.add(r == null ? null : r.get(f)));
            }
        }
        for (GridColumn c : design.columns()) {
            if (!c.show()) {
                continue;
            }
            if (c.allFields()) {
                Map<String, Object> r = row.get(c.table());
                fieldsOf(design, c.table()).forEach(f -> out.add(r == null ? null : r.get(f)));
            } else {
                out.add(value(c, row));
            }
        }
        return out;
    }

    private static List<Object> sortKey(List<GridColumn> columns, Function<GridColumn, Object> value) {
        List<Object> key = new ArrayList<>();
        for (GridColumn c : columns) {
            if (c.sort() != null) {
                key.add(value.apply(c));
            }
        }
        return key;
    }

    /** Sort keys compared left to right; nulls low (first ascending, last descending) or high, as the database has them. */
    private static int compareKeys(List<Object> a, List<Object> b, List<Direction> directions, boolean nullsFirst) {
        int low = nullsFirst ? -1 : 1;
        for (int i = 0; i < directions.size(); i++) {
            Object x = a.get(i);
            Object y = b.get(i);
            int c = x == null ? (y == null ? 0 : low) : y == null ? -low : compare(x, y);
            if (c != 0) {
                return directions.get(i) == Direction.DESCENDING ? -c : c;
            }
        }
        return 0;
    }

    // ------------------------------------------------------------------ the canvas

    /** The canvas's rows, by Access's rule: inner groups, cross-joined, then the outer joins outward. */
    private static List<Row> from(List<Source> sources, List<JoinLine> lines) {
        Map<String, Source> byAlias = new LinkedHashMap<>();
        sources.forEach(s -> byAlias.put(s.alias(), s));
        Set<String> optional = new LinkedHashSet<>();
        for (JoinLine l : lines) {
            if (l.type() == JoinType.LEFT) optional.add(l.rightSource());
            if (l.type() == JoinType.RIGHT) optional.add(l.leftSource());
        }
        List<Row> rows = new ArrayList<>(List.of(new Row()));
        Set<String> placed = new LinkedHashSet<>();
        // The inner groups: each grown along its inner lines, then cross-joined with the rows so far.
        for (String start : byAlias.keySet()) {
            if (placed.contains(start) || optional.contains(start)) {
                continue;
            }
            List<String> group = new ArrayList<>(List.of(start));
            for (int i = 0; i < group.size(); i++) {
                for (JoinLine l : lines) {
                    if (l.type() != JoinType.INNER) continue;
                    String other = l.leftSource().equals(group.get(i)) ? l.rightSource()
                            : l.rightSource().equals(group.get(i)) ? l.leftSource() : null;
                    if (other != null && !group.contains(other)) {
                        if (optional.contains(other)) {
                            throw new IllegalStateException("An outer join points at " + other + ", which is inner-joined");
                        }
                        group.add(other);
                    }
                }
            }
            for (String alias : group) {
                List<JoinLine> on = lines.stream().filter(l -> l.type() == JoinType.INNER && l.touches(alias)
                        && placed.contains(other(l, alias))).toList();
                rows = join(rows, alias, byAlias.get(alias), on, false);
                placed.add(alias);
            }
        }
        // The outer joins, outward: an optional source once the source its arrows come from is there.
        boolean more = true;
        while (more) {
            more = false;
            for (String alias : optional) {
                if (placed.contains(alias)) continue;
                List<JoinLine> on = lines.stream().filter(l -> l.type() != JoinType.INNER && l.touches(alias)
                        && placed.contains(other(l, alias))).toList();
                if (on.isEmpty()) continue;
                rows = join(rows, alias, byAlias.get(alias), on, true);
                placed.add(alias);
                more = true;
            }
        }
        if (placed.size() != byAlias.size()) {
            throw new IllegalStateException("Sources the joins never reach: " + byAlias.keySet());
        }
        return rows;
    }

    private static String other(JoinLine l, String alias) {
        return l.leftSource().equals(alias) ? l.rightSource() : l.leftSource();
    }

    private static List<Row> join(List<Row> rows, String alias, Source source, List<JoinLine> on, boolean outer) {
        List<Row> out = new ArrayList<>();
        for (Row row : rows) {
            boolean matched = false;
            for (Map<String, Object> r : table(source).rows()) {
                boolean ok = true;
                for (JoinLine l : on) {
                    boolean left = l.leftSource().equals(alias);
                    Map<String, Object> mine = r;
                    Map<String, Object> theirs = row.get(left ? l.rightSource() : l.leftSource());
                    Object a = mine.get(left ? l.leftColumn() : l.rightColumn());
                    Object b = theirs == null ? null : theirs.get(left ? l.rightColumn() : l.leftColumn());
                    ok &= Boolean.TRUE.equals(equal(a, b));
                }
                if (ok) {
                    Row next = new Row(row);
                    next.put(alias, r);
                    out.add(next);
                    matched = true;
                }
            }
            if (outer && !matched) {
                Row next = new Row(row);
                next.put(alias, null);
                out.add(next);
            }
            if (out.size() > MOST_ROWS) {
                throw new TooLarge();
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ criteria

    /**
     * Whether the criteria of the chosen columns hold: the rows of cells OR-ed, each row's cells AND-ed; rows with no
     * cell among those columns take no part. True with no criteria at all.
     */
    private static boolean criteria(List<GridColumn> columns, Function<GridColumn, Boolean> which, Function<GridColumn, Object> value) {
        int rows = columns.stream().mapToInt(c -> c.criteria().size()).max().orElse(0);
        boolean any = false;
        for (int r = 0; r < rows; r++) {
            Boolean row = null;
            boolean cells = false;
            for (GridColumn c : columns) {
                if (!which.apply(c) || r >= c.criteria().size() || c.criteria().get(r).isBlank()) {
                    continue;
                }
                Boolean cell = cell(c.criteria().get(r).strip(), value.apply(c));
                row = cells ? and(row, cell) : cell;
                cells = true;
            }
            if (cells) {
                any = true;
                if (Boolean.TRUE.equals(row)) {
                    return true;
                }
            }
        }
        return !any;
    }

    private static final String LIT = "(-?\\d+(?:\\.\\d+)?|'(?:[^']|'')*'|DATE '[^']*'|TRUE|FALSE|:\\w+)";
    private static final String OP = "(>=|<=|<>|>|<|=)?\\s*";
    private static final Pattern IS_NULL = Pattern.compile("IS (NOT )?NULL", Pattern.CASE_INSENSITIVE);
    private static final Pattern BETWEEN = Pattern.compile("(NOT )?BETWEEN " + LIT + " AND " + LIT, Pattern.CASE_INSENSITIVE);
    private static final Pattern IN = Pattern.compile("(NOT )?IN \\((.*)\\)", Pattern.CASE_INSENSITIVE);
    private static final Pattern LIKE = Pattern.compile("(NOT )?LIKE " + LIT, Pattern.CASE_INSENSITIVE);
    private static final Pattern TWO = Pattern.compile(OP + LIT + " (AND|OR) " + OP + LIT, Pattern.CASE_INSENSITIVE);
    private static final Pattern ONE = Pattern.compile(OP + LIT, Pattern.CASE_INSENSITIVE);

    /** One criteria cell on a value: true, false, or null for unknown. */
    static Boolean cell(String text, Object x) {
        Matcher m;
        if ((m = IS_NULL.matcher(text)).matches()) {
            return (x == null) != (m.group(1) != null);
        }
        if ((m = BETWEEN.matcher(text)).matches()) {
            Boolean in = and(compareOp(">=", x, literal(m.group(2))), compareOp("<=", x, literal(m.group(3))));
            return m.group(1) != null ? not(in) : in;
        }
        if ((m = IN.matcher(text)).matches()) {
            Boolean in = false;
            for (String item : m.group(2).split(",\\s*(?=(?:[^']*'[^']*')*[^']*$)")) {
                in = or(in, equal(x, literal(item.strip())));
            }
            return m.group(1) != null ? not(in) : in;
        }
        if ((m = LIKE.matcher(text)).matches()) {
            Boolean like = x == null ? null : like((String) x, (String) literal(m.group(2)));
            return m.group(1) != null ? not(like) : like;
        }
        if ((m = TWO.matcher(text)).matches()) {
            Boolean a = compareOp(m.group(1), x, literal(m.group(2)));
            Boolean b = compareOp(m.group(4), x, literal(m.group(5)));
            return m.group(3).equalsIgnoreCase("AND") ? and(a, b) : or(a, b);
        }
        if ((m = ONE.matcher(text)).matches()) {
            return compareOp(m.group(1), x, literal(m.group(2)));
        }
        throw new IllegalArgumentException("A criteria cell the meaning can't read: " + text);
    }

    /** A literal or a named parameter's value. */
    static Object literal(String text) {
        if (text.startsWith(":")) return PARAMETERS.get(text.substring(1));
        if (text.startsWith("'")) return text.substring(1, text.length() - 1).replace("''", "'");
        if (text.regionMatches(true, 0, "DATE '", 0, 6)) return LocalDate.parse(text.substring(6, text.length() - 1));
        if (text.equalsIgnoreCase("TRUE")) return true;
        if (text.equalsIgnoreCase("FALSE")) return false;
        return new BigDecimal(text);
    }

    private static Boolean compareOp(String op, Object x, Object y) {
        if (x == null || y == null) return null;
        int c = compare(x, y);
        return switch (op == null || op.isEmpty() ? "=" : op) {
            case "=" -> c == 0;
            case "<>" -> c != 0;
            case ">" -> c > 0;
            case ">=" -> c >= 0;
            case "<" -> c < 0;
            case "<=" -> c <= 0;
            default -> throw new IllegalArgumentException(op);
        };
    }

    static Boolean equal(Object x, Object y) {
        return compareOp("=", x, y);
    }

    /** LIKE as standard SQL has it: % any characters, _ one, everything else itself, case and all. */
    private static boolean like(String value, String pattern) {
        StringBuilder regex = new StringBuilder();
        for (char ch : pattern.toCharArray()) {
            regex.append(ch == '%' ? ".*" : ch == '_' ? "." : Pattern.quote(String.valueOf(ch)));
        }
        return Pattern.compile(regex.toString(), Pattern.DOTALL).matcher(value).matches();
    }

    private static Boolean and(Boolean a, Boolean b) {
        if (Boolean.FALSE.equals(a) || Boolean.FALSE.equals(b)) return false;
        return a == null || b == null ? null : true;
    }

    private static Boolean or(Boolean a, Boolean b) {
        if (Boolean.TRUE.equals(a) || Boolean.TRUE.equals(b)) return true;
        return a == null || b == null ? null : false;
    }

    private static Boolean not(Boolean a) {
        return a == null ? null : !a;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static int compare(Object x, Object y) {
        if (x instanceof BigDecimal a && y instanceof BigDecimal b) return a.compareTo(b);
        if (x instanceof Comparable a && x.getClass() == y.getClass()) return a.compareTo(y);
        throw new IllegalArgumentException("Can't compare " + x + " with " + y);
    }

    // ------------------------------------------------------------------ values

    private static final String F = "\"([^\"]+)\"\\.\"([^\"]+)\"";

    private record Calculation(Pattern pattern, Function<Object, Object> apply) {
    }

    private static final List<Calculation> CALCULATIONS = List.of(
            new Calculation(Pattern.compile(F + " \\* 2"), v -> ((BigDecimal) v).multiply(BigDecimal.TWO)),
            new Calculation(Pattern.compile(F + " \\+ 1"), v -> ((BigDecimal) v).add(BigDecimal.ONE)),
            new Calculation(Pattern.compile("ABS\\(" + F + "\\)"), v -> ((BigDecimal) v).abs()),
            // Integer division, as standard SQL divides integers: toward zero.
            new Calculation(Pattern.compile(F + " - \"\\1\"\\.\"\\2\" / 2"),
                    v -> ((BigDecimal) v).subtract(((BigDecimal) v).divide(BigDecimal.TWO, 0, RoundingMode.DOWN))),
            new Calculation(Pattern.compile("UPPER\\(" + F + "\\)"), v -> ((String) v).toUpperCase(Locale.ROOT)),
            new Calculation(Pattern.compile("CHAR_LENGTH\\(" + F + "\\)"), v -> BigDecimal.valueOf(((String) v).codePointCount(0, ((String) v).length()))),
            new Calculation(Pattern.compile(F + " \\|\\| ' \\(x\\)'"), v -> v + " (x)"),
            new Calculation(Pattern.compile("SUBSTRING\\(" + F + " FROM 1 FOR 3\\)"), v -> ((String) v).substring(0, Math.min(3, ((String) v).length()))),
            new Calculation(Pattern.compile(F + " > DATE '2026-11-01'"), v -> ((LocalDate) v).isAfter(LocalDate.parse("2026-11-01"))),
            new Calculation(Pattern.compile("EXTRACT\\(YEAR FROM " + F + "\\)"), v -> BigDecimal.valueOf(((LocalDate) v).getYear())),
            new Calculation(Pattern.compile("NOT " + F), v -> !(Boolean) v));

    /** A column's value on a canvas row: its field, or its calculation, null in, null out. */
    private static Object value(GridColumn c, Row row) {
        if (c.expression() == null) {
            Map<String, Object> r = row.get(c.table());
            return r == null ? null : r.get(c.field());
        }
        for (Calculation calc : CALCULATIONS) {
            Matcher m = calc.pattern().matcher(c.expression());
            if (m.matches()) {
                Map<String, Object> r = row.get(m.group(1));
                Object v = r == null ? null : r.get(m.group(2));
                return v == null ? null : calc.apply().apply(v);
            }
        }
        throw new IllegalArgumentException("A calculated field the meaning can't read: " + c.expression());
    }

    private static final Pattern SUM_TWICE = Pattern.compile("SUM\\(" + F + "\\) \\* 2");
    private static final Pattern MAX = Pattern.compile("MAX\\(" + F + "\\)");
    private static final Pattern AVG_PLUS_ONE = Pattern.compile("AVG\\(" + F + "\\) \\+ 1");

    /** A column's value for a group: its Group By value, its total, or its calculation over totals. */
    private static Object groupValue(GridColumn c, List<Row> group) {
        return switch (c.total()) {
            case Total.GroupBy g -> group.isEmpty() ? null : value(c, group.getFirst());
            case Total.Aggregate a -> aggregate(a, group.stream().map(r -> value(c, r)).toList());
            case Total.Expression e -> totalled(c.expression(), group);
            case Total.Where w -> throw new IllegalStateException("A Where column has no value for a group");
        };
    }

    private static Object totalled(String expression, List<Row> group) {
        if (expression.equals("COUNT(*)")) {
            return BigDecimal.valueOf(group.size());
        }
        Matcher m;
        for (Pattern p : List.of(SUM_TWICE, MAX, AVG_PLUS_ONE)) {
            if ((m = p.matcher(expression)).matches()) {
                String alias = m.group(1);
                String field = m.group(2);
                List<Object> values = group.stream().map(r -> r.get(alias) == null ? null : r.get(alias).get(field)).toList();
                if (p == SUM_TWICE) {
                    Object sum = aggregate("SUM", values);
                    return sum == null ? null : ((BigDecimal) sum).multiply(BigDecimal.TWO);
                }
                if (p == MAX) {
                    return aggregate("MAX", values);
                }
                Object avg = aggregate("AVG", values);
                return avg == null ? null : ((BigDecimal) avg).add(BigDecimal.ONE);
            }
        }
        throw new IllegalArgumentException("A totalled expression the meaning can't read: " + expression);
    }

    private static Object aggregate(Total.Aggregate a, List<Object> values) {
        return aggregate(a.function().getKind().name(), values);
    }

    /** A total over a group's values, nulls left out: Count of none is 0, any other total of none is null. */
    private static Object aggregate(String function, List<Object> all) {
        List<Object> values = all.stream().filter(java.util.Objects::nonNull).toList();
        if (function.equals("COUNT")) {
            return BigDecimal.valueOf(values.size());
        }
        if (values.isEmpty()) {
            return null;
        }
        return switch (function) {
            case "MIN" -> values.stream().min(GridMeaning::compare).orElseThrow();
            case "MAX" -> values.stream().max(GridMeaning::compare).orElseThrow();
            case "SUM" -> values.stream().map(BigDecimal.class::cast).reduce(BigDecimal.ZERO, BigDecimal::add);
            case "AVG" -> values.stream().map(BigDecimal.class::cast).reduce(BigDecimal.ZERO, BigDecimal::add)
                    .divide(BigDecimal.valueOf(values.size()), MathContext.DECIMAL64);
            case "STDDEV_SAMP", "VAR_SAMP" -> {
                if (values.size() < 2) {
                    yield null;
                }
                BigDecimal n = BigDecimal.valueOf(values.size());
                BigDecimal mean = values.stream().map(BigDecimal.class::cast).reduce(BigDecimal.ZERO, BigDecimal::add)
                        .divide(n, MathContext.DECIMAL128);
                BigDecimal squares = values.stream().map(BigDecimal.class::cast).map(v -> v.subtract(mean).pow(2))
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
                BigDecimal variance = squares.divide(n.subtract(BigDecimal.ONE), MathContext.DECIMAL128);
                yield function.equals("VAR_SAMP") ? variance : variance.sqrt(MathContext.DECIMAL64);
            }
            default -> throw new IllegalArgumentException("A total the meaning can't work out: " + function);
        };
    }

    // ------------------------------------------------------------------ comparing

    /**
     * A value as the comparison sees it: numbers to six decimal places, whatever their Java type; dates, booleans and
     * text as themselves, each marked with its kind.
     */
    static String norm(Object v) {
        return switch (v) {
            case null -> "null";
            case Number n -> {
                BigDecimal d = new BigDecimal(n.toString()).setScale(6, RoundingMode.HALF_EVEN).stripTrailingZeros();
                yield "n:" + (d.signum() == 0 ? "0" : d.toPlainString());
            }
            case Boolean b -> "b:" + b;
            case LocalDate d -> "d:" + d;
            default -> v.getClass().getSimpleName().charAt(0) + ":" + v;
        };
    }

    /** A row as the comparison sees it: Output All Fields' part in an order of its own, the rest in place. */
    static List<String> normRow(List<Object> row, int starWidth) {
        List<String> star = new ArrayList<>(row.subList(0, starWidth).stream().map(GridMeaning::norm).toList());
        star.sort(Comparator.naturalOrder());
        List<String> out = new ArrayList<>(star);
        row.subList(starWidth, row.size()).forEach(v -> out.add(norm(v)));
        return out;
    }
}
