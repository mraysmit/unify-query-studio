package com.unify.querystudio.catalog;

import com.unify.querystudio.dialects.DialectSupport;
import com.unify.querystudio.dialects.JdbcColumn;
import org.apache.calcite.rel.RelReferentialConstraint;
import org.apache.calcite.schema.Schema;
import org.apache.calcite.schema.SchemaPlus;
import org.apache.calcite.tools.Frameworks;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Reads a database's catalog through standard JDBC metadata into a Calcite schema: one
 * {@link CatalogTable} per table or view, with primary keys as {@code Statistic} keys and foreign
 * keys as {@link RelReferentialConstraint}s. Database-specific behaviour comes from the
 * {@link DialectSupport}: column types and which system tables to hide.
 *
 * <p>Read from a {@link ConnectionSource}, the catalog loads lazily (requirement F2): the table names
 * now, each table's details when Calcite first asks for them, each read on a connection of its own.
 * Read from an open connection, everything is read at once.
 */
public final class CatalogReader {

    /** Opens a connection to the database for one read; the reader closes it. */
    @FunctionalInterface
    public interface ConnectionSource {
        Connection open() throws SQLException;
    }

    /** One metadata read. */
    @FunctionalInterface
    private interface Query<T> {
        T read(DatabaseMetaData meta) throws SQLException;
    }

    /** Where metadata reads run: on a connection opened for each, or on one already open. */
    @FunctionalInterface
    private interface Metadata {
        <T> T read(Query<T> query) throws SQLException;
    }

    private CatalogReader() {
    }

    /** The table names now; each table's details on first use, on a connection opened for that read. */
    public static SchemaPlus read(ConnectionSource source, DialectSupport dialect) throws SQLException {
        return build(new Metadata() {
            @Override
            public <T> T read(Query<T> query) throws SQLException {
                try (Connection connection = source.open()) {
                    return query.read(connection.getMetaData());
                }
            }
        }, dialect);
    }

    /** The whole catalog, read now on this connection, as a list of every table needs it. */
    public static SchemaPlus read(Connection connection, DialectSupport dialect) throws SQLException {
        SchemaPlus root = build(new Metadata() {
            @Override
            public <T> T read(Query<T> query) throws SQLException {
                return query.read(connection.getMetaData());
            }
        }, dialect);
        for (String name : root.tables().getNames(org.apache.calcite.schema.lookup.LikePattern.any())) {
            root.tables().get(name).getStatistic();
        }
        return root;
    }

    private static SchemaPlus build(Metadata metadata, DialectSupport dialect) throws SQLException {
        Map<String, Schema.TableType> kinds = metadata.read(meta -> {
            Map<String, Schema.TableType> found = new LinkedHashMap<>();
            try (ResultSet rs = meta.getTables(null, null, "%", new String[] {"TABLE", "VIEW"})) {
                while (rs.next()) {
                    String name = rs.getString("TABLE_NAME");
                    if (!dialect.isSystemTable(name)) {
                        found.put(name, "VIEW".equalsIgnoreCase(rs.getString("TABLE_TYPE"))
                                ? Schema.TableType.VIEW : Schema.TableType.TABLE);
                    }
                }
            }
            return found;
        });
        Map<String, CatalogTable> tables = new LinkedHashMap<>();
        CatalogTable.Loader loader = (table, kind) -> {
            try {
                return metadata.read(meta -> details(meta, table, kind));
            } catch (SQLException e) {
                throw new IllegalStateException("The catalog could not read " + table + ": " + e.getMessage(), e);
            }
        };
        SchemaPlus root = Frameworks.createRootSchema(false);
        kinds.forEach((name, kind) -> {
            CatalogTable table = new CatalogTable(name, kind, dialect.columnTypes(), loader, tables::get);
            tables.put(name, table);
            root.add(name, table);
        });
        return root;
    }

    /** A table's columns, and for a table (not a view) its primary key and foreign keys. */
    private static CatalogTable.Details details(DatabaseMetaData meta, String table, Schema.TableType kind)
            throws SQLException {
        List<JdbcColumn> columns = columns(meta, table);
        if (kind != Schema.TableType.TABLE) {
            return new CatalogTable.Details(columns, List.of(), List.of());
        }
        return new CatalogTable.Details(columns, primaryKey(meta, table), foreignKeys(meta, table));
    }

    private static List<JdbcColumn> columns(DatabaseMetaData meta, String table) throws SQLException {
        TreeMap<Integer, JdbcColumn> byPosition = new TreeMap<>();
        try (ResultSet rs = meta.getColumns(null, null, table, "%")) {
            while (rs.next()) {
                byPosition.put(rs.getInt("ORDINAL_POSITION"), new JdbcColumn(
                        rs.getString("COLUMN_NAME"),
                        rs.getInt("DATA_TYPE"),
                        rs.getString("TYPE_NAME"),
                        rs.getInt("COLUMN_SIZE"),
                        rs.getInt("DECIMAL_DIGITS"),
                        rs.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls));
            }
        }
        return List.copyOf(byPosition.values());
    }

    private static List<String> primaryKey(DatabaseMetaData meta, String table) throws SQLException {
        TreeMap<Integer, String> bySequence = new TreeMap<>();
        try (ResultSet rs = meta.getPrimaryKeys(null, null, table)) {
            while (rs.next()) {
                bySequence.put(rs.getInt("KEY_SEQ"), rs.getString("COLUMN_NAME"));
            }
        }
        return List.copyOf(bySequence.values());
    }

    /** One per foreign key; a compound key's columns arrive as KEY_SEQ 1, 2, … */
    private static List<CatalogTable.ForeignKey> foreignKeys(DatabaseMetaData meta, String table) throws SQLException {
        List<CatalogTable.ForeignKey> result = new ArrayList<>();
        String target = null;
        List<String> from = new ArrayList<>();
        List<String> to = new ArrayList<>();
        try (ResultSet rs = meta.getImportedKeys(null, null, table)) {
            while (rs.next()) {
                if (rs.getInt("KEY_SEQ") == 1 && target != null) {
                    result.add(new CatalogTable.ForeignKey(target, from, to));
                    from = new ArrayList<>();
                    to = new ArrayList<>();
                }
                target = rs.getString("PKTABLE_NAME");
                String referenced = rs.getString("PKCOLUMN_NAME");
                from.add(rs.getString("FKCOLUMN_NAME"));
                to.add(referenced == null || referenced.isEmpty() ? null : referenced);
            }
        }
        if (target != null) {
            result.add(new CatalogTable.ForeignKey(target, from, to));
        }
        return result;
    }
}
