package com.unify.querystudio.server;

import com.unify.querystudio.server.application.Actor;
import com.unify.querystudio.server.application.library.QueryData.QueryView;
import com.unify.querystudio.server.application.library.QueryData.Summary;
import com.unify.querystudio.server.application.library.RequestScope;
import com.unify.querystudio.server.infrastructure.SavedQueryStore;
import com.unify.querystudio.server.infrastructure.WorkspaceStore;
import com.unify.querystudio.testkit.NorthstarPostgres;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import tools.jackson.databind.ObjectMapper;

import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Earlier releases stored work under a user name. After the upgrade an administrator links each name to its account (A3). */
class AccountUpgradeTest {
    private static final String PROJECT = "7a0f5f0e-0d3f-4c36-9a56-3c1f0f5d9b11";
    private static final String COUNTS = """
            SELECT (SELECT count(*) FROM saved_query) || ' ' || (SELECT count(*) FROM query_version) || ' '
                || (SELECT count(*) FROM audit_event) || ' ' || (SELECT count(*) FROM query_write) || ' ' || (SELECT count(*) FROM query_editor)""";

    private final PGSimpleDataSource db = new PGSimpleDataSource();
    private final SavedQueryStore queries = new SavedQueryStore(db, new ObjectMapper());
    private final WorkspaceStore workspaces = new WorkspaceStore(db, new ObjectMapper(), queries, Duration.ofHours(24));

    /** A library as release 7 left it, with a draft from release 8: two people, and one of them has a project. */
    @BeforeEach
    void previousReleases() throws SQLException {
        db.setUrl(NorthstarPostgres.url("postgres"));
        db.setCurrentSchema("accounts_" + UUID.randomUUID().toString().replace("-", ""));
        flyway("7");
        for (String owner : List.of("alice", "bob")) {
            library(owner, "", 5);
            query(owner, "", owner + " one");
            query(owner, "", owner + " two");
        }
        library("alice", PROJECT, 2);
        query("alice", PROJECT, "alice in a project");
        run("INSERT INTO audit_event (id, at, user_name, action, connection_id, outcome) VALUES (gen_random_uuid(), now(), 'alice', 'RUN', 'orders', 'OK')");
        flyway("8");
        run("""
                INSERT INTO query_editor (id, owner, workspace, revision, state)
                SELECT id, 'alice', '', 1, jsonb_build_object('id', id, 'revision', 1, 'connectionId', 'orders', 'version', 0, 'name', 'Draft', 'dirty', true, 'drift', '[]'::jsonb)
                FROM (SELECT gen_random_uuid() AS id) AS draft""");
    }

    private void flyway(String target) {
        Flyway.configure().dataSource(db).schemas(db.getCurrentSchema()).target(target).load().migrate();
    }

    private void library(String owner, String project, int revision) throws SQLException {
        run("INSERT INTO query_library VALUES ('%s', '%s', %d)".formatted(owner, project, revision));
        run("INSERT INTO query_write VALUES ('%s', '%s', gen_random_uuid(), 'signature', gen_random_uuid(), 1)".formatted(owner, project));
    }

    private void query(String owner, String project, String name) throws SQLException {
        var id = UUID.randomUUID();
        run("INSERT INTO saved_query (id, logical_id, owner, workspace, name, connection_id, latest_version, created_at) VALUES ('%s', '%s', '%s', '%s', '%s', 'orders', 2, now())"
                .formatted(id, id, owner, project, name));
        for (int version = 1; version <= 2; version++)
            run("INSERT INTO query_version (id, query_id, version, sql, author, saved_at) VALUES (gen_random_uuid(), '%s', %d, 'SELECT %d', '%s', now())"
                    .formatted(id, version, version, owner));
    }

    private void run(String sql) throws SQLException {
        try (var c = db.getConnection(); var s = c.createStatement()) {
            s.execute(sql);
        }
    }

    private List<String> all(String sql) throws SQLException {
        try (var c = db.getConnection(); var s = c.createStatement(); var rows = s.executeQuery(sql)) {
            var found = new ArrayList<String>();
            while (rows.next()) found.add(rows.getString(1));
            return found;
        }
    }

    private static RequestScope account(String id) {
        return new RequestScope(new Actor(id, Set.of()), "");
    }

    private List<String> names(RequestScope scope) {
        return queries.list(scope).stream().map(Summary::name).toList();
    }

    private void link(String name, String account) throws SQLException {
        run("SELECT link_former_owner('%s', '%s')".formatted(name, account));
    }

    @Test
    void theUpgradeKeepsEveryRow_andGivesNothingToAnAccountUntilItsNameIsLinked() throws SQLException {
        var before = all(COUNTS);
        flyway("latest");
        assertThat(all(COUNTS)).isEqualTo(before);
        assertThat(all("SELECT name FROM former_owner WHERE account IS NULL ORDER BY name")).containsExactly("alice", "bob");
        assertThat(names(account("id-1"))).isEmpty();
        assertThat(all("SELECT user_name || ' ' || (account IS NULL) FROM audit_event")).containsExactly("alice true");
    }

    @Test
    void linkingGivesOneAccountAllTheWorkOfThatName_withItsHistory() throws SQLException {
        flyway("latest");
        var before = all(COUNTS);
        link("alice", "id-1");
        assertThat(names(account("id-1"))).containsExactly("alice one", "alice two");
        assertThat(names(new RequestScope(new Actor("id-1", Set.of()), PROJECT))).containsExactly("alice in a project");
        var first = UUID.fromString(queries.list(account("id-1")).getFirst().id());
        assertThat(queries.versions(first, account("id-1"))).extracting(QueryView::version, QueryView::author)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(2, "alice"), org.assertj.core.groups.Tuple.tuple(1, "alice"));
        assertThat(queries.revision(account("id-1"))).isEqualTo(5);
        assertThat(workspaces.workspaces(account("id-1"))).singleElement()
                .satisfies(w -> assertThat(w.editors()).singleElement().satisfies(e -> assertThat(e.name()).isEqualTo("Draft")));
        assertThat(all(COUNTS)).isEqualTo(before);
        assertThat(all("SELECT DISTINCT owner FROM query_write WHERE owner <> 'bob'")).containsExactly("id-1");
        // Someone else who now has the name gets nothing, and Bob's work still waits for his account.
        assertThat(names(account("id-2"))).isEmpty();
        assertThat(all("SELECT name FROM former_owner WHERE account IS NULL")).containsExactly("bob");
        assertThat(names(account("bob"))).containsExactly("bob one", "bob two");
    }

    @Test
    void workSavedBeforeLinkingStays_andTwoNamesOfOnePersonCanBeLinked() throws SQLException {
        flyway("latest");
        var id = queries.create(account("id-1"), null, "New", "", "orders", "SELECT 3", java.util.Map.of(), List.of());
        link("alice", "id-1");
        link("bob", "id-1");
        assertThat(names(account("id-1"))).containsExactly("New", "alice one", "alice two", "bob one", "bob two");
        assertThat(queries.latest(id, account("id-1"))).isPresent();
        assertThat(queries.revision(account("id-1"))).isEqualTo(5);
        assertThat(all("SELECT count(*) FROM query_library WHERE owner IN ('alice', 'bob')")).containsExactly("0");
    }

    @Test
    void aNameCanBeLinkedOnce_andOnlyIfAnEarlierReleaseStoredWorkUnderIt() throws SQLException {
        flyway("latest");
        link("alice", "id-1");
        assertThatThrownBy(() -> link("alice", "id-2")).hasMessageContaining("alice");
        assertThatThrownBy(() -> link("nobody", "id-2")).hasMessageContaining("nobody");
        assertThatThrownBy(() -> link("bob", " ")).hasMessageContaining("account");
        assertThat(names(account("id-1"))).hasSize(2);
        assertThat(names(account("id-2"))).isEmpty();
        link("bob", "bob"); // a provider whose permanent IDs are the user names
        assertThat(names(account("bob"))).containsExactly("bob one", "bob two");
        assertThat(queries.revision(account("bob"))).isEqualTo(5);
    }
}
