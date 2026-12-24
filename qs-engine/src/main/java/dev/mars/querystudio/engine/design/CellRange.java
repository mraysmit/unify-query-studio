package dev.mars.querystudio.engine.design;

/**
 * The characters at fault in a grid cell's text: from {@code start} (0-based) up to, not including,
 * {@code end}. The designer underlines them.
 */
public record CellRange(int start, int end) {

    public CellRange {
        if (start < 0 || end <= start) {
            throw new IllegalArgumentException("A cell range covers at least one character: " + start + ".." + end);
        }
    }
}
