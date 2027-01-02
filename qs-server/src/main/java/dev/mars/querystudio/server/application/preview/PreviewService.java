package dev.mars.querystudio.server.application.preview;

import dev.mars.querystudio.server.application.Problem;
import dev.mars.querystudio.engine.execution.DatabaseError;
import dev.mars.querystudio.server.application.execution.AuditLog;
import dev.mars.querystudio.server.application.execution.Execution;
import dev.mars.querystudio.server.application.library.QueryLibrary;
import dev.mars.querystudio.server.application.library.QueryData.QueryView;
import dev.mars.querystudio.engine.compiler.CompilationException;
import dev.mars.querystudio.engine.compiler.CompiledQuery;
import dev.mars.querystudio.engine.compiler.ParameterException;
import dev.mars.querystudio.engine.compiler.QueryCompiler;
import dev.mars.querystudio.engine.execution.QueryCancelledException;
import dev.mars.querystudio.engine.execution.QueryFailedException;
import dev.mars.querystudio.engine.execution.QueryTimeoutException;
import dev.mars.querystudio.engine.execution.RunResult;
import jakarta.inject.Inject;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import dev.mars.querystudio.server.application.design.Catalogs;
import dev.mars.querystudio.server.application.design.DiagnosticJson;
import dev.mars.querystudio.server.application.library.RequestScope;
import dev.mars.querystudio.server.application.connections.DatabaseUnavailable;
import dev.mars.querystudio.server.application.connections.Targets;

@jakarta.inject.Singleton
public class PreviewService {
    /**
     * Either canonical SQL or a saved query (its ID, and a version or {@code null} for the latest).
     *
     * @param runId           chosen by the client (a UUID), so it can cancel the run while it executes
     * @param parameterValues a value for each named parameter, by name without its colon
     */
    public record RunRequest(String runId, String sql, String queryId, Integer version, Integer maxRows,
                             Map<String, Object> parameterValues, Map<String, String> parameterTypes) {
    }

    public record Column(String name, String type) {}
    public record Rows(List<Column> columns, List<List<Object>> values, boolean truncated, long durationMs) {
        static Rows from(RunResult result) {
            var columns = result.columns().stream()
                    .map(c -> new Column(c.name(), c.type().getSqlTypeName().getName())).toList();
            return new Rows(columns, result.rows(), result.truncated(), result.elapsed().toMillis());
        }
    }
    /** The most rows the page shows. */
    public static final int PREVIEW_ROWS = 100;
    public enum Outcome { COMPLETED, INVALID, ALREADY_RUNNING, BUSY, CANCELLED, TIMED_OUT, FAILED }
    public record Result(Outcome outcome, String message, List<DiagnosticJson> diagnostics, String parameter, Rows rows) {}
    private final Targets databases;
    private final Catalogs catalogs;
    private final Runs runs;
    private final Execution execution;
    private final AuditLog audit;
    private final QueryLibrary savedQueries;

    @Inject
    public PreviewService(Targets databases,
            Catalogs catalogs,
            Runs runs,
            Execution execution,
            AuditLog audit,
            QueryLibrary savedQueries) {
        this.databases = databases;
        this.catalogs = catalogs;
        this.runs = runs;
        this.execution = execution;
        this.audit = audit;
        this.savedQueries = savedQueries;
    }

    /** UI previews have one input and share the configured execution limits. */
    public record Preview(String runId, String sql, List<String> table,
                          Map<String, Object> parameterValues, Map<String, String> parameterTypes) {}

    public Result preview(String id, Preview request, RequestScope scope) {
        if (request == null || (request.table() == null) == (request.sql() == null))
            throw new Problem(Problem.Reason.INVALID_INPUT, "Choose either a table or a query.");
        if (request.table() != null) return table(id, request.runId(), request.table(), scope);
        return run(id, new RunRequest(request.runId(), request.sql(), null, null, PREVIEW_ROWS,
                request.parameterValues(), request.parameterTypes()), scope);
    }

    public Result table(String id, String runId, List<String> parts, RequestScope scope) {
        String sql = dev.mars.querystudio.server.application.design.SqlService.tableSql(parts);
        return run(id, new RunRequest(runId, sql, null, null, PREVIEW_ROWS, Map.of(), Map.of()), scope);
    }

    public Result run(String id, RunRequest request, RequestScope scope) {
        return run(id, request, scope, null);
    }

    /** @param editor the open query this run belongs to, which stops it on closing */
    public Result run(String id, RunRequest request, RequestScope scope, UUID editor) {
        String runId = request != null && isUuid(request.runId()) ? request.runId() : null;
        UUID queryId = request == null ? null : uuidOrNull(request.queryId());
        AuditLog.Attempt attempt = new AuditLog.Attempt(scope.request(), scope.actor(), id, runId, request == null ? null : request.sql(),
                queryId, request == null ? null : request.version());
        Targets.Target target;
        try {
            target = databases.runnable(scope, id);
        } catch (Problem e) {
            audit.run(attempt, null, null, null, "DENIED", null);
            throw e;
        }
        if (runId == null || (request.sql() == null) == (request.queryId() == null)) {
            audit.run(attempt, null, null, null, "INVALID", null);
            throw new Problem(Problem.Reason.INVALID_INPUT, "A run needs a UUID run ID and either SQL or a saved query ID, not both.");
        }
        if (request.queryId() != null) {
            // A saved query that is not the user's, not on this connection, or has no such version is not found.
            Optional<QueryView> saved = queryId == null ? Optional.empty()
                    : savedQueries.version(queryId, scope, request.version()).filter(q -> q.connectionId().equals(id));
            if (saved.isEmpty()) {
                audit.run(attempt, null, null, null, "DENIED", null);
                throw new Problem(Problem.Reason.NOT_FOUND, "Saved query not found");
            }
            attempt = attempt.withSavedQuery(saved.get().sql(), queryId, saved.get().version());
        }
        switch (runs.reserve(runId, scope, editor, execution.limits(target))) {
            case RESERVED -> { }
            case ID_IN_USE -> {
                audit.run(attempt, null, null, null, "INVALID", null);
                return failure(Outcome.ALREADY_RUNNING, "A run with this ID is already in progress.", List.of());
            }
            case TOO_MANY -> {
                audit.run(attempt, null, null, null, "BUSY", null);
                return failure(Outcome.BUSY, "You already have as many queries running as you can. Wait for one to finish, or stop it.", List.of());
            }
            case DATABASE_BUSY -> {
                audit.run(attempt, null, null, null, "BUSY", null);
                return failure(Outcome.BUSY, "This database has reached its query limit. Wait for a running query to finish.", List.of());
            }
        }
        try {
            return run(scope, target, attempt, request.maxRows(),
                    request.parameterValues() == null ? Map.of() : request.parameterValues(),
                    request.parameterTypes() == null ? Map.of() : request.parameterTypes());
        } finally {
            runs.finished(runId);
        }
    }

    private Result run(RequestScope scope, Targets.Target target, AuditLog.Attempt attempt, Integer requestedRows,
                         Map<String, Object> parameterValues, Map<String, String> parameterTypes) {
        CompiledQuery query;
        try {
            query = new QueryCompiler(catalogs.withSavedQueries(target, scope), target.dialect())
                    .withParameterTypes(parameterTypes).compile(attempt.canonicalSql());
        } catch (CompilationException e) {
            audit.run(attempt, null, null, null, "INVALID", null);
            return failure(Outcome.INVALID, e.getMessage(), e.diagnostics().stream().map(DiagnosticJson::sql).toList());
        } catch (DatabaseUnavailable e) {
            audit.run(attempt, null, null, null, "UNREACHABLE", DatabaseError.from(e));
            throw e;
        }
        try {
            query = query.bind(parameterValues);
        } catch (ParameterException e) {
            audit.run(attempt, null, null, null, "INVALID", null);
            return new Result(Outcome.INVALID, e.getMessage(), List.of(), e.parameter(), null);
        }
        int limit = execution.maxRows();
        int maxRows = requestedRows == null ? limit : Math.clamp(requestedRows, 0, limit);
        String runId = attempt.runId();
        long start = System.nanoTime();
        try {
            RunResult result = execution.execute(target, query, maxRows, handle -> runs.await(runId, handle));
            if (!runs.complete(runId)) {
                audit.run(attempt, query.targetSql(), null, since(start), "CANCELLED", null);
                return failure(Outcome.CANCELLED, "The run was cancelled.", List.of());
            }
            audit.run(attempt, query.targetSql(), result.rows().size(), result.elapsed(), "OK", null);
            return new Result(Outcome.COMPLETED, null, List.of(), null, Rows.from(result));
        } catch (QueryCancelledException e) {
            audit.run(attempt, query.targetSql(), null, since(start), "CANCELLED", DatabaseError.from(e));
            return failure(Outcome.CANCELLED, "The run was cancelled.", List.of());
        } catch (QueryTimeoutException e) {
            audit.run(attempt, query.targetSql(), null, since(start), "TIMEOUT", DatabaseError.from(e));
            return failure(Outcome.TIMED_OUT, "The query took longer than " + execution.timeout().toSeconds() + " seconds and was stopped.", List.of());
        } catch (QueryFailedException e) {
            audit.run(attempt, query.targetSql(), null, since(start), "FAILED", DatabaseError.from(e));
            return failure(Outcome.FAILED, "The database could not run the query: " + e.getCause().getMessage(), List.of());
        } catch (DatabaseUnavailable e) {
            audit.run(attempt, query.targetSql(), null, since(start), "UNREACHABLE", DatabaseError.from(e));
            throw e;
        }
    }

    private static Duration since(long start) {
        return Duration.ofNanos(System.nanoTime() - start);
    }

    private static Result failure(Outcome outcome, String message, List<DiagnosticJson> diagnostics) {
        return new Result(outcome, message, diagnostics, null, null);
    }

    private static UUID uuidOrNull(String s) {
        return isUuid(s) ? UUID.fromString(s) : null;
    }

    private static boolean isUuid(String s) {
        try {
            return s != null && UUID.fromString(s).toString().equalsIgnoreCase(s);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
