package com.unify.querystudio.server.browser;

import com.unify.querystudio.testkit.NorthstarPostgres;
import io.quarkus.test.junit.QuarkusTestProfile;

import java.util.Map;

/**
 * Runs a test class with the "Northstar sample" connection on PostgreSQL instead of SQLite: the same
 * data, in schema {@code public}, in a database of its own. The UI checklist runs once per database
 * (phase 5's gate).
 */
public class OnPostgresql implements QuarkusTestProfile {

    @Override
    public Map<String, String> getConfigOverrides() {
        return Map.of(
                "qs.connections.northstar.dialect", "postgresql",
                "qs.connections.northstar.jdbc-url", NorthstarPostgres.create());
    }
}
