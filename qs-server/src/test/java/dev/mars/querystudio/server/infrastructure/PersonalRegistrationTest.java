package dev.mars.querystudio.server.infrastructure;

import dev.mars.querystudio.engine.dialects.DialectSupport;
import dev.mars.querystudio.server.application.Actor;
import dev.mars.querystudio.server.application.Problem;
import dev.mars.querystudio.server.application.connections.Personal.Postgres;
import dev.mars.querystudio.server.application.library.RequestScope;
import dev.mars.querystudio.testkit.NorthstarDatabase;
import dev.mars.querystudio.testkit.NorthstarPostgres;
import io.agroal.api.AgroalDataSource;
import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfigBuilder;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.postgresql.ds.PGSimpleDataSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static dev.mars.querystudio.server.application.Problem.Reason.*;
import static org.assertj.core.api.Assertions.*;

class PersonalRegistrationTest {
    private static final PGSimpleDataSource library = new PGSimpleDataSource();
    private final Actor owner = new Actor("registration-" + UUID.randomUUID(), Set.of("analyst"));
    private final RequestScope live = new RequestScope(owner, "");
    private final RequestScope first = new RequestScope(owner, "", UUID.randomUUID(), null);
    private final RequestScope second = new RequestScope(owner, "", UUID.randomUUID(), null);
    private final UUID upload = UUID.randomUUID();
    private final AtomicLong now = new AtomicLong();
    private PersonalConnections personal = connections(new PoolFactory(), Map.of());

    @BeforeAll
    static void migrate() {
        library.setUrl(NorthstarPostgres.url("postgres"));
        Flyway.configure().dataSource(library).load().migrate();
    }

    private PersonalConnections connections(PoolFactory factory, Map<String, String> settings) {
        var config = new SmallRyeConfigBuilder().withMapping(QueryStudioConfig.class)
                .withDefaultValue("qs.personal.roles", "analyst")
                .withSources(new PropertiesConfigSource(settings, "test", 500))
                .build().getConfigMapping(QueryStudioConfig.class);
        return new PersonalConnections(config, factory, new FormerOwners(library), now::get);
    }

    @AfterEach
    void close() {
        personal.close();
    }

    private static void refused(Problem.Reason reason, String message, ThrowingCallable request) {
        assertThatExceptionOfType(Problem.class).isThrownBy(request)
                .withMessageContaining(message).satisfies(p -> assertThat(p.reason).isEqualTo(reason));
    }

    private static byte[] database(Path dir) throws Exception {
        return Files.readAllBytes(NorthstarDatabase.create(dir.resolve("northstar.db")));
    }

    @Test
    void aRejectedChunkCannotAdvanceOrReplaceTheOwnersUpload(@TempDir Path dir) throws Exception {
        byte[] file = database(dir);
        byte[] start = Arrays.copyOf(file, 100);
        byte[] end = Arrays.copyOfRange(file, start.length, file.length);
        assertThat(personal.sqlite(first, "Orders", upload, 0, file.length, start, null)).isNull();
        refused(CONFLICT, "Upload in progress", () -> personal.commit(live, first.attempt()));
        refused(INVALID_INPUT, "interrupted", () -> personal.sqlite(first, "Orders", UUID.randomUUID(), 100, file.length, end, null));
        refused(INVALID_INPUT, "interrupted", () -> personal.sqlite(second, "Orders", upload, 100, file.length, end, null));
        refused(INVALID_INPUT, "interrupted", () -> personal.sqlite(first, "Orders", upload, 100, file.length + 1, end, null));
        refused(INVALID_INPUT, "interrupted", () -> personal.sqlite(first, "Orders", upload, 99, file.length, end, null));
        assertThat(personal.outcome(live, first.attempt())).isEqualTo("pending");
        assertThat(personal.ids(live)).isEmpty();

        var staged = personal.sqlite(first, "Orders", upload, 100, file.length, end, null);
        assertThat(personal.find(live, staged.id())).isNull();
        var entry = personal.find(first, staged.id());
        assertThat(entry.credentials()).isEmpty();
        var path = entry.file();
        assertThat(Files.readAllBytes(path)).isEqualTo(file);
        assertThat(personal.commit(live, first.attempt())).isEqualTo("committed");
        assertThat(personal.ids(live)).containsExactly(staged.id());
        var revoked = new RequestScope(new Actor(owner.subject(), Set.of()), "");
        assertThat(personal.ids(revoked)).isEmpty();
        assertThat(personal.find(revoked, staged.id())).isNull();
        personal.forget(live, staged.id());
        assertThat(path).doesNotExist();
    }

    @Test
    void committingOrCancellingAnotherAttemptLeavesTheActiveUploadAlone(@TempDir Path dir) throws Exception {
        byte[] file = database(dir);
        var staged = personal.sqlite(first, "One", upload, 0, file.length, file, null);
        personal.sqlite(second, "Two", upload, 0, file.length, Arrays.copyOf(file, 100), null);
        assertThat(personal.commit(live, first.attempt())).isEqualTo("committed");
        assertThat(personal.cancel(live, first.attempt())).isEqualTo("committed");
        refused(CONFLICT, "Upload in progress", () -> personal.commit(live, second.attempt()));
        assertThat(personal.cancel(live, second.attempt())).isEqualTo("cancelled");
        assertThat(personal.ids(live)).containsExactly(staged.id());
        refused(INVALID_INPUT, "interrupted", () -> personal.sqlite(second, "Two", upload, 100, file.length,
                Arrays.copyOfRange(file, 100, file.length), null));
    }

    @Test
    void invalidUploadBoundsAreRejectedBeforeAnAttemptStarts() {
        byte[] part = new byte[16];
        String limit = "up to 64 MiB";
        refused(INVALID_INPUT, limit, () -> personal.sqlite(first, "File", null, 0, 16, part, null));
        for (var bytes : new byte[][]{null, new byte[0], new byte[192 * 1024 + 1]}) {
            refused(INVALID_INPUT, limit, () -> personal.sqlite(first, "File", upload, 0, 200_000, bytes, null));
        }
        for (long size : new long[]{15, 64L * 1024 * 1024 + 1}) {
            refused(INVALID_INPUT, limit, () -> personal.sqlite(first, "File", upload, 0, size, part, null));
        }
        for (long offset : new long[]{-1, 1, Long.MAX_VALUE}) {
            refused(INVALID_INPUT, limit, () -> personal.sqlite(first, "File", upload, offset, 16, part, null));
        }
        refused(NOT_FOUND, "Unknown registration", () -> personal.outcome(live, first.attempt()));
    }

    @Test
    void invalidPostgresSettingsFailBeforeRegistration() {
        String server = "Check the server and port";
        refused(INVALID_INPUT, server, () -> personal.postgres(first, null, null));
        refused(INVALID_INPUT, server, () -> personal.postgres(first, new Postgres("Orders", null, 5432, "db", "user", null), null));
        for (int port : new int[]{0, 65536}) {
            refused(INVALID_INPUT, server, () -> personal.postgres(first, new Postgres("Orders", "localhost", port, "db", "user", null), null));
        }
        for (String name : new String[]{null, "  ", "a".repeat(101)}) {
            refused(INVALID_INPUT, "connection name", () -> personal.postgres(first, new Postgres(name, "localhost", 5432, "db", "user", null), null));
        }
        String database = "database name and username";
        refused(INVALID_INPUT, database, () -> personal.postgres(first, new Postgres("Orders", "localhost", 5432, null, "user", null), null));
        for (String user : new String[]{null, " ", "a".repeat(129)}) {
            refused(INVALID_INPUT, database, () -> personal.postgres(first, new Postgres("Orders", "localhost", 5432, "db", user, null), null));
        }
        for (String host : new String[]{"localhost", "127.0.0.1"}) {
            refused(FORBIDDEN, "not enabled", () -> personal.postgres(first, new Postgres("Orders", host, 5432, "db", "user", null), null));
        }
        refused(NOT_FOUND, "Unknown registration", () -> personal.outcome(live, first.attempt()));
    }

    @Test
    void anAllowedRemoteServerRequiresVerifiedTlsAndDriverErrorsStayPrivate() {
        // Capture the driver settings without attempting to reach an external host.
        var failing = new PoolFactory() {
            @Override
            public AgroalDataSource create(int maxSize, Duration timeout, String url, DialectSupport dialect,
                                           Map<String, String> properties) throws SQLException {
                assertThat(url).isEqualTo("jdbc:postgresql://data.example:5432/db");
                assertThat(properties).containsEntry("sslmode", "verify-full")
                        .containsEntry("user", "analyst").containsEntry("password", "");
                throw new SQLException("sensitive driver details");
            }
        };
        personal.close();
        personal = connections(failing, Map.of("qs.personal.postgresql-servers", "data.example:5432"));
        var target = new Postgres("Target", "DATA.EXAMPLE", 5432, "db", "analyst", null);
        assertThatExceptionOfType(Problem.class).isThrownBy(() -> personal.postgres(live, target, null))
                .withMessage("Could not open PostgreSQL. Check the server, database and sign-in details.")
                .satisfies(p -> assertThat(p.reason).isEqualTo(INVALID_INPUT));
        assertThat(personal.ids(live)).isEmpty();
    }

    @Test
    void aSqliteHeaderAloneCannotPublishACorruptDatabase(@TempDir Path dir) throws Exception {
        byte[] file = database(dir);
        Arrays.fill(file, 16, file.length, (byte) 0xff);
        refused(INVALID_INPUT, "Could not read the SQLite database",
                () -> personal.sqlite(live, "Broken", upload, 0, file.length, file, null));
        assertThat(personal.ids(live)).isEmpty();
    }

    @Test
    void aReplacementUploadHasItsOwnDeadlineAndExpiresWithoutPublishing(@TempDir Path dir) throws Exception {
        byte[] file = database(dir);
        byte[] start = Arrays.copyOf(file, 100);
        byte[] rest = Arrays.copyOfRange(file, 100, file.length);
        personal.sqlite(first, "Original", upload, 0, file.length, start, null);
        now.set(Duration.ofMinutes(5).toMillis());
        UUID replacement = UUID.randomUUID();
        personal.sqlite(second, "Replacement", replacement, 0, file.length, start, null);
        now.set(Duration.ofMinutes(11).toMillis());
        personal.expire();
        assertThat(personal.outcome(live, first.attempt())).isEqualTo("cancelled");
        refused(INVALID_INPUT, "interrupted", () -> personal.sqlite(first, "Original", upload, 100, file.length, rest, null));
        refused(CONFLICT, "Upload in progress", () -> personal.commit(live, second.attempt()));
        now.set(Duration.ofMinutes(16).toMillis());
        personal.expire();
        assertThat(personal.outcome(live, second.attempt())).isEqualTo("cancelled");
        refused(INVALID_INPUT, "interrupted", () -> personal.sqlite(second, "Replacement", replacement, 100, file.length, rest, null));
        assertThat(personal.ids(live)).isEmpty();
        // The cancelled outcome remains available for another ten minutes.
        now.addAndGet(Duration.ofMinutes(10).toMillis());
        personal.expire();
        refused(NOT_FOUND, "Unknown registration", () -> personal.outcome(live, second.attempt()));
    }

    @Test
    void closingTheServiceDropsUnfinishedTransfersAndClosesPublishedFiles(@TempDir Path dir) throws Exception {
        byte[] file = database(dir);
        var published = personal.sqlite(live, "Orders", upload, 0, file.length, file, null);
        var path = personal.find(live, published.id()).file();
        personal.sqlite(first, "More", UUID.randomUUID(), 0, file.length, Arrays.copyOf(file, 100), null);
        personal.close();
        assertThat(path).doesNotExist();
        assertThat(personal.ids(live)).isEmpty();
    }

    @Test
    void configuredIdsCannotBeShadowedByPersonalUploads(@TempDir Path dir) throws Exception {
        byte[] file = database(dir);
        var id = personal.sqlite(live, "Orders", upload, 0, file.length, file, null).id();
        personal.close();
        String prefix = "qs.connections." + id;
        personal = connections(new PoolFactory(), Map.of(
                prefix + ".name", "Configured", prefix + ".dialect", "sqlite", prefix + ".jdbc-url", "jdbc:sqlite::memory:"));
        refused(CONFLICT, "reserved", () -> personal.sqlite(live, "Orders", upload, 0, file.length, file, null));
        assertThat(personal.ids(live)).isEmpty();
    }

    @Test
    void onlyAnExplicitProjectReferenceReusesAFormerNameWithNoSavedQueries(@TempDir Path dir) throws Exception {
        byte[] file = database(dir);
        var former = new RequestScope(new Actor("old-" + UUID.randomUUID(), owner.roles()), "");
        String oldId = personal.sqlite(former, "Old", upload, 0, file.length, file, null).id();
        personal.forget(former, oldId);
        try (var db = library.getConnection();
             var link = db.prepareStatement("INSERT INTO former_owner (name, account) VALUES (?, ?)");
             var unlink = db.prepareStatement("DELETE FROM former_owner WHERE name = ?")) {
            link.setString(1, former.owner());
            link.setString(2, live.owner());
            link.executeUpdate();
            try {
                var fresh = personal.sqlite(live, "Fresh", upload, 0, file.length, file, null);
                assertThat(fresh.id()).isNotEqualTo(oldId);
                personal.forget(live, fresh.id());
                var current = personal.sqlite(live, "Current", upload, 0, file.length, file, fresh.id());
                assertThat(current.id()).isEqualTo(fresh.id());
                var restored = personal.sqlite(live, "Project", upload, 0, file.length, file, oldId);
                assertThat(restored.id()).isEqualTo(oldId);
            } finally {
                unlink.setString(1, former.owner());
                unlink.executeUpdate();
            }
        }
    }
}
