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
import java.util.Objects;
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

        static Grid blank(boolean outputAllFields) {
            return new Grid(DesignJson.blank(outputAllFields), 0, null, null, null, null);
        }
    }
    /**
     * One change to an open query. It names only what changed: a design edit, or SQL in place of the design;
     * unfinished SQL; the layout; the title; the description.
     */
    public record GridCommand(UUID id, long revision, DesignEdits.Edit edit, String sql, String pendingSql,
                              Map<String, Object> layout, String title, String description) implements Editors.Mutation {}

    private final Editors editors;
    private final DesignService designs;

    @Inject
    public GridEditor(Editors editors, DesignService designs) {
        this.editors = editors;
        this.designs = designs;
    }

    public Editors.View edit(RequestScope scope, Editors.Address at, GridCommand command) {
        validate(command);
        var current = editors.get(scope, at);
        if (current.revision() != command.revision()) return replayed(scope, at, command);
        if (current.prompt() != null) throw Editors.stale();
        var prior = editors.held(scope, current);
        var grid = change(scope, current, prior, command);
        boolean changed = !grid.equals(prior);
        var pending = pending(current, command, changed);
        var next = current;
        if (changed || !Objects.equals(pending, current.pendingSql())) {
            int sequence = grid.design().sequence(grid.lastColumn());
            var stored = new Grid(grid.design(), sequence, grid.layout(), grid.description(), grid.title(), grid.sqlOnly());
            // Unfinished text is never eligible for Save. Keep a clean saved draft available for Escape.
            next = new Editors.View(current.id(), current.revision() + 1, current.connectionId(), current.queryId(),
                    current.version(), current.name(), pending != null && !pending.baseDirty() ? current.draft() : null,
                    true, null, null, current.drift(), stored, pending);
        }
        var committed = editors.store.commit(scope, at, command, new Editors.Change(next, null));
        return grid.added() == null ? committed : withCard(committed, grid.added());
    }

    private static void validate(GridCommand c) {
        if (c == null || c.id() == null || c.revision() < 0) throw invalid("Supply a command ID and revision.");
        if (c.edit() == null && c.sql() == null && c.pendingSql() == null && c.layout() == null && c.title() == null
                && c.description() == null) throw invalid("Supply a change.");
        if (c.sql() != null && (c.edit() != null || c.pendingSql() != null))
            throw invalid("SQL replaces the design. Send other changes separately.");
        if (c.sql() != null && c.sql().isBlank()) throw invalid("Enter SQL first.");
        if (c.title() != null && c.title().length() > 255) throw invalid("The query name is too long.");
    }

    private Editors.View replayed(RequestScope scope, Editors.Address at, GridCommand command) {
        var replay = editors.store.replay(scope, at, command);
        if (replay == null) throw Editors.stale();
        if (command.edit() != null && command.edit().action() == DesignEdits.Action.ADD_SOURCE
                && replay.revision() == command.revision() + 1)
            return withCard(replay, designs.card(replay.connectionId(), replay.grid().design().sources().getLast(), scope));
        return replay;
    }

    private Grid change(RequestScope scope, Editors.View current, Grid prior, GridCommand c) {
        var base = new Grid(prior.design(), prior.lastColumn(), c.layout() == null ? prior.layout() : c.layout(),
                c.description() == null ? prior.description() : c.description(),
                c.title() == null ? prior.title() : c.title(), prior.sqlOnly());
        if (c.sql() != null) return editors.replaced(scope, current.connectionId(), base, c.sql());
        var edit = c.edit();
        if (edit == null) return base;
        int sequence = Math.max(prior.lastColumn(), edit.lastColumn() == null ? 0 : edit.lastColumn());
        var result = designs.edit(current.connectionId(),
                new DesignEdits.Request(current.revision(), prior.design(), edit.withLastColumn(sequence)), scope);
        // An edit that leaves the design as it was changes nothing at all.
        return !result.changed() ? prior : new Grid(result.design(), result.lastColumn(),
                sourceLayout(base.layout(), edit, result.added()), base.description(), base.title(), null, result.added());
    }

    private static Editors.PendingSql pending(Editors.View current, GridCommand c, boolean changed) {
        var pending = current.pendingSql();
        if (c.sql() != null) return null;
        boolean dirty = pending == null ? current.dirty() : pending.baseDirty();
        if (c.pendingSql() != null) return new Editors.PendingSql(c.pendingSql(), dirty);
        return pending == null ? null : new Editors.PendingSql(pending.text(), dirty || changed);
    }

    private static Problem invalid(String message) { return new Problem(Problem.Reason.INVALID_INPUT, message); }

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
}
