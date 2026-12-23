package com.unify.querystudio.server.http;

import com.unify.querystudio.server.application.Problem;
import com.unify.querystudio.server.application.preview.Runs;

import jakarta.inject.Inject;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.core.Response;

/** Cancels a running statement; only the user who started the run may, and others get 404. */
@Path("/api/runs/{runId}")
public class RunCancelResource {

    @Inject
    Runs runs;

    @Inject
    LibraryRequest library;

    @DELETE
    public Response cancel(@PathParam("runId") String runId) {
        if (!runs.cancel(runId, library.scope())) {
            throw new Problem(Problem.Reason.NOT_FOUND, "The run has finished or is unavailable.");
        }
        return Response.noContent().build();
    }
}
