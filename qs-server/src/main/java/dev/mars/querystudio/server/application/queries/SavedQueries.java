package dev.mars.querystudio.server.application.queries;

import dev.mars.querystudio.engine.compiler.CompilationException;
import dev.mars.querystudio.engine.compiler.CompiledQuery;
import dev.mars.querystudio.engine.compiler.Drift;
import dev.mars.querystudio.engine.compiler.QueryCompiler;
import dev.mars.querystudio.server.application.connections.Targets;
import dev.mars.querystudio.server.application.design.Catalogs;
import dev.mars.querystudio.server.application.design.DiagnosticJson;
import dev.mars.querystudio.server.application.library.QueryData.*;
import dev.mars.querystudio.server.application.library.QueryLibrary;
import dev.mars.querystudio.server.application.library.QueryLibrary.Write;
import dev.mars.querystudio.server.application.library.RequestScope;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import java.util.List;
import java.util.UUID;

/** Versioned queries in the caller's standalone library or open project. */
@Singleton
public class SavedQueries {
    public static final class Missing extends RuntimeException {}
    public static final class Invalid extends RuntimeException {
        Invalid(String message) { super(message); }
    }
    public static final class InvalidSql extends RuntimeException {
        public final List<DiagnosticJson> diagnostics;
        InvalidSql(CompilationException cause) {
            super(cause.getMessage(), cause);
            diagnostics = cause.diagnostics().stream().map(DiagnosticJson::sql).toList();
        }
    }

    private final QueryLibrary store;
    private final Targets databases;
    private final Catalogs catalogs;

    @Inject
    public SavedQueries(QueryLibrary store, Targets databases, Catalogs catalogs) {
        this.store = store;
        this.databases = databases;
        this.catalogs = catalogs;
    }

    public long revision(RequestScope scope) {
        return store.revision(scope);
    }

    public Receipt outcome(RequestScope scope, UUID id) {
        return store.receipt(scope, new Write(id, null)).orElseThrow(Missing::new);
    }

    public UUID create(RequestScope scope, UUID key, SaveRequest request) {
        require(request);
        var target = databases.target(scope, request.connectionId());
        Write write = key == null ? null : store.identify(key, "create", request);
        // Check access first. A committed write needs no fresh catalog or compilation.
        // The store checks again under its transaction lock for concurrent deliveries.
        if (write != null) {
            var receipt = store.receipt(scope, write);
            if (receipt.isPresent()) return receipt.get().id();
        }
        var compiled = compile(scope, target, request.sql());
        return store.create(scope, write, request.name(), request.description(), request.connectionId(),
                request.sql(), request.layout(), compiled.references());
    }

    public List<Summary> list(RequestScope scope) {
        return store.list(scope);
    }

    public QueryView get(RequestScope scope, UUID id) {
        var view = store.latest(id, scope).orElseThrow(Missing::new);
        var target = databases.target(scope, view.connectionId());
        return view.withDrift(Drift.check(view.references(), catalogs.withSavedQueries(target, scope)));
    }

    public Update update(RequestScope scope, UUID id, UUID key, SaveRequest request) {
        String connectionId = store.connectionOf(id, scope).orElseThrow(Missing::new);
        require(request);
        if (request.baseVersion() == null) {
            throw new Invalid("baseVersion is required: the version this edit started from.");
        }
        var target = databases.target(scope, connectionId);
        Write write = key == null ? null : store.identify(key, "update/" + id, request);
        if (write != null) {
            var receipt = store.receipt(scope, write);
            if (receipt.isPresent()) return new Saved(receipt.get().version());
        }
        var compiled = compile(scope, target, request.sql());
        return store.update(id, scope, write, request.baseVersion(), request.name(), request.description(),
                request.sql(), request.layout(), compiled.references());
    }

    public void delete(RequestScope scope, UUID id) {
        if (!store.delete(id, scope)) throw new Missing();
    }

    public List<QueryView> versions(RequestScope scope, UUID id) {
        var history = store.versions(id, scope);
        if (history.isEmpty()) throw new Missing();
        return history;
    }

    public void restore(RequestScope scope, QueryView view) {
        if (scope.project().isEmpty() || view == null || view.id() == null || view.version() < 1
                || view.savedAt() == null || view.name() == null || view.name().isBlank() || view.name().length() > 255
                || view.connectionId() == null || view.sql() == null || view.sql().isBlank() || view.references() == null
                || view.references().stream().anyMatch(r -> r == null || r.table() == null || r.column() == null || r.type() == null)) {
            throw new Invalid("Invalid project version.");
        }
        databases.target(scope, view.connectionId());
        UUID id;
        try {
            id = UUID.fromString(view.id());
        } catch (IllegalArgumentException malformedId) {
            throw new Missing();
        }
        store.restore(scope, id, view);
    }

    public void closeProject(RequestScope scope) {
        if (scope.project().isEmpty()) throw new Invalid("Workspace required.");
        store.closeProject(scope);
    }

    private void require(SaveRequest request) {
        if (request == null || request.name() == null || request.name().isBlank() || request.sql() == null
                || request.connectionId() == null) {
            throw new Invalid("A saved query needs a name, a connection and SQL.");
        }
    }

    public List<dev.mars.querystudio.engine.compiler.FieldReference> references(RequestScope scope,
                                                                           String connectionId, String sql) {
        return compile(scope, databases.target(scope, connectionId), sql).references();
    }

    private CompiledQuery compile(RequestScope scope, Targets.Target target, String sql) {
        try {
            return new QueryCompiler(catalogs.withSavedQueries(target, scope), target.dialect()).compile(sql);
        } catch (CompilationException e) {
            throw new InvalidSql(e);
        }
    }
}
