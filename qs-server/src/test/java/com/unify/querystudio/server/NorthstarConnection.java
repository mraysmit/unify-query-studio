package com.unify.querystudio.server;

import com.unify.querystudio.testkit.NorthstarDatabase;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * Configures connections to a fresh copy of the Northstar SQLite database: "northstar" for the user
 * group (viewers may use but not run it) and "finance" for the finance group only; and "large", a
 * generated catalog of {@value LargeCatalog#TABLES} tables, for the "perf" group only.
 */
public class NorthstarConnection implements QuarkusTestResourceLifecycleManager {

    @Override
    public Map<String, String> start() {
        try {
            // Each Quarkus restart (another test profile) has a new class loader, and DriverManager only
            // sees drivers registered from the caller's loader: initialise the driver here.
            Class.forName("org.sqlite.JDBC", true, NorthstarConnection.class.getClassLoader());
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
