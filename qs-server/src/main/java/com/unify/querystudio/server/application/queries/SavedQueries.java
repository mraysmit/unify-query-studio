package com.unify.querystudio.server.application.queries;

import com.unify.querystudio.compiler.CompilationException;
import com.unify.querystudio.compiler.CompiledQuery;
import com.unify.querystudio.compiler.Drift;
import com.unify.querystudio.compiler.QueryCompiler;
import com.unify.querystudio.server.application.connections.Targets;
import com.unify.querystudio.server.application.design.Catalogs;
import com.unify.querystudio.server.application.design.DiagnosticJson;
import com.unify.querystudio.server.application.library.QueryData.*;
import com.unify.querystudio.server.application.library.QueryLibrary;
import com.unify.querystudio.server.application.library.RequestScope;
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
        return store.outcome(scope, id).orElseThrow(Missing::new);
    }

    public UUID create(RequestScope scope, Write write, SaveRequest request) {
        require(request);
        var compiled = compile(scope, request.connectionId(), request.sql());
        return store.create(scope, write, request.name(), request.description(), request.connectionId(),
                request.sql(), request.layout(), compiled.references());
    }

    public List<Summary> list(RequestScope scope) {
        return store.list(scope);
    }

    public QueryView get(RequestScope scope, UUID id) {
        var view = store.latest(id, scope).orElseThrow(Missing::new);
        var target = databases.target(view.connectionId());
        return view.withDrift(Drift.check(view.references(), catalogs.withSavedQueries(target, scope)));
    }

    public Update update(RequestScope scope, UUID id, Write write, SaveRequest request) {
        String connectionId = store.connectionOf(id, scope).orElseThrow(Missing::new);
        require(request);
        if (request.baseVersion() == null) {
            throw new Invalid("baseVersion is required: the version this edit started from.");
        }
        var compiled = compile(scope, connectionId, request.sql());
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
        if (scope.workspace().isEmpty() || view == null || view.id() == null || view.version() < 1
                || view.savedAt() == null || view.name() == null || view.name().isBlank() || view.name().length() > 255
                || view.connectionId() == null || view.sql() == null || view.sql().isBlank() || view.references() == null
                || view.references().stream().anyMatch(r -> r == null || r.table() == null || r.column() == null || r.type() == null)) {
            throw new Invalid("Invalid project version.");
        }
        databases.target(view.connectionId());
        UUID id;
        try {
            id = UUID.fromString(view.id());
        } catch (IllegalArgumentException malformedId) {
            throw new Missing();
        }
        store.restore(scope, id, view);
    }

    public void closeProject(RequestScope scope) {
        if (scope.workspace().isEmpty()) throw new Invalid("Workspace required.");
        store.closeProject(scope);
    }

    private void require(SaveRequest request) {
        if (request == null || request.name() == null || request.name().isBlank() || request.sql() == null
                || request.connectionId() == null) {
            throw new Invalid("A saved query needs a name, a connection and SQL.");
        }
    }

    private CompiledQuery compile(RequestScope scope, String connectionId, String sql) {
        var target = databases.target(connectionId);
        try {
            return new QueryCompiler(catalogs.withSavedQueries(target, scope), target.dialect()).compile(sql);
        } catch (CompilationException e) {
            throw new InvalidSql(e);
        }
    }
}
