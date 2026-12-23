package com.unify.querystudio.server.http;

import com.unify.querystudio.server.application.connections.Personal;
import com.unify.querystudio.server.application.connections.Personal.Postgres;
import com.unify.querystudio.server.application.connections.Personal.ConnectionInfo;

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
    @Inject Personal personal;
    @Inject LibraryRequest library;

    public record Capabilities(boolean enabled, String historyScope) {}

    @GET
    public Capabilities capabilities() {
        return new Capabilities(personal.enabled(library.scope()), personal.historyScope(library.scope()));
    }

    @POST
    @Path("/postgresql")
    @Consumes(MediaType.APPLICATION_JSON)
    public ConnectionInfo postgres(@HeaderParam("X-Query-Studio-Reconnect") String expected, Postgres request) {
        return personal.postgres(library.scope(), request, expected);
    }

    @POST
    @Path("/sqlite")
    @Consumes(MediaType.APPLICATION_OCTET_STREAM)
    public Response sqlite(@HeaderParam("X-Query-Studio-Reconnect") String expected,
                           @QueryParam("name") String name, @QueryParam("upload") UUID upload,
                           @QueryParam("offset") long offset, @QueryParam("total") long total, byte[] body) throws IOException {
        var result = personal.sqlite(library.scope(), name, upload, offset, total, body, expected);
        return result == null ? Response.accepted().build() : Response.ok(result).build();
    }

    public record Outcome(String status) {}

    @POST
    @Path("/attempts/{id}/commit")
    public Outcome commit(@PathParam("id") UUID id) {
        return new Outcome(personal.commit(library.scope(), id));
    }

    @GET
    @Path("/attempts/{id}")
    public Outcome status(@PathParam("id") UUID id) {
        return new Outcome(personal.outcome(library.scope(), id));
    }

    @DELETE
    @Path("/attempts/{id}")
    public Outcome cancel(@PathParam("id") UUID id) {
        return new Outcome(personal.cancel(library.scope(), id));
    }

    @DELETE
    @Path("/{id}")
    public void forget(@PathParam("id") String id) {
        personal.forget(library.scope(), id);
    }
}
