package dev.mars.querystudio.engine.catalog;

import dev.mars.querystudio.engine.dialects.DialectSupport;
import dev.mars.querystudio.testkit.NorthstarDatabase;
import org.apache.calcite.jdbc.JavaTypeFactoryImpl;
import org.apache.calcite.rel.RelReferentialConstraint;
import org.apache.calcite.schema.SchemaPlus;
import org.apache.calcite.schema.Table;
import org.apache.calcite.schema.lookup.LikePattern;
import org.apache.calcite.util.ImmutableBitSet;
import org.apache.calcite.util.mapping.IntPair;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Requirement F2: a large catalog loads lazily. Reading a catalog reads its table names; a table's
 * columns, keys and foreign keys are read the first time Calcite asks for them, on a connection of
 * their own, so a query reads only the tables it names.
 */
class LazyCatalogTest {

    @TempDir
    static Path dir;
    static Path db;
    static final DialectSupport SQLITE = DialectSupport.forId("sqlite");
    static final JavaTypeFactoryImpl TYPES = new JavaTypeFactoryImpl();

    /** Metadata calls as "method table", for example "getColumns Orders". */
    final List<String> reads = new ArrayList<>();
    final AtomicInteger open = new AtomicInteger();
    SchemaPlus schema;

    @BeforeAll
    static void createNorthstar() throws Exception {
        db = NorthstarDatabase.create(dir.resolve("northstar.db"));
    }

    @BeforeEach
    void readLazily() throws Exception {
        schema = CatalogReader.read(this::recording, SQLITE);
    }

    /** A connection whose metadata calls are recorded, and whose closing is counted. */
    Connection recording() throws SQLException {
        Connection real = DriverManager.getConnection("jdbc:sqlite:" + db);
        open.incrementAndGet();
        DatabaseMetaData meta = real.getMetaData();
        DatabaseMetaData recorded = (DatabaseMetaData) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {DatabaseMetaData.class}, (proxy, method, args) -> {
                    if (method.getName().startsWith("get") && args != null && args.length >= 3) {
                        reads.add(method.getName() + " " + args[2]);
                    }
                    return call(method, meta, args);
                });
        return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {Connection.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getMetaData" -> recorded;
                    case "close" -> {
                        open.decrementAndGet();
                        yield call(method, real, args);
                    }
                    default -> call(method, real, args);
                });
    }

    static Object call(java.lang.reflect.Method method, Object target, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    Table table(String name) {
        return schema.tables().get(name);
    }

    @Test
    void readingTheCatalogReadsOnlyItsTableNames() {
        assertThat(reads).allMatch(r -> r.startsWith("getTables"));
        assertThat(schema.tables().getNames(LikePattern.any()))
                .containsExactlyInAnyOrder("Customers", "Orders", "OrderItems", "Products");
        assertThat(open).hasValue(0);
    }

    @Test
    void aTableIsReadWhenFirstUsed_andOnlyThatTable() {
        assertThat(table("Orders").getRowType(TYPES).getFieldNames())
                .containsExactly("order_id", "customer_id", "order_date", "status", "total");
        assertThat(reads).filteredOn(r -> r.startsWith("getColumns")).containsExactly("getColumns Orders");
        assertThat(open).as("each read closes its connection").hasValue(0);
    }

    @Test
    void aTableIsReadOnce() {
        table("Orders").getRowType(TYPES);
        table("Orders").getRowType(TYPES);
        table("Orders").getStatistic();
        assertThat(reads).filteredOn(r -> r.equals("getColumns Orders")).hasSize(1);
    }

    @Test
    void keysAndForeignKeysAreReadWithTheTable_resolvedAgainstTheTableTheyReference() {
        assertThat(table("Orders").getStatistic().getKeys()).containsExactly(ImmutableBitSet.of(0));
        List<RelReferentialConstraint> fks = table("Orders").getStatistic().getReferentialConstraints();
        assertThat(fks).singleElement().satisfies(fk -> {
            assertThat(fk.getTargetQualifiedName()).containsExactly("Customers");
            assertThat(fk.getColumnPairs()).containsExactly(IntPair.of(1, 0));
        });
        assertThat(reads).filteredOn(r -> r.startsWith("getColumns"))
                .containsExactlyInAnyOrder("getColumns Orders", "getColumns Customers");
        assertThat(open).hasValue(0);
    }
}
