package dev.mars.querystudio.testkit.learning;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What PostgreSQL 18 and the pgjdbc driver (42.7.14) do, as the PostgreSQL dialect bundle relies on it. */
class PostgresDriverLearningTest {

    /** "schema.table type" for every table getTables reports. */
    static List<String> tables(String[] types) throws Exception {
        List<String> found = new ArrayList<>();
        try (Connection c = PostgresFixture.connect();
             ResultSet rs = c.getMetaData().getTables(null, null, "%", types)) {
            while (rs.next()) {
                found.add(rs.getString("TABLE_SCHEM") + "." + rs.getString("TABLE_NAME") + " " + rs.getString("TABLE_TYPE"));
            }
        }
        return found;
    }

    @Test
    void askedForTablesAndViews_theDriverReportsOnlyUserSchemas_systemObjectsHaveTypesOfTheirOwn() throws Exception {
        assertThat(tables(new String[] {"TABLE", "VIEW"})).containsExactlyInAnyOrder(
                "public.Customers TABLE", "public.OrderItems TABLE", "public.Orders TABLE", "public.Products TABLE");
        assertThat(tables(null)).anyMatch(t -> t.startsWith("pg_catalog.") && t.contains("SYSTEM"))
                .anyMatch(t -> t.startsWith("information_schema.") && t.contains("SYSTEM VIEW"));
    }

    @Test
    void columnMetadataGivesStandardTypeCodes_andBooleanIsReportedAsBit() throws Exception {
        Map<String, String> types = new LinkedHashMap<>();
        try (Connection c = PostgresFixture.connect();
             ResultSet rs = c.getMetaData().getColumns(null, "public", "Products", "%")) {
            while (rs.next()) {
                types.put(rs.getString("COLUMN_NAME"), rs.getInt("DATA_TYPE") + " " + rs.getString("TYPE_NAME")
                        + " " + rs.getInt("COLUMN_SIZE"));
            }
        }
        assertThat(types).containsEntry("product_id", Types.INTEGER + " int4 10")
                .containsEntry("name", Types.VARCHAR + " text 2147483647")
                .containsEntry("in_stock", Types.BIT + " bool 1");
        try (Connection c = PostgresFixture.connect();
             ResultSet rs = c.getMetaData().getColumns(null, "public", "Orders", "order_date")) {
            rs.next();
            assertThat(rs.getInt("DATA_TYPE")).isEqualTo(Types.DATE);
        }
    }

    @Test
    void keysAndForeignKeysAreReportedWithTheirSchemas() throws Exception {
        try (Connection c = PostgresFixture.connect()) {
            DatabaseMetaData md = c.getMetaData();
            try (ResultSet rs = md.getImportedKeys(null, "public", "Orders")) {
                rs.next();
                assertThat(List.of(rs.getString("PKTABLE_SCHEM"), rs.getString("PKTABLE_NAME"), rs.getString("PKCOLUMN_NAME"),
                        rs.getString("FKCOLUMN_NAME"), rs.getString("KEY_SEQ")))
                        .containsExactly("public", "Customers", "customer_id", "customer_id", "1");
            }
            try (ResultSet rs = md.getPrimaryKeys(null, "public", "Orders")) {
                rs.next();
                assertThat(rs.getString("COLUMN_NAME")).isEqualTo("order_id");
            }
        }
    }

    @Test
    void parametersBindWithTheirJavaTypes_aBigDecimalComparesWithAnIntegerColumnOrAnAggregate() throws Exception {
        assertThat(PostgresFixture.run("SELECT count(*) FROM \"Orders\" WHERE total >= ?", new BigDecimal("400"))).isNotEmpty();
        assertThat(PostgresFixture.run("""
                SELECT country FROM "Customers" c JOIN "Orders" o ON o.customer_id = c.customer_id
                GROUP BY country HAVING SUM(o.total) > ?""", new BigDecimal("400"))).hasSize(4);
        assertThat(PostgresFixture.run("SELECT count(*) FROM \"Orders\" WHERE order_date >= ?", LocalDate.parse("2026-11-01"))
                .getFirst().getFirst()).isEqualTo(12L);
    }

    @Test
    void aStringParameterDoesNotCompareWithADateColumn() {
        assertThatThrownBy(() -> PostgresFixture.run("SELECT 1 FROM \"Orders\" WHERE order_date >= ?", "2026-11-01"))
                .hasMessageContaining("operator does not exist");
    }

    @Test
    void readOnlyModeAlwaysRefusesWrites() throws Exception {
        Properties p = new Properties();
        p.setProperty("readOnly", "true");
        p.setProperty("readOnlyMode", "always");
        try (Connection c = DriverManager.getConnection(PostgresFixture.URL, p)) {
            assertThatThrownBy(() -> c.createStatement().execute("DELETE FROM \"OrderItems\""))
                    .hasMessageContaining("read-only transaction");
        }
    }
}
