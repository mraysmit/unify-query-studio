package dev.mars.querystudio.server.application.preview;

import dev.mars.querystudio.engine.catalog.CatalogReader;
import dev.mars.querystudio.engine.compiler.QueryCompiler;
import dev.mars.querystudio.engine.dialects.DialectSupport;
import dev.mars.querystudio.engine.execution.QueryCancelledException;
import dev.mars.querystudio.engine.execution.QueryRunner;
import dev.mars.querystudio.server.application.Actor;
import dev.mars.querystudio.server.application.execution.Execution.Limits;
import dev.mars.querystudio.server.application.library.RequestScope;
import org.junit.jupiter.api.Test;

import java.sql.DriverManager;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;

import static dev.mars.querystudio.server.application.preview.Runs.Reservation.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RunsTest {
    @Test
    void usersShareOneDatabaseBudgetAcrossProjectsButOtherDatabasesRemainAvailable() {
        var registry = new Runs();
        var alice = new RequestScope(new Actor("alice", Set.of()), "");
        var project = new RequestScope(alice.actor(), UUID.randomUUID().toString());
        var bob = new RequestScope(new Actor("bob", Set.of()), "");
        var shared = new Limits("shared", 2, 3);
        var local = new Limits("private", 4, Integer.MAX_VALUE);
        assertThat(registry.reserve("a", alice, null, shared)).isEqualTo(RESERVED);
        assertThat(registry.reserve("b", project, null, shared)).isEqualTo(RESERVED);
        assertThat(registry.reserve("c", alice, null, shared)).isEqualTo(TOO_MANY);
        assertThat(registry.reserve("c", bob, null, shared)).isEqualTo(RESERVED);
        assertThat(registry.reserve("d", bob, null, shared)).isEqualTo(DATABASE_BUSY);
        assertThat(registry.reserve("d", alice, null, local)).isEqualTo(RESERVED);
        assertThat(registry.cancel("a", alice)).isTrue();
        assertThat(registry.reserve("e", bob, null, shared)).isEqualTo(DATABASE_BUSY);
        registry.finished("a");
        assertThat(registry.reserve("e", bob, null, shared)).isEqualTo(RESERVED);
    }

    @Test
    void cancellationBeforeTheHandleArrivesStopsThePreparedQuery() throws Exception {
        var registry = new Runs();
        var owner = new RequestScope(new Actor("alice", Set.of()), "");
        var dialect = DialectSupport.forId("sqlite");
        try (var connection = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            var query = new QueryCompiler(CatalogReader.read(connection, dialect), dialect).compile("SELECT 1");
            assertThat(registry.reserve("preview", owner, null, new Limits("local", 1, Integer.MAX_VALUE))).isEqualTo(RESERVED);
            assertThat(registry.cancel("preview", owner)).isTrue();
            var handle = new QueryRunner(dialect).start(connection, query, 1, Duration.ofSeconds(5));
            assertThatThrownBy(() -> registry.await("preview", handle)).isInstanceOf(QueryCancelledException.class);
            assertThat(registry.complete("preview")).isFalse();
            registry.finished("preview");
        }
    }

    @Test
    void onlyTheOriginatingProjectCanCancelAndCancelledRowsCannotBePublished() {
        var registry = new Runs();
        var origin = new RequestScope(new Actor("alice", Set.of()), UUID.randomUUID().toString());
        var id = UUID.randomUUID().toString();
        assertThat(registry.reserve(id, origin, null, new Limits("local", 2, Integer.MAX_VALUE))).isEqualTo(RESERVED);
        assertThat(registry.cancel(id, new RequestScope(new Actor("alice", Set.of()), ""))).isFalse();
        assertThat(registry.cancel(id, new RequestScope(new Actor("bob", Set.of()), origin.project()))).isFalse();
        assertThat(registry.cancel(id, origin)).isTrue();
        assertThat(registry.complete(id)).isFalse();
        registry.finished(id);
        assertThat(registry.cancel(id, origin)).isFalse();
        assertThat(registry.reserve(id, origin, null, new Limits("local", 2, Integer.MAX_VALUE))).isEqualTo(RESERVED);
        assertThat(registry.complete(id)).isTrue();
        assertThat(registry.complete(id)).isFalse();
        assertThat(registry.cancel(id, origin)).isFalse();
        registry.finished(id);
    }

    @Test
    void aUserHasALimitAcrossProjectsAndClosingAQueryStopsOnlyItsOwnRuns() {
        var registry = new Runs();
        var alice = new RequestScope(new Actor("alice", Set.of()), "");
        var project = new RequestScope(new Actor("alice", Set.of()), UUID.randomUUID().toString());
        var bob = new RequestScope(new Actor("bob", Set.of()), "");
        var closed = UUID.randomUUID();
        assertThat(registry.reserve("a", alice, closed, new Limits("local", 2, Integer.MAX_VALUE))).isEqualTo(RESERVED);
        assertThat(registry.reserve("a", bob, null, new Limits("local", 2, Integer.MAX_VALUE))).isEqualTo(ID_IN_USE);
        assertThat(registry.reserve("b", project, UUID.randomUUID(), new Limits("local", 2, Integer.MAX_VALUE))).isEqualTo(RESERVED);
        assertThat(registry.reserve("c", alice, null, new Limits("local", 2, Integer.MAX_VALUE))).isEqualTo(TOO_MANY);
        assertThat(registry.reserve("c", bob, null, new Limits("local", 2, Integer.MAX_VALUE))).isEqualTo(RESERVED);
        registry.stop(closed);
        assertThat(registry.complete("a")).isFalse();
        assertThat(registry.complete("b")).isTrue();
        assertThat(registry.complete("c")).isTrue();
        registry.finished("a");
        assertThat(registry.reserve("d", alice, null, new Limits("local", 2, Integer.MAX_VALUE))).isEqualTo(RESERVED);
    }
}
