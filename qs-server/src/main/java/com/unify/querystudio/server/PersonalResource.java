package com.unify.querystudio.server;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.io.IOException;
import java.util.UUID;

@Path("/api/personal")
@Produces(MediaType.APPLICATION_JSON)
public class PersonalResource {
    @Inject PersonalConnections personal;

    public record Postgres(String name, String host, int port, String database, String username, String password) {
        @Override
        public String toString() {
            return "PostgreSQL connection request";
        }
    }

    public record Capabilities(boolean enabled, String historyScope) {}

    @GET
    public Capabilities capabilities() {
        return new Capabilities(personal.enabled(), personal.historyScope());
    }

    @POST
    @Path("/postgresql")
    @Consumes(MediaType.APPLICATION_JSON)
    public ConnectionsResource.ConnectionInfo postgres(@HeaderParam("X-Query-Studio-Reconnect") String expected, Postgres request) {
        return personal.postgres(request, expected);
    }

    @POST
    @Path("/sqlite")
    @Consumes(MediaType.APPLICATION_OCTET_STREAM)
    public Response sqlite(@HeaderParam("X-Query-Studio-Reconnect") String expected,
                           @QueryParam("name") String name, @QueryParam("upload") UUID upload,
                           @QueryParam("offset") long offset, @QueryParam("total") long total, byte[] body) throws IOException {
        var result = personal.sqlite(name, upload, offset, total, body, expected);
        return result == null ? Response.accepted().build() : Response.ok(result).build();
    }

    public record Outcome(String status) {}

    @POST
    @Path("/attempts/{id}/commit")
    public Outcome commit(@PathParam("id") UUID id) {
        return new Outcome(personal.commit(id));
    }

    @GET
    @Path("/attempts/{id}")
    public Outcome status(@PathParam("id") UUID id) {
        return new Outcome(personal.outcome(id));
    }

    @DELETE
    @Path("/attempts/{id}")
    public Outcome cancel(@PathParam("id") UUID id) {
        return new Outcome(personal.cancel(id));
    }

    @DELETE
    @Path("/{id}")
    public void forget(@PathParam("id") String id) {
        personal.forget(id);
    }
}
