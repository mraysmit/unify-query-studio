package dev.mars.querystudio.engine.catalog;

import dev.mars.querystudio.engine.dialects.ColumnTypeResolver;
import dev.mars.querystudio.engine.dialects.JdbcColumn;
import org.apache.calcite.rel.RelReferentialConstraint;
import org.apache.calcite.rel.RelReferentialConstraintImpl;
import org.apache.calcite.rel.type.RelDataType;
import org.apache.calcite.rel.type.RelDataTypeFactory;
import org.apache.calcite.schema.Schema;
import org.apache.calcite.schema.Statistic;
import org.apache.calcite.schema.Statistics;
import org.apache.calcite.schema.impl.AbstractTable;
import org.apache.calcite.util.ImmutableBitSet;
import org.apache.calcite.util.mapping.IntPair;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * A table or view of a connected database, as Calcite sees it: a row type and a statistic holding
 * its keys and foreign keys. It implements neither ScannableTable nor TranslatableTable, so Calcite
 * can plan against it but never execute against it; the target database runs the SQL.
 *
 * <p>Its details (columns, primary key, foreign keys) are read the first time they are needed, so a
 * query reads only the tables it names (requirement F2). A foreign key is resolved against the table
 * it references only when the statistic is asked for.
 */
public final class CatalogTable extends AbstractTable {

    /** What the database reports about one table. */
    record Details(List<JdbcColumn> columns, List<String> primaryKey, List<ForeignKey> foreignKeys) {
    }

    /**
     * One foreign key by column names, in key order.
     *
     * @param referencedTable   the referenced table's qualified name, schema first where there is one
     * @param referencedColumns a null entry means the referenced table's primary key column in that
     *                          position ("REFERENCES parent" without a column list)
     */
    record ForeignKey(List<String> referencedTable, List<String> columns, List<String> referencedColumns) {
    }

    /** Reads a table's details. */
    interface Loader {
        Details load(List<String> qualifiedName, Schema.TableType kind);
    }

    private final List<String> qualifiedName;
    private final Schema.TableType kind;
    private final ColumnTypeResolver columnTypes;
    private final Loader loader;
    private final Function<List<String>, CatalogTable> catalog;
    private Details details;
    private Statistic statistic;

    /**
     * @param qualifiedName the table's name, with its schema first in a database that has schemas
     * @param catalog       the other tables of the catalog, by qualified name; null for one the catalog
     *                      does not show
     */
    CatalogTable(List<String> qualifiedName, Schema.TableType kind, ColumnTypeResolver columnTypes, Loader loader,
                 Function<List<String>, CatalogTable> catalog) {
        this.qualifiedName = List.copyOf(qualifiedName);
        this.kind = kind;
        this.columnTypes = columnTypes;
        this.loader = loader;
        this.catalog = catalog;
    }

    /** The table's own name, without its schema. */
    public String name() {
        return qualifiedName.getLast();
    }

    /** The name the table is found by: schema and name, or the name alone in a database without schemas. */
    public List<String> qualifiedName() {
        return qualifiedName;
    }

    /** The columns as the database reported them, in database order. */
    public List<JdbcColumn> columns() {
        return details().columns();
    }

    synchronized Details details() {
        if (details == null) {
            details = loader.load(qualifiedName, kind);
        }
        return details;
    }

    @Override
    public RelDataType getRowType(RelDataTypeFactory typeFactory) {
        RelDataTypeFactory.Builder builder = typeFactory.builder();
        for (JdbcColumn column : columns()) {
            builder.add(column.name(), columnTypes.resolve(column, typeFactory));
        }
        return builder.build();
    }

    @Override
    public synchronized Statistic getStatistic() {
        if (statistic == null) {
            Details d = details();
            List<ImmutableBitSet> keys = d.primaryKey().isEmpty() ? List.of()
                    : List.of(ImmutableBitSet.of(d.primaryKey().stream().map(c -> indexOf(d.columns(), c)).toList()));
            List<RelReferentialConstraint> foreignKeys = new ArrayList<>();
            for (ForeignKey fk : d.foreignKeys()) {
                CatalogTable target = catalog.apply(fk.referencedTable());
                if (target == null) {
                    continue; // references a table the catalog does not show
                }
                if (fk.referencedColumns().contains(null) && fk.columns().size() != target.details().primaryKey().size()) {
                    throw new IllegalStateException("Foreign key from " + name() + " to " + target.name()
                            + " must match the number of columns in the primary key");
                }
                List<IntPair> pairs = new ArrayList<>();
                for (int i = 0; i < fk.columns().size(); i++) {
                    String referenced = fk.referencedColumns().get(i) != null ? fk.referencedColumns().get(i)
                            : target.details().primaryKey().get(i);
                    pairs.add(IntPair.of(indexOf(d.columns(), fk.columns().get(i)), indexOf(target.columns(), referenced)));
                }
                foreignKeys.add(RelReferentialConstraintImpl.of(qualifiedName, fk.referencedTable(), pairs));
            }
            statistic = Statistics.of(null, keys, foreignKeys, List.of());
        }
        return statistic;
    }

    @Override
    public Schema.TableType getJdbcTableType() {
        return kind;
    }

    private static int indexOf(List<JdbcColumn> columns, String name) {
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).name().equals(name)) {
                return i;
            }
        }
        throw new IllegalStateException("Column " + name + " is not in the table");
    }
}
