package com.unify.querystudio.server.http;

import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Response;
import com.unify.querystudio.server.application.design.DesignService;

@Path("/api/connections/{id}")
public class DesignResource {
    @Inject DesignService service;
    @Inject LibraryRequest library;

    @POST @Path("design:compile")
    public Response compile(@PathParam("id") String id, @QueryParam("revision") Long revision,
                            com.unify.querystudio.server.application.design.DesignJson design) {
        var result = service.compile(id, revision, design, library.scope());
        return Response.status(result.valid() ? 200 : 422).entity(result.answer())
                .header("Server-Timing", result.timing()).build();
    }

    @POST @Path("design:add-source")
    public Response addSource(@PathParam("id") String id, DesignService.AddSource request) {
        return response(service.addSource(id, request, library.scope()));
    }

    @POST @Path("design:rename-source")
    public Response renameSource(@PathParam("id") String id, DesignService.RenameSource request) {
        return response(service.renameSource(id, request));
    }

    private static Response response(DesignService.Result result) {
        return Response.status(result.valid() ? 200 : 422).entity(result.answer()).build();
    }
}
