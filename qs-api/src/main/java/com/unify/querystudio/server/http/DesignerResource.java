package com.unify.querystudio.server.http;

import com.unify.querystudio.server.application.design.DesignEdits;
import com.unify.querystudio.server.application.design.GridChoices;
import com.unify.querystudio.server.application.design.SqlService;
import com.unify.querystudio.server.application.preview.PreviewService;
import com.unify.querystudio.server.application.design.DesignService;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Response;

@Path("/api/v1/connections/{id}")
public class DesignerResource {
    @Inject SqlService sql;
    @Inject DesignService designs;
    @Inject PreviewService previews;
    @Inject LibraryRequest library;

    @POST @Path("sql:parse")
    public Response parse(@PathParam("id") String id, SqlService.WorkingText text) {
        var result = sql.parseWorking(id, text, library.scope());
        return Response.status(result.diagnostics().isEmpty() ? 200 : 422).entity(result).build();
    }

    @POST @Path("design:compile")
    public Response compile(@PathParam("id") String id, @QueryParam("revision") Long revision,
                            com.unify.querystudio.server.application.design.DesignJson design) {
        var result = designs.compileWorking(id, revision, design, library.scope());
        return DesignResource.compiled(result);
    }

    @POST @Path("choices")
    public GridChoices choices(@PathParam("id") String id, GridChoices.Request request) {
        return designs.choices(id, request, library.scope());
    }

    @POST @Path("edits")
    public DesignEdits.Result edit(@PathParam("id") String id, DesignEdits.Request request) {
        return designs.edit(id, request, library.scope());
    }

    @GET @Path("example")
    public SqlService.SqlText example(@PathParam("id") String id) {
        return new SqlService.SqlText(sql.example(id, library.scope()));
    }

    @POST @Path("runs")
    public Response run(@PathParam("id") String id, PreviewService.Preview request) {
        var result = previews.preview(id, request, library.scope());
        return RunsResource.response(request.runId(), result);
    }
}
