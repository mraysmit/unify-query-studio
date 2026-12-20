package com.unify.querystudio.server;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;

import java.util.List;

@Path("/api/connections")
public class ConnectionsResource {

    /** Only for the owner's manually added PostgreSQL connections. */
    public record PostgresTarget(String host, int port, String database, String username) {}

    /** What a client may know about a connection: never its JDBC URL or credentials. */
    public record ConnectionInfo(String id, String name, String dialect, boolean personal, PostgresTarget postgres) {
        static ConnectionInfo of(String id, QueryStudioConfig.Connection connection) {
            return new ConnectionInfo(id, connection.name(), connection.dialect(), connection instanceof PersonalConnections.Entry,
                    connection instanceof PersonalConnections.Entry entry ? entry.postgres() : null);
        }
    }
    @Inject
    TargetDatabases databases;

    /** The connections the signed-in user may use. */
    @GET
    public List<ConnectionInfo> list() {
        return databases.usable().stream()
                .map(id -> ConnectionInfo.of(id, databases.target(id).config()))
                .toList();
    }
}
