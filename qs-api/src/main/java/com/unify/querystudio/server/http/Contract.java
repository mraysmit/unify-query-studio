package com.unify.querystudio.server.http;

import com.unify.querystudio.server.application.design.DesignEdits;
import com.unify.querystudio.server.application.design.DesignJson;
import com.unify.querystudio.server.application.design.DesignService;
import com.unify.querystudio.server.application.workspace.Editors;
import com.unify.querystudio.server.application.workspace.GridEditor;
import com.unify.querystudio.server.application.workspace.Workspaces;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * The {@code /api/v1} request and response bodies, as openapi.yaml describes them. They belong to this
 * layer: qs-server's own records can change without changing the contract. A missing or null part of a
 * request stays null, for the use case to refuse.
 */
public final class Contract {
    private Contract() {}

    static <A, B> B map(A value, Function<A, B> to) {
        return value == null ? null : to.apply(value);
    }

    private static <A, B> List<B> list(List<A> values, Function<A, B> to) {
        return values == null ? null : values.stream().map(v -> map(v, to)).toList();
    }

    public record Source(String alias, List<String> table) {
        static Source of(DesignJson.SourceJson s) { return new Source(s.alias(), s.table()); }
        DesignJson.SourceJson toServer() { return new DesignJson.SourceJson(alias, table); }
    }

    public record End(String source, String column) {
        static End of(DesignJson.EndJson e) { return new End(e.source(), e.column()); }
        DesignJson.EndJson toServer() { return new DesignJson.EndJson(source, column); }
    }

    public record Join(String type, End left, End right) {
        static Join of(DesignJson.JoinJson j) { return new Join(j.type(), map(j.left(), End::of), map(j.right(), End::of)); }
        DesignJson.JoinJson toServer() { return new DesignJson.JoinJson(type, map(left, End::toServer), map(right, End::toServer)); }
    }

    public record Column(String id, String table, String field, String expression, String alias, String total, String sort,
                         Boolean show, String crosstab) {
        static Column of(DesignJson.ColumnJson c) {
            return new Column(c.id(), c.table(), c.field(), c.expression(), c.alias(), c.total(), c.sort(), c.show(), c.crosstab());
        }
        DesignJson.ColumnJson toServer() {
            return new DesignJson.ColumnJson(id, table, field, expression, alias, total, sort, show, crosstab);
        }
    }

    public record Design(List<Source> sources, List<Join> joins, List<Column> columns, List<Map<String, String>> criteria,
                         Boolean totals, Boolean uniqueValues, Integer topValues, Boolean outputAllFields,
                         Map<String, String> parameterTypes, BigDecimal topPercent, Boolean uniqueRecords, Boolean crosstab,
                         List<String> columnHeadings) {
        static Design of(DesignJson d) {
            return new Design(list(d.sources(), Source::of), list(d.joins(), Join::of), list(d.columns(), Column::of), d.criteria(),
                    d.totals(), d.uniqueValues(), d.topValues(), d.outputAllFields(), d.parameterTypes(), d.topPercent(),
                    d.uniqueRecords(), d.crosstab(), d.columnHeadings());
        }
        DesignJson toServer() {
            return new DesignJson(list(sources, Source::toServer), list(joins, Join::toServer), list(columns, Column::toServer),
                    criteria, totals, uniqueValues, topValues, outputAllFields, parameterTypes, topPercent, uniqueRecords,
                    crosstab, columnHeadings);
        }
    }

    public record Reference(List<String> table, String column) {}

    public record Field(String name, String type, boolean key, boolean nullable, Reference references) {
        static Field of(DesignService.FieldInfo f) {
            return new Field(f.name(), f.type(), f.key(), f.nullable(), map(f.references(), r -> new Reference(r.table(), r.column())));
        }
    }

    public record Card(String alias, List<Field> fields) {
        static Card of(DesignEdits.Card c) { return new Card(c.alias(), list(c.fields(), Field::of)); }
    }

    public record Addition(List<String> table, String query, Boolean autoJoin, Integer x, Integer y) {
        DesignEdits.Addition toServer() { return new DesignEdits.Addition(table, query, autoJoin, x, y); }
    }

    public record Edit(DesignEdits.Action action, String source, List<String> fields, String column, Integer row, String text,
                       Boolean enabled, End left, End right, String before, Integer step, Integer lastColumn, Addition add) {
        DesignEdits.Edit toServer() {
            return new DesignEdits.Edit(action, source, fields, column, row, text, enabled, map(left, End::toServer),
                    map(right, End::toServer), before, step, lastColumn, map(add, Addition::toServer));
        }
    }

    public record SqlOnly(String sql, String reason) {}

    /** @param added what an ADD_SOURCE edit has just put on the canvas; responses only */
    public record WorkingGrid(Design design, Integer lastColumn, Map<String, Object> layout, String description, String title,
                              SqlOnly sqlOnly, Card added) {
        static WorkingGrid of(GridEditor.Grid g) {
            return new WorkingGrid(map(g.design(), Design::of), g.lastColumn(), g.layout(), g.description(), g.title(),
                    map(g.sqlOnly(), s -> new SqlOnly(s.sql(), s.reason())), map(g.added(), Card::of));
        }
        GridEditor.Grid toServer() {
            return new GridEditor.Grid(map(design, Design::toServer), lastColumn == null ? -1 : lastColumn, layout, description,
                    title, map(sqlOnly, s -> new GridEditor.SqlOnly(s.sql(), s.reason())));
        }
    }

    public record Draft(String sql, Map<String, Object> layout, String description) {
        static Draft of(Editors.Draft d) { return new Draft(d.sql(), d.layout(), d.description()); }
        Editors.Draft toServer() { return new Editors.Draft(sql, layout, description); }
    }

    public record PendingSql(String text, boolean baseDirty) {}

    public record Drift(List<String> table, String column, String problem, String savedType, String currentType) {}

    /** One open query in full. */
    public record Editor(UUID id, long revision, String connectionId, UUID queryId, int version, String name, Draft draft,
                         boolean dirty, Editors.Prompt prompt, UUID decision, List<Drift> drift, WorkingGrid grid,
                         PendingSql pendingSql) {
        static Editor of(Editors.View v) {
            return new Editor(v.id(), v.revision(), v.connectionId(), v.queryId(), v.version(), v.name(),
                    map(v.draft(), Draft::of), v.dirty(), v.prompt(), v.decision(),
                    list(v.drift(), c -> new Drift(c.table(), c.column(), c.problem(), c.savedType(), c.currentType())),
                    map(v.grid(), WorkingGrid::of), map(v.pendingSql(), p -> new PendingSql(p.text(), p.baseDirty())));
        }
    }

    /** What a tab shows. */
    public record Tab(UUID id, long revision, String name, UUID queryId, boolean dirty) {
        static Tab of(Workspaces.Summary s) { return new Tab(s.id(), s.revision(), s.name(), s.queryId(), s.dirty()); }
    }

    /** @param project the open project, or null for the user's own library */
    public record Workspace(UUID id, long revision, String connectionId, String project, List<Tab> editors) {
        static Workspace of(Workspaces.View w) {
            return new Workspace(w.id(), w.revision(), w.connectionId(), w.project().isEmpty() ? null : w.project(),
                    list(w.editors(), Tab::of));
        }
    }

    public record StartWorkspace(String connectionId) {}

    public record OpenEditor(UUID id, Long revision, UUID queryId, String sql) {}

    public record Opened(Workspace workspace, Editor editor) {
        static Opened of(Workspaces.Opened o) { return new Opened(Workspace.of(o.workspace()), Editor.of(o.editor())); }
    }

    public enum WorkspaceAction { CLOSE }

    public record Closing(UUID id, Long revision, Boolean discard) {
        Workspaces.Closing toServer() {
            return new Workspaces.Closing(id, revision == null ? -1 : revision, Boolean.TRUE.equals(discard));
        }
    }

    public record WorkspaceCommand(UUID id, Long revision, WorkspaceAction action, List<Closing> editors) {}

    public record Closed(Workspace workspace, List<Tab> unsaved) {
        static Closed of(Workspaces.Closed c) { return new Closed(Workspace.of(c.workspace()), list(c.unsaved(), Tab::of)); }
    }

    public record EditorCommand(UUID id, Long revision, Editors.Action action, Draft draft, String name, UUID decision, UUID queryId) {}

    public record GridEdit(UUID id, Long revision, Design seed, Edit edit, Map<String, Object> layout, String description) {}

    public record Checkpoint(UUID id, Long revision, WorkingGrid grid, String pendingSql) {}

    static List<Workspaces.Closing> closing(List<Closing> editors) { return list(editors, Closing::toServer); }
}
