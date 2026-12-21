package com.unify.querystudio.server.application.workspace;

import com.unify.querystudio.server.application.Problem;
import com.unify.querystudio.server.application.design.DesignEdits;
import com.unify.querystudio.server.application.design.DesignJson;
import com.unify.querystudio.server.application.design.DesignService;
import com.unify.querystudio.server.application.library.RequestScope;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Serializes grid and File commands against the same durable editor revision. */
@Singleton
public final class GridEditor {
    public record SqlOnly(String sql, String reason) {}
    public record Grid(DesignJson design, int lastColumn, Map<String, Object> layout, String description,
                       String title, SqlOnly sqlOnly, DesignEdits.Card added) {
        public Grid(DesignJson design, int lastColumn, Map<String, Object> layout, String description,
                    String title, SqlOnly sqlOnly) {
            this(design, lastColumn, layout, description, title, sqlOnly, null);
        }
    }
    public record Checkpoint(UUID id, long revision, Grid grid, String pendingSql) implements Editors.Mutation {
        public Checkpoint(UUID id, long revision, Grid grid) {
            this(id, revision, grid, null);
        }
    }
    public record GridCommand(UUID id, long revision, DesignJson seed, DesignEdits.Edit edit,
                              Map<String, Object> layout, String description) implements Editors.Mutation {}

    private final Editors editors;
    private final DesignService designs;

    @Inject
    public GridEditor(Editors editors, DesignService designs) {
        this.editors = editors;
        this.designs = designs;
    }

    /** A validated working copy, independent of saved SQL and library history. */
    public Editors.View checkpoint(RequestScope scope, UUID id, Checkpoint command) {
        if (command == null || command.grid() == null)
            throw new Problem(Problem.Reason.INVALID_INPUT, "Supply a draft.");
        return update(scope, id, command, current -> {
            var grid = command.grid();
            DesignEdits.validate(grid.design(), grid.lastColumn());
            if (grid.title() != null && grid.title().length() > 255)
                throw new Problem(Problem.Reason.INVALID_INPUT, "The query name is too long.");
            if (grid.sqlOnly() != null && (grid.sqlOnly().sql() == null || grid.sqlOnly().sql().isBlank()))
                throw new Problem(Problem.Reason.INVALID_INPUT, "Supply SQL for the SQL-only draft.");
            return grid;
        });
    }

    public Editors.View edit(RequestScope scope, UUID id, GridCommand command) {
        if (command == null || command.edit() == null)
            throw new Problem(Problem.Reason.INVALID_INPUT, "Supply a grid edit.");
        return update(scope, id, command, current -> {
            var prior = current.grid();
            var design = command.seed() != null ? command.seed() : prior == null ? null : prior.design();
            var edit = command.edit();
            if (design == null && edit.action() == DesignEdits.Action.ADD_SOURCE)
                design = new DesignJson(List.of(), List.of(), List.of(), List.of(Map.of(), Map.of()), false,
                        false, null, false, Map.of(), null, false, false, List.of());
            int sequence = Math.max(prior == null ? 0 : prior.lastColumn(), edit.lastColumn() == null ? 0 : edit.lastColumn());
            var result = designs.edit(current.connectionId(),
                    new DesignEdits.Request(current.revision(), design, edit.withLastColumn(sequence)), scope);
            if (!result.changed()) return prior;
            var layout = command.layout() == null && prior != null ? prior.layout() : command.layout();
            return new Grid(result.design(), sequence, sourceLayout(layout, edit, result.added()),
                    command.description() == null && prior != null ? prior.description() : command.description(),
                    prior == null ? null : prior.title(), null, result.added());
        });
    }

    private static Map<String, Object> sourceLayout(Map<String, Object> layout, DesignEdits.Edit edit, DesignEdits.Card card) {
        if (card == null && edit.action() != DesignEdits.Action.RENAME_SOURCE
                && edit.action() != DesignEdits.Action.REMOVE_SOURCE) return layout;
        var result = layout == null ? new LinkedHashMap<String, Object>() : new LinkedHashMap<>(layout);
        var sources = new LinkedHashMap<String, Object>();
        if (result.get("sources") instanceof Map<?, ?> places)
            places.forEach((alias, position) -> sources.put(alias.toString(), position));
        if (card != null) {
            sources.remove(card.alias());
            if (edit.add().x() != null) sources.put(card.alias(), Map.of("x", edit.add().x(), "y", edit.add().y()));
        } else {
            var place = sources.remove(edit.source());
            if (place != null && edit.action() == DesignEdits.Action.RENAME_SOURCE) sources.put(edit.text(), place);
        }
        result.put("sources", sources);
        return result;
    }

    // Card metadata belongs to the reply only. Reloads and duplicate deliveries resolve it in the caller's scope.
    private static Editors.View withCard(Editors.View view, DesignEdits.Card card) {
        var g = view.grid();
        var grid = new Grid(g.design(), g.lastColumn(), g.layout(), g.description(), g.title(), g.sqlOnly(), card);
        return new Editors.View(view.id(), view.revision(), view.connectionId(), view.queryId(), view.version(),
                view.name(), view.draft(), view.dirty(), view.prompt(), view.decision(), view.drift(), grid, view.pendingSql());
    }

    private Editors.View update(RequestScope scope, UUID id, Editors.Mutation command,
                                java.util.function.Function<Editors.View, Grid> transition) {
        if (command.id() == null || command.revision() < 0)
            throw new Problem(Problem.Reason.INVALID_INPUT, "Supply a command ID and revision.");
        var current = editors.get(scope, id);
        if (current.revision() != command.revision()) {
            var replay = editors.store.replay(scope, id, command);
            if (replay != null) {
                if (command instanceof GridCommand c && c.edit().action() == DesignEdits.Action.ADD_SOURCE)
                    return withCard(replay, designs.card(replay.connectionId(), replay.grid().design().sources().getLast(), scope));
                return replay;
            }
            throw Editors.stale();
        }
        if (current.prompt() != null) throw Editors.stale();
        var grid = transition.apply(current);
        var pending = current.pendingSql();
        if (command instanceof Checkpoint snapshot) {
            boolean baseDirty = pending == null ? current.dirty() : pending.baseDirty();
            pending = snapshot.pendingSql() == null ? null : new Editors.PendingSql(snapshot.pendingSql(), baseDirty);
        } else if (pending != null && grid != null && !grid.equals(current.grid())) {
            pending = new Editors.PendingSql(pending.text(), true);
        }
        var next = current;
        if (grid != null && (!grid.equals(current.grid()) || !java.util.Objects.equals(pending, current.pendingSql()))) {
            int sequence = grid.lastColumn();
            for (var column : grid.design().columns()) {
                if (column.id().matches("k[0-9]{1,9}")) sequence = Math.max(sequence, Integer.parseInt(column.id().substring(1)));
            }
            var stored = new Grid(grid.design(), sequence, grid.layout(), grid.description(), grid.title(), grid.sqlOnly());
            // Unfinished text is never eligible for Save. Keep a clean saved draft available for Escape.
            next = new Editors.View(id, current.revision() + 1, current.connectionId(), current.queryId(),
                    current.version(), current.name(), pending != null && !pending.baseDirty() ? current.draft() : null,
                    true, null, null, current.drift(), stored, pending);
        }
        var committed = editors.store.commit(scope, command, new Editors.Change(next, null));
        return command instanceof GridCommand && grid != null && grid.added() != null
                ? withCard(committed, grid.added()) : committed;
    }
}
