package dev.mars.querystudio.server.infrastructure;

import dev.mars.querystudio.server.application.Problem;
import dev.mars.querystudio.engine.catalog.CatalogReader;
import dev.mars.querystudio.engine.dialects.DialectSupport;
import io.agroal.api.AgroalDataSource;
import dev.mars.querystudio.server.application.connections.TargetRegistry;
import dev.mars.querystudio.server.application.connections.Personal;
import dev.mars.querystudio.server.application.library.RequestScope;
import jakarta.annotation.PostConstruct;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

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
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/** Private, server-lifetime targets. Only a signed-in owner with a current grant may resolve them. */
@ApplicationScoped
public class PersonalConnections implements Personal {
    private static final long MAX_BYTES = 64L * 1024 * 1024;
    private static final byte[] HEADER = "SQLite format 3\0".getBytes(StandardCharsets.US_ASCII);

    record Entry(String name, String dialect, String jdbcUrl, Optional<Set<String>> runRoles,
                 AgroalDataSource source, Path file, PostgresTarget postgres) implements QueryStudioConfig.Connection {
        @Override
        public Optional<QueryStudioConfig.Credentials> credentials() {
            // A personal connection already owns its pool. Do not retain a second copy of its password.
            return Optional.empty();
        }

        @Override
        public Optional<Set<String>> useRoles() {
            return runRoles;
        }

        void close() {
            source.close();
            discard(file);
        }
    }

    private record Upload(UUID id, long total, Path file, MessageDigest digest, UUID attempt, long started) {}

    private static final class Workspace {
        final TargetRegistry<Entry> entries;
        Upload upload;

        Workspace(LongSupplier now) {
            entries = new TargetRegistry<>(now, Entry::close);
        }
    }

    private final Map<String, Workspace> workspaces = new ConcurrentHashMap<>();

    private final QueryStudioConfig config;
    private final PoolFactory factory;
    private final FormerOwners former;
    private final LongSupplier now;
    private final ScheduledExecutorService expiry = Executors.newSingleThreadScheduledExecutor();

    @Inject
    public PersonalConnections(QueryStudioConfig config, PoolFactory factory, FormerOwners former) {
        this(config, factory, former, System::currentTimeMillis);
    }

    PersonalConnections(QueryStudioConfig config, PoolFactory factory, FormerOwners former, LongSupplier now) {
        this.config = config;
        this.factory = factory;
        this.former = former;
        this.now = now;
    }

    @PostConstruct
    void scheduleExpiry() {
        expiry.scheduleWithFixedDelay(this::expire, 1, 1, TimeUnit.MINUTES);
    }

    void expire() {
        workspaces.values().forEach(space -> {
            synchronized (space) {
                space.entries.expire();
                if (space.upload != null && now.getAsLong() - space.upload.started() > 600_000) {
                    discard(space.upload.file());
                    space.upload = null;
                }
            }
        });
    }

    public boolean enabled(RequestScope scope) {
        return scope.actor().inAny(config.personal().roles().orElse(Set.of()));
    }

    /** Stable browser storage namespace, including for users with only configured databases. */
    public String historyScope(RequestScope scope) {
        return HexFormat.of().formatHex(digest().digest(scope.owner().getBytes(StandardCharsets.UTF_8)));
    }

    private Workspace workspace(RequestScope scope) {
        if (!enabled(scope)) throw new Problem(Problem.Reason.FORBIDDEN, "Not permitted.");
        return workspaces.computeIfAbsent(scope.owner(), key -> new Workspace(now));
    }

    Entry find(RequestScope scope, String id) {
        Workspace space = workspaces.get(scope.owner());
        return space != null && enabled(scope) ? space.entries.find(scope.attempt(), id) : null;
    }

    Set<String> ids(RequestScope scope) {
        Workspace space = workspaces.get(scope.owner());
        return space != null && enabled(scope) ? space.entries.ids() : Set.of();
    }

    public void forget(RequestScope scope, String id) {
        workspace(scope).entries.forget(id);
    }

    public String commit(RequestScope scope, UUID attempt) {
        Workspace space = workspace(scope);
        synchronized (space) {
            if (space.upload != null && attempt.equals(space.upload.attempt())) throw new Problem(Problem.Reason.CONFLICT, "Upload in progress.");
            return space.entries.commit(attempt);
        }
    }

    public String cancel(RequestScope scope, UUID attempt) {
        Workspace space = workspace(scope);
        synchronized (space) {
            if (space.upload != null && attempt.equals(space.upload.attempt())) {
                discard(space.upload.file());
                space.upload = null;
            }
            return space.entries.cancel(attempt);
        }
    }

    public String outcome(RequestScope scope, UUID attempt) {
        return workspace(scope).entries.status(attempt);
    }

    private static void checkName(String name) {
        if (name == null || name.isBlank() || name.length() > 100) {
            throw new Problem(Problem.Reason.INVALID_INPUT, "Enter a connection name of up to 100 characters.");
        }
    }

    public ConnectionInfo postgres(RequestScope scope, Postgres input, String expected) {
        Workspace space = workspace(scope);
        if (input == null || input.host() == null || !input.host().matches("[A-Za-z0-9][A-Za-z0-9.-]{0,252}")
                || input.port() < 1 || input.port() > 65535) throw new Problem(Problem.Reason.INVALID_INPUT, "Check the server and port.");
        checkName(input.name());
        if (input.database() == null || !input.database().matches("[A-Za-z0-9_-][A-Za-z0-9_.-]{0,62}")
                || input.username() == null || input.username().isBlank() || input.username().length() > 128) {
            throw new Problem(Problem.Reason.INVALID_INPUT, "Check the database name and username.");
        }
        String host = input.host().toLowerCase(java.util.Locale.ROOT);
        String address = host + ":" + input.port();
        boolean local = host.equals("localhost") || host.equals("127.0.0.1");
        if (!(local && config.personal().loopback())
                && !config.personal().postgresqlServers().orElse(Set.of()).contains(address)) {
            throw new Problem(Problem.Reason.FORBIDDEN, "This PostgreSQL server and port are not enabled. Ask your administrator to allow " + address + ".");
        }
        String url = "jdbc:postgresql://" + address + "/" + input.database();
        Map<String, String> properties = Map.of("user", input.username(), "password", input.password() == null ? "" : input.password(),
                "sslmode", local ? "prefer" : "verify-full", "connectTimeout", "5", "loginTimeout", "8");
        // Credentials are driver properties. Neither the display name nor password is part of the stable identity.
        String id = key(scope, (url + "\0" + input.username()).getBytes(StandardCharsets.UTF_8), "postgresql", expected);
        space.entries.begin(scope.attempt());
        return register(scope, space, id, input.name(), "postgresql", url, properties, null,
                new PostgresTarget(host, input.port(), input.database(), input.username()), expected);
    }

    /** One bounded, sequential transfer per owner. No client path is ever resolved on the server. */
    public ConnectionInfo sqlite(RequestScope scope, String name, UUID upload, long offset, long total, byte[] part, String expected) throws IOException {
        Workspace space = workspace(scope);
        checkName(name);
        if (upload == null || part == null || part.length == 0 || part.length > 192 * 1024 || total < HEADER.length || total > MAX_BYTES
                || offset < 0 || offset > total - part.length) {
            throw new Problem(Problem.Reason.INVALID_INPUT, "Choose a SQLite database up to 64 MiB.");
        }
        Upload current;
        synchronized (space) {
            if (offset == 0) {
                if (!Arrays.equals(HEADER, Arrays.copyOf(part, HEADER.length))) {
                    throw new Problem(Problem.Reason.INVALID_INPUT, "Choose a valid SQLite database file.");
                }
                space.entries.begin(scope.attempt());
                if (space.upload != null) discard(space.upload.file());
                space.upload = new Upload(upload, total, Files.createTempFile("query-studio-", ".db"), digest(), scope.attempt(), now.getAsLong());
            }
            current = space.upload;
            if (current == null || !current.id().equals(upload) || !java.util.Objects.equals(current.attempt(), scope.attempt()) || total != current.total() || Files.size(current.file()) != offset) {
                throw new Problem(Problem.Reason.INVALID_INPUT, "The SQLite upload was interrupted. Choose the file again.");
            }
            try (OutputStream out = new DigestOutputStream(Files.newOutputStream(current.file(), StandardOpenOption.APPEND), current.digest())) {
                out.write(part);
            }
            if (offset + part.length < total) return null;
            space.upload = null;
        }
        String id = key(scope, current.digest().digest(), "sqlite", expected);
        return register(scope, space, id, name, "sqlite", "jdbc:sqlite:" + current.file(), Map.of(), current.file(), null, expected);
    }

    private ConnectionInfo register(RequestScope scope, Workspace space, String id, String name, String dialect,
                                                         String url, Map<String, String> properties, Path file,
                                                         PostgresTarget postgres, String expected) {
        AgroalDataSource source = null;
        boolean published = false;
        try {
            if (expected != null && !expected.equals(id)) {
                throw new Problem(Problem.Reason.CONFLICT, "That database does not match the project connection. Check the original database and try again.");
            }
            DialectSupport support = DialectSupport.forId(dialect);
            source = factory.create(config.pool().maxSize(), config.pool().acquisitionTimeout(), url, support, properties);
            CatalogReader.read(source::getConnection, support);
            Entry entry = new Entry(name.strip(), dialect, url, config.personal().roles(), source, file, postgres);
            synchronized (space) {
                if (config.connections().containsKey(id)) throw new Problem(Problem.Reason.CONFLICT, "This connection ID is reserved.");
                space.entries.stage(scope.attempt(), id, entry);
                published = true;
            }
            return new ConnectionInfo(id, entry.name(), entry.dialect(), true, entry.postgres());
        } catch (SQLException e) {
            throw new Problem(Problem.Reason.INVALID_INPUT, file == null ? "Could not open PostgreSQL. Check the server, database and sign-in details."
                    : "Could not read the SQLite database. Choose an unencrypted, consistent database file.");
        } finally {
            if (!published) {
                if (source != null) source.close();
                discard(file);
            }
        }
    }

    // Reconnecting the same owner and target reconnects its saved queries after Forget or a restart.
    private String key(RequestScope scope, byte[] target, String dialect, String expected) {
        // Queries and project files from before Flyway V11 hold an ID built from the user name of that time.
        for (String name : former.of(scope.owner())) {
            String id = key(name, target, dialect);
            if (id.equals(expected) || expected == null && former.savedOn(scope.owner(), id)) return id;
        }
        return key(scope.owner(), target, dialect);
    }

    private static String key(String owner, byte[] target, String dialect) {
        MessageDigest digest = digest();
        digest.update((owner + "\0" + dialect + "\0").getBytes(StandardCharsets.UTF_8));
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
    public void close() {
        expiry.shutdownNow();
        for (Workspace space : workspaces.values()) {
            space.entries.close();
            if (space.upload != null) discard(space.upload.file());
        }
        workspaces.clear();
    }
}
