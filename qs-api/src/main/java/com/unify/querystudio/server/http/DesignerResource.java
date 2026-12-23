package com.unify.querystudio.server.http;

import com.unify.querystudio.server.application.design.DesignService;
import com.unify.querystudio.server.application.design.SqlService;
import com.unify.querystudio.server.application.preview.PreviewService;
import com.unify.querystudio.server.http.Contract.*;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Response;

import static com.unify.querystudio.server.http.Contract.map;

/** Parse, compile, edit and preview a design that the request carries. */
@Path("/api/v1/connections/{id}")
public class DesignerResource {
    @Inject SqlService sql;
    @Inject DesignService designs;
    @Inject PreviewService previews;
    @Inject LibraryRequest library;
    @Inject Errors errors;

    @POST @Path("sql:parse")
    public Response parse(@PathParam("id") String id, WorkingText text) {
        var result = sql.parseWorking(id, map(text, t -> new SqlService.WorkingText(t.sql(), t.lastColumn())), library.scope());
        return Response.status(result.diagnostics().isEmpty() ? 200 : 422).entity(ParsedGrid.of(result)).build();
    }

    @POST @Path("design:compile")
    public Response compile(@PathParam("id") String id, @QueryParam("revision") Long revision, Design design) {
        var result = designs.compileWorking(id, revision, map(design, Design::toServer), library.scope());
        return DesignResource.compiled(result, CompiledGrid.of(result.answer()));
    }

    @POST @Path("choices")
    public Choices choices(@PathParam("id") String id, ChoiceRequest request) {
        return Choices.of(designs.choices(id, map(request, ChoiceRequest::toServer), library.scope()));
    }

    @POST @Path("edits")
    public GridResult edit(@PathParam("id") String id, GridRequest request) {
        return GridResult.of(designs.edit(id, map(request, GridRequest::toServer), library.scope()));
    }

    @GET @Path("example")
    public Example example(@PathParam("id") String id) {
        return new Example(sql.example(id, library.scope()));
    }

    @POST @Path("runs")
    public Response run(@PathParam("id") String id, Preview request) {
        var result = previews.preview(id, map(request, Preview::toServer), library.scope());
        return RunsResource.response(result, request.runId(), errors);
    }
}
