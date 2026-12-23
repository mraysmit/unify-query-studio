package com.unify.querystudio.server.http;

import com.unify.querystudio.server.application.library.QueryData.*;
import com.unify.querystudio.server.application.queries.SavedQueries;
import com.unify.querystudio.server.application.workspace.Editors.VersionConflict;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Response;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Path("/api/queries")
public class SavedQueriesResource {
    public record SavedResponse(String id, int version) {}

    @Inject LibraryRequest libraryRequest;
    @Inject SavedQueries queries;

    @GET
    @Path("revision")
    public Map<String, Long> revision() {
        return Map.of("revision", queries.revision(libraryRequest.scope()));
    }

    @GET
    @Path("writes/{id}")
    public Receipt outcome(@PathParam("id") String id) {
        return queries.outcome(libraryRequest.scope(), uuid(id));
    }

    @POST
    public Response create(SaveRequest request) {
        var id = queries.create(libraryRequest.scope(), libraryRequest.writeId(), request);
        return Response.status(201).entity(new SavedResponse(id.toString(), 1)).build();
    }

    @GET
    public List<Summary> list() {
        return queries.list(libraryRequest.scope());
    }

    @GET
    @Path("{id}")
    public QueryView get(@PathParam("id") String id) {
        return queries.get(libraryRequest.scope(), uuid(id));
    }

    @PUT
    @Path("{id}")
    public Response update(@PathParam("id") String id, SaveRequest request) {
        UUID uuid = uuid(id);
        return switch (queries.update(libraryRequest.scope(), uuid, libraryRequest.writeId(), request)) {
            case Saved s -> Response.ok(new SavedResponse(id, s.version())).build();
            case Stale s -> throw new VersionConflict(s.current());
            case NotFound n -> throw new SavedQueries.Missing();
        };
    }

    @DELETE
    @Path("{id}")
    public Response delete(@PathParam("id") String id) {
        queries.delete(libraryRequest.scope(), uuid(id));
        return Response.noContent().build();
    }

    @GET
    @Path("{id}/versions")
    public List<QueryView> versions(@PathParam("id") String id) {
        return queries.versions(libraryRequest.scope(), uuid(id));
    }

    @POST
    @Path("restore")
    public void restore(QueryView view) {
        queries.restore(libraryRequest.scope(), view);
    }

    @DELETE
    @Path("project")
    public void closeProject() {
        queries.closeProject(libraryRequest.scope());
    }

    /** A malformed ID is simply not found. */
    private static UUID uuid(String id) {
        try {
            return UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            throw new SavedQueries.Missing();
        }
    }

}
