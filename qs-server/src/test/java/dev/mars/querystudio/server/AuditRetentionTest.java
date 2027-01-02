package dev.mars.querystudio.server;

import dev.mars.querystudio.testkit.NorthstarPostgres;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class AuditRetentionTest {
    @Test
    void batchesKeepEventsExactlyNinetyDaysOldOrNewer() throws Exception {
        String expire = Files.readString(Path.of("../docs/operations/expire-audit.sql"));
        var db = new PGSimpleDataSource();
        db.setUrl(NorthstarPostgres.url("postgres"));
        Flyway.configure().dataSource(db).load().migrate();
        try (var c = db.getConnection(); var s = c.createStatement()) {
            c.setAutoCommit(false);
            // Freeze CURRENT_TIMESTAMP and keep all events local to this connection.
            s.execute("SET LOCAL TIME ZONE 'America/New_York'");
            s.execute("CREATE TEMP TABLE audit_event (LIKE public.audit_event INCLUDING ALL)");
            s.execute("""
                    INSERT INTO audit_event (id, at, user_name, action, connection_id, outcome)
                    SELECT gen_random_uuid(), now() - interval '2160 hours' + n * interval '1 microsecond',
                           'analyst', 'RUN', 'reports', 'OK'
                    FROM generate_series(-10001, 1) AS n""");
            assertThat(s.executeUpdate(expire)).isEqualTo(10000);
            assertThat(s.executeUpdate(expire)).isOne();
            assertThat(s.executeUpdate(expire)).isZero();
            try (var rows = s.executeQuery("SELECT count(*), min(at) = now() - interval '2160 hours' FROM audit_event")) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getInt(1)).isEqualTo(2);
                assertThat(rows.getBoolean(2)).isTrue();
            }
            c.rollback();
        }
    }
}
