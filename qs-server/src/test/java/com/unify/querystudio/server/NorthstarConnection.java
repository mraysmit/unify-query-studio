package com.unify.querystudio.server;

import com.unify.querystudio.testkit.NorthstarDatabase;
import com.unify.querystudio.testkit.NorthstarPostgres;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * Configures connections to a fresh copy of the Northstar SQLite database: "northstar" for the user
 * group (viewers may use but not run it) and "finance" for the finance group only; "large", a
 * generated catalog of {@value LargeCatalog#TABLES} tables, for the "perf" group only; and
 * "northstar-pg", the same data on PostgreSQL, for the "pg" group only.
 */
public class NorthstarConnection implements QuarkusTestResourceLifecycleManager {

    @Override
    public Map<String, String> start() {
        try {
            // Each Quarkus restart (another test profile) has a new class loader, and DriverManager only
            // sees drivers registered from the caller's loader: initialise the driver here.
            Class.forName("org.sqlite.JDBC", true, NorthstarConnection.class.getClassLoader());
            Class.forName("org.postgresql.Driver", true, NorthstarConnection.class.getClassLoader());
            Path dir = Files.createTempDirectory("qs-server");
            Path db = NorthstarDatabase.create(dir.resolve("northstar.db"));
            Map<String, String> config = new HashMap<>(Map.of(
                    "qs.connections.northstar.name", "Northstar sample",
                    "qs.connections.northstar.dialect", "sqlite",
                    "qs.connections.northstar.jdbc-url", "jdbc:sqlite:" + db,
                    "qs.connections.northstar.use-roles", "user,viewer",
                    "qs.connections.northstar.run-roles", "user",
                    // The same file under another name, for the finance group only.
                    "qs.connections.finance.name", "Finance",
                    "qs.connections.finance.dialect", "sqlite",
                    "qs.connections.finance.jdbc-url", "jdbc:sqlite:" + db,
                    "qs.connections.finance.use-roles", "finance",
                    "qs.connections.finance.run-roles", "finance"));
            // The Northstar data on PostgreSQL, in schema public, for the "pg" group only (PostgresqlApiTest).
            config.putAll(Map.of(
                    "qs.connections.northstar-pg.name", "Northstar on PostgreSQL",
                    "qs.connections.northstar-pg.dialect", "postgresql",
                    "qs.connections.northstar-pg.jdbc-url", NorthstarPostgres.create(),
                    "qs.connections.northstar-pg.use-roles", "pg",
                    "qs.connections.northstar-pg.run-roles", "pg"));
            // A large generated catalog, for the "perf" group only (ResponsivenessTest).
            config.putAll(Map.of(
                    "qs.connections.large.name", "Large catalog",
                    "qs.connections.large.dialect", "sqlite",
                    "qs.connections.large.jdbc-url", "jdbc:sqlite:" + LargeCatalog.create(dir.resolve("large.db"), LargeCatalog.TABLES),
                    "qs.connections.large.use-roles", "perf",
                    "qs.connections.large.run-roles", "perf"));
            return config;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void stop() {
    }
}
