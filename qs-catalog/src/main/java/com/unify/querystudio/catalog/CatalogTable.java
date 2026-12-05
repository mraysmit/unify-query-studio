package com.unify.querystudio.catalog;

import com.unify.querystudio.dialects.ColumnTypeResolver;
import com.unify.querystudio.dialects.JdbcColumn;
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
     * @param referencedColumns a null entry means the referenced table's primary key column in that
     *                          position ("REFERENCES parent" without a column list)
     */
    record ForeignKey(String referencedTable, List<String> columns, List<String> referencedColumns) {
    }

    /** Reads a table's details. */
    interface Loader {
        Details load(String table, Schema.TableType kind);
    }

    private final String name;
    private final Schema.TableType kind;
    private final ColumnTypeResolver columnTypes;
    private final Loader loader;
    private final Function<String, CatalogTable> catalog;
    private Details details;
    private Statistic statistic;

    /** @param catalog the other tables of the catalog, by name; null for one the catalog does not show */
    CatalogTable(String name, Schema.TableType kind, ColumnTypeResolver columnTypes, Loader loader,
                 Function<String, CatalogTable> catalog) {
        this.name = name;
        this.kind = kind;
        this.columnTypes = columnTypes;
        this.loader = loader;
        this.catalog = catalog;
    }

    public String name() {
        return name;
    }

    /** The columns as the database reported them, in database order. */
    public List<JdbcColumn> columns() {
        return details().columns();
    }

    synchronized Details details() {
        if (details == null) {
            details = loader.load(name, kind);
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
                List<IntPair> pairs = new ArrayList<>();
                for (int i = 0; i < fk.columns().size(); i++) {
                    String referenced = fk.referencedColumns().get(i) != null ? fk.referencedColumns().get(i)
                            : target.details().primaryKey().get(i);
                    pairs.add(IntPair.of(indexOf(d.columns(), fk.columns().get(i)), indexOf(target.columns(), referenced)));
                }
                foreignKeys.add(RelReferentialConstraintImpl.of(List.of(name), List.of(fk.referencedTable()), pairs));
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
