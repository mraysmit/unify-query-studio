package com.unify.querystudio.server.application.design;

import com.unify.querystudio.server.application.Problem;
import com.unify.querystudio.server.application.design.DesignJson.ColumnJson;
import com.unify.querystudio.server.application.library.RequestScope;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Apply canvas operations to a working grid without renumbering its columns or losing unfinished cells. */
final class SourceEdits {
    private SourceEdits() {}

    static DesignEdits.Result apply(DesignService service, String id, DesignEdits.Request request, RequestScope scope) {
        DesignEdits.validate(request);
        var before = request.design();
        var edit = request.edit();
        if (edit.action() == DesignEdits.Action.ADD_SOURCE) {
            var add = edit.add();
            if (add == null || (add.x() == null) != (add.y() == null))
                throw new Problem(Problem.Reason.INVALID_INPUT, "Choose a source and supply both coordinates or neither.");
            // AutoJoin only needs the existing sources and lines. Incomplete expressions must not prevent adding a card.
            var canvas = copy(before, before, List.of(), List.of());
            var result = service.addSource(id, new DesignService.AddSource(canvas, add.table(), add.query(), add.autoJoin()), scope);
            var added = (DesignService.Added) answer(result);
            return new DesignEdits.Result(request.revision() + 1, copy(before, added.design(), before.columns(), before.criteria()),
                    true, new DesignEdits.Card(added.source().alias(), added.fields()));
        }
        // The compiler uses positional columns. Give it only populated cells, then return its replacements by stable ID.
        var sent = before.columns().stream().filter(SourceEdits::populated).map(c ->
                new ColumnJson(c.id(), c.table(), c.field(), c.expression(), null, null, null, c.show(), null)).toList();
        var input = copy(before, before, sent, before.criteria());
        var result = service.renameSource(id, new DesignService.RenameSource(input, edit.source(), edit.text()));
        var renamed = ((DesignService.Renamed) answer(result)).design();
        var columns = new ArrayList<ColumnJson>();
        List<Map<String, String>> rows = new ArrayList<>();
        for (var row : before.criteria()) rows.add(new LinkedHashMap<>(row));
        int index = 0;
        for (var c : before.columns()) {
            String table = edit.source().equals(c.table()) ? edit.text() : c.table();
            String expression = c.expression();
            if (populated(c)) {
                var rewritten = renamed.columns().get(index++);
                table = rewritten.table();
                expression = rewritten.expression();
                for (int r = 0; r < renamed.criteria().size(); r++) {
                    var text = renamed.criteria().get(r).get(rewritten.id());
                    if (text != null) rows.get(r).put(c.id(), text);
                }
            }
            columns.add(new ColumnJson(c.id(), table, c.field(), expression, c.alias(), c.total(), c.sort(), c.show(), c.crosstab()));
        }
        var after = copy(before, renamed, List.copyOf(columns), List.copyOf(rows));
        return before.equals(after) ? new DesignEdits.Result(request.revision(), before, false)
                : new DesignEdits.Result(request.revision() + 1, after, true);
    }

    private static boolean populated(ColumnJson c) {
        return c.expression() != null || c.field() != null && !c.field().isEmpty();
    }

    private static Object answer(DesignService.Result result) {
        if (!result.valid()) {
            var diagnostics = ((DesignService.Compiled) result.answer()).diagnostics();
            throw new Problem(Problem.Reason.INVALID_INPUT, diagnostics.getFirst().message());
        }
        return result.answer();
    }

    private static DesignJson copy(DesignJson d, DesignJson canvas, List<ColumnJson> columns, List<Map<String,String>> rows) {
        return new DesignJson(canvas.sources(), canvas.joins(), columns, rows, d.totals(), d.uniqueValues(),
                d.topValues(), d.outputAllFields(), d.parameterTypes(), d.topPercent(), d.uniqueRecords(),
                d.crosstab(), d.columnHeadings());
    }
}
