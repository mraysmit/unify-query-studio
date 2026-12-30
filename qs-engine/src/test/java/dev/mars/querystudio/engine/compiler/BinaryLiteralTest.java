package dev.mars.querystudio.engine.compiler;

import dev.mars.querystudio.engine.catalog.CatalogReader;
import dev.mars.querystudio.engine.dialects.DialectSupport;
import dev.mars.querystudio.testkit.NorthstarPostgres;
import org.junit.jupiter.api.Test;

import java.sql.DriverManager;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BinaryLiteralTest {
    @Test
    void sqliteComparesBlobValuesAsBytes() throws Exception {
        check("sqlite", "jdbc:sqlite::memory:", "BLOB", "\"files\"");
    }

    @Test
    void postgresComparesByteaValuesAsBytes() throws Exception {
        check("postgresql", NorthstarPostgres.create(), "bytea", "\"public\".\"files\"");
    }

    private static void check(String dialectId, String url, String type, String table) throws Exception {
        var dialect = DialectSupport.forId(dialectId);
        try (var c = DriverManager.getConnection(url); var statement = c.createStatement()) {
            statement.execute("CREATE TABLE files (id INTEGER PRIMARY KEY, payload " + type + ")");
            try (var insert = c.prepareStatement("INSERT INTO files VALUES (?, ?)")) {
                insert.setInt(1, 1);
                insert.setBytes(2, new byte[]{0, (byte) 0xff});
                insert.executeUpdate();
                insert.setInt(1, 2);
                insert.setBytes(2, new byte[]{0, 0});
                insert.executeUpdate();
            }
            var compiler = new QueryCompiler(CatalogReader.read(c, dialect), dialect);
            var query = compiler.compile("SELECT \"id\" FROM " + table + " WHERE \"payload\" = X'00FF'");
            assertThat(query.parameters()).hasSize(1);
            try (var prepared = c.prepareStatement(query.targetSql())) {
                var value = query.parameters().getFirst();
                dialect.binder().bind(prepared, 1, value.value(), value.type());
                try (var rows = prepared.executeQuery()) {
                    assertThat(QueryCompilerTest.rows(rows)).as(query.targetSql()).containsExactly(List.of(1));
                }
            }
            try (var rows = statement.executeQuery(query.sql())) {
                assertThat(QueryCompilerTest.rows(rows)).as(query.sql()).containsExactly(List.of(1));
            }
            var projection = compiler.compile("SELECT X'00FF' AS \"bytes\", '00FF' AS \"label\", X'' AS \"empty\"");
            try (var rows = statement.executeQuery(projection.sql())) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getBytes(1)).containsExactly(0, (byte) 0xff);
                assertThat(rows.getString(2)).isEqualTo("00FF");
                assertThat(rows.getBytes(3)).isEmpty();
            }
        }
    }
}
