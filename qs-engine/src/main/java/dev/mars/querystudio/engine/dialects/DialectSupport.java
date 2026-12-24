package dev.mars.querystudio.engine.dialects;

import org.apache.calcite.config.NullCollation;
import org.apache.calcite.sql.SqlDialect;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Map;
import java.util.Properties;
import java.util.function.Predicate;

/**
 * Everything database-specific in one place. Supporting another database means adding a bundle
 * here; the catalog, design mapper and compiler do not change.
 *
 * @param id           stable identifier used in connection configuration, e.g. {@code sqlite}
 * @param sqlDialect   the Calcite dialect target SQL is written in
 * @param columnTypes  JDBC column metadata to Calcite types
 * @param binder       parameter values to the driver
 * @param systemSchema schemas the catalog never shows (a database without schemas reports none)
 * @param systemTable  tables the catalog never shows
 * @param readOnly     driver properties that open a connection read-only (and, for SQLite, with LIKE minding case)
 * @param lacks        the standard functions (by {@link Functions.Function#name()}) the database cannot run
 */
public record DialectSupport(
        String id,
        String displayName,
        SqlDialect sqlDialect,
        ColumnTypeResolver columnTypes,
        ParameterBinder binder,
        Predicate<String> systemSchema,
        Predicate<String> systemTable,
        Properties readOnly,
        java.util.Set<String> lacks) {

    private static final Map<String, DialectSupport> SUPPORTED = Map.of(
            "sqlite", new DialectSupport("sqlite", "SQLite", QueryStudioSqliteDialect.INSTANCE,
                    new SqliteColumnTypeResolver(), new SqliteParameterBinder(),
                    schema -> false, name -> name.startsWith("sqlite_"),
                    // SQLITE_OPEN_READONLY (0x01) without SQLITE_OPEN_CREATE: no writes, and a missing file is an error.
                    // LIKE minds case, as standard SQL's and PostgreSQL's do; SQLite's own ignores it (decided 2026-12-14).
                    properties("open_mode", "1", "case_sensitive_like", "true"),
                    // SQLite has no OVERLAY syntax (phase 6 spike); EXTRACT is written with strftime.
                    java.util.Set.of("OVERLAY")),
            "postgresql", new DialectSupport("postgresql", "PostgreSQL", QueryStudioPostgresqlDialect.INSTANCE,
                    new PostgresqlColumnTypeResolver(), new PostgresqlParameterBinder(),
                    DialectSupport::isPostgresqlSystemSchema, name -> false,
                    // Every transaction on the connection is READ ONLY, autocommit included.
                    properties("readOnly", "true", "readOnlyMode", "always"),
                    java.util.Set.of()));

    /** PostgreSQL's catalog, the standard information schema, TOAST storage and temporary schemas. */
    private static boolean isPostgresqlSystemSchema(String schema) {
        return schema != null && (schema.equals("information_schema") || schema.startsWith("pg_"));
    }

    public static DialectSupport forId(String id) {
        DialectSupport support = SUPPORTED.get(id);
        if (support == null) {
            throw new IllegalArgumentException("Unsupported database: " + id);
        }
        return support;
    }

    /** The functions Expression Builder offers on this database: the standard ones it can run, by group. */
    public java.util.List<Functions.Group> functions() {
        return Functions.STANDARD.stream().map(g -> new Functions.Group(g.name(),
                g.functions().stream().filter(f -> !lacks.contains(f.name())).toList())).toList();
    }

    /** Where the database sorts NULLs; the compiler makes Calcite follow it. */
    public NullCollation nullCollation() {
        return sqlDialect.getNullCollation();
    }

    /**
     * Opens a target database read-only. Defence in depth: the compiler only accepts SELECT, and the
     * database account should have SELECT-only grants as well.
     */
    public Connection openReadOnly(String jdbcUrl) throws SQLException {
        return DriverManager.getConnection(jdbcUrl, readOnly);
    }

    private static Properties properties(String... keysAndValues) {
        Properties p = new Properties();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            p.setProperty(keysAndValues[i], keysAndValues[i + 1]);
        }
        return p;
    }

    public boolean isSystemSchema(String schema) {
        return systemSchema.test(schema);
    }

    public boolean isSystemTable(String name) {
        return systemTable.test(name);
    }
}
