package com.unify.querystudio.server.http;

import com.unify.querystudio.server.application.preview.PreviewService;
import com.unify.querystudio.server.application.preview.PreviewService.RunRequest;
import jakarta.inject.Inject;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.core.Response;

@Path("/api/connections/{id}/runs")
public class RunsResource {
    @Inject PreviewService preview;
    @Inject LibraryRequest library;
    @Inject Errors errors;

    @POST
    public Response run(@PathParam("id") String id, RunRequest request) {
        return response(preview.run(id, request, library.scope()), request.runId(), errors);
    }

    static Response response(PreviewService.Result result, String runId, Errors errors) {
        return result.outcome() == PreviewService.Outcome.COMPLETED
                ? Response.ok(Contract.PreviewRows.of(runId, result.rows())).build() : errors.of(result);
    }
}
