package com.unify.querystudio.design;

import com.unify.querystudio.catalog.CatalogReader;
import com.unify.querystudio.compiler.QueryCompiler;
import com.unify.querystudio.dialects.DialectSupport;
import com.unify.querystudio.testkit.NorthstarDatabase;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.lifecycle.AfterContainer;
import net.jqwik.api.lifecycle.BeforeContainer;
import org.apache.calcite.rel.RelFieldCollation.Direction;
import org.apache.calcite.rel.RelReferentialConstraint;
import org.apache.calcite.rel.type.RelDataTypeFactory;
import org.apache.calcite.rel.type.RelDataTypeField;
import org.apache.calcite.rel.type.RelDataTypeSystem;
import org.apache.calcite.schema.SchemaPlus;
import org.apache.calcite.schema.lookup.LikePattern;
import org.apache.calcite.sql.JoinType;
import org.apache.calcite.sql.fun.SqlStdOperatorTable;
import org.apache.calcite.sql.type.SqlTypeFactoryImpl;
import org.apache.calcite.util.mapping.IntPair;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The round trip guarantee over generated designs (technical design, "Round trip guarantee"): SQL
 * the designer wrote comes back as the same SQL, character for character, through design → SQL →
 * design → SQL. Designs are generated from the Northstar catalog: sources joined along its foreign
 * keys (sometimes a second copy of a table, sometimes a source left unjoined), then grid columns of
 * every kind with totals, sorts, Show, aliases and criteria cells written for each column's type.
 * Every generated design must also compile, so the property only covers real queries.
 *
 * <p>When the property fails, jqwik shrinks the design to the smallest that still fails and prints
 * the seed; add that design to {@link SqlToDesignTest#designs()} as a fixed case.
 */
class DesignRoundTripProperties {

    enum Kind { NUMBER, TEXT, DATE, BOOLEAN }

    record Field(String name, Kind kind) {
    }

    record ForeignKey(String fromTable, String fromField, String toTable, String toField) {
    }

    /** The canvas: its sources and join lines. */
    record Canvas(List<Source> sources, List<JoinLine> joins) {

        Set<String> tables() {
            return sources.stream().map(s -> s.table().getLast()).collect(Collectors.toSet());
        }
    }

    /** What a grid column's Field and Table rows hold, and the type of value it gives. */
    record Value(String table, String field, String expression, Kind kind, boolean aggregateInside) {

        boolean allFields() {
            return "*".equals(field);
        }
    }

    record SourceField(String alias, Field field) {

        String sql() {
            return "\"" + alias + "\".\"" + field.name() + "\"";
        }
    }

    static final DialectSupport SQLITE = DialectSupport.forId("sqlite");
    static Path dir;
    static QueryCompiler compiler;
    static final Map<String, List<Field>> TABLES = new LinkedHashMap<>();
    static final List<ForeignKey> FOREIGN_KEYS = new ArrayList<>();

    @BeforeContainer
    static void readNorthstar() throws Exception {
        dir = Files.createTempDirectory("northstar");
        Path db = NorthstarDatabase.create(dir.resolve("northstar.db"));
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db)) {
            SchemaPlus schema = CatalogReader.read(c, SQLITE);
            compiler = new QueryCompiler(schema, SQLITE);
            RelDataTypeFactory types = new SqlTypeFactoryImpl(RelDataTypeSystem.DEFAULT);
            Map<String, List<RelDataTypeField>> rows = new LinkedHashMap<>();
            for (String name : new TreeSet<>(schema.tables().getNames(LikePattern.any()))) {
                List<RelDataTypeField> row = schema.tables().get(name).getRowType(types).getFieldList();
                rows.put(name, row);
                TABLES.put(name, row.stream().map(f -> new Field(f.getName(), kind(f))).toList());
            }
            for (String name : rows.keySet()) {
                for (RelReferentialConstraint fk : schema.tables().get(name).getStatistic().getReferentialConstraints()) {
                    String target = fk.getTargetQualifiedName().getLast();
                    for (IntPair pair : fk.getColumnPairs()) {
                        FOREIGN_KEYS.add(new ForeignKey(name, rows.get(name).get(pair.source).getName(),
                                target, rows.get(target).get(pair.target).getName()));
                    }
                }
            }
        }
        assertThat(FOREIGN_KEYS).as("Northstar's relationships").isNotEmpty();
    }

    @AfterContainer
    static void removeNorthstar() throws Exception {
        try (var files = Files.walk(dir)) {
            for (Path p : files.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    private static Kind kind(RelDataTypeField field) {
        return switch (field.getType().getSqlTypeName().getFamily()) {
            case NUMERIC -> Kind.NUMBER;
            case CHARACTER -> Kind.TEXT;
            case DATE, TIMESTAMP -> Kind.DATE;
            case BOOLEAN -> Kind.BOOLEAN;
            case null, default -> throw new IllegalStateException("No criteria written for " + field);
        };
    }

    @Property(tries = 300)
    void designSqlRoundTripsThroughTheDesignView(@ForAll("designs") DesignView original) {
        // Unique Records (G36) only matters with several sources, and crosstabs (G35) need their parts: some such
        // designs must come up (about 5% of each is usual).
        net.jqwik.api.statistics.Statistics.label("Unique Records over several sources")
                .collect(original.uniqueRecords() && original.sources().size() > 1);
        net.jqwik.api.statistics.Statistics.label("Unique Records over several sources")
                .coverage(c -> c.check(true).percentage(p -> p >= 1));
        net.jqwik.api.statistics.Statistics.label("Crosstab").collect(original.crosstab());
        net.jqwik.api.statistics.Statistics.label("A renamed source")
                .collect(original.sources().stream().anyMatch(s -> s.alias().startsWith("My ")));
        net.jqwik.api.statistics.Statistics.label("A renamed source").coverage(c -> c.check(true).percentage(p -> p >= 1));
        net.jqwik.api.statistics.Statistics.label("Crosstab").coverage(c -> c.check(true).percentage(p -> p >= 1));
        String sql = DesignCompiler.compile(original, compiler).canonicalSql();
        SqlToDesign.Result back = SqlToDesign.toDesign(sql);
        assertThat(back).as("SQL the designer wrote is representable:%n%s", sql).isInstanceOf(SqlToDesign.Representable.class);
        assertThat(DesignToSql.toSql(((SqlToDesign.Representable) back).design())).isEqualTo(sql);
    }

    // ------------------------------------------------------------------ designs

    @Provide
    Arbitrary<DesignView> designs() {
        return canvases().flatMap(canvas -> Arbitraries.of(false, true).flatMap(totals -> Combinators.combine(
                        column(canvas, totals).list().ofMinSize(1).ofMaxSize(5),
                        // Neither, Unique Values or Unique Records (G36).
                        Arbitraries.of(Unique.NEITHER, Unique.VALUES, Unique.RECORDS, Unique.RECORDS),
                        Arbitraries.integers().between(1, 10).injectNull(0.7),
                        Arbitraries.of(false, false, false, true),
                        // Top Values as a percentage (G30), in place of a number of rows when both come up.
                        Arbitraries.of("1", "12.5", "25", "50", "100").map(java.math.BigDecimal::new).injectNull(0.8),
                        // A crosstab (G35), when a totals query has the parts for one, with these of its heading's values.
                        Arbitraries.of(false, true, true),
                        Arbitraries.integers().between(0, 999))
                .as((columns, unique, top, all, percent, crosstab, headings) -> {
                    DesignView design = design(canvas, totals, columns, unique, top, all && !totals, percent);
                    return crosstab && totals ? crosstab(canvas, design, headings) : design;
                })))
                .filter(DesignRoundTripProperties::writable);
    }

    private enum Unique { NEITHER, VALUES, RECORDS }

    /**
     * Access's grid rules the generator leaves to here: a Where column is hidden and unsorted, and so on. With Unique
     * Records, only the fields of the first field's source stay shown or sorted, and its joins are inner, so that most such
     * designs can be written.
     */
    private static DesignView design(Canvas canvas, boolean totals, List<GridColumn> generated, Unique uniqueness,
                                     Integer top, boolean outputAllFields, java.math.BigDecimal percent) {
        boolean unique = uniqueness == Unique.VALUES;
        boolean records = uniqueness == Unique.RECORDS && !totals && !outputAllFields;
        String shownSource = generated.stream().filter(c -> c.expression() == null).map(GridColumn::table).findFirst().orElse(null);
        List<GridColumn> columns = new ArrayList<>();
        for (int i = 0; i < generated.size(); i++) {
            GridColumn c = generated.get(i);
            if (c.alias() != null) {
                c = c.alias("A" + (i + 1));
            }
            if (totals && c.total() instanceof Total.Where) {
                c = c.show(false).sort(null);
            }
            if (records && (c.expression() != null || !c.table().equals(shownSource))) {
                c = c.show(false).sort(null);
            }
            if (unique && c.sort() != null) {
                c = c.show(true); // with DISTINCT, ORDER BY may only use what is output
            }
            columns.add(c);
        }
        List<JoinLine> joins = canvas.joins().stream().map(j -> records && j.touches(shownSource)
                ? new JoinLine(j.leftSource(), j.leftColumn(), j.rightSource(), j.rightColumn(), JoinType.INNER) : j).toList();
        return new DesignView(canvas.sources(), joins, columns, totals, unique, percent == null ? top : null, outputAllFields,
                percent, records);
    }

    /** Literal values of each kind, for a crosstab's Column Headings. */
    private static final Map<Kind, List<String>> HEADINGS = Map.of(
            Kind.NUMBER, List.of("1", "2", "-3", "4.5"),
            Kind.TEXT, List.of("'Completed'", "'Shipped'", "'It''s'", "'UK'"),
            Kind.DATE, List.of("DATE '2026-11-01'", "DATE '2026-10-15'"),
            Kind.BOOLEAN, List.of("TRUE", "FALSE"));

    /**
     * The totals design made a crosstab, as Access's rules allow one: the first field grouped is the Column Heading, the
     * first total such as Sum the Value, and the other output columns the Row Headings. Unchanged without those parts.
     */
    private static DesignView crosstab(Canvas canvas, DesignView design, int seed) {
        List<GridColumn> columns = new ArrayList<>(design.columns());
        int heading = -1;
        int value = -1;
        for (int i = 0; i < columns.size(); i++) {
            GridColumn c = columns.get(i);
            if (heading < 0 && c.total() instanceof Total.GroupBy && c.expression() == null) heading = i;
            if (value < 0 && c.total() instanceof Total.Aggregate) value = i;
        }
        if (heading < 0 || value < 0) {
            return design;
        }
        boolean rows = false;
        for (int i = 0; i < columns.size(); i++) {
            GridColumn c = columns.get(i);
            if (i == heading) {
                c = c.crosstab(Crosstab.COLUMN_HEADING).sort(null);
            } else if (i == value) {
                c = c.crosstab(Crosstab.VALUE).sort(null).criteria(new String[0]);
            } else if (!(c.total() instanceof Total.Where) && (c.show() || design.uniqueValues() && c.sort() != null)) {
                c = c.crosstab(Crosstab.ROW_HEADING); // with DISTINCT, ORDER BY may only use what is output
                rows = true;
            }
            columns.set(i, c);
        }
        if (!rows) {
            return design;
        }
        GridColumn h = columns.get(heading);
        String table = canvas.sources().stream().filter(s -> s.alias().equals(h.table())).findFirst().orElseThrow().table().getLast();
        Kind kind = TABLES.get(table).stream().filter(f -> f.name().equals(h.field())).findFirst().orElseThrow().kind();
        List<String> values = HEADINGS.get(kind);
        List<String> headings = new ArrayList<>();
        for (int i = 0; i < values.size(); i++) {
            if ((seed >> i & 1) == 1 || i == seed % values.size()) headings.add(values.get(i));
        }
        return new DesignView(design.sources(), design.joins(), columns, true, design.uniqueValues(), design.topValues(),
                false, design.topPercent(), false, true, headings);
    }

    /** Designs the designer itself would refuse (an ambiguous outer join, nothing to output) are not generated. */
    private static boolean writable(DesignView design) {
        if (!design.outputAllFields() && design.columns().stream().noneMatch(GridColumn::show)) {
            return false;
        }
        try {
            DesignToSql.toSql(design);
            return true;
        } catch (DesignException | AmbiguousJoinException e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ canvas

    private static final Arbitrary<JoinType> JOIN_TYPES = Arbitraries.of(JoinType.INNER, JoinType.LEFT, JoinType.RIGHT);

    Arbitrary<Canvas> canvases() {
        return Arbitraries.of(List.copyOf(TABLES.keySet()))
                .flatMap(start -> Arbitraries.integers().between(0, 3)
                        .flatMap(more -> grow(new Canvas(List.of(Source.of(start)), List.of()), more)))
                .flatMap(DesignRoundTripProperties::maybeSecondCopy)
                .flatMap(DesignRoundTripProperties::maybeRenamed)
                .flatMap(DesignRoundTripProperties::maybeUnjoined);
    }

    /** Adds {@code more} tables, each joined to the canvas along a foreign key, in either direction. */
    private static Arbitrary<Canvas> grow(Canvas canvas, int more) {
        Set<String> on = canvas.tables();
        List<ForeignKey> next = FOREIGN_KEYS.stream()
                .filter(fk -> on.contains(fk.fromTable()) != on.contains(fk.toTable())).toList();
        if (more == 0 || next.isEmpty()) {
            return Arbitraries.just(canvas);
        }
        return Combinators.combine(Arbitraries.of(next), JOIN_TYPES, Arbitraries.of(false, true)).as((fk, type, flip) -> {
            String added = on.contains(fk.fromTable()) ? fk.toTable() : fk.fromTable();
            JoinLine line = flip
                    ? new JoinLine(fk.toTable(), fk.toField(), fk.fromTable(), fk.fromField(), type)
                    : new JoinLine(fk.fromTable(), fk.fromField(), fk.toTable(), fk.toField(), type);
            return new Canvas(append(canvas.sources(), Source.of(added)), append(canvas.joins(), line));
        }).flatMap(grown -> grow(grown, more - 1));
    }

    /** Sometimes a second copy of a table, named {@code Table_1} as in Access, joined to the first on one field. */
    private static Arbitrary<Canvas> maybeSecondCopy(Canvas canvas) {
        return Combinators.combine(Arbitraries.of(canvas.sources()), Arbitraries.integers().between(0, 5),
                Arbitraries.integers().between(0, 99), JOIN_TYPES).as((source, roll, field, type) -> {
            if (roll > 0) {
                return canvas;
            }
            String table = source.table().getLast();
            List<Field> fields = TABLES.get(table);
            String on = fields.get(field % fields.size()).name();
            Source copy = new Source(table + "_1", List.of(table));
            return new Canvas(append(canvas.sources(), copy),
                    append(canvas.joins(), new JoinLine(source.alias(), on, copy.alias(), on, type)));
        });
    }

    /** Sometimes a source is renamed, as its Alias property renames it (V24), its join lines following. */
    private static Arbitrary<Canvas> maybeRenamed(Canvas canvas) {
        return Combinators.combine(Arbitraries.of(canvas.sources()), Arbitraries.integers().between(0, 3)).as((source, roll) -> {
            if (roll > 0) {
                return canvas;
            }
            String from = source.alias();
            String to = "My " + from;
            java.util.function.UnaryOperator<String> name = alias -> alias.equals(from) ? to : alias;
            return new Canvas(canvas.sources().stream().map(s -> s == source ? new Source(to, s.table()) : s).toList(),
                    canvas.joins().stream().map(j -> new JoinLine(name.apply(j.leftSource()), j.leftColumn(),
                            name.apply(j.rightSource()), j.rightColumn(), j.type())).toList());
        });
    }

    /** Sometimes a join line is left out, so its source is cross-joined, as Access does. */
    private static Arbitrary<Canvas> maybeUnjoined(Canvas canvas) {
        if (canvas.joins().isEmpty()) {
            return Arbitraries.just(canvas);
        }
        return Combinators.combine(Arbitraries.integers().between(0, 7), Arbitraries.integers().between(0, 99))
                .as((roll, which) -> {
                    if (roll > 0) {
                        return canvas;
                    }
                    List<JoinLine> joins = new ArrayList<>(canvas.joins());
                    joins.remove(which % joins.size());
                    return new Canvas(canvas.sources(), joins);
                });
    }

    // ------------------------------------------------------------------ grid columns

    Arbitrary<GridColumn> column(Canvas canvas, boolean totals) {
        return value(canvas, totals).flatMap(v -> total(v, totals).flatMap(total -> Combinators.combine(
                        v.allFields() ? Arbitraries.just((Direction) null)
                                : Arbitraries.of(Direction.ASCENDING, Direction.DESCENDING).injectNull(0.7),
                        Arbitraries.of(true, true, true, false),
                        v.allFields() ? Arbitraries.just(false) : Arbitraries.of(false, false, true),
                        v.allFields() ? Arbitraries.just(List.<String>of()) : criteria(resultKind(v, total)))
                .as((sort, show, aliased, criteria) -> new GridColumn(v.table(), v.field(), v.expression(),
                        aliased ? "alias" : null, total, sort, show, criteria))));
    }

    private static Arbitrary<Value> value(Canvas canvas, boolean totals) {
        List<SourceField> fields = new ArrayList<>();
        for (Source s : canvas.sources()) {
            TABLES.get(s.table().getLast()).forEach(f -> fields.add(new SourceField(s.alias(), f)));
        }
        Arbitrary<Value> field = Arbitraries.of(fields)
                .map(f -> new Value(f.alias(), f.field().name(), null, f.field().kind(), false));
        Arbitrary<Value> expression = Combinators.combine(Arbitraries.of(fields), Arbitraries.integers().between(0, 99))
                .as((f, i) -> {
                    List<Expression> forKind = EXPRESSIONS.get(f.field().kind());
                    Expression e = forKind.get(i % forKind.size());
                    return new Value(null, null, e.sql(f), e.kind(), false);
                });
        if (totals) {
            List<SourceField> numbers = fields.stream().filter(f -> f.field().kind() == Kind.NUMBER).toList();
            Arbitrary<Value> aggregate = Combinators.combine(Arbitraries.of(numbers), Arbitraries.integers().between(0, 99))
                    .as((f, i) -> new Value(null, null, AGGREGATE_EXPRESSIONS.get(i % AGGREGATE_EXPRESSIONS.size())
                            .replace("{f}", f.sql()), Kind.NUMBER, true));
            return Arbitraries.frequencyOf(
                    net.jqwik.api.Tuple.of(6, field), net.jqwik.api.Tuple.of(3, expression), net.jqwik.api.Tuple.of(1, aggregate));
        }
        Arbitrary<Value> allFields = Arbitraries.of(canvas.sources()).map(s -> new Value(s.alias(), "*", null, null, false));
        return Arbitraries.frequencyOf(
                net.jqwik.api.Tuple.of(6, field), net.jqwik.api.Tuple.of(3, expression), net.jqwik.api.Tuple.of(1, allFields));
    }

    /** The Total row: Expression for a Field cell that holds aggregates; otherwise any option the value's type allows. */
    private static Arbitrary<Total> total(Value v, boolean totals) {
        if (!totals) {
            return Arbitraries.just(Total.GROUP_BY);
        }
        if (v.aggregateInside()) {
            return Arbitraries.just(Total.EXPRESSION);
        }
        List<Total> options = new ArrayList<>(List.of(Total.GROUP_BY, Total.GROUP_BY, Total.WHERE,
                Total.aggregate(SqlStdOperatorTable.COUNT), Total.aggregate(SqlStdOperatorTable.MIN),
                Total.aggregate(SqlStdOperatorTable.MAX)));
        if (v.kind() == Kind.NUMBER) {
            options.addAll(List.of(Total.aggregate(SqlStdOperatorTable.SUM), Total.aggregate(SqlStdOperatorTable.AVG),
                    Total.aggregate(SqlStdOperatorTable.STDDEV_SAMP), Total.aggregate(SqlStdOperatorTable.VAR_SAMP)));
        }
        return Arbitraries.of(options);
    }

    /** The type criteria on the column compare against: an aggregate's result, or the value's own. */
    private static Kind resultKind(Value v, Total total) {
        if (total instanceof Total.Aggregate a) {
            return switch (a.function().getKind()) {
                case MIN, MAX -> v.kind();
                default -> Kind.NUMBER;
            };
        }
        return v.kind();
    }

    record Expression(String template, Kind kind) {

        String sql(SourceField f) {
            return template.replace("{f}", f.sql());
        }
    }

    static final Map<Kind, List<Expression>> EXPRESSIONS = Map.of(
            Kind.NUMBER, List.of(new Expression("{f} * 2", Kind.NUMBER), new Expression("{f} + 1", Kind.NUMBER),
                    new Expression("ABS({f})", Kind.NUMBER), new Expression("{f} - {f} / 2", Kind.NUMBER)),
            Kind.TEXT, List.of(new Expression("UPPER({f})", Kind.TEXT), new Expression("CHAR_LENGTH({f})", Kind.NUMBER),
                    new Expression("{f} || ' (x)'", Kind.TEXT), new Expression("SUBSTRING({f} FROM 1 FOR 3)", Kind.TEXT)),
            Kind.DATE, List.of(new Expression("{f} > DATE '2026-11-01'", Kind.BOOLEAN),
                    new Expression("EXTRACT(YEAR FROM {f})", Kind.NUMBER)),
            Kind.BOOLEAN, List.of(new Expression("NOT {f}", Kind.BOOLEAN)));

    static final List<String> AGGREGATE_EXPRESSIONS = List.of("SUM({f}) * 2", "MAX({f})", "AVG({f}) + 1", "COUNT(*)");

    // ------------------------------------------------------------------ criteria cells

    /** Criteria rows: blank cells allowed, as the grid has them. */
    private static Arbitrary<List<String>> criteria(Kind kind) {
        return Arbitraries.frequencyOf(net.jqwik.api.Tuple.of(1, Arbitraries.just("")), net.jqwik.api.Tuple.of(3, cell(kind)))
                .list().ofMaxSize(3);
    }

    static final Map<Kind, List<String>> CRITERIA = Map.of(
            Kind.NUMBER, List.of("> {n}", ">= {n}", "< {n}", "<= {n}", "<> {n}", "{n}", "BETWEEN {n} AND {m}",
                    "NOT BETWEEN {n} AND {m}", "IN ({n}, {m})", "NOT IN ({n}, {m})", "IS NULL", "IS NOT NULL",
                    ">= :MinValue", "> {n} AND < {m}", "< {n} OR > {m}"),
            Kind.TEXT, List.of("'{s}'", "<> '{s}'", "LIKE '{s}%'", "NOT LIKE '{s}%'", "IN ('{s}', '{t}')", "IS NULL",
                    "IS NOT NULL", ":TextValue", "'{s}' OR '{t}'", "> '{s}'"),
            Kind.DATE, List.of(">= DATE '2026-11-01'", "DATE '2026-11-05'", "BETWEEN DATE '2026-01-01' AND DATE '2026-12-31'",
                    "IS NULL", "< :DateValue"),
            Kind.BOOLEAN, List.of("TRUE", "FALSE", "IS NULL", "IS NOT NULL"));

    private static Arbitrary<String> cell(Kind kind) {
        return Combinators.combine(Arbitraries.of(CRITERIA.get(kind)),
                Arbitraries.of("0", "1", "5", "42", "100", "99.5", "-3", "1000000"),
                Arbitraries.of("0", "2", "10", "250", "7.25"),
                Arbitraries.of("A", "Seattle", "O''Brien", "x y", "Completed"),
                Arbitraries.of("B", "UK", "Shipped", "%"))
                .as((template, n, m, s, t) -> template.replace("{n}", n).replace("{m}", m)
                        .replace("{s}", s).replace("{t}", t));
    }

    private static <T> List<T> append(List<T> list, T item) {
        List<T> result = new ArrayList<>(list);
        result.add(item);
        return result;
    }
}
