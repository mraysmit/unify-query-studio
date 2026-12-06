package com.unify.querystudio.testkit;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The Northstar data on PostgreSQL, in schema {@code public} with PostgreSQL's own types, for the
 * shared suite and the server's tests. Each database is created on one server shared by the tests.
 */
class NorthstarPostgresTest {

    static String url;

    @BeforeAll
    static void create() {
        url = NorthstarPostgres.create();
    }

    static List<List<Object>> query(String jdbcUrl, String sql) throws Exception {
        try (Connection c = DriverManager.getConnection(jdbcUrl);
             ResultSet rs = c.createStatement().executeQuery(sql)) {
            List<List<Object>> rows = new ArrayList<>();
            int n = rs.getMetaData().getColumnCount();
            while (rs.next()) {
                List<Object> row = new ArrayList<>();
                for (int i = 1; i <= n; i++) row.add(rs.getObject(i));
                rows.add(row);
            }
            return rows;
        }
    }

    @Test
    void createsTheFourPrototypeTablesInSchemaPublic_withTheirRows() throws Exception {
        assertThat(query(url, """
                SELECT table_name FROM information_schema.tables WHERE table_schema = 'public' ORDER BY table_name"""))
                .extracting(List::getFirst)
                .containsExactly("Customers", "OrderItems", "Orders", "Products");
        assertThat(query(url, """
                SELECT (SELECT count(*) FROM "Customers"), (SELECT count(*) FROM "Orders"),
                       (SELECT count(*) FROM "OrderItems"), (SELECT count(*) FROM "Products")""").getFirst())
                .containsExactly(12L, 20L, 30L, 10L);
    }

    @Test
    void usesPostgresqlsOwnTypes_integerDateBooleanText() throws Exception {
        assertThat(query(url, """
                SELECT column_name, data_type FROM information_schema.columns
                WHERE table_name IN ('Orders', 'Products') AND column_name IN ('total', 'order_date', 'in_stock', 'status')
                ORDER BY column_name"""))
                .containsExactly(List.of("in_stock", "boolean"), List.of("order_date", "date"),
                        List.of("status", "text"), List.of("total", "integer"));
    }

    @Test
    void declaresPrimaryAndForeignKeys() throws Exception {
        assertThat(query(url, """
                SELECT tc.table_name, kcu.column_name FROM information_schema.table_constraints tc
                JOIN information_schema.key_column_usage kcu ON kcu.constraint_name = tc.constraint_name
                WHERE tc.constraint_type = 'FOREIGN KEY' AND tc.table_name = 'OrderItems' ORDER BY kcu.column_name"""))
                .containsExactly(List.of("OrderItems", "order_id"), List.of("OrderItems", "product_id"));
        assertThat(query(url, """
                SELECT count(*) FROM information_schema.table_constraints
                WHERE constraint_type = 'PRIMARY KEY' AND table_schema = 'public'""").getFirst())
                .containsExactly(4L);
    }

    @Test
    void eachCallCreatesADatabaseOfItsOwn() throws Exception {
        String other = NorthstarPostgres.create();
        assertThat(other).isNotEqualTo(url);
        try (Connection c = DriverManager.getConnection(other)) {
            c.createStatement().execute("DELETE FROM \"OrderItems\"");
        }
        assertThat(query(url, "SELECT count(*) FROM \"OrderItems\"").getFirst()).containsExactly(30L);
    }
}
