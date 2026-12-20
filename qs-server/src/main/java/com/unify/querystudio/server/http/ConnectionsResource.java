package com.unify.querystudio.server.http;

import com.unify.querystudio.server.application.connections.Personal.ConnectionInfo;
import com.unify.querystudio.server.application.connections.Targets;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;

import java.util.List;

@Path("/api/connections")
public class ConnectionsResource {

    @Inject
    Targets databases;

    /** The connections the signed-in user may use. */
    @GET
    public List<ConnectionInfo> list() {
        return databases.usable().stream()
                .map(databases::describe)
                .toList();
    }
}
