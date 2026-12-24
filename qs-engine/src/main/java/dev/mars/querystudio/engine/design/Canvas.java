package dev.mars.querystudio.engine.design;

import dev.mars.querystudio.engine.compiler.SavedQuerySchema;
import org.apache.calcite.rel.RelReferentialConstraint;
import org.apache.calcite.rel.type.RelDataType;
import org.apache.calcite.rel.type.RelDataTypeField;
import org.apache.calcite.rel.type.RelDataTypeSystem;
import org.apache.calcite.schema.Schema;
import org.apache.calcite.schema.SchemaPlus;
import org.apache.calcite.schema.Table;
import org.apache.calcite.sql.JoinType;
import org.apache.calcite.sql.type.SqlTypeFactoryImpl;
import org.apache.calcite.util.ImmutableBitSet;
import org.apache.calcite.util.mapping.IntPair;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Canvas edits that follow Access's rules and need the catalog. Reads only Calcite's model of the
 * connection: row types, primary keys as statistic keys, and foreign keys as referential constraints.
 */
public final class Canvas {

    private static final SqlTypeFactoryImpl TYPES = new SqlTypeFactoryImpl(RelDataTypeSystem.DEFAULT);

    private Canvas() {
    }

    /**
     * Adds a table or view to the canvas, as Access does when it is added from the Add Tables pane:
     * <ul>
     *   <li>the first copy is named after the table; further copies take the first free name of
     *       {@code Customers_1}, {@code Customers_2}…;</li>
     *   <li>the first copy is joined to each first copy already on the canvas: one inner join per
     *       foreign-key column, drawn from the referenced table; between tables with no foreign key,
     *       Access's AutoJoin rule joins fields of the same name and type where one side is the
     *       primary key. AutoJoin is never used with a view;</li>
     *   <li>a further copy draws no joins: it is added for a self-join or another role, which the
     *       user joins by hand.</li>
     * </ul>
     *
     * @param table the table's qualified name: schema and name, or the name alone in a database
     *              without schemas
     * @throws DesignException if the connection has no such table
     */
    public static DesignView addSource(DesignView design, SchemaPlus schema, List<String> table) {
        return addSource(design, schema, table, true);
    }

    /**
     * Adds a table or view as {@link #addSource(DesignView, SchemaPlus, List)} does, with Access's Enable
     * AutoJoin option: when it is off, only foreign keys draw joins.
     */
    public static DesignView addSource(DesignView design, SchemaPlus schema, List<String> table, boolean autoJoin) {
        if (table.size() == 2 && table.getFirst().equals(SavedQuerySchema.NAME)) {
            throw new DesignException(SavedQuerySchema.RESERVED, null);
        }
        Table added = table(schema, table);
        if (added == null) {
            throw new DesignException("There is no table or view named " + String.join(".", table) + ".", null);
        }
        String name = table.getLast();
        String alias = freeAlias(design, name);
        List<Source> sources = new ArrayList<>(design.sources());
        sources.add(new Source(alias, table));
        List<JoinLine> joins = new ArrayList<>(design.joins());
        if (alias.equals(name)) {
            for (Source existing : design.sources()) {
                if (existing.savedQuery() || existing.aliased() || existing.table().equals(table)) {
                    continue;
                }
                Table otherTable = table(schema, existing.table());
                if (otherTable == null) {
                    continue;
                }
                List<JoinLine> keyed = foreignKeyJoins(new Named(name, table, added),
                        new Named(existing.alias(), existing.table(), otherTable));
                joins.addAll(keyed.isEmpty() && autoJoin ? autoJoins(name, added, existing.alias(), otherTable) : keyed);
            }
        }
        return new DesignView(sources, joins, design.columns(), design.totals(), design.uniqueValues(),
                design.topValues(), design.outputAllFields(), design.topPercent(), design.uniqueRecords(),
                design.crosstab(), design.columnHeadings());
    }

    /**
     * Renames a source, as Access's Alias property does: the source, its joins and its columns follow, and
     * every criteria cell and expression that names it is rewritten where it names it, the rest as typed.
     *
     * @throws DesignException if there is no such source, or the new name is not a name or is taken
     */
    public static DesignView renameSource(DesignView design, String from, String to) {
        if (design.sources().stream().noneMatch(s -> s.alias().equals(from))) {
            throw new DesignException("There is no source named " + from + ".", null);
        }
        if (to.isBlank() || !to.equals(to.strip()) || to.contains(".") || to.contains("\"")) {
            throw new DesignException("An alias is a name without a dot, a double quote, or spaces at either end.", null);
        }
        if (to.equals(from)) {
            return design;
        }
        if (design.sources().stream().anyMatch(s -> s.alias().equals(to))) {
            throw new DesignException("Another source is already named " + to + ".", null);
        }
        java.util.function.UnaryOperator<String> name = s -> from.equals(s) ? to : s;
        List<Source> sources = design.sources().stream().map(s -> new Source(name.apply(s.alias()), s.table())).toList();
        List<JoinLine> joins = design.joins().stream().map(j -> new JoinLine(name.apply(j.leftSource()), j.leftColumn(),
                name.apply(j.rightSource()), j.rightColumn(), j.type())).toList();
        List<GridColumn> columns = design.columns().stream().map(c -> new GridColumn(name.apply(c.table()), c.field(),
                CellSql.renameSource(c.expression(), false, from, to), c.alias(), c.total(), c.sort(), c.show(),
                c.criteria().stream().map(cell -> CellSql.renameSource(cell, true, from, to)).toList())).toList();
        return new DesignView(sources, joins, columns, design.totals(), design.uniqueValues(), design.topValues(),
                design.outputAllFields(), design.topPercent(), design.uniqueRecords(),
                design.crosstab(), design.columnHeadings());
    }

    /** Adds a table of a database without schemas, by its name. */
    public static DesignView addSource(DesignView design, SchemaPlus schema, String table) {
        return addSource(design, schema, List.of(table));
    }

    /** A source on the canvas: its alias, its table's qualified name, and the table. */
    private record Named(String alias, List<String> qualifiedName, Table table) {
    }

    /** The table at this path of sub-schemas, or null. */
    private static Table table(SchemaPlus schema, List<String> qualifiedName) {
        SchemaPlus s = schema;
        for (String part : qualifiedName.subList(0, qualifiedName.size() - 1)) {
            s = s.subSchemas().get(part);
            if (s == null) {
                return null;
            }
        }
        return s.tables().get(qualifiedName.getLast());
    }

    /**
     * Adds a saved query to the canvas as a source, under its name ({@code Name_1} for a further
     * copy). It draws no joins: Access never auto-joins queries, and a query has no keys.
     *
     * @param id   the saved query's ID, which the {@code queries} schema knows it by
     * @param name the saved query's name, shown on its card
     * @throws DesignException if the user has no such saved query on this connection
     */
    public static DesignView addSavedQuery(DesignView design, SchemaPlus schema, String id, String name) {
        SchemaPlus queries = schema.subSchemas().get(SavedQuerySchema.NAME);
        if (queries == null || queries.tables().get(id) == null) {
            throw new DesignException("There is no saved query named " + name + ".", null);
        }
        List<Source> sources = new ArrayList<>(design.sources());
        sources.add(new Source(freeAlias(design, name), List.of(SavedQuerySchema.NAME, id)));
        return new DesignView(sources, design.joins(), design.columns(), design.totals(), design.uniqueValues(),
                design.topValues(), design.outputAllFields(), design.topPercent(), design.uniqueRecords(),
                design.crosstab(), design.columnHeadings());
    }

    /** The name itself, or the first free one of {@code name_1}, {@code name_2}… */
    private static String freeAlias(DesignView design, String name) {
        Set<String> taken = new HashSet<>();
        design.sources().forEach(s -> taken.add(s.alias()));
        String alias = name;
        for (int n = 1; taken.contains(alias); n++) {
            alias = name + "_" + n;
        }
        return alias;
    }

    /** Foreign keys in either direction, one line per column pair, from the referenced table. */
    private static List<JoinLine> foreignKeyJoins(Named a, Named b) {
        List<JoinLine> joins = new ArrayList<>();
        joins.addAll(referencing(a, b));
        joins.addAll(referencing(b, a));
        return joins;
    }

    /** Joins for {@code from}'s foreign keys that reference {@code to}, matched by qualified name. */
    private static List<JoinLine> referencing(Named from, Named to) {
        List<JoinLine> joins = new ArrayList<>();
        List<RelReferentialConstraint> constraints = from.table().getStatistic().getReferentialConstraints();
        if (constraints == null) {
            return joins;
        }
        List<RelDataTypeField> fromFields = fields(from.table());
        List<RelDataTypeField> toFields = fields(to.table());
        for (RelReferentialConstraint fk : constraints) {
            if (!fk.getTargetQualifiedName().equals(to.qualifiedName())) {
                continue;
            }
            for (IntPair pair : fk.getColumnPairs()) {
                joins.add(new JoinLine(to.alias(), toFields.get(pair.target).getName(),
                        from.alias(), fromFields.get(pair.source).getName(), JoinType.INNER));
            }
        }
        return joins;
    }

    /** Access's AutoJoin: same name, same type, one side the primary key; tables only. */
    private static List<JoinLine> autoJoins(String added, Table addedTable, String existing, Table existingTable) {
        List<JoinLine> joins = new ArrayList<>();
        if (addedTable.getJdbcTableType() != Schema.TableType.TABLE
                || existingTable.getJdbcTableType() != Schema.TableType.TABLE) {
            return joins;
        }
        List<RelDataTypeField> existingFields = fields(existingTable);
        for (RelDataTypeField field : fields(addedTable)) {
            RelDataTypeField match = existingFields.stream()
                    .filter(f -> f.getName().equals(field.getName())).findFirst().orElse(null);
            if (match == null || match.getType().getSqlTypeName() != field.getType().getSqlTypeName()) {
                continue;
            }
            if (isKey(existingTable, match.getIndex())) {
                joins.add(new JoinLine(existing, match.getName(), added, field.getName(), JoinType.INNER));
            } else if (isKey(addedTable, field.getIndex())) {
                joins.add(new JoinLine(added, field.getName(), existing, match.getName(), JoinType.INNER));
            }
        }
        return joins;
    }

    /** The field alone is the table's primary key. */
    private static boolean isKey(Table table, int field) {
        List<ImmutableBitSet> keys = table.getStatistic().getKeys();
        return keys != null && keys.contains(ImmutableBitSet.of(field));
    }

    private static List<RelDataTypeField> fields(Table table) {
        RelDataType rowType = table.getRowType(TYPES);
        return rowType.getFieldList();
    }
}
