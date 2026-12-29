package dev.mars.querystudio.engine.dialects;

import org.apache.calcite.config.NullCollation;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DialectSupportTest {

    @Test
    void sqliteBundlesItsDialectTypesAndBinder() {
        DialectSupport sqlite = DialectSupport.forId("sqlite");
        assertThat(sqlite.id()).isEqualTo("sqlite");
        assertThat(sqlite.displayName()).isEqualTo("SQLite");
        assertThat(sqlite.sqlDialect()).isSameAs(QueryStudioSqliteDialect.INSTANCE);
        assertThat(sqlite.columnTypes()).isInstanceOf(SqliteColumnTypeResolver.class);
        assertThat(sqlite.binder()).isInstanceOf(SqliteParameterBinder.class);
        assertThat(sqlite.nullCollation()).isEqualTo(NullCollation.LOW);
    }

    @Test
    void sqliteHidesItsSystemTables() {
        DialectSupport sqlite = DialectSupport.forId("sqlite");
        assertThat(sqlite.isSystemTable("sqlite_sequence")).isTrue();
        assertThat(sqlite.isSystemTable("sqlite_stat1")).isTrue();
        assertThat(sqlite.isSystemTable("Orders")).isFalse();
    }

    @Test
    void postgresqlBundlesItsDialectTypesAndBinder() {
        DialectSupport postgresql = DialectSupport.forId("postgresql");
        assertThat(postgresql.id()).isEqualTo("postgresql");
        assertThat(postgresql.displayName()).isEqualTo("PostgreSQL");
        assertThat(postgresql.sqlDialect()).isSameAs(QueryStudioPostgresqlDialect.INSTANCE);
        assertThat(postgresql.columnTypes()).isInstanceOf(PostgresqlColumnTypeResolver.class);
        assertThat(postgresql.binder()).isInstanceOf(PostgresqlParameterBinder.class);
        assertThat(postgresql.nullCollation()).isEqualTo(NullCollation.HIGH);
    }

    @Test
    void postgresqlHidesItsSystemSchemas() {
        DialectSupport postgresql = DialectSupport.forId("postgresql");
        for (String system : new String[] {"pg_catalog", "information_schema", "pg_toast", "pg_temp_3", "pg_toast_temp_3"}) {
            assertThat(postgresql.isSystemSchema(system)).as(system).isTrue();
        }
        assertThat(postgresql.isSystemSchema("public")).isFalse();
        assertThat(postgresql.isSystemSchema(null)).isFalse();
        assertThat(postgresql.isSystemSchema("sales")).isFalse();
        assertThat(postgresql.isSystemTable("Orders")).isFalse();
    }

    @Test
    void sqliteHasNoSchemasToHide() {
        assertThat(DialectSupport.forId("sqlite").isSystemSchema(null)).isFalse();
    }

    @Test
    void unknownDialectsAreRefused() {
        assertThatThrownBy(() -> DialectSupport.forId("oracle"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("oracle");
    }
}
