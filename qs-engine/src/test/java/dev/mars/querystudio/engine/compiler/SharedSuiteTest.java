package dev.mars.querystudio.engine.compiler;

import dev.mars.querystudio.engine.catalog.CatalogReader;
import dev.mars.querystudio.engine.dialects.DialectSupport;
import dev.mars.querystudio.testkit.NorthstarDatabase;
import dev.mars.querystudio.testkit.NorthstarPostgres;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/**
 * The shared suite: the same queries compiled for every supported database and run on a real
 * instance of each. Every case must return the rows of its hand-written reference query, run on the
 * same database, both as parameterised SQL and as the complete SQL the designer shows; and its
 * complete SQL must match that database's golden file in {@code golden/<dialect>/<case>.sql}.
 *
 * <p>Tables are written {@code {Orders}}: {@code "Orders"} on SQLite, which has no schemas, and
 * {@code "public"."Orders"} on PostgreSQL. A golden file that is missing or differs fails the case,
 * and the SQL produced is written to {@code target/golden/<dialect>/<case>.sql} for review: a golden
 * file changes only by a reviewed diff.
 */
class SharedSuiteTest {

    /** One query of the suite; a reference without ORDER BY is compared ignoring row order. */
    record Case(String name, String query, String reference, Map<String, ?> values) {
        Case(String name, String query, String reference) {
            this(name, query, reference, Map.of());
        }

        @Override
        public String toString() {
            return name;
        }
    }

    /** A supported database with the Northstar data: its dialect, its JDBC URL, its table names and its compiler. */
    record Database(DialectSupport dialect, String url, String schema, QueryCompiler compiler) {

        static Database of(DialectSupport dialect, String url, String schema) {
            try (Connection c = DriverManager.getConnection(url)) {
                return new Database(dialect, url, schema, new QueryCompiler(CatalogReader.read(c, dialect), dialect));
            } catch (java.sql.SQLException e) {
                throw new IllegalStateException(e);
            }
        }

        String tables(String sql) {
            for (String table : List.of("Customers", "Orders", "OrderItems", "Products")) {
                sql = sql.replace("{" + table + "}", (schema == null ? "" : "\"" + schema + "\".") + "\"" + table + "\"");
            }
            return sql;
        }

        @Override
        public String toString() {
            return dialect.id();
        }
    }

    static final List<Case> CASES = List.of(
            new Case("completed-orders", """
                    SELECT "Customers"."name" AS "customer", "Customers"."city", "Orders"."order_date", "Orders"."total", "Orders"."status"
                    FROM {Customers} INNER JOIN {Orders} ON "Customers"."customer_id" = "Orders"."customer_id"
                    WHERE "Orders"."total" >= 100 AND "Orders"."status" = 'Completed'
                    ORDER BY "Orders"."order_date" DESC, "Orders"."order_id\"""", """
                    SELECT c.name, c.city, o.order_date, o.total, o.status FROM {Customers} c JOIN {Orders} o ON o.customer_id = c.customer_id
                    WHERE o.total >= 100 AND o.status = 'Completed' ORDER BY o.order_date DESC, o.order_id"""),
            new Case("sales-by-country", """
                    SELECT "Customers"."country", COUNT("Orders"."order_id") AS "orders", SUM("Orders"."total") AS "revenue"
                    FROM {Customers} INNER JOIN {Orders} ON "Customers"."customer_id" = "Orders"."customer_id"
                    GROUP BY "Customers"."country"
                    ORDER BY SUM("Orders"."total") DESC""", """
                    SELECT c.country, COUNT(o.order_id), SUM(o.total) FROM {Customers} c JOIN {Orders} o ON o.customer_id = c.customer_id
                    GROUP BY c.country ORDER BY SUM(o.total) DESC"""),
            new Case("customers-without-orders", """
                    SELECT "Customers"."name", "Customers"."country"
                    FROM {Customers} LEFT JOIN {Orders} ON "Customers"."customer_id" = "Orders"."customer_id"
                    WHERE "Orders"."order_id" IS NULL""", """
                    SELECT name, country FROM {Customers} c WHERE NOT EXISTS (SELECT 1 FROM {Orders} o WHERE o.customer_id = c.customer_id)"""),
            new Case("right-join", """
                    SELECT "Customers"."name", "Orders"."order_id"
                    FROM {Orders} RIGHT JOIN {Customers} ON "Customers"."customer_id" = "Orders"."customer_id\"""", """
                    SELECT c.name, o.order_id FROM {Customers} c LEFT JOIN {Orders} o ON o.customer_id = c.customer_id"""),
            new Case("dates-and-in-lists", """
                    SELECT "Orders"."order_id", "Orders"."order_date" FROM {Orders}
                    WHERE "Orders"."order_date" >= DATE '2026-10-15' AND "Orders"."status" IN ('Completed', 'Shipped')
                    ORDER BY "Orders"."order_id\"""", """
                    SELECT order_id, order_date FROM {Orders} WHERE order_date >= '2026-10-15'
                    AND (status = 'Completed' OR status = 'Shipped') ORDER BY order_id"""),
            new Case("between-like-and-quotes", """
                    SELECT "Customers"."customer_id", "Customers"."name" FROM {Customers}
                    WHERE "Customers"."customer_id" BETWEEN 2 AND 9 AND "Customers"."name" LIKE '%a%'
                    AND "Customers"."name" <> 'O''Brien'
                    ORDER BY "Customers"."customer_id\"""", """
                    SELECT customer_id, name FROM {Customers} WHERE customer_id >= 2 AND customer_id <= 9 AND name LIKE '%a%'
                    ORDER BY customer_id"""),
            new Case("booleans", """
                    SELECT "Products"."name" FROM {Products} WHERE "Products"."in_stock" = TRUE ORDER BY "Products"."product_id\"""", """
                    SELECT name FROM {Products} WHERE in_stock ORDER BY product_id"""),
            new Case("where-and-having", """
                    SELECT "Customers"."country", SUM("Orders"."total") AS "revenue"
                    FROM {Customers} INNER JOIN {Orders} ON "Customers"."customer_id" = "Orders"."customer_id"
                    WHERE "Customers"."country" <> 'Italy'
                    GROUP BY "Customers"."country" HAVING SUM("Orders"."total") > 400
                    ORDER BY SUM("Orders"."total") DESC""", """
                    SELECT c.country, SUM(o.total) FROM {Customers} c JOIN {Orders} o ON o.customer_id = c.customer_id
                    WHERE c.country <> 'Italy' GROUP BY c.country HAVING SUM(o.total) > 400 ORDER BY SUM(o.total) DESC"""),
            new Case("sort-on-a-hidden-aggregate", """
                    SELECT "Customers"."country"
                    FROM {Customers} INNER JOIN {Orders} ON "Customers"."customer_id" = "Orders"."customer_id"
                    GROUP BY "Customers"."country"
                    ORDER BY SUM("Orders"."total") DESC""", """
                    SELECT c.country FROM {Customers} c JOIN {Orders} o ON o.customer_id = c.customer_id
                    GROUP BY c.country ORDER BY SUM(o.total) DESC"""),
            new Case("average-and-variance", """
                    SELECT "Orders"."status", AVG("Orders"."total") AS "average", VAR_SAMP("Orders"."total") AS "variance"
                    FROM {Orders} GROUP BY "Orders"."status" ORDER BY "Orders"."status\"""", """
                    SELECT status, SUM(total) * 1.0 / COUNT(total),
                           CASE WHEN COUNT(total) > 1
                                THEN (SUM(total * total) - SUM(total) * SUM(total) * 1.0 / COUNT(total)) / (COUNT(total) - 1) END
                    FROM {Orders} GROUP BY status ORDER BY status"""),
            new Case("top-values", """
                    SELECT "Customers"."country", COUNT("Orders"."order_id") AS "orders"
                    FROM {Customers} INNER JOIN {Orders} ON "Customers"."customer_id" = "Orders"."customer_id"
                    GROUP BY "Customers"."country"
                    ORDER BY COUNT("Orders"."order_id") DESC, "Customers"."country"
                    FETCH NEXT 3 ROWS ONLY""", """
                    SELECT c.country, COUNT(o.order_id) FROM {Customers} c JOIN {Orders} o ON o.customer_id = c.customer_id
                    GROUP BY c.country ORDER BY COUNT(o.order_id) DESC, c.country LIMIT 3"""),
            new Case("top-values-percent", """
                    SELECT "Orders"."order_id", "Orders"."total" FROM {Orders}
                    QUALIFY (ROW_NUMBER() OVER (ORDER BY "Orders"."total" DESC, "Orders"."order_id") - 1) * 100 < COUNT(*) OVER () * 12
                    ORDER BY "Orders"."total" DESC, "Orders"."order_id\"""", """
                    SELECT order_id, total FROM {Orders} ORDER BY total DESC, order_id LIMIT 3"""),
            new Case("unique-values", """
                    SELECT DISTINCT "Customers"."country" FROM {Customers} ORDER BY "Customers"."country\"""", """
                    SELECT country FROM {Customers} GROUP BY country ORDER BY country"""),
            // Unique Records (G36): each customer once, the other sources filtering in a correlated EXISTS.
            new Case("unique-records", """
                    SELECT "Customers"."name" FROM {Customers}
                    WHERE EXISTS (SELECT * FROM {OrderItems} INNER JOIN {Orders} ON "Orders"."order_id" = "OrderItems"."order_id"
                    WHERE "Customers"."customer_id" = "Orders"."customer_id" AND "OrderItems"."quantity" >= 2)
                    ORDER BY "Customers"."name\"""", """
                    SELECT name FROM {Customers} WHERE customer_id IN (SELECT o.customer_id FROM {Orders} o
                    JOIN {OrderItems} i ON i.order_id = o.order_id WHERE i.quantity >= 2) ORDER BY name"""),
            // Crosstab (G35): a row per country, a column per status, the order totals where they meet.
            new Case("crosstab", """
                    SELECT "Customers"."country",
                    SUM(CASE WHEN "Orders"."status" = 'Completed' THEN "Orders"."total" END) AS "Completed",
                    SUM(CASE WHEN "Orders"."status" = 'Shipped' THEN "Orders"."total" END) AS "Shipped"
                    FROM {Customers} INNER JOIN {Orders} ON "Customers"."customer_id" = "Orders"."customer_id"
                    GROUP BY "Customers"."country"
                    ORDER BY "Customers"."country\"""", """
                    SELECT c.country, SUM(o.total) FILTER (WHERE o.status = 'Completed'), SUM(o.total) FILTER (WHERE o.status = 'Shipped')
                    FROM {Customers} c JOIN {Orders} o ON o.customer_id = c.customer_id GROUP BY c.country ORDER BY c.country"""),
            new Case("calculated-field-across-four-tables", """
                    SELECT "Products"."category", SUM("OrderItems"."quantity" * "OrderItems"."unit_price") AS "amount"
                    FROM {Customers}
                    INNER JOIN {Orders} ON "Customers"."customer_id" = "Orders"."customer_id"
                    INNER JOIN {OrderItems} ON "Orders"."order_id" = "OrderItems"."order_id"
                    INNER JOIN {Products} ON "Products"."product_id" = "OrderItems"."product_id"
                    WHERE "Customers"."country" = 'USA'
                    GROUP BY "Products"."category"
                    ORDER BY "Products"."category\"""", """
                    SELECT p.category, SUM(i.quantity * i.unit_price) FROM {Customers} c
                    JOIN {Orders} o ON o.customer_id = c.customer_id JOIN {OrderItems} i ON i.order_id = o.order_id
                    JOIN {Products} p ON p.product_id = i.product_id
                    WHERE c.country = 'USA' GROUP BY p.category ORDER BY p.category"""),
            // COALESCE on text and a CAST to VARCHAR (which Calcite writes with a character set) and EXTRACT
            // (which SQLite lacks): a cell may use any of them (phase 6 spike finding).
            new Case("functions-in-cells", """
                    SELECT "Orders"."order_id", COALESCE("Orders"."status", 'none') AS "status",
                    CAST("Orders"."total" AS VARCHAR) AS "total_text"
                    FROM {Orders} WHERE EXTRACT(MONTH FROM "Orders"."order_date") = 10
                    ORDER BY "Orders"."order_id\"""", """
                    SELECT order_id, status, CAST(total AS VARCHAR(40)) FROM {Orders}
                    WHERE order_date >= '2026-10-01' AND order_date < '2026-11-01' ORDER BY order_id"""),
            new Case("parameters", """
                    SELECT "Orders"."order_id" FROM {Orders}
                    WHERE "Orders"."total" >= :MinTotal AND "Orders"."order_date" >= :From AND "Orders"."status" = :Status
                    ORDER BY "Orders"."order_id\"""", """
                    SELECT order_id FROM {Orders} WHERE total >= 100 AND order_date >= '2026-10-15' AND status = 'Completed'
                    ORDER BY order_id""", Map.of("MinTotal", 100, "From", "2026-10-15", "Status", "Completed")),
            // A grid with no field lists: SELECT without FROM, as the user typed it, on every database.
            new Case("without-from", """
                    SELECT 1 + 1 AS "mycol", 'test' AS "Expr1\"""", """
                    SELECT 2, 'test'"""));

    @TempDir
    static Path dir;
    static List<Database> databases;

    @BeforeAll
    static void createDatabases() {
        databases = List.of(
                Database.of(DialectSupport.forId("sqlite"), "jdbc:sqlite:" + NorthstarDatabase.create(dir.resolve("northstar.db")), null),
                Database.of(DialectSupport.forId("postgresql"), NorthstarPostgres.create(), "public"));
    }

    @AfterAll
    static void forget() {
        databases = null;
    }

    static Stream<Arguments> cases() {
        return Stream.of("sqlite", "postgresql").flatMap(dialect -> CASES.stream().map(c -> Arguments.of(dialect, c)));
    }

    static Database database(String dialect) {
        return databases.stream().filter(d -> d.dialect().id().equals(dialect)).findFirst().orElseThrow();
    }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("cases")
    void returnsTheReferenceRows(String dialect, Case c) throws Exception {
        Database db = database(dialect);
        CompiledQuery q = db.compiler().compile(db.tables(c.query())).bind(c.values());
        List<List<Object>> expected = rows(db, db.tables(c.reference()));
        boolean ordered = c.reference().contains("ORDER BY");
        assertThat(expected).as("the reference returns rows").isNotEmpty();
        assertRows(run(db, q), expected, ordered);
        if (c.values().isEmpty()) {
            assertRows(rows(db, q.sql()), expected, ordered);
        }
    }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("cases")
    void writesTheGoldenSql(String dialect, Case c) throws Exception {
        Database db = database(dialect);
        String actual = db.compiler().compile(db.tables(c.query())).sql() + "\n";
        String resource = "/golden/" + dialect + "/" + c.name() + ".sql";
        String golden;
        try (InputStream in = SharedSuiteTest.class.getResourceAsStream(resource)) {
            golden = in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
        if (!actual.equals(golden)) {
            Path out = Path.of("target", "golden", dialect, c.name() + ".sql");
            write(out, actual);
            fail((golden == null ? "No golden file " : "The SQL differs from ") + resource + "; review " + out.toAbsolutePath()
                    + "\n" + actual);
        }
    }

    static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    static void assertRows(List<List<Object>> actual, List<List<Object>> expected, boolean ordered) {
        if (ordered) {
            assertThat(actual).isEqualTo(expected);
        } else {
            Comparator<List<Object>> byText = Comparator.comparing(Object::toString);
            assertThat(actual.stream().sorted(byText).toList()).isEqualTo(expected.stream().sorted(byText).toList());
        }
    }

    static List<List<Object>> run(Database db, CompiledQuery q) throws Exception {
        try (Connection c = DriverManager.getConnection(db.url());
             PreparedStatement ps = c.prepareStatement(q.targetSql())) {
            for (int i = 0; i < q.parameters().size(); i++) {
                db.dialect().binder().bind(ps, i + 1, q.parameters().get(i).value(), q.parameters().get(i).type());
            }
            return rows(ps.executeQuery());
        }
    }

    static List<List<Object>> rows(Database db, String sql) throws Exception {
        try (Connection c = DriverManager.getConnection(db.url())) {
            return rows(c.createStatement().executeQuery(sql));
        }
    }

    /** Rows with numbers compared by value to six places, and dates as ISO text, as both databases agree. */
    static List<List<Object>> rows(ResultSet rs) throws Exception {
        List<List<Object>> rows = new ArrayList<>();
        int n = rs.getMetaData().getColumnCount();
        while (rs.next()) {
            List<Object> row = new ArrayList<>();
            for (int i = 1; i <= n; i++) {
                Object v = rs.getObject(i);
                row.add(v instanceof Number number
                        ? new BigDecimal(number.toString()).setScale(6, RoundingMode.HALF_UP).stripTrailingZeros()
                        : v instanceof java.util.Date || v instanceof java.time.temporal.Temporal ? v.toString() : v);
            }
            rows.add(row);
        }
        rs.close();
        return rows;
    }
}
