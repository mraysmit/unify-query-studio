package dev.mars.querystudio.server.application.design;

import dev.mars.querystudio.server.application.Problem;
import dev.mars.querystudio.server.application.connections.Targets;
import dev.mars.querystudio.server.application.library.RequestScope;
import dev.mars.querystudio.engine.compiler.CompilationException;
import dev.mars.querystudio.engine.compiler.QueryCompiler;
import dev.mars.querystudio.engine.design.SqlToDesign;
import jakarta.inject.Inject;

import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;

/**
 * The SQL view's way back: edited SQL is validated, then shown as a design when the designer can. SQL
 * that does not validate is answered with 422 and its diagnostics, and with its design when it has one.
 */
@jakarta.inject.Singleton
public class SqlService {

    public record SqlText(String sql) {
    }

    /** A design rebuilt from SQL, or the reason the query can only be shown as SQL. */
    public record Parsed(boolean representable, String reason, DesignJson design, List<DiagnosticJson> diagnostics,
                         Map<String, List<DesignService.FieldInfo>> fields) {
    }
    public record WorkingText(String sql, Integer lastColumn) {}
    public record WorkingParsed(boolean representable, String reason, DesignJson design, List<DiagnosticJson> diagnostics,
                                Map<String,List<DesignService.FieldInfo>> fields, int lastColumn) {}

    private final Targets databases;
    private final Catalogs catalogs;

    @Inject
    public SqlService(Targets databases,
            Catalogs catalogs) {
        this.databases = databases;
        this.catalogs = catalogs;
    }

    public WorkingParsed parseWorking(String id, WorkingText body, RequestScope scope) {
        if (body == null || body.lastColumn() == null)
            throw new Problem(Problem.Reason.INVALID_INPUT, "Supply the current column sequence.");
        DesignEdits.validateSequence(body.lastColumn());
        var parsed = parse(id, new SqlText(body.sql()), scope, body.lastColumn());
        int last = body.lastColumn() + (parsed.design() == null ? 0 : parsed.design().columns().size());
        return new WorkingParsed(parsed.representable(), parsed.reason(), parsed.design(), parsed.diagnostics(), parsed.fields(), last);
    }

    public Parsed parse(String id, SqlText body, RequestScope scope) {
        return parse(id, body, scope, null);
    }

    private Parsed parse(String id, SqlText body, RequestScope scope, Integer after) {
        Targets.Target target = databases.target(scope, id);
        if (body == null || body.sql() == null) {
            throw new Problem(Problem.Reason.INVALID_INPUT, "No SQL given.");
        }
        var schema = catalogs.withSavedQueries(target, scope);
        List<DiagnosticJson> diagnostics = List.of();
        try {
            new QueryCompiler(schema, target.dialect()).compile(body.sql());
        } catch (CompilationException e) {
            diagnostics = e.diagnostics().stream().map(DiagnosticJson::sql).toList();
        }
        // SQL that reads as a design but no longer validates (a saved query whose fields have since
        // changed) still opens as a design, so the designer can mark what is wrong.
        Parsed parsed = switch (SqlToDesign.toDesign(body.sql())) {
            case SqlToDesign.Representable r -> {
                var design = DesignJson.from(r.design(), after);
                var cards = new LinkedHashMap<String, List<DesignService.FieldInfo>>();
                for (var source : design.sources()) {
                    cards.put(source.alias(), DesignService.fields(schema, source.table()));
                }
                yield new Parsed(true, null, design, diagnostics, cards);
            }
            case SqlToDesign.SqlOnly s -> new Parsed(false, diagnostics.isEmpty() ? s.reason() : null, null, diagnostics, Map.of());
        };
        return parsed;
    }

    public String example(String id, RequestScope scope) {
        var products = CatalogService.tables(catalogs.schema(databases.target(scope, id))).stream()
                .filter(table -> table.name().equals("Products"))
                .map(table -> table.qualifiedName())
                .min(java.util.Comparator.comparing(parts -> String.join(".", parts)))
                .orElseThrow(() -> new Problem(Problem.Reason.NOT_FOUND, "Products is unavailable."));
        return tableSql(products) + ";";
    }

    public static String tableSql(List<String> parts) {
        if (parts == null || parts.isEmpty() || parts.stream().anyMatch(p -> p == null || p.isEmpty())) {
            throw new Problem(Problem.Reason.INVALID_INPUT, "Choose a table.");
        }
        return "SELECT * FROM " + parts.stream().map(p -> "\"" + p.replace("\"", "\"\"") + "\"")
                .collect(java.util.stream.Collectors.joining("."));
    }
}
