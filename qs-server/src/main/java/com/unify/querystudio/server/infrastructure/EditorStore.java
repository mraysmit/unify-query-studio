package com.unify.querystudio.server.infrastructure;

import com.unify.querystudio.server.application.Problem;
import com.unify.querystudio.server.application.library.QueryData.*;
import com.unify.querystudio.server.application.library.QueryLibrary.Write;
import com.unify.querystudio.server.application.library.RequestScope;
import com.unify.querystudio.server.application.workspace.Editors;
import com.unify.querystudio.server.application.workspace.Editors.*;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import tools.jackson.databind.ObjectMapper;

import javax.sql.DataSource;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

@Singleton
public class EditorStore implements Editors.Store {
    private final DataSource db;
    private final ObjectMapper json;
    private final SavedQueryStore library;

    @Inject
    public EditorStore(DataSource db, ObjectMapper json, SavedQueryStore library) {
        this.db = db;
        this.json = json;
        this.library = library;
    }

    private void bind(PreparedStatement s, RequestScope scope, UUID id) throws SQLException {
        s.setObject(1, id);
        s.setString(2, scope.owner());
        s.setString(3, scope.workspace());
    }

    public void create(RequestScope scope, View initial) {
        try (var c = db.getConnection();
             var clean = c.prepareStatement("DELETE FROM query_editor WHERE expires_at <= now()");
             var s = c.prepareStatement("""
                     INSERT INTO query_editor (id, owner, workspace, revision, state) VALUES (?, ?, ?, 0, ?::jsonb)
                     """)) {
            clean.executeUpdate();
            bind(s, scope, initial.id());
            s.setString(4, json.writeValueAsString(initial));
            s.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public View read(RequestScope scope, UUID id) {
        try (var c = db.getConnection()) {
            return read(c, scope, id, false);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private View read(Connection c, RequestScope scope, UUID id, boolean lock) throws SQLException {
        try (var s = c.prepareStatement("""
                SELECT state FROM query_editor WHERE id = ? AND owner = ? AND workspace = ?
                    AND expires_at > now()
                """ + (lock ? " FOR UPDATE" : ""))) {
            bind(s, scope, id);
            try (var rows = s.executeQuery()) {
                if (!rows.next()) throw new Problem(Problem.Reason.NOT_FOUND, "Workspace unavailable.");
                return json.readValue(rows.getString(1), View.class);
            }
        }
    }

    private String signature(UUID id, Mutation command) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(json.writeValueAsBytes(new Object[]{id, command})));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public View replay(RequestScope scope, UUID id, Mutation command) {
        try (var c = db.getConnection()) {
            return replay(c, read(c, scope, id, false), command);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private View replay(Connection c, View current, Mutation command) throws SQLException {
        try (var s = c.prepareStatement("""
                SELECT signature, revision FROM editor_command WHERE editor = ? AND command_id = ?
                """)) {
            s.setObject(1, current.id());
            s.setObject(2, command.id());
            try (var rows = s.executeQuery()) {
                if (!rows.next()) return null;
                if (current.revision() != rows.getLong(2)
                        || !signature(current.id(), command).equals(rows.getString(1))) throw Editors.stale();
                return current;
            }
        }
    }

    public View commit(RequestScope scope, Mutation command, Change change) {
        var next = change.next();
        return library.inTransaction(scope, c -> {
            var current = read(c, scope, next.id(), true);
            var previous = replay(c, current, command);
            if (previous != null) return previous;
            if (current.revision() != command.revision()) throw Editors.stale();
            String hash = signature(next.id(), command);
            if (change.saveReferences() != null) save(c, scope, new Write(command.id(), hash), change);
            try (var s = c.prepareStatement("""
                    UPDATE query_editor SET revision = ?, state = ?::jsonb,
                        expires_at = now() + interval '24 hours' WHERE id = ?
                    """)) {
                s.setLong(1, next.revision());
                s.setString(2, json.writeValueAsString(next));
                s.setObject(3, next.id());
                s.executeUpdate();
            }
            try (var s = c.prepareStatement("INSERT INTO editor_command VALUES (?, ?, ?, ?)")) {
                s.setObject(1, next.id());
                s.setObject(2, command.id());
                s.setString(3, hash);
                s.setLong(4, next.revision());
                s.executeUpdate();
            }
            return next;
        });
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
            if (outcome instanceof NotFound) throw new Problem(Problem.Reason.NOT_FOUND, "Query unavailable.");
        }
    }
}
