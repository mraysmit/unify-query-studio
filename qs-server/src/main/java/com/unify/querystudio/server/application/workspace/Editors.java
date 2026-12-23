package com.unify.querystudio.server.application.workspace;

import com.unify.querystudio.compiler.FieldReference;
import com.unify.querystudio.server.application.Problem;
import com.unify.querystudio.server.application.connections.Targets;
import com.unify.querystudio.server.application.library.QueryData.QueryView;
import com.unify.querystudio.server.application.library.RequestScope;
import com.unify.querystudio.server.application.queries.SavedQueries;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static com.unify.querystudio.server.application.Problem.Reason.*;

/**
 * One open query: a working copy with its own revision, independent of the library's versions and of the
 * other queries open in its workspace.
 */
@Singleton
public class Editors {
    public enum Action { NEW, EDIT, SAVE, OPEN, CANCEL, DISCARD, REVERT_SQL }
    public enum Prompt { NAME, UNSAVED }
    public record PendingSql(String text, boolean baseDirty) {}
    public record Draft(String sql, Map<String, Object> layout, String description) {}
    public sealed interface Mutation permits Command, GridEditor.GridCommand, GridEditor.Checkpoint {
        UUID id();
        long revision();
    }
    /** An editor is found only through the workspace that holds it. */
    public record Address(UUID workspace, UUID editor) {}
    public record Command(UUID id, long revision, Action action, Draft draft, String name,
                          UUID decision, UUID queryId) implements Mutation {}
    /** A table or field that has changed in the database since the query was saved. {@code problem} is a Drift.Problem. */
    public record Drifted(List<String> table, String column, String problem, String savedType, String currentType) {}
    public record View(UUID id, long revision, String connectionId, UUID queryId, int version,
                       String name, Draft draft, boolean dirty, Prompt prompt, UUID decision, List<Drifted> drift,
                       GridEditor.Grid grid, PendingSql pendingSql) {
        static View blank(UUID id, String connectionId) {
            return new View(id, 0, connectionId, null, 0, null, null, false, null, null, List.of(), null, null);
        }

        /** The saved query, unchanged, in place of whatever was open. */
        View of(QueryView saved) {
            return new View(id, revision, connectionId, UUID.fromString(saved.id()), saved.version(), saved.name(),
                    new Draft(saved.sql(), saved.layout(), saved.description()), false, null, null,
                    saved.drift() == null ? List.of() : saved.drift().stream().map(c -> new Drifted(c.table(), c.column(),
                            c.problem().name(), c.savedType(), c.currentType())).toList(), null, null);
        }

        View imported(String sql) {
            return new View(id, revision, connectionId, null, 0, null, new Draft(sql, null, null), true,
                    null, null, List.of(), null, null);
        }

        /** What the user calls it: its saved name, or the title of a design not saved yet. */
        public String title() {
            return name != null || grid == null ? name : grid.title();
        }

        private View next(UUID query, int version, String name, Draft draft, boolean dirty, Prompt prompt) {
            return new View(id, revision + 1, connectionId, query, version, name, draft, dirty,
                    prompt, prompt == null ? null : UUID.randomUUID(), dirty ? drift : List.of(), dirty ? grid : null, dirty ? pendingSql : null);
        }

        private View ask(Prompt prompt) {
            return next(queryId, version, name, draft, dirty, prompt);
        }

        private View empty() {
            return next(null, 0, null, null, false, null);
        }
    }

    public static final class VersionConflict extends RuntimeException {
        public final QueryView current;
        public VersionConflict(QueryView current) { this.current = current; }
    }

    public record Change(View next, List<FieldReference> saveReferences) {}
    public interface Store {
        View read(RequestScope scope, Address at);
        /** The current state if this command has already committed, however long ago; otherwise null. */
        View replay(RequestScope scope, Address at, Mutation command);
        View commit(RequestScope scope, Address at, Mutation command, Change change);
    }

    final Store store;
    private final Targets targets;
    private final SavedQueries queries;

    @Inject
    public Editors(Store store, Targets targets, SavedQueries queries) {
        this.store = store;
        this.targets = targets;
        this.queries = queries;
    }

    public View get(RequestScope scope, Address at) {
        View current = store.read(scope, at);
        targets.target(scope, current.connectionId());
        return current;
    }

    public View apply(RequestScope scope, Address at, Command command) {
        if (command == null || command.id() == null || command.action() == null || command.revision() < 0)
            throw invalid("A command ID, action and revision are required.");
        var current = get(scope, at);
        if (command.revision() != current.revision()) {
            var replay = store.replay(scope, at, command);
            if (replay != null) return replay;
            throw stale();
        }
        if (!Objects.equals(current.decision(), command.decision())) throw stale();
        if (current.prompt() != null && command.action() != Action.CANCEL && command.action() != Action.SAVE
                && command.action() != Action.DISCARD) throw stale();
        return store.commit(scope, at, command, transition(scope, current, command));
    }

    private Change transition(RequestScope scope, View v, Command c) {
        if (v.pendingSql() != null && (c.action() == Action.SAVE || c.action() == Action.EDIT))
            throw new Problem(CONFLICT, "Apply or discard the unfinished SQL before saving.");
        if (c.action() == Action.SAVE) {
            if (v.draft() == null || v.draft().sql() == null || v.draft().sql().isBlank())
                throw invalid("Add a field or enter SQL before saving.");
            String name = c.name() == null ? v.name() : c.name().strip();
            if (name == null || name.isBlank()) {
                if (v.prompt() == Prompt.NAME) throw invalid("Enter a query name.");
                return new Change(v.ask(Prompt.NAME), null);
            }
            if (name.length() > 255) throw invalid("The query name is too long.");
            var refs = queries.references(scope, v.connectionId(), v.draft().sql());
            return new Change(v.next(v.queryId() == null ? UUID.randomUUID() : v.queryId(),
                    v.version() + 1, name, v.draft(), false, null), refs);
        }
        View next = switch (c.action()) {
            case NEW -> v.dirty() ? v.ask(Prompt.UNSAVED) : v.empty();
            case DISCARD -> {
                if (v.prompt() != Prompt.UNSAVED) throw stale();
                yield v.empty();
            }
            case CANCEL -> {
                if (v.prompt() == null) throw stale();
                yield v.ask(null);
            }
            case REVERT_SQL -> {
                if (v.pendingSql() == null) throw stale();
                boolean dirty = v.pendingSql().baseDirty();
                yield new View(v.id(), v.revision() + 1, v.connectionId(), v.queryId(), v.version(),
                        v.name(), v.draft(), dirty, null, null, v.drift(), dirty ? v.grid() : null, null);
            }
            case EDIT -> {
                if (c.draft() == null || c.draft().sql() == null) throw invalid("A draft is required.");
                yield v.next(v.queryId(), v.version(), v.name(), c.draft(), true, null);
            }
            case OPEN -> {
                if (v.dirty()) throw new Problem(CONFLICT, "Resolve the unsaved query first.");
                if (c.queryId() == null) throw invalid("Choose a query.");
                yield v.empty().of(saved(queries, scope, v.connectionId(), c.queryId()));
            }
            case SAVE -> throw new IllegalStateException();
        };
        return new Change(next, null);
    }

    static QueryView saved(SavedQueries queries, RequestScope scope, String connectionId, UUID id) {
        QueryView saved = queries.get(scope, id);
        if (!connectionId.equals(saved.connectionId())) throw new Problem(NOT_FOUND, "Query unavailable.");
        return saved;
    }

    private static Problem invalid(String message) { return new Problem(INVALID_INPUT, message); }
    public static Problem stale() { return new Problem(CONFLICT, "The editor changed. Reload the current revision."); }
}
