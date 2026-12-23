package com.unify.querystudio.server.infrastructure;

import com.unify.querystudio.server.application.Problem;
import com.unify.querystudio.server.application.library.QueryData.NotFound;
import com.unify.querystudio.server.application.library.QueryData.Stale;
import com.unify.querystudio.server.application.library.QueryLibrary.Write;
import com.unify.querystudio.server.application.library.RequestScope;
import com.unify.querystudio.server.application.workspace.Editors;
import com.unify.querystudio.server.application.workspace.Editors.Address;
import com.unify.querystudio.server.application.workspace.Editors.Change;
import com.unify.querystudio.server.application.workspace.Editors.Mutation;
import com.unify.querystudio.server.application.workspace.Workspaces;
import com.unify.querystudio.server.application.workspace.Workspaces.*;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import javax.sql.DataSource;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import static com.unify.querystudio.server.application.Problem.Reason.*;

/**
 * Workspaces and their open queries. Every write locks the library, then the workspace, then its
 * editors, in that order, and stores its receipt in the same transaction.
 */
@Singleton
public class WorkspaceStore implements Workspaces.Store, Editors.Store {
    private static final String UNIQUE_VIOLATION = "23505";

    private final DataSource db;
    private final ObjectMapper json;
    private final SavedQueryStore library;
    private final Duration retention;

    @Inject
    public WorkspaceStore(DataSource db, ObjectMapper json, SavedQueryStore library, QueryStudioConfig config) {
        this(db, json, library, config.workspace().retention());
    }

    public WorkspaceStore(DataSource db, ObjectMapper json, SavedQueryStore library, Duration retention) {
        this.db = db;
        this.json = json;
        this.library = library;
        this.retention = retention;
    }

    @Override
    public void create(RequestScope scope, UUID id, String connectionId) {
        try (var c = db.getConnection()) {
            // Editors without a workspace were left by the previous release after a rollback.
            for (var sql : List.of("DELETE FROM workspace WHERE expires_at <= now()",
                    "DELETE FROM query_editor WHERE workspace_id IS NULL AND expires_at <= now()")) {
                try (var clean = c.prepareStatement(sql)) {
                    clean.executeUpdate();
                }
            }
            try (var s = c.prepareStatement("""
                    INSERT INTO workspace (id, owner, project, connection_id, revision, expires_at)
                    VALUES (?, ?, ?, ?, 0, now() + ? * interval '1 second')
                    """)) {
                bind(s, scope, id);
                s.setString(4, connectionId);
                s.setLong(5, retention.toSeconds());
                s.executeUpdate();
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public Workspaces.View workspace(RequestScope scope, UUID id) {
        return read(c -> workspace(c, scope, id, false));
    }

    @Override
    public List<Workspaces.View> workspaces(RequestScope scope) {
        return read(c -> {
            var ids = new ArrayList<UUID>();
            // Work stored by a newer release is kept, but this one cannot show it.
            try (var s = c.prepareStatement("""
                    SELECT id FROM workspace w WHERE owner = ? AND project = ? AND expires_at > now()
                    AND NOT EXISTS (SELECT 1 FROM query_editor e WHERE e.workspace_id = w.id AND e.format > ?)
                    ORDER BY expires_at DESC, id
                    """)) {
                s.setString(1, scope.owner());
                s.setString(2, scope.project());
                s.setInt(3, StoredEditor.FORMAT);
                try (var rows = s.executeQuery()) {
                    while (rows.next()) ids.add(rows.getObject(1, UUID.class));
                }
            }
            var found = new ArrayList<Workspaces.View>();
            for (var id : ids) found.add(workspace(c, scope, id, false));
            return found;
        });
    }

    @Override
    public Opened open(RequestScope scope, UUID workspace, Open command, Editors.View initial) {
        return library.inTransaction(scope, c -> {
            var current = workspace(c, scope, workspace, true);
            var hash = signature(workspace, command);
            var receipt = receipt(c, workspace, command.id(), hash);
            if (receipt != null) return new Opened(current, editor(c, scope, new Address(workspace, receipt.editor()), false));
            for (var open : current.editors()) {
                if (command.queryId() != null && command.queryId().equals(open.queryId()))
                    return new Opened(current, editor(c, scope, new Address(workspace, open.id()), false));
            }
            if (current.revision() != command.revision()) throw moved();
            try (var s = c.prepareStatement("""
                    INSERT INTO query_editor (id, owner, workspace, revision, state, expires_at, workspace_id, position, query_id, format)
                    VALUES (?, ?, ?, ?, ?::jsonb, 'infinity', ?,
                        (SELECT coalesce(max(position) + 1, 0) FROM query_editor WHERE workspace_id = ?), ?, ?)
                    """)) {
                bind(s, scope, initial.id());
                s.setLong(4, initial.revision());
                s.setString(5, json.writeValueAsString(StoredEditor.from(initial)));
                s.setObject(6, workspace);
                s.setObject(7, workspace);
                s.setObject(8, initial.queryId());
                s.setInt(9, StoredEditor.FORMAT);
                s.executeUpdate();
            }
            advance(c, workspace, command.id(), hash, initial.id());
            return new Opened(workspace(c, scope, workspace, false), initial);
        });
    }

    @Override
    public Closed close(RequestScope scope, UUID workspace, Close command) {
        return library.inTransaction(scope, c -> {
            var current = workspace(c, scope, workspace, true);
            var hash = signature(workspace, command);
            if (receipt(c, workspace, command.id(), hash) != null) return new Closed(current, List.of());
            if (current.revision() != command.revision()) throw moved();
            var unanswered = new ArrayList<Summary>();
            for (var closing : command.editors()) {
                var open = current.editors().stream().filter(e -> e.id().equals(closing.editor())).findFirst()
                        .orElseThrow(WorkspaceStore::moved);
                if (open.revision() != closing.revision() || open.dirty() && !closing.discard()) unanswered.add(open);
            }
            if (!unanswered.isEmpty()) return new Closed(current, unanswered);
            try (var s = c.prepareStatement("DELETE FROM query_editor WHERE workspace_id = ? AND id = ?")) {
                for (var closing : command.editors()) {
                    s.setObject(1, workspace);
                    s.setObject(2, closing.editor());
                    s.executeUpdate();
                }
            }
            advance(c, workspace, command.id(), hash, null);
            return new Closed(workspace(c, scope, workspace, false), List.of());
        });
    }

    @Override
    public Editors.View read(RequestScope scope, Address at) {
        return read(c -> editor(c, scope, at, false));
    }

    @Override
    public Editors.View replay(RequestScope scope, Address at, Mutation command) {
        return read(c -> replay(c, editor(c, scope, at, false), command));
    }

    @Override
    public Editors.View commit(RequestScope scope, Address at, Mutation command, Change change) {
        var next = change.next();
        return library.inTransaction(scope, c -> {
            renew(c, scope, at.workspace());
            var current = editor(c, scope, at, true);
            var previous = replay(c, current, command);
            if (previous != null) return previous;
            if (current.revision() != command.revision()) throw Editors.stale();
            String hash = signature(at.editor(), command);
            if (change.saveReferences() != null) save(c, scope, new Write(command.id(), hash), change);
            try (var s = c.prepareStatement("""
                    UPDATE query_editor SET revision = ?, state = ?::jsonb, query_id = ?, format = ?, expires_at = 'infinity'
                    WHERE id = ?
                    """)) {
                s.setLong(1, next.revision());
                s.setString(2, json.writeValueAsString(StoredEditor.from(next)));
                s.setObject(3, next.queryId());
                s.setInt(4, StoredEditor.FORMAT);
                s.setObject(5, at.editor());
                s.executeUpdate();
            } catch (SQLException e) {
                if (UNIQUE_VIOLATION.equals(e.getSQLState())) throw new Problem(CONFLICT, "That query is already open.");
                throw e;
            }
            try (var s = c.prepareStatement("INSERT INTO editor_command VALUES (?, ?, ?, ?)")) {
                s.setObject(1, at.editor());
                s.setObject(2, command.id());
                s.setString(3, hash);
                s.setLong(4, next.revision());
                s.executeUpdate();
            }
            return next;
        });
    }

    private interface Query<T> {
        T run(Connection c) throws SQLException;
    }

    private <T> T read(Query<T> query) {
        try (var c = db.getConnection()) {
            return query.run(c);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void bind(PreparedStatement s, RequestScope scope, UUID id) throws SQLException {
        s.setObject(1, id);
        s.setString(2, scope.owner());
        s.setString(3, scope.project());
    }

    private static Problem unavailable() { return new Problem(NOT_FOUND, "Workspace unavailable."); }
    private static Problem moved() { return new Problem(CONFLICT, "The open queries changed. Reload the workspace."); }

    private Workspaces.View workspace(Connection c, RequestScope scope, UUID id, boolean lock) throws SQLException {
        long revision;
        String connection;
        try (var s = c.prepareStatement("""
                SELECT revision, connection_id FROM workspace WHERE id = ? AND owner = ? AND project = ? AND expires_at > now()
                """ + (lock ? "FOR UPDATE" : ""))) {
            bind(s, scope, id);
            try (var rows = s.executeQuery()) {
                if (!rows.next()) throw unavailable();
                revision = rows.getLong(1);
                connection = rows.getString(2);
            }
        }
        var editors = new ArrayList<Summary>();
        try (var s = c.prepareStatement("SELECT format, state FROM query_editor WHERE workspace_id = ? ORDER BY position, id")) {
            s.setObject(1, id);
            try (var rows = s.executeQuery()) {
                while (rows.next()) {
                    var e = state(rows);
                    editors.add(new Summary(e.id(), e.revision(), e.title(), e.queryId(), e.dirty()));
                }
            }
        }
        return new Workspaces.View(id, revision, connection, scope.project(), editors);
    }

    private Editors.View editor(Connection c, RequestScope scope, Address at, boolean lock) throws SQLException {
        try (var s = c.prepareStatement("""
                SELECT e.format, e.state FROM query_editor e JOIN workspace w ON w.id = e.workspace_id
                WHERE w.id = ? AND w.owner = ? AND w.project = ? AND w.expires_at > now() AND e.id = ?
                """ + (lock ? "FOR UPDATE OF e" : ""))) {
            bind(s, scope, at.workspace());
            s.setObject(4, at.editor());
            try (var rows = s.executeQuery()) {
                if (!rows.next()) throw unavailable();
                return state(rows);
            }
        }
    }

    private Editors.View state(ResultSet row) throws SQLException {
        if (row.getInt("format") > StoredEditor.FORMAT)
            throw new Problem(CONFLICT, "This work was saved by a newer version of Query Studio.");
        try {
            return json.readValue(row.getString("state"), StoredEditor.class).view();
        } catch (JacksonException e) {
            throw new IllegalStateException("A stored query could not be read", e);
        }
    }

    /** Work in any open query keeps the whole workspace. */
    private void renew(Connection c, RequestScope scope, UUID workspace) throws SQLException {
        try (var s = c.prepareStatement("""
                UPDATE workspace SET expires_at = now() + ? * interval '1 second'
                WHERE id = ? AND owner = ? AND project = ? AND expires_at > now()
                """)) {
            s.setLong(1, retention.toSeconds());
            s.setObject(2, workspace);
            s.setString(3, scope.owner());
            s.setString(4, scope.project());
            if (s.executeUpdate() == 0) throw unavailable();
        }
    }

    private record Receipt(UUID editor) {}

    private Receipt receipt(Connection c, UUID workspace, UUID command, String hash) throws SQLException {
        try (var s = c.prepareStatement("SELECT signature, editor FROM workspace_command WHERE workspace = ? AND command_id = ?")) {
            s.setObject(1, workspace);
            s.setObject(2, command);
            try (var rows = s.executeQuery()) {
                if (!rows.next()) return null;
                if (!hash.equals(rows.getString(1))) throw moved();
                return new Receipt(rows.getObject(2, UUID.class));
            }
        }
    }

    private void advance(Connection c, UUID workspace, UUID command, String hash, UUID editor) throws SQLException {
        try (var s = c.prepareStatement("""
                UPDATE workspace SET revision = revision + 1, expires_at = now() + ? * interval '1 second' WHERE id = ?
                """)) {
            s.setLong(1, retention.toSeconds());
            s.setObject(2, workspace);
            s.executeUpdate();
        }
        try (var s = c.prepareStatement("INSERT INTO workspace_command (workspace, command_id, signature, editor) VALUES (?, ?, ?, ?)")) {
            s.setObject(1, workspace);
            s.setObject(2, command);
            s.setString(3, hash);
            s.setObject(4, editor);
            s.executeUpdate();
        }
    }

    private String signature(UUID id, Object command) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(json.writeValueAsBytes(new Object[]{id, command})));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private Editors.View replay(Connection c, Editors.View current, Mutation command) throws SQLException {
        try (var s = c.prepareStatement("SELECT signature FROM editor_command WHERE editor = ? AND command_id = ?")) {
            s.setObject(1, current.id());
            s.setObject(2, command.id());
            try (var rows = s.executeQuery()) {
                if (!rows.next()) return null;
                if (!signature(current.id(), command).equals(rows.getString(1))) throw Editors.stale();
                return current;
            }
        }
    }

    private void save(Connection c, RequestScope scope, Write write, Change change) throws SQLException {
        var v = change.next();
        var draft = v.draft();
        if (library.replay(c, scope, write).isPresent()) throw Editors.stale();
        if (v.version() == 1) {
            library.create(c, v.queryId(), scope, v.name(), draft.description(), v.connectionId(),
                    draft.sql(), draft.layout(), change.saveReferences(), Instant.now());
            library.advance(c, scope);
            library.recordWrite(c, scope, write, v.queryId(), 1);
        } else {
            var outcome = library.update(c, v.queryId(), scope, write, v.version() - 1, v.name(),
                    draft.description(), draft.sql(), draft.layout(), change.saveReferences());
            if (outcome instanceof Stale stale) throw new Editors.VersionConflict(stale.current());
            if (outcome instanceof NotFound) throw new Problem(NOT_FOUND, "Query unavailable.");
        }
    }
}
