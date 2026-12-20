package com.unify.querystudio.server.http;

import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Response;
import com.unify.querystudio.server.application.design.FunctionsService;

@Path("/api/connections/{id}/functions")
public class FunctionsResource {
    @Inject FunctionsService service;
    @GET
    public java.util.List<com.unify.querystudio.dialects.Functions.Group> functions(@PathParam("id") String id) {
        return service.functions(id);
    }
}
