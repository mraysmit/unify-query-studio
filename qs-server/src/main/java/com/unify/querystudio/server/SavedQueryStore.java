package com.unify.querystudio.server;

import com.unify.querystudio.compiler.FieldReference;
import com.unify.querystudio.server.SavedQueriesResource.QueryView;
import com.unify.querystudio.server.SavedQueriesResource.Summary;
import io.agroal.api.AgroalDataSource;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.ClientErrorException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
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
public class SavedQueryStore {

    /** The outcome of saving a new version. */
    public sealed interface Update {
    }

    public record Saved(int version) implements Update {
    }

    /** Someone saved a newer version since {@code baseVersion}. */
    public record Stale(QueryView current) implements Update {
    }

    public record NotFound() implements Update {
    }

    private static final TypeReference<Map<String, Object>> LAYOUT = new TypeReference<>() {
    };

    private static final TypeReference<List<FieldReference>> REFERENCES = new TypeReference<>() {
    };

    private static final String VIEW = """
            SELECT q.logical_id, q.name, q.connection_id, v.version, v.sql, v.layout, v.author, v.saved_at, q.description, v.catalog_refs
            FROM saved_query q JOIN query_version v ON v.query_id = q.id
            """;

    @Inject
    AgroalDataSource db;

    @Inject
    ObjectMapper json;

    @Inject
    RoutingContext request;

    // The browser gives each open document a fresh workspace. It never supplies the owner.
    String workspace() {
        String value = request.request().getHeader("X-Query-Studio-Project");
        if (value == null) return "";
        try {
            return UUID.fromString(value).toString();
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("Invalid project workspace.");
        }
    }

    private void identify(PreparedStatement s, UUID id, String owner) throws SQLException {
        s.setObject(1, id);
        s.setString(2, owner);
        s.setString(3, workspace());
    }

    public UUID create(String owner, String name, String description, String connectionId, String sql,
                       Map<String, Object> layout, List<FieldReference> references) throws SQLException {
        UUID id = UUID.randomUUID();
        inTransaction(c -> {
            create(c, id, owner, name, description, connectionId, sql, layout, references, Instant.now());
            return null;
        });
        return id;
    }

    private void create(Connection c, UUID id, String owner, String name, String description, String connectionId,
                        String sql, Map<String, Object> layout, List<FieldReference> refs, Instant at) throws SQLException {
        UUID key = workspace().isEmpty() ? id : UUID.randomUUID();
        try (PreparedStatement s = c.prepareStatement("""
                INSERT INTO saved_query (logical_id, owner, workspace, name, connection_id, created_at, description, id, latest_version)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1) ON CONFLICT DO NOTHING""")) {
            identify(s, id, owner);
            s.setString(4, name);
            s.setString(5, connectionId);
            s.setTimestamp(6, Timestamp.from(at));
            s.setString(7, description);
            s.setObject(8, key);
            if (s.executeUpdate() == 0) throw new ClientErrorException(409);
        }
        insertVersion(c, key, 1, sql, layout, refs, owner, at);
    }

    // A historical version may reference a column that has since disappeared. Import is data
    // storage only. The usual catalog, compiler and run authorization apply when it is used.
    void restore(String owner, UUID id, QueryView view) throws SQLException {
        inTransaction(c -> {
            if (view.version() == 1) {
                create(c, id, owner, view.name(), view.description(), view.connectionId(), view.sql(),
                        view.layout(), view.references(), view.savedAt());
            } else {
                try (PreparedStatement s = c.prepareStatement("""
                        UPDATE saved_query SET latest_version = latest_version + 1
                        WHERE logical_id = ? AND owner = ? AND workspace = ? AND connection_id = ?
                        AND latest_version = ? RETURNING id""")) {
                    identify(s, id, owner);
                    s.setString(4, view.connectionId());
                    s.setInt(5, view.version() - 1);
                    try (ResultSet r = s.executeQuery()) {
                        if (!r.next()) throw new ClientErrorException(409);
                        insertVersion(c, r.getObject(1, UUID.class), view.version(), view.sql(), view.layout(),
                                view.references(), owner, view.savedAt());
                    }
                }
            }
            return null;
        });
    }

    void closeProject(String owner) throws SQLException {
        String scope = workspace();
        if (scope.isEmpty()) throw new BadRequestException();
        inTransaction(c -> {
            for (String sql : List.of(
                    "DELETE FROM query_version WHERE query_id IN (SELECT id FROM saved_query WHERE owner = ? AND workspace = ?)",
                    "DELETE FROM saved_query WHERE owner = ? AND workspace = ?")) {
                try (PreparedStatement s = c.prepareStatement(sql)) {
                    s.setString(1, owner);
                    s.setString(2, scope);
                    s.executeUpdate();
                }
            }
            return null;
        });
    }

    public List<Summary> list(String owner) throws SQLException {
        try (Connection c = db.getConnection();
             PreparedStatement s = c.prepareStatement("""
                     SELECT logical_id, name, description, connection_id, latest_version FROM saved_query
                     WHERE owner = ? AND workspace = ? ORDER BY name""")) {
            s.setString(1, owner);
            s.setString(2, workspace());
            List<Summary> out = new ArrayList<>();
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    out.add(new Summary(r.getString(1), r.getString(2), r.getString(3), r.getString(4), r.getInt(5)));
                }
            }
            return out;
        }
    }

    /** The latest version, if the owner owns the query. */
    public Optional<QueryView> latest(UUID id, String owner) throws SQLException {
        try (Connection c = db.getConnection()) {
            return latest(c, id, owner);
        }
    }

    /** One version ({@code null} for the latest), if the owner owns the query and the version exists. */
    public Optional<QueryView> version(UUID id, String owner, Integer version) throws SQLException {
        if (version == null) {
            return latest(id, owner);
        }
        try (Connection c = db.getConnection();
             PreparedStatement s = c.prepareStatement(VIEW + "WHERE q.logical_id = ? AND q.owner = ? AND q.workspace = ? AND v.version = ?")) {
            identify(s, id, owner);
            s.setInt(4, version);
            return views(s).stream().findFirst();
        }
    }

    /** Every version, newest first; empty if the owner does not own the query. */
    public List<QueryView> versions(UUID id, String owner) throws SQLException {
        try (Connection c = db.getConnection();
             PreparedStatement s = c.prepareStatement(VIEW + "WHERE q.logical_id = ? AND q.owner = ? AND q.workspace = ? ORDER BY v.version DESC")) {
            identify(s, id, owner);
            return views(s);
        }
    }

    /** The IDs of the owner's saved queries on one connection. */
    public Set<String> ids(String owner, String connectionId) throws SQLException {
        try (Connection c = db.getConnection();
             PreparedStatement s = c.prepareStatement("SELECT logical_id FROM saved_query WHERE owner = ? AND connection_id = ? AND workspace = ?")) {
            s.setString(1, owner);
            s.setString(2, connectionId);
            s.setString(3, workspace());
            Set<String> ids = new HashSet<>();
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    ids.add(r.getString(1));
                }
            }
            return ids;
        }
    }

    /** The connection the query runs on, if the owner owns it. */
    public Optional<String> connectionOf(UUID id, String owner) throws SQLException {
        try (Connection c = db.getConnection();
             PreparedStatement s = c.prepareStatement("SELECT connection_id FROM saved_query WHERE logical_id = ? AND owner = ? AND workspace = ?")) {
            identify(s, id, owner);
            try (ResultSet r = s.executeQuery()) {
                return r.next() ? Optional.of(r.getString(1)) : Optional.empty();
            }
        }
    }

    /**
     * A new version, unless someone saved since {@code baseVersion}. The query row is locked
     * ({@code FOR UPDATE}) while the version is checked and written, so two saves cannot both pass.
     */
    public Update update(UUID id, String owner, int baseVersion, String name, String description, String sql,
                         Map<String, Object> layout, List<FieldReference> references) throws SQLException {
        return inTransaction(c -> {
            int latest;
            UUID key;
            try (PreparedStatement s = c.prepareStatement(
                    "SELECT latest_version, id FROM saved_query WHERE logical_id = ? AND owner = ? AND workspace = ? FOR UPDATE")) {
                identify(s, id, owner);
                try (ResultSet r = s.executeQuery()) {
                    if (!r.next()) {
                        return new NotFound();
                    }
                    latest = r.getInt(1);
                    key = r.getObject(2, UUID.class);
                }
            }
            if (latest != baseVersion) {
                return new Stale(latest(c, id, owner).orElseThrow());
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
            insertVersion(c, key, version, sql, layout, references, owner, Instant.now());
            return new Saved(version);
        });
    }

    /** Deletes a query of the owner's with every version; false if the owner has no such query. */
    public boolean delete(UUID id, String owner) throws SQLException {
        return inTransaction(c -> {
            UUID key;
            try (PreparedStatement s = c.prepareStatement("SELECT id FROM saved_query WHERE logical_id = ? AND owner = ? AND workspace = ? FOR UPDATE")) {
                identify(s, id, owner);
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
            return true;
        });
    }

    private Optional<QueryView> latest(Connection c, UUID id, String owner) throws SQLException {
        try (PreparedStatement s = c.prepareStatement(
                VIEW + "WHERE q.logical_id = ? AND q.owner = ? AND q.workspace = ? AND v.version = q.latest_version")) {
            identify(s, id, owner);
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
        List<QueryView> out = new ArrayList<>();
        try (ResultSet r = s.executeQuery()) {
            while (r.next()) {
                String layout = r.getString(6);
                out.add(new QueryView(r.getString(1), r.getString(2), r.getString(9), r.getString(3), r.getInt(4), r.getString(5),
                        layout == null ? null : json.readValue(layout, LAYOUT), r.getString(7),
                        r.getTimestamp(8).toInstant(), null,
                        r.getString(10) == null ? List.of() : json.readValue(r.getString(10), REFERENCES)));
            }
        }
        return out;
    }

    private interface Work<T> {
        T run(Connection c) throws SQLException;
    }

    /** Runs the work in one database transaction: committed if it returns, rolled back if it throws. */
    private <T> T inTransaction(Work<T> work) throws SQLException {
        try (Connection c = db.getConnection()) {
            c.setAutoCommit(false);
            try {
                T result = work.run(c);
                c.commit();
                return result;
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            }
        }
    }
}
