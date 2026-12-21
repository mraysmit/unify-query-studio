package com.unify.querystudio.server.http;

import com.unify.querystudio.server.application.preview.PreviewService;
import com.unify.querystudio.server.application.preview.PreviewService.RunRequest;
import com.unify.querystudio.server.application.design.DiagnosticJson;
import com.unify.querystudio.server.application.preview.PreviewService.Column;
import jakarta.inject.Inject;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.core.Response;
import java.util.List;

@Path("/api/connections/{id}/runs")
public class RunsResource {
    public record RunResponse(String runId, List<Column> columns, List<List<Object>> rows, boolean truncated,
                              long durationMs) {
    }

    public record Failure(String message, List<DiagnosticJson> diagnostics, String parameter) {
        public Failure(String message, List<DiagnosticJson> diagnostics) { this(message, diagnostics, null); }
    }

    @Inject PreviewService preview;
    @Inject LibraryRequest library;

    @POST
    public Response run(@PathParam("id") String id, RunRequest request) {
        var result = preview.run(id, request, library.scope());
        return response(request.runId(), result);
    }

    static Response response(String runId, PreviewService.Result result) {
        return switch (result.outcome()) {
            case COMPLETED -> Response.ok(response(runId, result.rows())).build();
            case INVALID -> failure(422, result);
            case ALREADY_RUNNING, CANCELLED -> failure(409, result);
            case TIMED_OUT -> failure(504, result);
            case FAILED -> failure(502, result);
        };
    }

    private static Response failure(int status, PreviewService.Result result) {
        return Response.status(status).entity(new Failure(result.message(), result.diagnostics(), result.parameter())).build();
    }

    private static RunResponse response(String runId, PreviewService.Rows result) {
        List<List<Object>> rows = result.values().stream()
                .map(row -> row.stream().map(JsonValues::of).toList()).toList();
        return new RunResponse(runId, result.columns(), rows, result.truncated(), result.durationMs());
    }

}
