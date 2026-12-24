package dev.mars.querystudio.testkit.learning;

import dev.mars.querystudio.testkit.NorthstarPostgres;
import org.apache.calcite.config.CalciteConnectionConfigImpl;
import org.apache.calcite.plan.Contexts;
import org.apache.calcite.rel.RelNode;
import org.apache.calcite.rel.type.RelDataType;
import org.apache.calcite.rel.type.RelDataTypeFactory;
import org.apache.calcite.schema.SchemaPlus;
import org.apache.calcite.schema.impl.AbstractTable;
import org.apache.calcite.sql.dialect.PostgresqlSqlDialect;
import org.apache.calcite.sql.type.SqlTypeName;
import org.apache.calcite.tools.Frameworks;
import org.apache.calcite.tools.Planner;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * The Northstar sample on PostgreSQL (from the test kit), a Calcite root schema over it with
 * schema {@code public} as a sub-schema, and helpers to compile and run SQL. Calcite's stock
 * classes only, as in {@link Fixture}.
 */
final class PostgresFixture {

    static final String URL = NorthstarPostgres.create();

    private PostgresFixture() {
    }

    static Connection connect() throws Exception {
        return DriverManager.getConnection(URL);
    }

    /** A root schema with a sub-schema per user schema; column types from the JDBC type codes. */
    static SchemaPlus schema() throws Exception {
        SchemaPlus root = Frameworks.createRootSchema(false);
        try (Connection c = connect()) {
            DatabaseMetaData md = c.getMetaData();
            try (ResultSet t = md.getTables(null, "public", "%", new String[] {"TABLE", "VIEW"})) {
                SchemaPlus pub = root.add("public", new org.apache.calcite.schema.impl.AbstractSchema());
                while (t.next()) {
                    String name = t.getString("TABLE_NAME");
                    List<Object[]> cols = new ArrayList<>();
                    try (ResultSet col = md.getColumns(null, "public", name, "%")) {
                        while (col.next()) cols.add(new Object[] {col.getString("COLUMN_NAME"), col.getInt("DATA_TYPE")});
                    }
                    pub.add(name, new AbstractTable() {
                        @Override
                        public RelDataType getRowType(RelDataTypeFactory f) {
                            RelDataTypeFactory.Builder b = f.builder();
                            for (Object[] col : cols) {
                                b.add((String) col[0], f.createTypeWithNullability(f.createSqlType(type((int) col[1])), true));
                            }
                            return b.build();
                        }
                    });
                }
            }
        }
        return root;
    }

    private static SqlTypeName type(int jdbcType) {
        return switch (jdbcType) {
            case Types.INTEGER -> SqlTypeName.INTEGER;
            case Types.BIGINT -> SqlTypeName.BIGINT;
            case Types.DATE -> SqlTypeName.DATE;
            case Types.BIT, Types.BOOLEAN -> SqlTypeName.BOOLEAN;
            default -> SqlTypeName.VARCHAR;
        };
    }

    static Planner planner() throws Exception {
        Properties p = new Properties();
        p.setProperty("defaultNullCollation", PostgresqlSqlDialect.DEFAULT.getNullCollation().name());
        return Frameworks.getPlanner(Frameworks.newConfigBuilder()
                .parserConfig(Fixture.canonicalParser())
                .defaultSchema(schema())
                .context(Contexts.of(new CalciteConnectionConfigImpl(p)))
                .build());
    }

    static RelNode rel(String sql) throws Exception {
        Planner p = planner();
        return p.rel(p.validate(p.parse(sql))).project();
    }

    static String toSql(String sql) throws Exception {
        return Fixture.text(Fixture.toSql(rel(sql), PostgresqlSqlDialect.DEFAULT));
    }

    static List<List<Object>> run(String sql, Object... params) throws Exception {
        try (Connection c = connect(); PreparedStatement p = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) p.setObject(i + 1, params[i]);
            List<List<Object>> rows = new ArrayList<>();
            try (ResultSet rs = p.executeQuery()) {
                int n = rs.getMetaData().getColumnCount();
                while (rs.next()) {
                    List<Object> row = new ArrayList<>();
                    for (int i = 1; i <= n; i++) row.add(rs.getObject(i));
                    rows.add(row);
                }
            }
            return rows;
        }
    }
}
