package com.unify.querystudio.server;

import com.unify.querystudio.dialects.Functions;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;

import java.util.List;

/**
 * The functions Expression Builder offers for a connection (checklist G27): the standard SQL functions its
 * database runs, in groups, each with a template whose arguments are placeholders.
 */
@Path("/api/connections/{id}/functions")
public class FunctionsResource {

    @Inject
    TargetDatabases databases;

    @GET
    public List<Functions.Group> functions(@PathParam("id") String id) {
        return databases.target(id).dialect().functions();
    }
}
