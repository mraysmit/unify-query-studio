package dev.mars.querystudio.server;

import dev.mars.querystudio.testkit.NorthstarPostgres;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Local recovery drill. All three databases and the dump live inside a new disposable PostgreSQL instance. */
class RecoveryRehearsalIT {
    private static final String VERSIONS = """
            SELECT jsonb_build_array(q.id, q.logical_id, q.workspace, q.name, q.connection_id, q.latest_version,
                                     v.id, v.version, v.author, v.sql, v.layout, v.saved_at)::text
            FROM saved_query q JOIN query_version v ON q.id = v.query_id ORDER BY q.id, v.version
            """;
    private static final String SEED = """
            INSERT INTO query_library VALUES ('alice', '', 2), ('bob', '', 1),
                ('alice', '1f62e178-985b-45f8-bcce-aba26aaec8d1', 2);
            INSERT INTO saved_query (id,logical_id,owner,workspace,name,connection_id,latest_version,created_at)
              SELECT gen_random_uuid(), '399e4799-dc31-44fc-b2c7-084a0d6b65b4', owner, workspace,
                     'Cities', 'customers', revision, now() FROM query_library;
            INSERT INTO query_version (id,query_id,version,sql,layout,author,saved_at)
              SELECT gen_random_uuid(), q.id, n, 'SELECT ' || n, jsonb_build_object('width',100+n), q.owner, now()
              FROM saved_query q CROSS JOIN LATERAL generate_series(1,q.latest_version) n;
            INSERT INTO query_write
              SELECT owner, workspace, gen_random_uuid(), 'fixture', logical_id, latest_version FROM saved_query;
            INSERT INTO audit_event (id,at,user_name,action,connection_id,outcome)
              VALUES (gen_random_uuid(),now(),'alice','RUN','customers','OK');
            """;

    @Test
    void restoreBeforeLinkingAndRecoverTheUnmodifiedBackup() throws Exception {
        try (var postgres = new PostgreSQLContainer(NorthstarPostgres.IMAGE)) {
            postgres.start();
            var source = database(postgres, postgres.getDatabaseName());
            Flyway.configure().dataSource(source).target("7").load().migrate();
            execute(source, SEED);
            String inventory = Files.readString(Path.of("../docs/operations/owner-inventory.sql"));
            var before = rows(source, inventory);
            assertThat(before).containsExactly("alice|2|3|4|0|2", "bob|1|1|1|0|1");
            var versions = rows(source, VERSIONS);
            assertThat(versions).hasSize(5);
            String dump = "/tmp/library.dump";
            command(postgres, "pg_dump", "-U", postgres.getUsername(), "-Fc", "-f", dump, postgres.getDatabaseName());
            long start = System.nanoTime();
            var upgraded = restore(postgres, "upgrade", dump);
            assertThat(rows(upgraded, inventory)).isEqualTo(before);
            Flyway.configure().dataSource(upgraded).load().migrate();
            assertThat(rows(upgraded, "SELECT name FROM former_owner WHERE account IS NULL ORDER BY name"))
                    .containsExactly("alice", "bob");
            execute(upgraded, "SELECT link_former_owner('alice','subject-a')");
            assertThat(rows(upgraded, inventory)).containsExactly("bob|1|1|1|0|1", "subject-a|2|3|4|0|2");
            assertThat(rows(upgraded, "SELECT name FROM former_owner WHERE account IS NULL")).containsExactly("bob");
            assertThat(rows(upgraded, VERSIONS)).isEqualTo(versions);
            assertThat(rows(upgraded, "SELECT user_name FROM audit_event WHERE account IS NULL")).containsExactly("alice");
            long migrated = System.nanoTime();
            var rollback = restore(postgres, "rollback", dump);
            assertThat(rows(rollback, inventory)).isEqualTo(before);
            assertThat(rows(rollback, VERSIONS)).isEqualTo(versions);
            assertThat(rows(rollback, "SELECT max(version::int) FROM flyway_schema_history WHERE success")).containsExactly("7");
            assertThat(rows(source, inventory)).isEqualTo(before);
            System.out.printf("Local V7 restore and upgrade %d ms, separate V7 restore %d ms, 3 queries, 5 versions%n",
                    Duration.ofNanos(migrated - start).toMillis(), Duration.ofNanos(System.nanoTime() - migrated).toMillis());
        }
    }

    private static PGSimpleDataSource restore(PostgreSQLContainer server, String name, String dump) throws Exception {
        command(server, "createdb", "-U", server.getUsername(), name);
        command(server, "pg_restore", "-U", server.getUsername(), "--single-transaction", "-d", name, dump);
        return database(server, name);
    }

    private static void command(PostgreSQLContainer server, String... args) throws Exception {
        var result = server.execInContainer(args);
        assertThat(result.getExitCode()).as("%s %s", args[0], result.getStderr()).isZero();
    }

    private static PGSimpleDataSource database(PostgreSQLContainer server, String name) {
        var db = new PGSimpleDataSource();
        db.setUrl(server.getJdbcUrl());
        db.setDatabaseName(name);
        db.setUser(server.getUsername());
        db.setPassword(server.getPassword());
        return db;
    }

    private static void execute(PGSimpleDataSource db, String sql) throws SQLException {
        try (var connection = db.getConnection(); var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static List<String> rows(PGSimpleDataSource db, String sql) throws SQLException {
        var rows = new ArrayList<String>();
        try (var connection = db.getConnection()) {
            connection.setAutoCommit(false);
            connection.setReadOnly(true);
            try (var statement = connection.createStatement(); var result = statement.executeQuery(sql)) {
                while (result.next()) {
                    var values = new ArrayList<String>();
                    for (int i = 1; i <= result.getMetaData().getColumnCount(); i++) values.add(result.getString(i));
                    rows.add(String.join("|", values));
                }
            }
        }
        return rows;
    }
}
