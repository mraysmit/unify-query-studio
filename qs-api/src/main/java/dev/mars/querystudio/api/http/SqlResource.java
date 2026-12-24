package dev.mars.querystudio.api.http;

import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Response;
import dev.mars.querystudio.server.application.design.SqlService;

@Path("/api/connections/{id}")
public class SqlResource {
    @Inject SqlService service;
    @Inject LibraryRequest library;

    @POST @Path("sql:parse")
    public Response parse(@PathParam("id") String id, SqlService.SqlText body) {
        var parsed = service.parse(id, body, library.scope());
        return Response.status(parsed.diagnostics().isEmpty() ? 200 : 422).entity(parsed).build();
    }
}
