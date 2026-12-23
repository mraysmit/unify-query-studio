package com.unify.querystudio.server.http;

import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Response;
import com.unify.querystudio.server.application.design.CatalogService;

@Path("/api/connections/{id}/catalog")
public class CatalogResource {
    @Inject CatalogService service;
    @Inject LibraryRequest library;
    @GET
    public CatalogService.Catalog catalog(@PathParam("id") String id) {
        return service.catalog(id, library.scope());
    }
}
