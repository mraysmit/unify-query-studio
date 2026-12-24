package dev.mars.querystudio.engine.dialects;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Target databases are opened read-only: defence in depth behind the SELECT-only compiler. */
class ReadOnlyConnectionTest {

    static final DialectSupport SQLITE = DialectSupport.forId("sqlite");

    @Test
    void sqliteConnectionsCanReadButNotWrite(@TempDir Path dir) throws Exception {
        Path db = dir.resolve("t.db");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db)) {
            c.createStatement().execute("CREATE TABLE t (x INTEGER)");
            c.createStatement().execute("INSERT INTO t VALUES (1)");
        }
        try (Connection c = SQLITE.openReadOnly("jdbc:sqlite:" + db)) {
            try (ResultSet rs = c.createStatement().executeQuery("SELECT x FROM t")) {
                assertThat(rs.next()).isTrue();
            }
            assertThatThrownBy(() -> c.createStatement().execute("INSERT INTO t VALUES (2)"))
                    .isInstanceOf(SQLException.class);
            assertThatThrownBy(() -> c.createStatement().execute("CREATE TABLE u (y INTEGER)"))
                    .isInstanceOf(SQLException.class);
        }
    }

    @Test
    void sqliteConnectionsMatchLikeWithItsCase_asStandardSqlDoes(@TempDir Path dir) throws Exception {
        Path db = dir.resolve("t.db");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db)) {
            c.createStatement().execute("CREATE TABLE t (x INTEGER)");
        }
        // SQLite's own LIKE ignores case; standard SQL's, and PostgreSQL's, do not (finding F6, decided 2026-12-14).
        try (Connection c = SQLITE.openReadOnly("jdbc:sqlite:" + db);
             ResultSet rs = c.createStatement().executeQuery("SELECT 'amelia' LIKE 'A%', 'Amelia' LIKE 'A%', 'amelia' NOT LIKE 'A%'")) {
            assertThat(rs.next()).isTrue();
            assertThat(List.of(rs.getInt(1), rs.getInt(2), rs.getInt(3))).containsExactly(0, 1, 1);
        }
    }

    @Test
    void postgresqlConnectionsCanReadButNotWrite() throws Exception {
        String url = dev.mars.querystudio.testkit.NorthstarPostgres.create();
        try (Connection c = DialectSupport.forId("postgresql").openReadOnly(url)) {
            try (ResultSet rs = c.createStatement().executeQuery("SELECT count(*) FROM \"Orders\"")) {
                assertThat(rs.next()).isTrue();
            }
            assertThatThrownBy(() -> c.createStatement().execute("DELETE FROM \"OrderItems\""))
                    .isInstanceOf(SQLException.class).hasMessageContaining("read-only");
            assertThatThrownBy(() -> c.createStatement().execute("CREATE TABLE u (y integer)"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("read-only");
        }
    }

    @Test
    void aMissingSqliteFileIsAnErrorAndIsNotCreated(@TempDir Path dir) {
        Path missing = dir.resolve("missing.db");
        assertThatThrownBy(() -> SQLITE.openReadOnly("jdbc:sqlite:" + missing)).isInstanceOf(SQLException.class);
        assertThat(Files.exists(missing)).isFalse();
    }
}
