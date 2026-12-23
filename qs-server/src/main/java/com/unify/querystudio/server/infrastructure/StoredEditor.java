package com.unify.querystudio.server.infrastructure;

import com.unify.querystudio.server.application.design.DesignJson;
import com.unify.querystudio.server.application.workspace.Editors;
import com.unify.querystudio.server.application.workspace.GridEditor;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * An open query as {@code query_editor.state} holds it. These names are stored data: renaming or
 * removing one, or changing what it means, needs a new {@link #FORMAT} and a reader for the old one.
 */
record StoredEditor(UUID id, long revision, String connectionId, UUID queryId, int version, String name, Draft draft,
                    boolean dirty, Editors.Prompt prompt, UUID decision, List<Change> drift, Grid grid, PendingSql pendingSql) {
    static final int FORMAT = 1;

    record Draft(String sql, Map<String, Object> layout, String description) {}
    record PendingSql(String text, boolean baseDirty) {}
    record Change(List<String> table, String column, String problem, String savedType, String currentType) {}
    record SqlOnly(String sql, String reason) {}
    record Grid(Design design, int lastColumn, Map<String, Object> layout, String description, String title, SqlOnly sqlOnly) {}
    record Source(String alias, List<String> table) {}
    record End(String source, String column) {}
    record Join(String type, End left, End right) {}
    record Column(String id, String table, String field, String expression, String alias, String total, String sort,
                  Boolean show, String crosstab) {}
    record Design(List<Source> sources, List<Join> joins, List<Column> columns, List<Map<String, String>> criteria,
                  Boolean totals, Boolean uniqueValues, Integer topValues, Boolean outputAllFields,
                  Map<String, String> parameterTypes, BigDecimal topPercent, Boolean uniqueRecords, Boolean crosstab,
                  List<String> columnHeadings) {}

    static StoredEditor from(Editors.View v) {
        var draft = v.draft();
        var pending = v.pendingSql();
        return new StoredEditor(v.id(), v.revision(), v.connectionId(), v.queryId(), v.version(), v.name(),
                draft == null ? null : new Draft(draft.sql(), draft.layout(), draft.description()), v.dirty(), v.prompt(),
                v.decision(), v.drift().stream().map(c ->
                        new Change(c.table(), c.column(), c.problem(), c.savedType(), c.currentType())).toList(),
                v.grid() == null ? null : from(v.grid()), pending == null ? null : new PendingSql(pending.text(), pending.baseDirty()));
    }

    private static Grid from(GridEditor.Grid g) {
        var d = g.design();
        var only = g.sqlOnly();
        return new Grid(new Design(d.sources().stream().map(s -> new Source(s.alias(), s.table())).toList(),
                d.joins().stream().map(j -> new Join(j.type(), from(j.left()), from(j.right()))).toList(),
                d.columns().stream().map(c -> new Column(c.id(), c.table(), c.field(), c.expression(), c.alias(), c.total(),
                        c.sort(), c.show(), c.crosstab())).toList(),
                d.criteria(), d.totals(), d.uniqueValues(), d.topValues(), d.outputAllFields(), d.parameterTypes(),
                d.topPercent(), d.uniqueRecords(), d.crosstab(), d.columnHeadings()),
                g.lastColumn(), g.layout(), g.description(), g.title(), only == null ? null : new SqlOnly(only.sql(), only.reason()));
    }

    private static End from(DesignJson.EndJson end) { return new End(end.source(), end.column()); }
    private static DesignJson.EndJson end(End end) { return new DesignJson.EndJson(end.source(), end.column()); }

    Editors.View view() {
        return new Editors.View(id, revision, connectionId, queryId, version, name,
                draft == null ? null : new Editors.Draft(draft.sql(), draft.layout(), draft.description()), dirty, prompt, decision,
                drift == null ? List.of() : drift.stream().map(c ->
                        new Editors.Drifted(c.table(), c.column(), c.problem(), c.savedType(), c.currentType())).toList(),
                grid == null ? null : openGrid(), pendingSql == null ? null : new Editors.PendingSql(pendingSql.text(), pendingSql.baseDirty()));
    }

    private GridEditor.Grid openGrid() {
        var d = grid.design();
        var only = grid.sqlOnly();
        return new GridEditor.Grid(new DesignJson(d.sources().stream().map(s -> new DesignJson.SourceJson(s.alias(), s.table())).toList(),
                d.joins().stream().map(j -> new DesignJson.JoinJson(j.type(), end(j.left()), end(j.right()))).toList(),
                d.columns().stream().map(c -> new DesignJson.ColumnJson(c.id(), c.table(), c.field(), c.expression(), c.alias(),
                        c.total(), c.sort(), c.show(), c.crosstab())).toList(),
                d.criteria(), d.totals(), d.uniqueValues(), d.topValues(), d.outputAllFields(), d.parameterTypes(),
                d.topPercent(), d.uniqueRecords(), d.crosstab(), d.columnHeadings()),
                grid.lastColumn(), grid.layout(), grid.description(), grid.title(), only == null ? null : new GridEditor.SqlOnly(only.sql(), only.reason()));
    }
}
