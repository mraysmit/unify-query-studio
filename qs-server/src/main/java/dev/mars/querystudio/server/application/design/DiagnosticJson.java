package dev.mars.querystudio.server.application.design;

import dev.mars.querystudio.engine.compiler.Diagnostic;
import dev.mars.querystudio.engine.design.CellRange;

/**
 * A problem located on a design element (technical design, diagnostics): {@code element} is
 * {@code cell} or {@code column} (with the grid column ID and, for a cell, the criteria row),
 * {@code source} (with the source alias), {@code join} (with the join line's position in the design),
 * {@code sql} (with a 1-based range in the canonical SQL; 0 for the whole statement), or
 * {@code design} for the design as a whole. A {@code cell} or {@code column} whose text cannot be read
 * also carries the characters at fault, as a range in that text on line 1, in the same form.
 */
public record DiagnosticJson(String element, String column, Integer row, String source, Integer join, Integer line,
                             Integer startColumn, Integer endLine, Integer endColumn, String severity, String message) {

    /** @param range the characters at fault in the cell's text (0-based, end exclusive), or null */
    public static DiagnosticJson grid(String columnId, Integer row, CellRange range, String message) {
        return new DiagnosticJson(row == null ? "column" : "cell", columnId, row, null, null,
                range == null ? null : 1, range == null ? null : range.start() + 1,
                range == null ? null : 1, range == null ? null : range.end(), "error", message);
    }

    public static DiagnosticJson source(String alias, String message) {
        return new DiagnosticJson("source", null, null, alias, null, null, null, null, null, "error", message);
    }

    public static DiagnosticJson join(int join, String message) {
        return new DiagnosticJson("join", null, null, null, join, null, null, null, null, "error", message);
    }

    public static DiagnosticJson design(String message) {
        return new DiagnosticJson("design", null, null, null, null, null, null, null, null, "error", message);
    }

    public static DiagnosticJson sql(Diagnostic d) {
        return new DiagnosticJson("sql", null, null, null, null, d.line(), d.column(), d.endLine(), d.endColumn(),
                "error", d.message());
    }
}
