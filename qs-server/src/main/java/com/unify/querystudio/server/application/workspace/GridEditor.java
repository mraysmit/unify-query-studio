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
    public record Grid(DesignJson design, int lastColumn, Map<String, Object> layout, String description) {}
    public record GridCommand(UUID id, long revision, DesignJson seed, DesignEdits.Edit edit,
                              Map<String, Object> layout, String description) implements Editors.Mutation {}

    private final Editors editors;
    private final DesignService designs;

    @Inject
    public GridEditor(Editors editors, DesignService designs) {
        this.editors = editors;
        this.designs = designs;
    }

    public Editors.View edit(RequestScope scope, UUID id, GridCommand command) {
        if (command == null || command.id() == null || command.revision() < 0 || command.edit() == null)
            throw new Problem(Problem.Reason.INVALID_INPUT, "Supply a command ID, revision and edit.");
        var current = editors.get(scope, id);
        if (current.revision() != command.revision()) {
            var replay = editors.store.replay(scope, id, command);
            if (replay != null) return replay;
            throw Editors.stale();
        }
        if (current.prompt() != null) throw Editors.stale();
        // Seed only after an out-of-grid transition such as parsing SQL or adding a source.
        var prior = current.grid();
        var design = command.seed() != null ? command.seed() : prior == null ? null : prior.design();
        var edit = command.edit();
        int sequence = Math.max(prior == null ? 0 : prior.lastColumn(), edit.lastColumn() == null ? 0 : edit.lastColumn());
        var result = designs.edit(current.connectionId(),
                new DesignEdits.Request(current.revision(), design, edit.withLastColumn(sequence)), scope);
        var next = current;
        if (result.changed()) {
            for (var column : result.design().columns()) {
                if (column.id().matches("k[0-9]{1,9}")) sequence = Math.max(sequence, Integer.parseInt(column.id().substring(1)));
            }
            var grid = new Grid(result.design(), sequence,
                    command.layout() == null && prior != null ? prior.layout() : command.layout(),
                    command.description() == null && prior != null ? prior.description() : command.description());
            // A former SQL draft can no longer be saved until this grid has been compiled.
            next = new Editors.View(id, result.revision(), current.connectionId(), current.queryId(),
                    current.version(), current.name(), null, true, null, null, current.drift(), grid);
        }
        return editors.store.commit(scope, command, new Editors.Change(next, null));
    }
}
