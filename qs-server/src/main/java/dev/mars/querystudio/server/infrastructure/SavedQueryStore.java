package dev.mars.querystudio.server.infrastructure;

import dev.mars.querystudio.engine.compiler.FieldReference;
import dev.mars.querystudio.server.application.library.QueryLibrary;
import dev.mars.querystudio.server.application.queries.ProjectLibrary;
import dev.mars.querystudio.server.application.queries.ProjectFiles.Header;
import dev.mars.querystudio.server.application.library.RequestScope;
import dev.mars.querystudio.server.application.library.QueryData.*;
import javax.sql.DataSource;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Saved queries and their versions in the application database, in plain SQL (no ORM). Every
 * method checks ownership in its own statements, so a query that is not the caller's is "not found".
 */
@ApplicationScoped
public class SavedQueryStore implements QueryLibrary, ProjectLibrary {

    private static final TypeReference<Map<String, Object>> LAYOUT = new TypeReference<>() {
    };

    private static final TypeReference<List<FieldReference>> REFERENCES = new TypeReference<>() {
    };

    private static final String COLUMNS = """
            SELECT q.logical_id, q.name, q.connection_id, v.version, v.sql, v.layout, v.author, v.saved_at, q.description, v.catalog_refs
            """;
    private static final String VIEW = COLUMNS + """
            FROM saved_query q JOIN query_version v ON v.query_id = q.id
            """;

    private final DataSource db;
    private final ObjectMapper json;

    @Inject
    public SavedQueryStore(DataSource db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    private void identify(PreparedStatement s, UUID id, RequestScope scope) throws SQLException {
        s.setObject(1, id);
        s.setString(2, scope.owner());
        s.setString(3, scope.project());
    }

    public UUID create(RequestScope scope, Write write, String name, String description, String connectionId, String sql,
                       Map<String, Object> layout, List<FieldReference> references) {
        return inTransaction(scope, c -> {
            var receipt = replay(c, scope, write);
            if (receipt.isPresent()) return receipt.get().id();
            UUID id = UUID.randomUUID();
            create(c, id, scope, name, description, connectionId, sql, layout, references, Instant.now());
            advance(c, scope);
            recordWrite(c, scope, write, id, 1);
            return id;
        });
    }

    void create(Connection c, UUID id, RequestScope scope, String name, String description, String connectionId,
                        String sql, Map<String, Object> layout, List<FieldReference> refs, Instant at) throws SQLException {
        UUID key = scope.project().isEmpty() ? id : UUID.randomUUID();
        try (PreparedStatement s = c.prepareStatement("""
                INSERT INTO saved_query (logical_id, owner, workspace, name, connection_id, created_at, description, id, latest_version)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1) ON CONFLICT DO NOTHING""")) {
            identify(s, id, scope);
            s.setString(4, name);
            s.setString(5, connectionId);
            s.setTimestamp(6, Timestamp.from(at));
            s.setString(7, description);
            s.setObject(8, key);
            if (s.executeUpdate() == 0) throw new Conflict();
        }
        insertVersion(c, key, 1, sql, layout, refs, scope.actor().name(), at);
    }

    // A historical version may reference a column that has since disappeared. Import is data
    // storage only. The usual catalog, compiler and run authorization apply when it is used.
    public void restore(RequestScope scope, UUID id, QueryView view) {
        inTransaction(scope, c -> {
            restoreOne(c, scope, id, view);
            advance(c, scope);
            return null;
        });
    }

    private void restoreOne(Connection c, RequestScope scope, UUID id, QueryView view) throws SQLException {
        if (view.version() == 1) {
            create(c, id, scope, view.name(), view.description(), view.connectionId(), view.sql(),
                    view.layout(), view.references(), view.savedAt());
        } else {
            try (PreparedStatement s = c.prepareStatement("""
                    UPDATE saved_query SET latest_version = latest_version + 1
                    WHERE logical_id = ? AND owner = ? AND workspace = ? AND connection_id = ?
                    AND latest_version = ? RETURNING id""")) {
                identify(s, id, scope);
                s.setString(4, view.connectionId());
                s.setInt(5, view.version() - 1);
                try (ResultSet r = s.executeQuery()) {
                    if (!r.next()) throw new Conflict();
                    insertVersion(c, r.getObject(1, UUID.class), view.version(), view.sql(), view.layout(),
                            view.references(), scope.actor().name(), view.savedAt());
                }
            }
        }
    }

    public void stage(RequestScope scope, int position, QueryView version) {
        inTransaction(scope, c -> {
            try (var cleanup = c.prepareStatement("DELETE FROM project_import WHERE expires_at <= now()")) {
                cleanup.executeUpdate();
            }
            try (var s = c.prepareStatement("""
                    INSERT INTO project_import (owner, workspace, position, payload, expires_at)
                    SELECT owner, workspace, ?, ?::jsonb, now() + interval '1 hour' FROM query_library
                    WHERE owner = ? AND workspace = ? AND revision = 0 AND imported_project IS NULL
                    ON CONFLICT (owner, workspace, position) DO UPDATE SET expires_at = excluded.expires_at
                    WHERE project_import.payload = excluded.payload""")) {
                s.setInt(1, position);
                s.setString(2, json.writeValueAsString(version));
                s.setString(3, scope.owner());
                s.setString(4, scope.project());
                if (s.executeUpdate() != 1) throw new Conflict();
            }
            return null;
        });
    }

    public void publish(RequestScope scope, Header header, int count) {
        var receipt = json.writeValueAsString(Map.of("header", header, "count", count));
        var targets = new HashSet<String>();
        header.connections().forEach(target -> targets.add(target.id()));
        inTransaction(scope, c -> {
            try (var s = c.prepareStatement("""
                    SELECT revision, imported_project = ?::jsonb FROM query_library
                    WHERE owner = ? AND workspace = ?""")) {
                s.setString(1, receipt);
                s.setString(2, scope.owner());
                s.setString(3, scope.project());
                try (var r = s.executeQuery()) {
                    if (!r.next()) throw new Conflict();
                    if (r.getBoolean(2)) return null;
                    if (r.getLong(1) != 0) throw new Conflict();
                }
            }
            try (var s = c.prepareStatement("""
                    SELECT position, payload FROM project_import
                    WHERE owner = ? AND workspace = ? AND expires_at > now() ORDER BY position FOR UPDATE""")) {
                bind(s, scope);
                int index = 0;
                QueryView previous = null;
                try (var r = s.executeQuery()) {
                    while (r.next()) {
                        if (index >= count || r.getInt(1) != index++) throw new Conflict();
                        var view = json.readValue(r.getString(2), QueryView.class);
                        if (!targets.contains(view.connectionId())) throw new Conflict();
                        if (view.version() > 1 && (previous == null || !view.id().equals(previous.id())
                                || !view.name().equals(previous.name())
                                || !java.util.Objects.equals(view.description(), previous.description()))) throw new Conflict();
                        restoreOne(c, scope, UUID.fromString(view.id()), view);
                        previous = view;
                    }
                }
                if (index != count) throw new Conflict();
            }
            try (var s = c.prepareStatement("DELETE FROM project_import WHERE owner = ? AND workspace = ?")) {
                bind(s, scope);
                s.executeUpdate();
            }
            try (var s = c.prepareStatement("""
                    UPDATE query_library SET revision = 1, imported_project = ?::jsonb
                    WHERE owner = ? AND workspace = ?""")) {
                s.setString(1, receipt);
                s.setString(2, scope.owner());
                s.setString(3, scope.project());
                s.executeUpdate();
            }
            return null;
        });
    }

    public List<QueryView> history(RequestScope scope, Set<String> connections) {
        // Standalone libraries may contain unrelated databases. A project must export in full.
        boolean standalone = scope.project().isEmpty();
        try (var c = db.getConnection();
             var s = c.prepareStatement(COLUMNS + """
                     , q.latest_version, count(v.id) OVER (PARTITION BY q.id)
                     FROM saved_query q LEFT JOIN query_version v ON v.query_id = q.id
                     WHERE q.owner = ? AND q.workspace = ?
                     """ + (standalone ? "AND q.connection_id = ANY (?) " : "")
                     + "ORDER BY q.name, q.logical_id, v.version")) {
            bind(s, scope);
            if (standalone) s.setArray(3, c.createArrayOf("text", connections.toArray()));
            return views(s, true);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public void closeProject(RequestScope scope) {
        String workspace = scope.project();
        if (workspace.isEmpty()) throw new IllegalArgumentException("Workspace required");
        inTransaction(scope, c -> {
            for (String sql : List.of(
                    "DELETE FROM workspace WHERE owner = ? AND project = ?",
                    "DELETE FROM query_version WHERE query_id IN (SELECT id FROM saved_query WHERE owner = ? AND workspace = ?)",
                    "DELETE FROM saved_query WHERE owner = ? AND workspace = ?",
                    "DELETE FROM query_library WHERE owner = ? AND workspace = ?")) {
                try (PreparedStatement s = c.prepareStatement(sql)) {
                    s.setString(1, scope.owner());
                    s.setString(2, workspace);
                    s.executeUpdate();
                }
            }
            return null;
        });
    }

    public List<Summary> list(RequestScope scope) {
        try (Connection c = db.getConnection();
             PreparedStatement s = c.prepareStatement("""
                     SELECT logical_id, name, description, connection_id, latest_version FROM saved_query
                     WHERE owner = ? AND workspace = ? ORDER BY name""")) {
            s.setString(1, scope.owner());
            s.setString(2, scope.project());
            List<Summary> out = new ArrayList<>();
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    out.add(new Summary(r.getString(1), r.getString(2), r.getString(3), r.getString(4), r.getInt(5)));
                }
            }
            return out;
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The latest version, if the owner owns the query. */
    public Optional<QueryView> latest(UUID id, RequestScope scope) {
        try (Connection c = db.getConnection()) {
            return latest(c, id, scope);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** One version ({@code null} for the latest), if the owner owns the query and the version exists. */
    public Optional<QueryView> version(UUID id, RequestScope scope, Integer version) {
        if (version == null) {
            return latest(id, scope);
        }
        try (Connection c = db.getConnection();
             PreparedStatement s = c.prepareStatement(VIEW + "WHERE q.logical_id = ? AND q.owner = ? AND q.workspace = ? AND v.version = ?")) {
            identify(s, id, scope);
            s.setInt(4, version);
            return views(s).stream().findFirst();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Every version, newest first; empty if the owner does not own the query. */
    public List<QueryView> versions(UUID id, RequestScope scope) {
        try (Connection c = db.getConnection();
             PreparedStatement s = c.prepareStatement(VIEW + "WHERE q.logical_id = ? AND q.owner = ? AND q.workspace = ? ORDER BY v.version DESC")) {
            identify(s, id, scope);
            return views(s);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The IDs of the owner's saved queries on one connection. */
    public Set<String> ids(RequestScope scope, String connectionId) {
        try (Connection c = db.getConnection();
             PreparedStatement s = c.prepareStatement("SELECT logical_id FROM saved_query WHERE owner = ? AND connection_id = ? AND workspace = ?")) {
            s.setString(1, scope.owner());
            s.setString(2, connectionId);
            s.setString(3, scope.project());
            Set<String> ids = new HashSet<>();
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    ids.add(r.getString(1));
                }
            }
            return ids;
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The connection the query runs on, if the owner owns it. */
    public Optional<String> connectionOf(UUID id, RequestScope scope) {
        try (Connection c = db.getConnection();
             PreparedStatement s = c.prepareStatement("SELECT connection_id FROM saved_query WHERE logical_id = ? AND owner = ? AND workspace = ?")) {
            identify(s, id, scope);
            try (ResultSet r = s.executeQuery()) {
                return r.next() ? Optional.of(r.getString(1)) : Optional.empty();
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * A new version, unless someone saved since {@code baseVersion}. The query row is locked
     * ({@code FOR UPDATE}) while the version is checked and written, so two saves cannot both pass.
     */
    public Update update(UUID id, RequestScope scope, Write write, int baseVersion, String name, String description, String sql,
                         Map<String, Object> layout, List<FieldReference> references) {
        return inTransaction(scope, c -> update(c, id, scope, write, baseVersion, name, description, sql, layout, references));
    }

    Update update(Connection c, UUID id, RequestScope scope, Write write, int baseVersion, String name,
                  String description, String sql, Map<String, Object> layout, List<FieldReference> references)
            throws SQLException {
        var receipt = replay(c, scope, write);
        if (receipt.isPresent()) return new Saved(receipt.get().version());
        int latest;
        UUID key;
        try (PreparedStatement s = c.prepareStatement(
                "SELECT latest_version, id FROM saved_query WHERE logical_id = ? AND owner = ? AND workspace = ? FOR UPDATE")) {
            identify(s, id, scope);
            try (ResultSet r = s.executeQuery()) {
                if (!r.next()) {
                    return new NotFound();
                }
                latest = r.getInt(1);
                key = r.getObject(2, UUID.class);
            }
        }
        if (latest != baseVersion) {
            return new Stale(latest(c, id, scope).orElseThrow());
        }
        int version = latest + 1;
        try (PreparedStatement s = c.prepareStatement(
                "UPDATE saved_query SET latest_version = ?, name = ?, description = ? WHERE id = ?")) {
            s.setInt(1, version);
            s.setString(2, name);
            s.setString(3, description);
            s.setObject(4, key);
            s.executeUpdate();
        }
        insertVersion(c, key, version, sql, layout, references, scope.actor().name(), Instant.now());
        advance(c, scope);
        recordWrite(c, scope, write, id, version);
        return new Saved(version);
    }

    /** Deletes a query of the owner's with every version; false if the owner has no such query. */
    public boolean delete(UUID id, RequestScope scope) {
        return inTransaction(scope, c -> {
            UUID key;
            try (PreparedStatement s = c.prepareStatement("SELECT id FROM saved_query WHERE logical_id = ? AND owner = ? AND workspace = ? FOR UPDATE")) {
                identify(s, id, scope);
                try (ResultSet r = s.executeQuery()) {
                    if (!r.next()) {
                        return false;
                    }
                    key = r.getObject(1, UUID.class);
                }
            }
            for (String sql : new String[] {"DELETE FROM query_version WHERE query_id = ?", "DELETE FROM saved_query WHERE id = ?"}) {
                try (PreparedStatement s = c.prepareStatement(sql)) {
                    s.setObject(1, key);
                    s.executeUpdate();
                }
            }
            advance(c, scope);
            return true;
        });
    }

    private Optional<QueryView> latest(Connection c, UUID id, RequestScope scope) throws SQLException {
        try (PreparedStatement s = c.prepareStatement(
                VIEW + "WHERE q.logical_id = ? AND q.owner = ? AND q.workspace = ? AND v.version = q.latest_version")) {
            identify(s, id, scope);
            return views(s).stream().findFirst();
        }
    }

    private void insertVersion(Connection c, UUID queryId, int version, String sql, Map<String, Object> layout,
                               List<FieldReference> references, String author, Instant savedAt) throws SQLException {
        try (PreparedStatement s = c.prepareStatement("""
                INSERT INTO query_version (id, query_id, version, sql, layout, author, saved_at, catalog_refs)
                VALUES (?, ?, ?, ?, CAST(? AS jsonb), ?, ?, CAST(? AS jsonb))""")) {
            s.setObject(1, UUID.randomUUID());
            s.setObject(2, queryId);
            s.setInt(3, version);
            s.setString(4, sql);
            s.setString(5, layout == null ? null : json.writeValueAsString(layout));
            s.setString(6, author);
            s.setTimestamp(7, Timestamp.from(savedAt));
            s.setString(8, json.writeValueAsString(references));
            s.executeUpdate();
        }
    }

    private List<QueryView> views(PreparedStatement s) throws SQLException {
        return views(s, false);
    }

    private List<QueryView> views(PreparedStatement s, boolean verifyHistory) throws SQLException {
        List<QueryView> out = new ArrayList<>();
        try (ResultSet r = s.executeQuery()) {
            while (r.next()) {
                if (verifyHistory && (r.getInt(11) < 1 || r.getInt(11) != r.getLong(12))) throw new Conflict();
                String layout = r.getString(6);
                out.add(new QueryView(r.getString(1), r.getString(2), r.getString(9), r.getString(3), r.getInt(4), r.getString(5),
                        layout == null ? null : json.readValue(layout, LAYOUT), r.getString(7),
                        r.getTimestamp(8).toInstant(), null,
                        r.getString(10) == null ? List.of() : json.readValue(r.getString(10), REFERENCES)));
            }
        }
        return out;
    }

    private static void bind(PreparedStatement s, RequestScope scope) throws SQLException {
        s.setString(1, scope.owner());
        s.setString(2, scope.project());
    }

    // Serialize changes within a library, including two simultaneous deliveries of the first write.
    private void lock(Connection c, RequestScope scope) throws SQLException {
        try (PreparedStatement s = c.prepareStatement("""
                INSERT INTO query_library (owner, workspace) VALUES (?, ?)
                ON CONFLICT (owner, workspace) DO UPDATE SET revision = query_library.revision""")) {
            bind(s, scope);
            s.executeUpdate();
        }
    }

    void advance(Connection c, RequestScope scope) throws SQLException {
        try (PreparedStatement s = c.prepareStatement(
                "UPDATE query_library SET revision = revision + 1 WHERE owner = ? AND workspace = ?")) {
            bind(s, scope);
            s.executeUpdate();
        }
    }

    public long revision(RequestScope scope) {
        try (Connection c = db.getConnection();
             PreparedStatement s = c.prepareStatement("SELECT revision FROM query_library WHERE owner = ? AND workspace = ?")) {
            bind(s, scope);
            try (ResultSet r = s.executeQuery()) {
                return r.next() ? r.getLong(1) : 0;
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Keep the V7 fingerprint representation stable across HTTP and headless saves. */
    public Write identify(UUID key, String operation, SaveRequest request) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            byte[] signature = digest.digest(json.writeValueAsBytes(new Object[]{operation, request}));
            return new Write(key, HexFormat.of().formatHex(signature));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    void recordWrite(Connection c, RequestScope scope, Write write, UUID id, int version) throws SQLException {
        if (write == null) return;
        try (PreparedStatement s = c.prepareStatement("""
                INSERT INTO query_write (owner, workspace, write_id, signature, logical_id, version)
                VALUES (?, ?, ?, ?, ?, ?)""")) {
            bind(s, scope);
            s.setObject(3, write.id());
            s.setString(4, write.signature());
            s.setObject(5, id);
            s.setInt(6, version);
            s.executeUpdate();
        }
    }

    Optional<Receipt> replay(Connection c, RequestScope scope, Write write) throws SQLException {
        if (write == null) return Optional.empty();
        try (PreparedStatement s = c.prepareStatement("""
                SELECT logical_id, version, signature FROM query_write
                WHERE owner = ? AND workspace = ? AND write_id = ?""")) {
            bind(s, scope);
            s.setObject(3, write.id());
            try (ResultSet r = s.executeQuery()) {
                if (!r.next()) return Optional.empty();
                if (write.signature() != null && !write.signature().equals(r.getString(3))) throw new Conflict();
                return Optional.of(new Receipt(r.getObject(1, UUID.class), r.getInt(2)));
            }
        }
    }

    public Optional<Receipt> receipt(RequestScope scope, Write write) {
        try (Connection c = db.getConnection()) {
            return replay(c, scope, write);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    interface Work<T> {
        T run(Connection c) throws SQLException;
    }

    /** Runs the work in one database transaction: committed if it returns, rolled back if it throws. */
    <T> T inTransaction(RequestScope scope, Work<T> work) {
        try (Connection c = db.getConnection()) {
            c.setAutoCommit(false);
            try {
                lock(c, scope);
                T result = work.run(c);
                c.commit();
                return result;
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
