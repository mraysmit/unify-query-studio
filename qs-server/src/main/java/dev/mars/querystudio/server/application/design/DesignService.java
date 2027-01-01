package dev.mars.querystudio.server.application.design;

import dev.mars.querystudio.server.application.Problem;
import dev.mars.querystudio.server.application.connections.DatabaseUnavailable;
import dev.mars.querystudio.server.application.connections.Targets;
import dev.mars.querystudio.server.application.library.RequestScope;
import dev.mars.querystudio.engine.execution.DatabaseError;
import dev.mars.querystudio.server.application.execution.AuditLog;
import dev.mars.querystudio.server.application.execution.Execution;
import dev.mars.querystudio.server.application.library.QueryLibrary;
import dev.mars.querystudio.server.application.library.QueryData.QueryView;
import dev.mars.querystudio.engine.compiler.CompilationException;
import dev.mars.querystudio.engine.compiler.QueryCompiler;
import dev.mars.querystudio.engine.design.Canvas;
import dev.mars.querystudio.engine.design.DesignCompiler;
import dev.mars.querystudio.engine.design.DesignException;
import dev.mars.querystudio.engine.design.DesignToSql;
import dev.mars.querystudio.engine.design.DesignView;
import dev.mars.querystudio.engine.compiler.SavedQuerySchema;
import jakarta.inject.Inject;
import org.apache.calcite.jdbc.JavaTypeFactoryImpl;
import org.apache.calcite.rel.RelReferentialConstraint;
import org.apache.calcite.rel.type.RelDataTypeField;
import org.apache.calcite.schema.SchemaPlus;
import org.apache.calcite.schema.Table;
import org.apache.calcite.util.ImmutableBitSet;
import org.apache.calcite.util.mapping.IntPair;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@jakarta.inject.Singleton
public class DesignService {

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
    public record Added(DesignJson.SourceJson source, List<DesignJson.JoinJson> joins, List<FieldInfo> fields, DesignJson design) {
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
    private final QueryLibrary savedQueries;
    private final Targets databases;
    private final Catalogs catalogs;
    private final AuditLog audit;
    private final Execution execution;

    @Inject
    public DesignService(QueryLibrary savedQueries,
            Targets databases,
            Catalogs catalogs,
            AuditLog audit,
            Execution execution) {
        this.savedQueries = savedQueries;
        this.databases = databases;
        this.catalogs = catalogs;
        this.audit = audit;
        this.execution = execution;
    }

    public record Timing(long catalogNanos, long compileNanos) {}
    public record Result<T>(boolean valid, T answer, Timing timing) {}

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
    private Headings readHeadings(RequestScope scope, String id, DesignJson design, DesignView view, SchemaPlus schema) {
        AuditLog.Attempt attempt = new AuditLog.Attempt(scope.request(), scope.actor(), id, null, null, null, null);
        Targets.Target target;
        try {
            target = databases.runnable(scope, id);
        } catch (Problem e) {
            audit.columnHeadings(attempt, null, null, null, "DENIED", null);
            return Headings.unreadable("Column Headings can't be read from the data without the right to run queries on "
                    + "this connection; type the headings in Column Headings.");
        }
        String sql;
        dev.mars.querystudio.engine.compiler.CompiledQuery query;
        try {
            sql = dev.mars.querystudio.engine.design.ColumnHeadings.query(view);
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
        attempt = new AuditLog.Attempt(scope.request(), scope.actor(), id, null, sql, null, null);
        dev.mars.querystudio.engine.execution.RunResult result;
        try {
            result = execution.execute(target, query, MAX_HEADINGS, dev.mars.querystudio.engine.execution.RunHandle::await);
        } catch (DatabaseUnavailable e) {
            audit.columnHeadings(attempt, query.targetSql(), null, null, "UNREACHABLE", DatabaseError.from(e));
            throw e;
        } catch (dev.mars.querystudio.engine.execution.QueryTimeoutException e) {
            audit.columnHeadings(attempt, query.targetSql(), null, null, "TIMEOUT", DatabaseError.from(e));
            return Headings.unreadable("Reading the column headings took longer than " + execution.timeout().toSeconds()
                    + " seconds and was stopped; type the headings in Column Headings.");
        } catch (RuntimeException e) {
            audit.columnHeadings(attempt, query.targetSql(), null, null, "FAILED", DatabaseError.from(e));
            return Headings.unreadable("The database could not read the column headings: " + e.getMessage());
        }
        audit.columnHeadings(attempt, query.targetSql(), result.rows().size(), result.elapsed(), "OK", null);
        if (result.truncated()) {
            return Headings.unreadable("The Column Heading has more than " + MAX_HEADINGS
                    + " values; type the headings in Column Headings.");
        }
        org.apache.calcite.sql.type.SqlTypeName type = result.columns().getFirst().type().getSqlTypeName();
        return new Headings(result.rows().stream()
                .map(row -> dev.mars.querystudio.engine.design.ColumnHeadings.literal(row.getFirst(), type)).toList(), List.of());
    }

    /** A crosstab with its parts and no Column Headings typed, as Access runs one: its headings come from the data. */
    private static boolean readsHeadings(DesignView view) {
        if (!view.crosstab() || !view.columnHeadings().isEmpty()) {
            return false;
        }
        java.util.function.ToLongFunction<dev.mars.querystudio.engine.design.Crosstab> count = role ->
                view.columns().stream().filter(c -> c.crosstab() == role).count();
        return count.applyAsLong(dev.mars.querystudio.engine.design.Crosstab.ROW_HEADING) > 0
                && count.applyAsLong(dev.mars.querystudio.engine.design.Crosstab.COLUMN_HEADING) == 1
                && count.applyAsLong(dev.mars.querystudio.engine.design.Crosstab.VALUE) == 1;
    }

    public GridChoices choices(String id, GridChoices.Request request, RequestScope scope) {
        var target = databases.target(scope, id);
        return GridChoices.from(fieldTypes(target, scope, request == null ? null : request.sources()));
    }

    private Map<String, Map<String, String>> fieldTypes(Targets.Target target, RequestScope scope,
                                                       List<DesignJson.SourceJson> sources) {
        if (sources == null) throw new Problem(Problem.Reason.INVALID_INPUT, "Supply the query sources.");
        var types = new LinkedHashMap<String, Map<String, String>>();
        if (sources.isEmpty()) return types;
        var schema = catalogs.withSavedQueries(target, scope);
        for (var source : sources) {
            if (source == null || source.alias() == null || source.alias().isBlank() || types.containsKey(source.alias())
                    || source.table() == null || source.table().isEmpty() || source.table().stream().anyMatch(java.util.Objects::isNull))
                throw new Problem(Problem.Reason.INVALID_INPUT, "Choose a source with a unique alias.");
            var columns = new LinkedHashMap<String, String>();
            var table = table(schema, source.table());
            if (table != null) {
                for (var field : table.getRowType(new JavaTypeFactoryImpl()).getFieldList())
                    columns.put(field.getName(), field.getType().getSqlTypeName().getName());
            }
            types.put(source.alias(), columns);
        }
        return types;
    }

    public DesignEdits.Card card(String id, DesignJson.SourceJson source, RequestScope scope) {
        var schema = catalogs.withSavedQueries(databases.target(scope, id), scope);
        return new DesignEdits.Card(source.alias(), fields(schema, source.table()));
    }

    public DesignEdits.Result edit(String id, DesignEdits.Request request, RequestScope scope) {
        var target = databases.target(scope, id);
        Map<String, Map<String, String>> types = Map.of();
        if (request != null && request.edit() != null && request.edit().action() != null && request.design() != null) {
            switch (request.edit().action()) {
                case ADD_SOURCE, RENAME_SOURCE -> { return SourceEdits.apply(this, id, request, scope); }
                case TYPE, FIELD, TABLE, TOTAL -> types = fieldTypes(target, scope, request.design().sources());
                default -> { }
            }
        }
        return DesignEdits.apply(request, types);
    }

    public Result<Compiled> compileWorking(String id, Long revision, DesignJson design, RequestScope scope) {
        DesignEdits.validate(design, null);
        return compile(id, revision, design.executable(), scope);
    }

    public Result<Compiled> compile(String id, Long revision, DesignJson design, RequestScope scope) {
        Targets.Target target = databases.target(scope, id);
        DesignView view;
        try {
            view = design.toDesignView();
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new Problem(Problem.Reason.INVALID_INPUT, "Malformed design: " + e.getMessage());
        }
        long start = System.nanoTime();
        SchemaPlus schema = catalogs.withSavedQueries(target, scope);
        long read = System.nanoTime();
        boolean valid = true;
        Compiled compiled;
        // In one answer, so that the SQL and the headings it was compiled with are of the same design.
        List<String> fromData = null;
        Headings headings = readsHeadings(view) ? readHeadings(scope, id, design, view, schema) : null;
        if (headings != null && !headings.problems().isEmpty()) {
            valid = false;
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
                valid = false;
                compiled = new Compiled(writtenSql(view), null, List.of(), List.of(diagnostic(design, e)));
            } catch (CompilationException e) {
                valid = false;
                compiled = new Compiled(DesignToSql.toSql(view), null, List.of(),
                        e.diagnostics().stream().map(DiagnosticJson::sql).toList());
            }
        }
        return new Result<>(valid, compiled.answering(revision), new Timing(read - start, System.nanoTime() - read));
    }

    /**
     * The design's SQL, for SQL view to show above its problems when the validator rejected one element (a field no
     * source has); null when the design itself breaks a rule and cannot be written.
     */
    private static String writtenSql(DesignView view) {
        try {
            return DesignToSql.toSql(view);
        } catch (DesignException | dev.mars.querystudio.engine.design.AmbiguousJoinException e) {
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

    public Result<Renamed> renameSource(String id, RenameSource request, RequestScope scope) {
        databases.target(scope, id);
        if (request == null || request.design() == null || request.from() == null || request.to() == null) {
            throw new Problem(Problem.Reason.INVALID_INPUT, "Send the design, the source's name and its new name.");
        }
        DesignView before;
        try {
            before = request.design().toDesignView();
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new Problem(Problem.Reason.INVALID_INPUT, "Malformed design: " + e.getMessage());
        }
        try {
            return new Result<>(true, new Renamed(DesignJson.from(Canvas.renameSource(before, request.from(), request.to()))), null);
        } catch (DesignException e) {
            return unprocessable(new Compiled(null, null, List.of(), List.of(DiagnosticJson.design(e.getMessage()))));
        }
    }

    public Result<Added> addSource(String id, AddSource request, RequestScope scope) {
        Targets.Target target = databases.target(scope, id);
        if (request == null || (request.table() == null) == (request.query() == null)
                || request.table() != null && (request.table().isEmpty() || request.table().stream().anyMatch(java.util.Objects::isNull))) {
            throw new Problem(Problem.Reason.INVALID_INPUT, "Name a table or a saved query to add, not both.");
        }
        DesignView before;
        try {
            before = request.design() == null ? DesignView.of(List.of(), List.of(), List.of())
                    : request.design().toDesignView();
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new Problem(Problem.Reason.INVALID_INPUT, "Malformed design: " + e.getMessage());
        }
        SchemaPlus schema = catalogs.withSavedQueries(target, scope);
        DesignView after;
        List<FieldInfo> fields;
        try {
            after = request.table() != null ? Canvas.addSource(before, schema, request.table(), !Boolean.FALSE.equals(request.autoJoin()))
                    : Canvas.addSavedQuery(before, schema, request.query(), savedQueryName(request.query(), scope));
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
        return new Result<>(true, new Added(added.sources().getLast(),
                added.joins().subList(before.joins().size(), after.joins().size()), fields, added), null);
    }

    /** The user's saved query's name; a query that is not theirs is reported as missing. */
    private String savedQueryName(String id, RequestScope scope) {
        try {
            return savedQueries.latest(UUID.fromString(id), scope)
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
    static List<FieldInfo> fields(SchemaPlus schema, List<String> qualifiedName) {
        Table table = table(schema, qualifiedName);
        if (table == null) return List.of();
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

    private static Result unprocessable(Object entity) {
        return new Result<>(false, entity, null);
    }
}
