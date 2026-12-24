package dev.mars.querystudio.api.http;

import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Response;
import dev.mars.querystudio.server.application.design.FunctionsService;

@Path("/api/connections/{id}/functions")
public class FunctionsResource {
    @Inject FunctionsService service;
    @Inject LibraryRequest library;
    @GET
    public java.util.List<FunctionsService.Group> functions(@PathParam("id") String id) {
        return service.functions(id, library.scope());
    }
}
