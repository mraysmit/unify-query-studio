package com.unify.querystudio.server.http;

import com.unify.querystudio.server.application.Problem;
import com.unify.querystudio.server.application.library.QueryData.QueryView;
import com.unify.querystudio.server.application.queries.SavedQueries;
import com.unify.querystudio.server.application.workspace.Editors;
import com.unify.querystudio.server.application.workspace.GridEditor;
import com.unify.querystudio.server.application.design.DesignJson;
import com.unify.querystudio.server.application.design.DesignEdits;
import com.unify.querystudio.server.application.workspace.Editors.*;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

import java.util.UUID;
import java.util.Map;

@Path("/api/v1/workspaces")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class WorkspaceResource {
    public record Start(String connectionId) {}
    public record DraftInput(UUID id, Long revision, GridEditor.Grid grid, String pendingSql) {}
    public record GridInput(UUID id, Long revision, DesignJson seed, DesignEdits.Edit edit,
                            Map<String, Object> layout, String description) {}
    public record Input(UUID id, Long revision, Action action, Draft draft, String name, UUID decision, UUID queryId) {}
    public record Failure(String code, String message, UUID requestId, QueryView current) {}

    @Inject Editors editors;
    @Inject GridEditor grids;
    @Inject LibraryRequest actor;

    @POST
    public Response start(Start input) {
        return response(201, editors.start(actor.scope(), input == null ? null : input.connectionId()));
    }

    @GET
    @Path("{id}")
    public Response get(@PathParam("id") UUID id) {
        return response(200, editors.get(actor.scope(), id));
    }

    @POST
    @Path("{id}/drafts")
    public Response checkpoint(@PathParam("id") UUID id, DraftInput input) {
        if (input == null || input.revision() == null)
            return failure(400, "INVALID_INPUT", "Supply a revision.", null);
        return response(200, grids.checkpoint(actor.scope(), id,
                new GridEditor.Checkpoint(input.id(), input.revision(), input.grid(), input.pendingSql())));
    }

    @POST
    @Path("{id}/edits")
    public Response edit(@PathParam("id") UUID id, GridInput input) {
        if (input == null || input.revision() == null)
            return failure(400, "INVALID_INPUT", "Supply a revision.", null);
        return response(200, grids.edit(actor.scope(), id, new GridEditor.GridCommand(
                input.id(), input.revision(), input.seed(), input.edit(), input.layout(), input.description())));
    }

    @POST
    @Path("{id}/commands")
    public Response apply(@PathParam("id") UUID id, Input input) {
        if (input == null || input.revision() == null)
            return failure(400, "INVALID_INPUT", "Supply a revision.", null);
        var command = new Command(input.id(), input.revision(), input.action(), input.draft(), input.name(),
                input.decision(), input.queryId());
        return response(200, editors.apply(actor.scope(), id, command));
    }

    @ServerExceptionMapper
    public Response refused(Problem problem) {
        return failure(TargetProblemMapper.status(problem.reason), problem.reason.name(), problem.getMessage(), null);
    }

    @ServerExceptionMapper
    public Response missing(SavedQueries.Missing missing) {
        return failure(404, "NOT_FOUND", "Query unavailable.", null);
    }

    @ServerExceptionMapper
    public Response conflict(VersionConflict conflict) {
        return failure(409, "VERSION_CONFLICT", "A newer version is available.", conflict.current);
    }

    @ServerExceptionMapper
    public Response invalid(SavedQueries.InvalidSql invalid) {
        return failure(422, "INVALID_SQL", invalid.getMessage(), null);
    }

    private Response failure(int status, String code, String message, QueryView current) {
        return response(status, new Failure(code, message, UUID.randomUUID(), current));
    }

    private Response response(int status, Object body) {
        UUID request = body instanceof Failure error ? error.requestId() : UUID.randomUUID();
        return Response.status(status).entity(body).header("X-Request-ID", request)
                .header("Cache-Control", "no-store").build();
    }
}
