package dev.mars.querystudio.server.application.workspace;

import dev.mars.querystudio.engine.compiler.FieldReference;
import dev.mars.querystudio.server.application.Problem;
import dev.mars.querystudio.server.application.connections.Targets;
import dev.mars.querystudio.server.application.design.DesignJson;
import dev.mars.querystudio.server.application.design.DesignService;
import dev.mars.querystudio.server.application.design.DiagnosticJson;
import dev.mars.querystudio.server.application.design.SqlService;
import dev.mars.querystudio.server.application.library.QueryData.QueryView;
import dev.mars.querystudio.server.application.library.RequestScope;
import dev.mars.querystudio.server.application.queries.SavedQueries;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

import static dev.mars.querystudio.server.application.Problem.Reason.*;

/**
 * One open query: a working copy with its own revision, independent of the library's versions and of the
 * other queries open in its workspace.
 */
@Singleton
public class Editors {
    /**
     * SAVE_AS writes the working copy as a new query. RENAMED moves it on to the version that a rename in the
     * library has just written.
     */
    public enum Action { NEW, SAVE, SAVE_AS, OPEN, RENAMED, CANCEL, DISCARD, REVERT_SQL }
    public enum Prompt { NAME, UNSAVED }
    public record PendingSql(String text, boolean baseDirty) {}
    public record Draft(String sql, Map<String, Object> layout, String description) {}
    public sealed interface Mutation permits Command, GridEditor.GridCommand {
        UUID id();
        long revision();
    }
    /** An editor is found only through the workspace that holds it. */
    public record Address(UUID workspace, UUID editor) {}
    /**
     * @param version for OPEN, an earlier version to open as unsaved work on the newest one
     * @param layout for SAVE, how the page shows the query. SAVE takes its SQL and description from the working copy.
     * @param outputAllFields for NEW and DISCARD, whether the empty query selects every field
     */
    public record Command(UUID id, long revision, Action action, String name, UUID decision, UUID queryId,
                          Integer version, Map<String, Object> layout, boolean outputAllFields) implements Mutation {
        public Command(UUID id, long revision, Action action, String name, UUID decision, UUID queryId) {
            this(id, revision, action, name, decision, queryId, null, null, false);
        }
    }
    /** A table or field that has changed in the database since the query was saved. {@code problem} is a Drift.Problem. */
    public record Drifted(List<String> table, String column, String problem, String savedType, String currentType) {}
    public record View(UUID id, long revision, String connectionId, UUID queryId, int version,
                       String name, Draft draft, boolean dirty, Prompt prompt, UUID decision, List<Drifted> drift,
                       GridEditor.Grid grid, PendingSql pendingSql) {
        static View blank(UUID id, String connectionId, boolean outputAllFields) {
            return new View(id, 0, connectionId, null, 0, null, null, false, null, null, List.of(), start(outputAllFields), null);
        }

        private static GridEditor.Grid start(boolean outputAllFields) {
            return outputAllFields ? GridEditor.Grid.blank(true) : null;
        }

        /** What the user calls it: its saved name, or the title of a design not saved yet. */
        public String title() {
            return name != null || grid == null ? name : grid.title();
        }

        private View next(UUID query, int version, String name, Draft draft, boolean dirty, Prompt prompt, GridEditor.Grid grid) {
            return new View(id, revision + 1, connectionId, query, version, name, draft, dirty,
                    prompt, prompt == null ? null : UUID.randomUUID(), dirty ? drift : List.of(), grid, dirty ? pendingSql : null);
        }

        private View ask(Prompt prompt) {
            return next(queryId, version, name, draft, dirty, prompt, grid);
        }

        private View empty(boolean outputAllFields) {
            return next(null, 0, null, null, false, null, start(outputAllFields));
        }
    }

    public static final class VersionConflict extends RuntimeException {
        public final QueryView current;
        public VersionConflict(QueryView current) { this.current = current; }
    }

    /** The grid cannot be saved until these problems are fixed. */
    public static final class InvalidDesign extends RuntimeException {
        public final List<DiagnosticJson> diagnostics;
        InvalidDesign(List<DiagnosticJson> diagnostics) {
            super(diagnostics.stream().map(DiagnosticJson::message).collect(Collectors.joining(" ")));
            this.diagnostics = diagnostics;
        }
    }

    /** An open query as SQL ready to run, with the parameter types the user declared. */
    public record Executable(String connectionId, String sql, Map<String, String> parameterTypes) {}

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
    private final DesignService designs;
    private final SqlService sql;

    @Inject
    public Editors(Store store, Targets targets, SavedQueries queries, DesignService designs, SqlService sql) {
        this.store = store;
        this.targets = targets;
        this.queries = queries;
        this.designs = designs;
        this.sql = sql;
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
        // The same decision can replace an editor with another version in one commit. A failed read keeps the draft.
        boolean replacing = current.prompt() == Prompt.UNSAVED && command.action() == Action.OPEN
                && current.queryId() != null && current.queryId().equals(command.queryId());
        if (current.prompt() != null && !replacing && command.action() != Action.CANCEL && command.action() != Action.SAVE
                && command.action() != Action.DISCARD) throw stale();
        return store.commit(scope, at, command, transition(scope, current, command));
    }

    Executable executable(RequestScope scope, Address at, long revision) {
        var view = get(scope, at);
        if (view.revision() != revision) throw stale();
        if (view.pendingSql() != null) throw new Problem(CONFLICT, "Apply or discard the unfinished SQL before running.");
        var draft = working(scope, view, null);
        var types = view.grid() == null ? declaredTypes(draft) : view.grid().design().declaredTypes();
        return new Executable(view.connectionId(), draft.sql(), types);
    }

    private Change transition(RequestScope scope, View v, Command c) {
        boolean copy = c.action() == Action.SAVE_AS;
        if (copy || c.action() == Action.SAVE) {
            if (v.pendingSql() != null) throw new Problem(CONFLICT, "Apply or discard the unfinished SQL before saving.");
            var draft = working(scope, v, c.layout());
            String name = c.name() != null ? c.name().strip() : copy ? null : v.name();
            if (name == null || name.isBlank()) {
                if (copy || v.prompt() == Prompt.NAME) throw invalid("Enter a query name.");
                return new Change(v.ask(Prompt.NAME), null);
            }
            if (name.length() > 255) throw invalid("The query name is too long.");
            var refs = queries.references(scope, v.connectionId(), draft.sql());
            boolean first = copy || v.queryId() == null;
            return new Change(v.next(first ? UUID.randomUUID() : v.queryId(), first ? 1 : v.version() + 1,
                    name, draft, false, null, v.grid()), refs);
        }
        View next = switch (c.action()) {
            case NEW -> v.dirty() ? v.ask(Prompt.UNSAVED) : v.empty(c.outputAllFields());
            case DISCARD -> {
                if (v.prompt() != Prompt.UNSAVED) throw stale();
                yield v.empty(c.outputAllFields());
            }
            case CANCEL -> {
                if (v.prompt() == null) throw stale();
                yield v.ask(null);
            }
            case REVERT_SQL -> {
                if (v.pendingSql() == null) throw stale();
                boolean dirty = v.pendingSql().baseDirty();
                yield new View(v.id(), v.revision() + 1, v.connectionId(), v.queryId(), v.version(),
                        v.name(), v.draft(), dirty, null, null, v.drift(), v.grid(), null);
            }
            case OPEN -> {
                if (v.dirty() && v.prompt() != Prompt.UNSAVED) throw new Problem(CONFLICT, "Resolve the unsaved query first.");
                if (c.queryId() == null) throw invalid("Choose a query.");
                yield open(scope, v.empty(false), c.queryId(), c.version());
            }
            case RENAMED -> renamed(scope, v);
            case SAVE, SAVE_AS -> throw new IllegalStateException();
        };
        return new Change(next, null);
    }

    /** What the server holds, as the SQL it means: the design compiled, or the text of a query only SQL can show. */
    private Draft working(RequestScope scope, View v, Map<String, Object> layout) {
        var grid = v.grid();
        if (grid == null) {
            var draft = v.draft();
            if (draft == null || draft.sql() == null || draft.sql().isBlank())
                throw invalid("Add a field or enter SQL first.");
            return layout == null ? draft : new Draft(draft.sql(), layout, draft.description());
        }
        String sql;
        if (grid.sqlOnly() != null) sql = grid.sqlOnly().sql();
        else {
            var compiled = designs.compileWorking(v.connectionId(), null, grid.design(), scope);
            if (!compiled.valid()) throw new InvalidDesign(compiled.answer().diagnostics());
            sql = compiled.answer().canonicalSql();
        }
        return new Draft(sql, layout == null ? grid.layout() : layout, grid.description());
    }

    /** A rename writes a version of its own. Unsaved changes stay, and the next save follows that version. */
    private View renamed(RequestScope scope, View v) {
        var versions = v.queryId() == null ? List.<QueryView>of() : queries.versions(scope, v.queryId());
        var latest = versions.isEmpty() ? null : versions.getFirst();
        if (latest == null || latest.version() != v.version() + 1 || !sameContent(latest, versions.get(1)))
            throw new Problem(CONFLICT, "The saved query has changed.");
        var g = v.grid();
        var grid = g == null ? null : new GridEditor.Grid(g.design(), g.lastColumn(), g.layout(), g.description(), null, g.sqlOnly());
        return v.next(v.queryId(), latest.version(), latest.name(), v.draft(), v.dirty(), null, grid);
    }

    private static boolean sameContent(QueryView a, QueryView b) {
        return a.sql().equals(b.sql()) && Objects.equals(a.layout(), b.layout());
    }

    /** The saved query, unchanged, in place of whatever was open. An earlier version is unsaved work on the newest. */
    View open(RequestScope scope, View blank, UUID query, Integer version) {
        QueryView saved = queries.get(scope, query);
        if (!blank.connectionId().equals(saved.connectionId())) throw new Problem(NOT_FOUND, "Query unavailable.");
        var content = version == null ? saved : queries.versions(scope, query).stream().filter(v -> v.version() == version)
                .findFirst().orElseThrow(() -> new Problem(NOT_FOUND, "Version " + version + " is no longer available."));
        var draft = new Draft(content.sql(), content.layout(), content.description());
        var drift = saved.drift() == null ? List.<Drifted>of() : saved.drift().stream().map(c -> new Drifted(c.table(), c.column(),
                c.problem().name(), c.savedType(), c.currentType())).toList();
        return new View(blank.id(), blank.revision(), blank.connectionId(), UUID.fromString(saved.id()), saved.version(),
                content.name(), draft, version != null, null, null, drift, grid(scope, blank.connectionId(), draft), null);
    }

    /** SQL from a file, as a query not saved yet. */
    View imported(RequestScope scope, View blank, String text) {
        var draft = new Draft(text, null, null);
        return new View(blank.id(), blank.revision(), blank.connectionId(), null, 0, null, draft, true, null, null,
                List.of(), grid(scope, blank.connectionId(), draft), null);
    }

    private static Map<String, Object> layout(Draft draft) {
        return draft.layout() == null ? Map.of() : draft.layout();
    }

    /** The parameter types saved in the layout, beside the SQL. */
    private static Map<String, String> declaredTypes(Draft draft) {
        var types = new LinkedHashMap<String, String>();
        if (layout(draft).get("parameters") instanceof Map<?, ?> declared)
            declared.forEach((name, type) -> { if (type instanceof String t) types.put(name.toString(), t); });
        return types;
    }

    /** The grid an edit starts from. Work stored before each open query kept its grid has only SQL. */
    GridEditor.Grid held(RequestScope scope, View v) {
        if (v.grid() != null) return v.grid();
        return v.draft() == null ? GridEditor.Grid.blank(false) : grid(scope, v.connectionId(), v.draft());
    }

    /** SQL the user wrote, in place of the design. The declared parameter types are the user's too, so they stay. */
    GridEditor.Grid replaced(RequestScope scope, String connection, GridEditor.Grid prior, String text) {
        var parsed = sql.parseWorking(connection, new SqlService.WorkingText(text, prior.lastColumn()), scope);
        if (parsed.design() == null && parsed.reason() == null) throw new InvalidDesign(parsed.diagnostics());
        var design = parsed.design() == null ? prior.design() : parsed.design().withSaved(prior.design().declaredTypes(), false);
        return new GridEditor.Grid(design, parsed.lastColumn(), prior.layout(), prior.description(), prior.title(),
                parsed.design() == null ? new GridEditor.SqlOnly(text, parsed.reason()) : null);
    }

    /** The grid that SQL and its saved layout mean, or the text alone when no grid can show it. */
    private GridEditor.Grid grid(RequestScope scope, String connection, Draft draft) {
        var parsed = sql.parseWorking(connection, new SqlService.WorkingText(draft.sql(), 0), scope);
        var layout = layout(draft);
        if (parsed.design() == null) {
            String reason = parsed.reason() != null ? parsed.reason()
                    : parsed.diagnostics().stream().map(DiagnosticJson::message).collect(Collectors.joining(" "));
            return new GridEditor.Grid(DesignJson.blank(false), 0, layout, draft.description(), null,
                    new GridEditor.SqlOnly(draft.sql(), reason));
        }
        var design = parsed.design().withSaved(declaredTypes(draft), Boolean.TRUE.equals(layout.get("headingsFromData")));
        return new GridEditor.Grid(design, parsed.lastColumn(), layout, draft.description(), null, null);
    }

    private static Problem invalid(String message) { return new Problem(INVALID_INPUT, message); }
    public static Problem stale() { return new Problem(CONFLICT, "The editor changed. Reload the current revision."); }
}
