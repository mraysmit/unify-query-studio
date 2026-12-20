package com.unify.querystudio.server.application.design;

import com.unify.querystudio.server.application.connections.Targets;
import com.unify.querystudio.server.application.library.RequestScope;
import com.unify.querystudio.server.application.connections.TargetRegistry;
import com.unify.querystudio.compiler.CompilationException;
import com.unify.querystudio.compiler.QueryCompiler;
import com.unify.querystudio.design.SqlToDesign;
import jakarta.inject.Inject;

import java.util.List;

/**
 * The SQL view's way back: edited SQL is validated, then shown as a design when the designer can. SQL
 * that does not validate is answered with 422 and its diagnostics, and with its design when it has one.
 */
@jakarta.inject.Singleton
public class SqlService {

    public record SqlText(String sql) {
    }

    /** A design rebuilt from SQL, or the reason the query can only be shown as SQL. */
    public record Parsed(boolean representable, String reason, DesignJson design, List<DiagnosticJson> diagnostics) {
    }

    @Inject
    Targets databases;

    @Inject
    Catalogs catalogs;

    public Parsed parse(String id, SqlText body, RequestScope scope) {
        Targets.Target target = databases.target(id);
        if (body == null || body.sql() == null) {
            throw new TargetRegistry.Problem(400, "No SQL given.");
        }
        List<DiagnosticJson> diagnostics = List.of();
        try {
            new QueryCompiler(catalogs.withSavedQueries(target, scope), target.dialect()).compile(body.sql());
        } catch (CompilationException e) {
            diagnostics = e.diagnostics().stream().map(DiagnosticJson::sql).toList();
        }
        // SQL that reads as a design but no longer validates (a saved query whose fields have since
        // changed) still opens as a design, so the designer can mark what is wrong.
        Parsed parsed = switch (SqlToDesign.toDesign(body.sql())) {
            case SqlToDesign.Representable r -> new Parsed(true, null, DesignJson.from(r.design()), diagnostics);
            case SqlToDesign.SqlOnly s -> new Parsed(false, diagnostics.isEmpty() ? s.reason() : null, null, diagnostics);
        };
        return parsed;
    }
}
