package com.unify.querystudio.server.application.workspace;

import com.unify.querystudio.server.application.Problem;
import com.unify.querystudio.server.application.connections.Targets;
import com.unify.querystudio.server.application.library.RequestScope;
import com.unify.querystudio.server.application.preview.Runs;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import java.util.List;
import java.util.UUID;

import static com.unify.querystudio.server.application.Problem.Reason.*;

/**
 * One database in one library, with any number of queries open. Only opening and closing change a
 * workspace's revision, so work in one query never conflicts with work in another.
 */
@Singleton
public class Workspaces {
    /** What a tab shows. {@code name} is null until the query has one. */
    public record Summary(UUID id, long revision, String name, UUID queryId, boolean dirty) {}
    /** The open queries, in tab order. */
    public record View(UUID id, long revision, String connectionId, String project, List<Summary> editors) {}
    /** Open an empty query, which can select every field, a saved one, or SQL the user imported. */
    public record Open(UUID id, long revision, UUID queryId, String sql, boolean outputAllFields) {
        public Open(UUID id, long revision, UUID queryId, String sql) {
            this(id, revision, queryId, sql, false);
        }
    }
    public record Opened(View workspace, Editors.View editor) {}
    /** One query to close, as the user last saw it. {@code discard}: they agreed to lose its changes. */
    public record Closing(UUID editor, long revision, boolean discard) {}
    public record Close(UUID id, long revision, List<Closing> editors) {}
    /** Everything listed was closed, or nothing was and {@code unsaved} says what still needs an answer. */
    public record Closed(View workspace, List<Summary> unsaved) {}

    /** Each write checks for a repeated command, then the revision, under the workspace's lock. */
    public interface Store {
        void create(RequestScope scope, UUID id, String connectionId);
        View workspace(RequestScope scope, UUID id);
        /** Most recently used first. */
        List<View> workspaces(RequestScope scope);
        /** Returns the editor that already has the query open, if there is one. */
        Opened open(RequestScope scope, UUID workspace, Open command, Editors.View initial);
        Closed close(RequestScope scope, UUID workspace, Close command);
    }

    private final Store store;
    private final Targets targets;
    private final Editors editors;
    private final Runs runs;

    @Inject
    public Workspaces(Store store, Targets targets, Editors editors, Runs runs) {
        this.store = store;
        this.targets = targets;
        this.editors = editors;
        this.runs = runs;
    }

    public View start(RequestScope scope, String connectionId) {
        if (connectionId == null || connectionId.isBlank()) throw invalid("Choose a database.");
        targets.target(scope, connectionId);
        var id = UUID.randomUUID();
        store.create(scope, id, connectionId);
        return store.workspace(scope, id);
    }

    public View get(RequestScope scope, UUID id) {
        var found = store.workspace(scope, id);
        targets.target(scope, found.connectionId());
        return found;
    }

    /** Unexpired workspaces on the databases this user may still use. */
    public List<View> list(RequestScope scope) {
        var usable = targets.usable(scope);
        return store.workspaces(scope).stream().filter(w -> usable.contains(w.connectionId())).toList();
    }

    public Opened open(RequestScope scope, UUID workspace, Open command) {
        if (command == null || command.id() == null || command.revision() < 0)
            throw invalid("A command ID and revision are required.");
        if (command.sql() != null && (command.queryId() != null || command.sql().isBlank()))
            throw invalid("Open a saved query or supply SQL, not both.");
        String connection = get(scope, workspace).connectionId();
        var blank = Editors.View.blank(UUID.randomUUID(), connection, command.outputAllFields());
        var initial = command.queryId() != null ? editors.open(scope, blank, command.queryId(), null)
                : command.sql() != null ? editors.imported(scope, blank, command.sql()) : blank;
        return store.open(scope, workspace, command, initial);
    }

    public Closed close(RequestScope scope, UUID workspace, Close command) {
        if (command == null || command.id() == null || command.revision() < 0 || command.editors() == null
                || command.editors().isEmpty() || command.editors().stream().anyMatch(e -> e == null || e.editor() == null)
                || command.editors().stream().map(Closing::editor).distinct().count() != command.editors().size())
            throw invalid("A command ID, a revision and the queries to close are required.");
        get(scope, workspace);
        var closed = store.close(scope, workspace, command);
        // Nobody is left to see the rows of a query that has been closed.
        if (closed.unsaved().isEmpty()) command.editors().forEach(e -> runs.stop(e.editor()));
        return closed;
    }

    private static Problem invalid(String message) { return new Problem(INVALID_INPUT, message); }
}
