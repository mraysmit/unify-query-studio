package com.unify.querystudio.server;

import com.unify.querystudio.server.application.library.QueryLibrary;
import com.unify.querystudio.server.application.library.QueryLibrary.QueryView;
import com.unify.querystudio.server.http.LibraryRequest;
import com.unify.querystudio.compiler.CompilationException;
import com.unify.querystudio.compiler.QueryCompiler;
import com.unify.querystudio.design.Canvas;
import com.unify.querystudio.design.DesignCompiler;
import com.unify.querystudio.design.DesignException;
import com.unify.querystudio.design.DesignToSql;
import com.unify.querystudio.design.DesignView;
import com.unify.querystudio.compiler.SavedQuerySchema;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.inject.Inject;
import org.apache.calcite.jdbc.JavaTypeFactoryImpl;
import org.apache.calcite.rel.RelReferentialConstraint;
import org.apache.calcite.rel.type.RelDataTypeField;
import org.apache.calcite.schema.SchemaPlus;
import org.apache.calcite.schema.Table;
import org.apache.calcite.util.ImmutableBitSet;
import org.apache.calcite.util.mapping.IntPair;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Response;

import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Path("/api/connections/{id}")
public class DesignResource {

    public record ColumnInfo(String name, String type) {
    }

    /**
     * The compiled design: canonical SQL (what is saved), the complete SQL for the target database with
     * its values written in and its named parameters kept as {@code :name} (the designer's output), the
     * result columns, and the parameters with their types. On failure, the SQL produced
     * so far and the diagnostics.
     *
     * @param columnHeadings a crosstab's Column Headings read from the data to compile it, because the design has none
     *                       typed; null when none were read. The page shows them, and never takes them as typed
     * @param revision       the revision of the design the page asked about, as it was sent: the page uses an answer
     *                       only for the design it has now
     */
    public record Compiled(String canonicalSql, String targetSql, List<ColumnInfo> columns,
                           List<ColumnInfo> parameters, List<DiagnosticJson> diagnostics, List<String> columnHeadings,
                           Long revision) {

        Compiled(String canonicalSql, String targetSql, List<ColumnInfo> columns, List<DiagnosticJson> diagnostics) {
            this(canonicalSql, targetSql, columns, List.of(), diagnostics, null, null);
        }

        Compiled answering(Long revision) {
            return new Compiled(canonicalSql, targetSql, columns, parameters, diagnostics, columnHeadings, revision);
        }
    }

    /**
     * A table by its qualified name (schema and name, or the name alone in a database without
     * schemas), or a saved query by ID, to add to the canvas, and the design it is added to (its
     * sources and joins are read).
     */
    /** A source to add; {@code autoJoin} is Access's Enable AutoJoin option, on unless it is false. */
    public record AddSource(DesignJson design, List<String> table, String query, Boolean autoJoin) {
    }

    /**
     * What adding a source added: the source with its alias, the joins drawn automatically, and the
     * source's fields for its card.
     */
    public record Added(DesignJson.SourceJson source, List<DesignJson.JoinJson> joins, List<FieldInfo> fields) {
    }

    /**
     * A field of a source, for its card.
     *
     * @param key        the field alone is the table's primary key
     * @param nullable   the field may be empty; false for a required field
     * @param references for a foreign key's field, the table and column it refers to; null otherwise.
     *                   A join between the two shows 1 and ∞ at its ends, as Access shows them where a
     *                   relationship enforces referential integrity
     */
    public record FieldInfo(String name, String type, boolean key, boolean nullable, Reference references) {
    }

    /** The table, by qualified name, and the column a foreign key's field refers to. */
    public record Reference(List<String> table, String column) {
    }

    @Inject
    LibraryRequest libraryRequest;

    @Inject
    QueryLibrary savedQueries;

    @Inject
    SecurityIdentity identity;

    @Inject
    TargetDatabases databases;

    @Inject
    Catalogs catalogs;

    @Inject
    AuditLog audit;

    @Inject
    QueryStudioConfig config;

    /** A crosstab's Column Headings read from the data, each a SQL literal; or why they can't be read. */
    private record Headings(List<String> headings, List<DiagnosticJson> problems) {
        static Headings unreadable(List<DiagnosticJson> problems) {
            return new Headings(null, problems);
        }

        static Headings unreadable(String message) {
            return unreadable(List.of(DiagnosticJson.design(message)));
        }
    }

    /** The most headings read from the data; a Column Heading with more has them typed. */
    static final int MAX_HEADINGS = 200;

    /**
     * Reads a crosstab's Column Headings from the data (G35): its Column Heading's values, sorted, that its WHERE
     * criteria keep. Access reads them each time a crosstab without Column Headings runs; the designer reads them
     * each time it compiles one. It runs a query, so it needs the right to run one, and it is audited as a run.
     */
    private Headings readHeadings(String id, DesignJson design, DesignView view, SchemaPlus schema) throws SQLException {
        AuditLog.Attempt attempt = new AuditLog.Attempt(identity.getPrincipal().getName(), id, null, null, null, null);
        TargetDatabases.Target target;
        try {
            target = databases.runnable(id);
        } catch (ForbiddenException e) {
            audit.columnHeadings(attempt, null, null, null, "DENIED", null);
            return Headings.unreadable("Column Headings can't be read from the data without the right to run queries on "
                    + "this connection; type the headings in Column Headings.");
        }
        String sql;
        com.unify.querystudio.compiler.CompiledQuery query;
        try {
            sql = com.unify.querystudio.design.ColumnHeadings.query(view);
            query = new QueryCompiler(schema, target.dialect()).compile(sql);
        } catch (DesignException e) {
            return Headings.unreadable(List.of(diagnostic(design, e)));
        } catch (CompilationException e) {
            return Headings.unreadable(e.diagnostics().stream().map(DiagnosticJson::sql).toList());
        }
        if (!query.queryParameters().isEmpty()) {
            return Headings.unreadable("Column Headings can't be read from the data while the criteria have parameters; "
                    + "type the headings in Column Headings.");
        }
        attempt = new AuditLog.Attempt(attempt.user(), id, null, sql, null, null);
        com.unify.querystudio.execution.RunResult result;
        try (java.sql.Connection connection = databases.open(target)) {
            result = new com.unify.querystudio.execution.QueryRunner(target.dialect())
                    .run(connection, query, MAX_HEADINGS, config.run().timeout());
        } catch (com.unify.querystudio.execution.QueryTimeoutException e) {
            audit.columnHeadings(attempt, query.targetSql(), null, null, "TIMEOUT", null);
            return Headings.unreadable("Reading the column headings took longer than " + config.run().timeout().toSeconds()
                    + " seconds and was stopped; type the headings in Column Headings.");
        } catch (RuntimeException e) {
            audit.columnHeadings(attempt, query.targetSql(), null, null, "FAILED", e.getMessage());
            return Headings.unreadable("The database could not read the column headings: " + e.getMessage());
        } catch (SQLException e) {
            audit.columnHeadings(attempt, query.targetSql(), null, null, "UNREACHABLE", null);
            throw e;
        }
        audit.columnHeadings(attempt, query.targetSql(), result.rows().size(), result.elapsed(), "OK", null);
        if (result.truncated()) {
            return Headings.unreadable("The Column Heading has more than " + MAX_HEADINGS
                    + " values; type the headings in Column Headings.");
        }
        org.apache.calcite.sql.type.SqlTypeName type = result.columns().getFirst().type().getSqlTypeName();
        return new Headings(result.rows().stream()
                .map(row -> com.unify.querystudio.design.ColumnHeadings.literal(row.getFirst(), type)).toList(), List.of());
    }

    /** A crosstab with its parts and no Column Headings typed, as Access runs one: its headings come from the data. */
    private static boolean readsHeadings(DesignView view) {
        if (!view.crosstab() || !view.columnHeadings().isEmpty()) {
            return false;
        }
        java.util.function.ToLongFunction<com.unify.querystudio.design.Crosstab> count = role ->
                view.columns().stream().filter(c -> c.crosstab() == role).count();
        return count.applyAsLong(com.unify.querystudio.design.Crosstab.ROW_HEADING) > 0
                && count.applyAsLong(com.unify.querystudio.design.Crosstab.COLUMN_HEADING) == 1
                && count.applyAsLong(com.unify.querystudio.design.Crosstab.VALUE) == 1;
    }

    @POST
    @Path("design:compile")
    public Response compile(@PathParam("id") String id, @QueryParam("revision") Long revision, DesignJson design)
            throws SQLException {
        TargetDatabases.Target target = databases.target(id);
        DesignView view;
        try {
            view = design.toDesignView();
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new BadRequestException("Malformed design: " + e.getMessage());
        }
        long start = System.nanoTime();
        SchemaPlus schema = catalogs.withSavedQueries(target);
        long read = System.nanoTime();
        int status = 200;
        Compiled compiled;
        // In one answer, so that the SQL and the headings it was compiled with are of the same design.
        List<String> fromData = null;
        Headings headings = readsHeadings(view) ? readHeadings(id, design, view, schema) : null;
        if (headings != null && !headings.problems().isEmpty()) {
            status = 422;
            compiled = new Compiled(null, null, List.of(), headings.problems());
        } else {
            if (headings != null) {
                fromData = headings.headings();
                view = view.withColumnHeadings(fromData);
            }
            try {
                DesignCompiler.Result r = DesignCompiler.compile(view, new QueryCompiler(schema, target.dialect())
                        .withParameterTypes(design.declaredTypes()));
                List<ColumnInfo> columns = r.query().columns().stream()
                        .map(c -> new ColumnInfo(c.name(), c.type().getSqlTypeName().getName())).toList();
                List<ColumnInfo> parameters = r.query().queryParameters().stream()
                        .map(p -> new ColumnInfo(p.name(), p.type().getSqlTypeName().getName())).toList();
                compiled = new Compiled(r.canonicalSql(), r.query().sql(), columns, parameters, List.of(), fromData, null);
            } catch (DesignException e) {
                status = 422;
                compiled = new Compiled(writtenSql(view), null, List.of(), List.of(diagnostic(design, e)));
            } catch (CompilationException e) {
                status = 422;
                compiled = new Compiled(DesignToSql.toSql(view), null, List.of(),
                        e.diagnostics().stream().map(DiagnosticJson::sql).toList());
            }
        }
        return Response.status(status).entity(compiled.answering(revision))
                .header("Server-Timing", serverTiming(start, read, System.nanoTime())).build();
    }

    /**
     * Where a compile's time went, in the standard Server-Timing header (shown in the browser's
     * developer tools): reading the catalog, and compiling. Requirement N5 is measured with it.
     */
    static String serverTiming(long start, long read, long end) {
        return String.format(Locale.ROOT, "catalog;dur=%.1f, compile;dur=%.1f", (read - start) / 1e6, (end - read) / 1e6);
    }

    /**
     * The design's SQL, for SQL view to show above its problems when the validator rejected one element (a field no
     * source has); null when the design itself breaks a rule and cannot be written.
     */
    private static String writtenSql(DesignView view) {
        try {
            return DesignToSql.toSql(view);
        } catch (DesignException | com.unify.querystudio.design.AmbiguousJoinException e) {
            return null;
        }
    }

    /** The design element at fault, as the designer names it. */
    private static DiagnosticJson diagnostic(DesignJson design, DesignException e) {
        if (e.source() != null) {
            return DiagnosticJson.source(e.source(), e.getMessage());
        }
        if (e.join() != null) {
            return DiagnosticJson.join(e.join(), e.getMessage());
        }
        if (e.column() != null) {
            return DiagnosticJson.grid(design.columnId(e.column()), e.criteriaRow(), e.range(), e.getMessage());
        }
        return DiagnosticJson.design(e.getMessage());
    }

    /** A source to rename, as Access's Alias property renames a field list. */
    public record RenameSource(DesignJson design, String from, String to) {
    }

    /** The design with a source renamed: see {@link Canvas#renameSource}. */
    public record Renamed(DesignJson design) {
    }

    @POST
    @Path("design:rename-source")
    public Response renameSource(@PathParam("id") String id, RenameSource request) {
        databases.target(id);
        if (request == null || request.design() == null || request.from() == null || request.to() == null) {
            throw new BadRequestException("Send the design, the source's name and its new name.");
        }
        DesignView before;
        try {
            before = request.design().toDesignView();
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new BadRequestException("Malformed design: " + e.getMessage());
        }
        try {
            return Response.ok(new Renamed(DesignJson.from(Canvas.renameSource(before, request.from(), request.to())))).build();
        } catch (DesignException e) {
            return unprocessable(new Compiled(null, null, List.of(), List.of(DiagnosticJson.design(e.getMessage()))));
        }
    }

    @POST
    @Path("design:add-source")
    public Response addSource(@PathParam("id") String id, AddSource request) throws SQLException {
        TargetDatabases.Target target = databases.target(id);
        if (request == null || (request.table() == null) == (request.query() == null)
                || request.table() != null && (request.table().isEmpty() || request.table().contains(null))) {
            throw new BadRequestException("Name a table or a saved query to add, not both.");
        }
        DesignView before;
        try {
            before = request.design() == null ? DesignView.of(List.of(), List.of(), List.of())
                    : request.design().toDesignView();
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new BadRequestException("Malformed design: " + e.getMessage());
        }
        SchemaPlus schema = catalogs.withSavedQueries(target);
        DesignView after;
        List<FieldInfo> fields;
        try {
            after = request.table() != null ? Canvas.addSource(before, schema, request.table(), !Boolean.FALSE.equals(request.autoJoin()))
                    : Canvas.addSavedQuery(before, schema, request.query(), savedQueryName(request.query()));
            fields = fields(schema, after.sources().getLast().table());
        } catch (DesignException e) {
            return unprocessable(new Compiled(null, null, List.of(), List.of(DiagnosticJson.design(e.getMessage()))));
        } catch (RuntimeException e) {
            SavedQuerySchema.InvalidSavedQueryException invalid = SavedQuerySchema.find(e);
            if (invalid == null) {
                throw e;
            }
            return unprocessable(new Compiled(null, null, List.of(), List.of(DiagnosticJson.design(invalid.getMessage()))));
        }
        DesignJson added = DesignJson.from(after);
        return Response.ok(new Added(added.sources().getLast(),
                added.joins().subList(before.joins().size(), after.joins().size()), fields)).build();
    }

    /** The user's saved query's name; a query that is not theirs is reported as missing. */
    private String savedQueryName(String id) throws SQLException {
        try {
            return savedQueries.latest(UUID.fromString(id), libraryRequest.scope())
                    .map(QueryView::name)
                    .orElseThrow(() -> new DesignException("There is no saved query with ID " + id + ".", null));
        } catch (IllegalArgumentException e) {
            throw new DesignException("There is no saved query with ID " + id + ".", null);
        }
    }

    /**
     * A source's fields, typed as Calcite's validator sees them, with the table's key and foreign keys
     * from its statistic.
     */
    private static List<FieldInfo> fields(SchemaPlus schema, List<String> qualifiedName) {
        Table table = table(schema, qualifiedName);
        List<ImmutableBitSet> keys = table.getStatistic().getKeys();
        Map<Integer, Reference> references = references(schema, table);
        return table.getRowType(new JavaTypeFactoryImpl()).getFieldList().stream()
                .map(f -> new FieldInfo(f.getName(), f.getType().getSqlTypeName().getName(),
                        keys != null && keys.contains(ImmutableBitSet.of(f.getIndex())), f.getType().isNullable(),
                        references.get(f.getIndex())))
                .toList();
    }

    /** A table by qualified name; null if a schema on the way, or the table, is not in the catalog. */
    private static Table table(SchemaPlus schema, List<String> qualifiedName) {
        SchemaPlus s = schema;
        for (String part : qualifiedName.subList(0, qualifiedName.size() - 1)) {
            s = s.subSchemas().get(part);
            if (s == null) {
                return null;
            }
        }
        return s.tables().get(qualifiedName.getLast());
    }

    /**
     * What each foreign-key column refers to, by the column's position. A foreign key to a table the
     * catalog does not show is left out: its join could not be on the canvas.
     */
    private static Map<Integer, Reference> references(SchemaPlus schema, Table table) {
        Map<Integer, Reference> references = new HashMap<>();
        List<RelReferentialConstraint> constraints = table.getStatistic().getReferentialConstraints();
        for (RelReferentialConstraint fk : constraints == null ? List.<RelReferentialConstraint>of() : constraints) {
            Table target = table(schema, fk.getTargetQualifiedName());
            if (target == null) {
                continue;
            }
            List<RelDataTypeField> targetFields = target.getRowType(new JavaTypeFactoryImpl()).getFieldList();
            for (IntPair pair : fk.getColumnPairs()) {
                references.put(pair.source, new Reference(fk.getTargetQualifiedName(), targetFields.get(pair.target).getName()));
            }
        }
        return references;
    }

    private static Response unprocessable(Object entity) {
        return Response.status(422).entity(entity).build();
    }
}
