package com.unify.querystudio.server;

import com.unify.querystudio.compiler.CompilationException;
import com.unify.querystudio.compiler.QueryCompiler;
import com.unify.querystudio.design.SqlToDesign;
import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.core.Response;

import java.sql.SQLException;
import java.util.List;

/**
 * The SQL view's way back: edited SQL is validated, then shown as a design when the designer can. SQL
 * that does not validate is answered with 422 and its diagnostics, and with its design when it has one.
 */
@Path("/api/connections/{id}")
public class SqlResource {

    public record SqlText(String sql) {
    }

    /** A design rebuilt from SQL, or the reason the query can only be shown as SQL. */
    public record Parsed(boolean representable, String reason, DesignJson design, List<DiagnosticJson> diagnostics) {
    }

    @Inject
    TargetDatabases databases;

    @Inject
    Catalogs catalogs;

    @POST
    @Path("sql:parse")
    public Response parse(@PathParam("id") String id, SqlText body) throws SQLException {
        TargetDatabases.Target target = databases.target(id);
        if (body == null || body.sql() == null) {
            throw new BadRequestException("No SQL given.");
        }
        List<DiagnosticJson> diagnostics = List.of();
        try {
            new QueryCompiler(catalogs.withSavedQueries(target), target.dialect()).compile(body.sql());
        } catch (CompilationException e) {
            diagnostics = e.diagnostics().stream().map(DiagnosticJson::sql).toList();
        }
        // SQL that reads as a design but no longer validates (a saved query whose fields have since
        // changed) still opens as a design, so the designer can mark what is wrong.
        Parsed parsed = switch (SqlToDesign.toDesign(body.sql())) {
            case SqlToDesign.Representable r -> new Parsed(true, null, DesignJson.from(r.design()), diagnostics);
            case SqlToDesign.SqlOnly s -> new Parsed(false, diagnostics.isEmpty() ? s.reason() : null, null, diagnostics);
        };
        return Response.status(diagnostics.isEmpty() ? 200 : 422).entity(parsed).build();
    }
}
