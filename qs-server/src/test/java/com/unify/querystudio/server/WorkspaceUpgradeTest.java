package com.unify.querystudio.server;

import com.unify.querystudio.server.application.Actor;
import com.unify.querystudio.server.application.Problem;
import com.unify.querystudio.server.application.design.DesignJson;
import com.unify.querystudio.server.application.library.RequestScope;
import com.unify.querystudio.server.application.workspace.Editors;
import com.unify.querystudio.server.application.workspace.Editors.Address;
import com.unify.querystudio.server.application.workspace.GridEditor;
import com.unify.querystudio.server.application.workspace.Workspaces.Summary;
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
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Drafts stored by the previous release open in this one, and this one leaves a newer release's drafts alone. */
class WorkspaceUpgradeTest {
    private static final RequestScope OWNER = new RequestScope(new Actor("designer", Set.of()), "");
    private static final UUID QUERY = UUID.fromString("0b9d2a86-7f0b-4b5c-9a56-0f2f8a5d9f10");
    private static final UUID DECISION = UUID.fromString("c2f5f6cb-51c9-4bd9-9b58-7f8c0a3f6a11");
    /** What the previous release wrote, kept as text so that renaming a Java field cannot change it too. */
    private static final String V8 = """
            {"id": "%s", "revision": 4, "connectionId": "orders", "queryId": "%s", "version": 2, "name": "Cities",
             "draft": {"sql": "SELECT 1", "layout": {"width": 80}, "description": "By city"}, "dirty": true,
             "prompt": "UNSAVED", "decision": "%s",
             "drift": [{"table": ["Customers"], "column": "city", "problem": "FIELD_MISSING", "savedType": "VARCHAR", "currentType": null}],
             "grid": {"design": {"sources": [{"alias": "C", "table": ["Customers"]}, {"alias": "O", "table": ["Orders"]}],
                 "joins": [{"type": "LEFT", "left": {"source": "C", "column": "id"}, "right": {"source": "O", "column": "customer_id"}}],
                 "columns": [{"id": "c0", "table": "C", "field": "city", "expression": null, "alias": "Town", "total": "GROUP_BY",
                     "sort": "ASC", "show": true, "crosstab": null}],
                 "criteria": [{"c0": "'Seattle'"}, {}], "totals": true, "uniqueValues": false, "topValues": 5, "outputAllFields": false,
                 "parameterTypes": {"Region": "TEXT"}, "topPercent": 12.5, "uniqueRecords": true, "crosstab": false, "columnHeadings": ["A"]},
               "lastColumn": 7, "layout": {"sources": {"C": {"x": 1, "y": 2}}}, "description": "Grid", "title": "Towns",
               "sqlOnly": {"sql": "SELECT 2", "reason": "Union"}, "added": null},
             "pendingSql": {"text": "SELECT 1 WHERE  ", "baseDirty": true}}
            """;

    private final PGSimpleDataSource db = new PGSimpleDataSource();
    private final WorkspaceStore store = new WorkspaceStore(db, new ObjectMapper(),
            new SavedQueryStore(db, new ObjectMapper()), Duration.ofHours(24));

    @BeforeEach
    void previousRelease() {
        String schema = "upgrade_" + UUID.randomUUID().toString().replace("-", "");
        db.setUrl(NorthstarPostgres.url("postgres"));
        db.setCurrentSchema(schema);
        flyway("8");
    }

    private void flyway(String target) {
        Flyway.configure().dataSource(db).schemas(db.getCurrentSchema()).target(target).load().migrate();
    }

    private UUID stored(String expiry) throws SQLException {
        var id = UUID.randomUUID();
        try (var c = db.getConnection(); var s = c.prepareStatement("""
                INSERT INTO query_editor (id, owner, workspace, revision, state, expires_at)
                VALUES (?, 'designer', '', 4, ?::jsonb, now() + ?::interval)
                """)) {
            s.setObject(1, id);
            s.setString(2, V8.formatted(id, QUERY, DECISION));
            s.setString(3, expiry);
            s.executeUpdate();
        }
        return id;
    }

    @Test
    void anUnexpiredDraftKeepsItsContentAndExpiryInAWorkspaceWithTheSameId() throws SQLException {
        var id = stored("3 hours");
        var expired = stored("-1 minute");
        flyway("latest");
        var workspaces = store.workspaces(OWNER);
        assertThat(workspaces).singleElement().satisfies(w -> {
            assertThat(w.id()).isEqualTo(id);
            assertThat(w.connectionId()).isEqualTo("orders");
            assertThat(w.editors()).containsExactly(new Summary(id, 4, "Cities", QUERY, true));
        });
        var design = new DesignJson(List.of(new DesignJson.SourceJson("C", List.of("Customers")), new DesignJson.SourceJson("O", List.of("Orders"))),
                List.of(new DesignJson.JoinJson("LEFT", new DesignJson.EndJson("C", "id"), new DesignJson.EndJson("O", "customer_id"))),
                List.of(new DesignJson.ColumnJson("c0", "C", "city", null, "Town", "GROUP_BY", "ASC", true, null)),
                List.of(Map.of("c0", "'Seattle'"), Map.of()), true, false, 5, false, Map.of("Region", "TEXT"),
                new java.math.BigDecimal("12.5"), true, false, List.of("A"));
        var expected = new Editors.View(id, 4, "orders", QUERY, 2, "Cities",
                new Editors.Draft("SELECT 1", Map.of("width", 80), "By city"), true, Editors.Prompt.UNSAVED, DECISION,
                List.of(new Editors.Drifted(List.of("Customers"), "city", "FIELD_MISSING", "VARCHAR", null)),
                new GridEditor.Grid(design, 7, Map.of("sources", Map.of("C", Map.of("x", 1, "y", 2))), "Grid", "Towns",
                        new GridEditor.SqlOnly("SELECT 2", "Union")), new Editors.PendingSql("SELECT 1 WHERE  ", true));
        assertThat(store.read(OWNER, new Address(id, id))).isEqualTo(expected);
        // What this release writes, it reads back whole.
        var next = new Editors.View(id, 5, "orders", QUERY, 2, "Cities", expected.draft(), true, null, null,
                expected.drift(), expected.grid(), expected.pendingSql());
        store.commit(OWNER, new Address(id, id), new Editors.Command(UUID.randomUUID(), 4, Editors.Action.CANCEL,
                null, null, DECISION, null), new Editors.Change(next, null));
        assertThat(store.read(OWNER, new Address(id, id))).isEqualTo(next);
        assertThatThrownBy(() -> store.workspace(OWNER, expired)).isInstanceOf(Problem.class);
        assertThat(single("SELECT expires_at - now() BETWEEN interval '23 hours' AND interval '24 hours' FROM workspace")).isEqualTo("t");
    }

    @Test
    void aDraftFromANewerReleaseIsRefusedAndKept() throws SQLException {
        var id = stored("3 hours");
        flyway("latest");
        try (var c = db.getConnection(); var s = c.createStatement()) {
            s.executeUpdate("UPDATE query_editor SET format = 2, state = '{\"unknown\": true}'");
        }
        assertThat(store.workspaces(OWNER)).isEmpty();
        assertThatThrownBy(() -> store.workspace(OWNER, id)).hasMessageContaining("newer version")
                .isInstanceOfSatisfying(Problem.class, p -> assertThat(p.reason).isEqualTo(Problem.Reason.CONFLICT));
        assertThatThrownBy(() -> store.read(OWNER, new Address(id, id))).hasMessageContaining("newer version");
        store.create(OWNER, UUID.randomUUID(), "orders");
        assertThat(single("SELECT state FROM query_editor")).isEqualTo("{\"unknown\": true}");
    }

    private String single(String sql) throws SQLException {
        try (var c = db.getConnection(); var s = c.createStatement(); var rows = s.executeQuery(sql)) {
            assertThat(rows.next()).isTrue();
            return rows.getString(1);
        }
    }
}
