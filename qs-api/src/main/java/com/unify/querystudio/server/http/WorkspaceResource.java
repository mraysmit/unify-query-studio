package com.unify.querystudio.server.http;

import com.unify.querystudio.server.application.Problem;
import com.unify.querystudio.server.application.workspace.Editors;
import com.unify.querystudio.server.application.workspace.Editors.Address;
import com.unify.querystudio.server.application.workspace.EditorRuns;
import com.unify.querystudio.server.application.workspace.GridEditor;
import com.unify.querystudio.server.application.workspace.Workspaces;
import com.unify.querystudio.server.http.Contract.*;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.util.List;
import java.util.UUID;

import static com.unify.querystudio.server.http.Contract.map;

/** A workspace and the queries open in it. Each query is an editor with a revision of its own. */
@Path("/api/v1/workspaces")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class WorkspaceResource {
    @Inject Workspaces workspaces;
    @Inject Editors editors;
    @Inject GridEditor grids;
    @Inject EditorRuns runs;
    @Inject Errors errors;
    @Inject LibraryRequest actor;

    @POST
    public Response start(StartWorkspace input) {
        return Response.status(201).entity(Workspace.of(workspaces.start(actor.scope(), required(input).connectionId()))).build();
    }

    @GET
    public List<Workspace> list() {
        return workspaces.list(actor.scope()).stream().map(Workspace::of).toList();
    }

    @GET
    @Path("{id}")
    public Workspace get(@PathParam("id") UUID id) {
        return Workspace.of(workspaces.get(actor.scope(), id));
    }

    @POST
    @Path("{id}/editors")
    public Opened open(@PathParam("id") UUID id, OpenEditor input) {
        var command = new Workspaces.Open(required(input).id(), revision(input.revision()), input.queryId(), input.sql());
        return Opened.of(workspaces.open(actor.scope(), id, command));
    }

    @POST
    @Path("{id}/commands")
    public Closed command(@PathParam("id") UUID id, WorkspaceCommand input) {
        if (required(input).action() == null) throw invalid("Supply an action.");
        return switch (input.action()) {
            case CLOSE -> Closed.of(workspaces.close(actor.scope(), id,
                    new Workspaces.Close(input.id(), revision(input.revision()), Contract.closing(input.editors()))));
        };
    }

    @GET
    @Path("{id}/editors/{editorId}")
    public Editor editor(@PathParam("id") UUID id, @PathParam("editorId") UUID editor) {
        return Editor.of(editors.get(actor.scope(), new Address(id, editor)));
    }

    @POST
    @Path("{id}/editors/{editorId}/drafts")
    public Editor checkpoint(@PathParam("id") UUID id, @PathParam("editorId") UUID editor, Checkpoint input) {
        var command = new GridEditor.Checkpoint(required(input).id(), revision(input.revision()),
                map(input.grid(), WorkingGrid::toServer), input.pendingSql());
        return Editor.of(grids.checkpoint(actor.scope(), new Address(id, editor), command));
    }

    @POST
    @Path("{id}/editors/{editorId}/edits")
    public Editor edit(@PathParam("id") UUID id, @PathParam("editorId") UUID editor, GridEdit input) {
        var command = new GridEditor.GridCommand(required(input).id(), revision(input.revision()),
                map(input.seed(), Design::toServer), map(input.edit(), Edit::toServer), input.layout(), input.description());
        return Editor.of(grids.edit(actor.scope(), new Address(id, editor), command));
    }

    @POST
    @Path("{id}/editors/{editorId}/commands")
    public Editor apply(@PathParam("id") UUID id, @PathParam("editorId") UUID editor, EditorCommand input) {
        var command = new Editors.Command(required(input).id(), revision(input.revision()), input.action(),
                map(input.draft(), Draft::toServer), input.name(), input.decision(), input.queryId(), input.layout());
        return Editor.of(editors.apply(actor.scope(), new Address(id, editor), command));
    }

    @POST
    @Path("{id}/editors/{editorId}/runs")
    public Response run(@PathParam("id") UUID id, @PathParam("editorId") UUID editor, EditorRun input) {
        var run = new EditorRuns.Run(required(input).runId(), revision(input.revision()), input.parameterValues());
        return RunsResource.response(runs.run(actor.scope(), new Address(id, editor), run), input.runId(), errors);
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
}
