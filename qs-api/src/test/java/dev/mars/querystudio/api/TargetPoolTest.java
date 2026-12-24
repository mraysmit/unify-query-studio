package dev.mars.querystudio.api;

import dev.mars.querystudio.server.infrastructure.TargetDatabases;
import dev.mars.querystudio.server.infrastructure.QueryStudioConfig;

import dev.mars.querystudio.engine.dialects.DialectSupport;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Connections to a target database come from a pool per configured connection, so a request does
 * not pay for opening one (about 10 ms each on PostgreSQL, and a compile makes three catalog reads),
 * and a pooled connection is as read-only as a new one.
 */
@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class TargetPoolTest {

    @Inject
    TargetDatabases databases;

    @Inject
    QueryStudioConfig config;

    TargetDatabases.Target target(String id) {
        QueryStudioConfig.Connection c = config.connections().get(id);
        return new TargetDatabases.Target(id, c, DialectSupport.forId(c.dialect()));
    }

    int backend() throws SQLException {
        try (Connection c = databases.open(target("northstar-pg"));
             ResultSet rs = c.createStatement().executeQuery("SELECT pg_backend_pid()")) {
            rs.next();
            return rs.getInt(1);
        }
    }

    @Test
    void aClosedConnectionIsReused_theDatabaseSessionIsTheSame() throws SQLException {
        assertThat(backend()).isEqualTo(backend());
    }

    @Test
    void aReusedPostgresqlConnectionIsStillReadOnly() throws SQLException {
        backend();
        try (Connection c = databases.open(target("northstar-pg"))) {
            assertThatThrownBy(() -> c.createStatement().execute("DELETE FROM \"OrderItems\""))
                    .hasMessageContaining("read-only");
        }
    }

    @Test
    void aReusedSqliteConnectionIsStillReadOnly() throws SQLException {
        for (int i = 0; i < 2; i++) {
            try (Connection c = databases.open(target("northstar"))) {
                assertThatThrownBy(() -> c.createStatement().execute("DELETE FROM \"OrderItems\""))
                        .isInstanceOf(SQLException.class);
            }
        }
    }
}
