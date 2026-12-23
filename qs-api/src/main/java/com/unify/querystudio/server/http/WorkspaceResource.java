package com.unify.querystudio.server.http;

import com.unify.querystudio.server.application.Problem;
import com.unify.querystudio.server.application.library.QueryData.QueryView;
import com.unify.querystudio.server.application.queries.SavedQueries;
import com.unify.querystudio.server.application.workspace.Editors;
import com.unify.querystudio.server.application.workspace.Editors.Address;
import com.unify.querystudio.server.application.workspace.Editors.VersionConflict;
import com.unify.querystudio.server.application.workspace.GridEditor;
import com.unify.querystudio.server.application.workspace.Workspaces;
import com.unify.querystudio.server.http.Contract.*;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

import java.util.UUID;

import static com.unify.querystudio.server.http.Contract.map;

/** A workspace and the queries open in it. Each query is an editor with a revision of its own. */
@Path("/api/v1/workspaces")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class WorkspaceResource {
    public record Failure(String code, String message, UUID requestId, QueryView current) {}

    @Inject Workspaces workspaces;
    @Inject Editors editors;
    @Inject GridEditor grids;
    @Inject LibraryRequest actor;

    @POST
    public Response start(StartWorkspace input) {
        return response(201, Workspace.of(workspaces.start(actor.scope(), input == null ? null : input.connectionId())));
    }

    @GET
    public Response list() {
        return response(200, workspaces.list(actor.scope()).stream().map(Workspace::of).toList());
    }

    @GET
    @Path("{id}")
    public Response get(@PathParam("id") UUID id) {
        return response(200, Workspace.of(workspaces.get(actor.scope(), id)));
    }

    @POST
    @Path("{id}/editors")
    public Response open(@PathParam("id") UUID id, OpenEditor input) {
        var command = new Workspaces.Open(required(input).id(), revision(input.revision()), input.queryId(), input.sql());
        return response(200, Opened.of(workspaces.open(actor.scope(), id, command)));
    }

    @POST
    @Path("{id}/commands")
    public Response command(@PathParam("id") UUID id, WorkspaceCommand input) {
        if (required(input).action() == null) throw invalid("Supply an action.");
        return switch (input.action()) {
            case CLOSE -> response(200, Closed.of(workspaces.close(actor.scope(), id,
                    new Workspaces.Close(input.id(), revision(input.revision()), Contract.closing(input.editors())))));
        };
    }

    @GET
    @Path("{id}/editors/{editorId}")
    public Response editor(@PathParam("id") UUID id, @PathParam("editorId") UUID editor) {
        return response(200, Editor.of(editors.get(actor.scope(), new Address(id, editor))));
    }

    @POST
    @Path("{id}/editors/{editorId}/drafts")
    public Response checkpoint(@PathParam("id") UUID id, @PathParam("editorId") UUID editor, Checkpoint input) {
        var command = new GridEditor.Checkpoint(required(input).id(), revision(input.revision()),
                map(input.grid(), WorkingGrid::toServer), input.pendingSql());
        return response(200, Editor.of(grids.checkpoint(actor.scope(), new Address(id, editor), command)));
    }

    @POST
    @Path("{id}/editors/{editorId}/edits")
    public Response edit(@PathParam("id") UUID id, @PathParam("editorId") UUID editor, GridEdit input) {
        var command = new GridEditor.GridCommand(required(input).id(), revision(input.revision()),
                map(input.seed(), Design::toServer), map(input.edit(), Edit::toServer), input.layout(), input.description());
        return response(200, Editor.of(grids.edit(actor.scope(), new Address(id, editor), command)));
    }

    @POST
    @Path("{id}/editors/{editorId}/commands")
    public Response apply(@PathParam("id") UUID id, @PathParam("editorId") UUID editor, EditorCommand input) {
        var command = new Editors.Command(required(input).id(), revision(input.revision()), input.action(),
                map(input.draft(), Draft::toServer), input.name(), input.decision(), input.queryId());
        return response(200, Editor.of(editors.apply(actor.scope(), new Address(id, editor), command)));
    }

    private static <T> T required(T input) {
        if (input == null) throw invalid("Supply a request body.");
        return input;
    }

    private static long revision(Long revision) {
        if (revision == null) throw invalid("Supply a revision.");
        return revision;
    }

    private static Problem invalid(String message) { return new Problem(Problem.Reason.INVALID_INPUT, message); }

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
