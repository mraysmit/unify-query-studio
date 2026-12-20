package com.unify.querystudio.server.http;

import com.unify.querystudio.server.application.connections.Targets;
import com.unify.querystudio.server.application.design.Catalogs;
import com.unify.querystudio.server.application.design.DiagnosticJson;

import com.unify.querystudio.server.application.library.QueryLibrary;
import com.unify.querystudio.server.application.library.QueryLibrary.QueryView;
import com.unify.querystudio.server.http.LibraryRequest;
import com.unify.querystudio.compiler.CompilationException;
import com.unify.querystudio.compiler.CompiledQuery;
import com.unify.querystudio.compiler.Drift;
import com.unify.querystudio.compiler.QueryCompiler;
import com.unify.querystudio.server.application.library.QueryLibrary.Summary;
import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Saved queries (technical design, saved queries): canonical SQL plus layout, a new version on
 * every save, refused when saved over a newer version. Private to the owner until sharing exists.
 */
@Path("/api/queries")
public class SavedQueriesResource {

    /**
     * A save: the version it was edited from ({@code baseVersion}) is required when updating.
     * {@code description} is the Description query property.
     */
    public record SaveRequest(String name, String connectionId, String sql, Map<String, Object> layout,
                              Integer baseVersion, String description) {
    }

    public record Saved(String id, int version) {
    }

    public record Conflict(String message, QueryView current) {
    }

    @Inject
    LibraryRequest libraryRequest;

    @Inject
    QueryLibrary store;

    @Inject
    Targets databases;

    @Inject
    Catalogs catalogs;

    @GET
    @Path("revision")
    public Map<String, Long> revision() {
        return Map.of("revision", store.revision(libraryRequest.scope()));
    }

    @GET
    @Path("writes/{id}")
    public QueryLibrary.Receipt outcome(@PathParam("id") String id) {
        return store.outcome(libraryRequest.scope(), uuid(id)).orElseThrow(NotFoundException::new);
    }

    @POST
    public Response create(SaveRequest request) {
        require(request);
        CompiledQuery compiled = compile(request.connectionId(), request.sql());
        UUID id = store.create(libraryRequest.scope(), libraryRequest.write("create", request), request.name(), request.description(), request.connectionId(), request.sql(),
                request.layout(), compiled.references());
        return Response.status(201).entity(new Saved(id.toString(), 1)).build();
    }

    @GET
    public List<Summary> list() {
        return store.list(libraryRequest.scope());
    }

    @GET
    @Path("{id}")
    public QueryView get(@PathParam("id") String id) {
        UUID uuid = uuid(id);
        QueryView view = store.latest(uuid, libraryRequest.scope()).orElseThrow(NotFoundException::new);
        Targets.Target target = databases.target(view.connectionId());
        return view.withDrift(Drift.check(view.references(), catalogs.withSavedQueries(target, libraryRequest.scope())));
    }

    @PUT
    @Path("{id}")
    public Response update(@PathParam("id") String id, SaveRequest request) {
        UUID uuid = uuid(id);
        String connectionId = store.connectionOf(uuid, libraryRequest.scope()).orElseThrow(NotFoundException::new);
        require(request);
        if (request.baseVersion() == null) {
            throw new BadRequestException("baseVersion is required: the version this edit started from.");
        }
        CompiledQuery compiled = compile(connectionId, request.sql());
        return switch (store.update(uuid, libraryRequest.scope(), libraryRequest.write("update/" + uuid, request), request.baseVersion(), request.name(), request.description(),
                request.sql(), request.layout(), compiled.references())) {
            case QueryLibrary.Saved s -> Response.ok(new Saved(id, s.version())).build();
            case QueryLibrary.Stale s -> Response.status(409).entity(
                    new Conflict("Someone saved a newer version since you opened this query.", s.current())).build();
            case QueryLibrary.NotFound n -> throw new NotFoundException();
        };
    }

    /** Deletes a query with every version, as Access deletes a query from its Navigation Pane; only its owner may. */
    @DELETE
    @Path("{id}")
    public Response delete(@PathParam("id") String id) {
        if (!store.delete(uuid(id), libraryRequest.scope())) {
            throw new NotFoundException();
        }
        return Response.noContent().build();
    }

    @GET
    @Path("{id}/versions")
    public List<QueryView> versions(@PathParam("id") String id) {
        List<QueryView> versions = store.versions(uuid(id), libraryRequest.scope());
        if (versions.isEmpty()) {
            throw new NotFoundException();
        }
        return versions;
    }

    @POST
    @Path("restore")
    public void restore(QueryView view) {
        if (libraryRequest.scope().workspace().isEmpty() || view == null || view.id() == null || view.version() < 1
                || view.savedAt() == null || view.name() == null || view.name().isBlank() || view.name().length() > 255
                || view.connectionId() == null || view.sql() == null || view.sql().isBlank() || view.references() == null
                || view.references().stream().anyMatch(r -> r == null || r.table() == null || r.column() == null || r.type() == null)) {
            throw new BadRequestException("Invalid project version.");
        }
        databases.target(view.connectionId());
        store.restore(libraryRequest.scope(), uuid(view.id()), view);
    }

    @DELETE
    @Path("project")
    public void closeProject() {
        var scope = libraryRequest.scope();
        if (scope.workspace().isEmpty()) throw new BadRequestException();
        store.closeProject(scope);
    }

    private void require(SaveRequest request) {
        if (request == null || request.name() == null || request.name().isBlank() || request.sql() == null
                || request.connectionId() == null) {
            throw new BadRequestException("A saved query needs a name, a connection and SQL.");
        }
    }

    /** The SQL must compile on a connection the user may use: 404 if they may not, 422 with diagnostics if invalid. */
    private CompiledQuery compile(String connectionId, String sql) {
        Targets.Target target = databases.target(connectionId);
        try {
            return new QueryCompiler(catalogs.withSavedQueries(target, libraryRequest.scope()), target.dialect()).compile(sql);
        } catch (CompilationException e) {
            throw new WebApplicationException(Response.status(422).entity(new RunsResource.Failure(e.getMessage(),
                    e.diagnostics().stream().map(DiagnosticJson::sql).toList())).build());
        }
    }

    /** A malformed ID is simply not found. */
    private static UUID uuid(String id) {
        try {
            return UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            throw new NotFoundException();
        }
    }

}
