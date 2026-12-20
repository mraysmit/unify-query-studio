package com.unify.querystudio.server;

import com.unify.querystudio.catalog.CatalogReader;
import com.unify.querystudio.dialects.DialectSupport;
import io.agroal.api.AgroalDataSource;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Private, server-lifetime targets. Only a signed-in owner with a current grant may resolve them. */
@ApplicationScoped
public class PersonalConnections {
    private static final long MAX_BYTES = 64L * 1024 * 1024;
    private static final int MAX_TARGETS = 8;
    private static final byte[] HEADER = "SQLite format 3\0".getBytes(StandardCharsets.US_ASCII);

    record Entry(String name, String dialect, String jdbcUrl, Optional<Set<String>> runRoles,
                 AgroalDataSource source, Path file, ConnectionsResource.PostgresTarget postgres) implements QueryStudioConfig.Connection {
        @Override
        public Optional<Set<String>> useRoles() {
            return runRoles;
        }

        void close() {
            source.close();
            discard(file);
        }
    }

    private record Upload(UUID id, long total, Path file, MessageDigest digest) {}

    private static final class Workspace {
        final Map<String, Entry> entries = new ConcurrentHashMap<>();
        Upload upload;
    }

    private final Map<String, Workspace> workspaces = new ConcurrentHashMap<>();

    @Inject SecurityIdentity identity;
    @Inject QueryStudioConfig config;
    @Inject TargetDatabases databases;

    boolean enabled() {
        return config.personal().roles().orElse(Set.of()).stream().anyMatch(identity::hasRole);
    }

    private String owner() {
        return identity.getPrincipal().getName();
    }

    /** Stable browser storage namespace, including for users with only configured databases. */
    String historyScope() {
        return HexFormat.of().formatHex(digest().digest(owner().getBytes(StandardCharsets.UTF_8)));
    }

    private Workspace workspace() {
        if (!enabled()) throw new ForbiddenException();
        return workspaces.computeIfAbsent(owner(), key -> new Workspace());
    }

    Entry find(String id) {
        Workspace space = workspaces.get(owner());
        return space != null && enabled() ? space.entries.get(id) : null;
    }

    Set<String> ids() {
        Workspace space = workspaces.get(owner());
        return space != null && enabled() ? Set.copyOf(space.entries.keySet()) : Set.of();
    }

    void forget(String id) {
        Workspace space = workspace();
        synchronized (space) {
            Entry entry = space.entries.remove(id);
            if (entry == null) throw new NotFoundException();
            entry.close();
        }
    }

    private static WebApplicationException failure(int status, String message) {
        return new WebApplicationException(Response.status(status).entity(Map.of("message", message)).build());
    }

    private static void checkName(String name) {
        if (name == null || name.isBlank() || name.length() > 100) {
            throw failure(400, "Enter a connection name of up to 100 characters.");
        }
    }

    ConnectionsResource.ConnectionInfo postgres(PersonalResource.Postgres input, String expected) {
        Workspace space = workspace();
        if (input == null || input.host() == null || !input.host().matches("[A-Za-z0-9][A-Za-z0-9.-]{0,252}")
                || input.port() < 1 || input.port() > 65535) throw failure(400, "Check the server and port.");
        checkName(input.name());
        if (input.database() == null || !input.database().matches("[A-Za-z0-9_-][A-Za-z0-9_.-]{0,62}")
                || input.username() == null || input.username().isBlank() || input.username().length() > 128) {
            throw failure(400, "Check the database name and username.");
        }
        String host = input.host().toLowerCase(java.util.Locale.ROOT);
        String address = host + ":" + input.port();
        boolean local = host.equals("localhost") || host.equals("127.0.0.1");
        if (!(local && config.personal().loopback())
                && !config.personal().postgresqlServers().orElse(Set.of()).contains(address)) {
            throw failure(403, "This PostgreSQL server and port are not enabled. Ask your administrator to allow " + address + ".");
        }
        String url = "jdbc:postgresql://" + address + "/" + input.database();
        Map<String, String> properties = Map.of("user", input.username(), "password", input.password() == null ? "" : input.password(),
                "sslmode", local ? "prefer" : "verify-full", "connectTimeout", "5", "loginTimeout", "8");
        // Credentials are driver properties. Neither the display name nor password is part of the stable identity.
        String id = key((url + "\0" + input.username()).getBytes(StandardCharsets.UTF_8), "postgresql");
        return register(space, id, input.name(), "postgresql", url, properties, null,
                new ConnectionsResource.PostgresTarget(host, input.port(), input.database(), input.username()), expected);
    }

    /** One bounded, sequential transfer per owner. No client path is ever resolved on the server. */
    ConnectionsResource.ConnectionInfo sqlite(String name, UUID upload, long offset, long total, byte[] part, String expected) throws IOException {
        Workspace space = workspace();
        checkName(name);
        if (upload == null || part == null || part.length == 0 || total < HEADER.length || total > MAX_BYTES
                || offset < 0 || offset > total - part.length) {
            throw failure(400, "Choose a SQLite database up to 64 MiB.");
        }
        Upload current;
        synchronized (space) {
            if (offset == 0) {
                if (!Arrays.equals(HEADER, Arrays.copyOf(part, HEADER.length))) {
                    throw failure(400, "Choose a valid SQLite database file.");
                }
                if (space.upload != null) discard(space.upload.file());
                space.upload = new Upload(upload, total, Files.createTempFile("query-studio-", ".db"), digest());
            }
            current = space.upload;
            if (current == null || !current.id().equals(upload) || total != current.total() || Files.size(current.file()) != offset) {
                throw failure(400, "The SQLite upload was interrupted. Choose the file again.");
            }
            try (OutputStream out = new DigestOutputStream(Files.newOutputStream(current.file(), StandardOpenOption.APPEND), current.digest())) {
                out.write(part);
            }
            if (offset + part.length < total) return null;
            space.upload = null;
        }
        String id = key(current.digest().digest(), "sqlite");
        return register(space, id, name, "sqlite", "jdbc:sqlite:" + current.file(), Map.of(), current.file(), null, expected);
    }

    private ConnectionsResource.ConnectionInfo register(Workspace space, String id, String name, String dialect,
                                                         String url, Map<String, String> properties, Path file,
                                                         ConnectionsResource.PostgresTarget postgres, String expected) {
        AgroalDataSource source = null;
        boolean published = false;
        try {
            if (expected != null && !expected.equals(id)) {
                throw failure(409, "That database does not match the project connection. Check the original database and try again.");
            }
            DialectSupport support = DialectSupport.forId(dialect);
            source = databases.pool(url, support, properties);
            CatalogReader.read(source::getConnection, support);
            Entry entry = new Entry(name.strip(), dialect, url, config.personal().roles(), source, file, postgres);
            synchronized (space) {
                if (config.connections().containsKey(id)) throw failure(409, "This connection ID is reserved.");
                if (space.entries.size() >= MAX_TARGETS && !space.entries.containsKey(id)) {
                    throw failure(409, "Forget a personal connection before adding another. The limit is eight.");
                }
                Entry old = space.entries.put(id, entry);
                published = true;
                if (old != null) old.close();
            }
            return ConnectionsResource.ConnectionInfo.of(id, entry);
        } catch (SQLException e) {
            throw failure(400, file == null ? "Could not open PostgreSQL. Check the server, database and sign-in details."
                    : "Could not read the SQLite database. Choose an unencrypted, consistent database file.");
        } finally {
            if (!published) {
                if (source != null) source.close();
                discard(file);
            }
        }
    }

    // Reconnecting the same owner and target reconnects its saved queries after Forget or a restart.
    private String key(byte[] target, String dialect) {
        MessageDigest digest = digest();
        digest.update((owner() + "\0" + dialect + "\0").getBytes(StandardCharsets.UTF_8));
        return "personal-" + HexFormat.of().formatHex(digest.digest(target));
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void discard(Path file) {
        if (file == null) return;
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            file.toFile().deleteOnExit();
        }
    }

    @PreDestroy
    void close() {
        for (Workspace space : workspaces.values()) {
            space.entries.values().forEach(Entry::close);
            if (space.upload != null) discard(space.upload.file());
        }
        workspaces.clear();
    }
}
