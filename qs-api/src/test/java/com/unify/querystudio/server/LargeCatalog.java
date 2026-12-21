package com.unify.querystudio.server;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * A generated SQLite catalog of many tables, for measuring requirement N5 on a large schema. Table
 * {@code tN} has an {@code id} primary key, twelve columns {@code c0}… of text, number and date, and
 * (after the first) a {@code parent_id} foreign key to {@code tN-1}.
 */
final class LargeCatalog {

    static final int TABLES = 1000;

    private LargeCatalog() {
    }

    static Path create(Path file, int tables) throws SQLException {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file); Statement s = c.createStatement()) {
            c.setAutoCommit(false);
            for (int t = 0; t < tables; t++) {
                StringBuilder columns = new StringBuilder("id INTEGER PRIMARY KEY");
                for (int k = 0; k < 12; k++) {
                    columns.append(", c").append(k).append(switch (k % 3) {
                        case 0 -> " TEXT";
                        case 1 -> " INTEGER";
                        default -> " DATE";
                    });
                }
                if (t > 0) {
                    columns.append(", parent_id INTEGER REFERENCES t").append(t - 1).append("(id)");
                }
                s.execute("CREATE TABLE t" + t + " (" + columns + ")");
            }
            c.commit();
        }
        return file;
    }
}
