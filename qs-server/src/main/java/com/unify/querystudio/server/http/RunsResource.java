package com.unify.querystudio.server.http;

import com.unify.querystudio.server.application.preview.PreviewService;
import com.unify.querystudio.server.application.preview.PreviewService.RunRequest;
import com.unify.querystudio.server.application.design.DiagnosticJson;
import com.unify.querystudio.execution.RunResult;
import jakarta.inject.Inject;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.core.Response;
import java.util.List;

@Path("/api/connections/{id}/runs")
public class RunsResource {
    public record Column(String name, String type) {
    }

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
        return result.rows() != null ? Response.ok(response(request.runId(), result.rows())).build()
                : Response.status(result.status()).entity(new Failure(result.message(), result.diagnostics(), result.parameter())).build();
    }

    private static RunResponse response(String runId, RunResult result) {
        List<Column> columns = result.columns().stream()
                .map(c -> new Column(c.name(), c.type().getSqlTypeName().getName())).toList();
        List<List<Object>> rows = result.rows().stream()
                .map(row -> row.stream().map(JsonValues::of).toList()).toList();
        return new RunResponse(runId, columns, rows, result.truncated(), result.elapsed().toMillis());
    }

}
