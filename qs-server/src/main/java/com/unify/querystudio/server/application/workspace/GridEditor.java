package com.unify.querystudio.server.application.workspace;

import com.unify.querystudio.server.application.Problem;
import com.unify.querystudio.server.application.design.DesignEdits;
import com.unify.querystudio.server.application.design.DesignJson;
import com.unify.querystudio.server.application.design.DesignService;
import com.unify.querystudio.server.application.library.RequestScope;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import java.util.Map;
import java.util.UUID;

/** Serializes grid and File commands against the same durable editor revision. */
@Singleton
public final class GridEditor {
    public record SqlOnly(String sql, String reason) {}
    public record Grid(DesignJson design, int lastColumn, Map<String, Object> layout, String description,
                       String title, SqlOnly sqlOnly) {}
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
            int sequence = Math.max(prior == null ? 0 : prior.lastColumn(), edit.lastColumn() == null ? 0 : edit.lastColumn());
            var result = designs.edit(current.connectionId(),
                    new DesignEdits.Request(current.revision(), design, edit.withLastColumn(sequence)), scope);
            if (!result.changed()) return prior;
            return new Grid(result.design(), sequence,
                    command.layout() == null && prior != null ? prior.layout() : command.layout(),
                    command.description() == null && prior != null ? prior.description() : command.description(),
                    prior == null ? null : prior.title(), null);
        });
    }

    private Editors.View update(RequestScope scope, UUID id, Editors.Mutation command,
                                java.util.function.Function<Editors.View, Grid> transition) {
        if (command.id() == null || command.revision() < 0)
            throw new Problem(Problem.Reason.INVALID_INPUT, "Supply a command ID and revision.");
        var current = editors.get(scope, id);
        if (current.revision() != command.revision()) {
            var replay = editors.store.replay(scope, id, command);
            if (replay != null) return replay;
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
        return editors.store.commit(scope, command, new Editors.Change(next, null));
    }
}
