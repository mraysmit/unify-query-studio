package dev.mars.querystudio.engine.dialects;

import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

/** A table's primary key in key order and its imported keys grouped by constraint, in key order. */
public record KeyMetadata(List<String> primaryKey, List<ImportedColumn> imported) {

    /** Sequence starts at one for each constraint. An omitted target column means the primary key. */
    public record ImportedColumn(int sequence, String column, String targetSchema, String targetTable,
                                 String targetColumn) {
    }

    public static KeyMetadata read(DialectSupport dialect, DatabaseMetaData meta, String schema, String table)
            throws SQLException {
        if (dialect.id().equals("sqlite")) {
            return sqlite(meta, table);
        }
        var primary = new TreeMap<Integer, String>();
        try (var rows = meta.getPrimaryKeys(null, schema, table)) {
            while (rows.next()) {
                primary.put(rows.getInt("KEY_SEQ"), rows.getString("COLUMN_NAME"));
            }
        }
        var imported = new ArrayList<ImportedColumn>();
        try (var rows = meta.getImportedKeys(null, schema, table)) {
            while (rows.next()) {
                imported.add(new ImportedColumn(rows.getInt("KEY_SEQ"), rows.getString("FKCOLUMN_NAME"),
                        rows.getString("PKTABLE_SCHEM"), rows.getString("PKTABLE_NAME"), rows.getString("PKCOLUMN_NAME")));
            }
        }
        return new KeyMetadata(List.copyOf(primary.values()), List.copyOf(imported));
    }

    /**
     * SQLite JDBC repeats the first primary key column for every implicit reference in a compound
     * key. The native metadata retains the omission. Resolve explicit references with SQLite's own
     * identifier comparison and keep the original spelling of missing names for diagnostics.
     */
    private static KeyMetadata sqlite(DatabaseMetaData meta, String table) throws SQLException {
        var connection = meta.getConnection();
        var primary = new ArrayList<String>();
        try (var query = connection.prepareStatement("SELECT name FROM pragma_table_xinfo(?) WHERE pk > 0 ORDER BY pk")) {
            query.setString(1, table);
            try (var rows = query.executeQuery()) {
                while (rows.next()) {
                    primary.add(rows.getString(1));
                }
            }
        }
        var imported = new ArrayList<ImportedColumn>();
        try (var query = connection.prepareStatement("""
                SELECT fk.seq + 1, fk."from", coalesce(parent.name, fk."table"), coalesce(col.name, fk."to")
                FROM pragma_foreign_key_list(?) AS fk
                LEFT JOIN sqlite_schema AS parent ON parent.type = 'table' AND parent.name = fk."table" COLLATE NOCASE
                LEFT JOIN pragma_table_xinfo(parent.name) AS col ON col.name = fk."to" COLLATE NOCASE
                ORDER BY fk.id, fk.seq
                """)) {
            query.setString(1, table);
            try (var rows = query.executeQuery()) {
                while (rows.next()) {
                    imported.add(new ImportedColumn(rows.getInt(1), rows.getString(2), null,
                            rows.getString(3), rows.getString(4)));
                }
            }
        }
        return new KeyMetadata(List.copyOf(primary), List.copyOf(imported));
    }
}
