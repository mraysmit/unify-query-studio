package dev.mars.querystudio.engine.compiler;

import org.apache.calcite.sql.SqlDynamicParam;
import org.apache.calcite.sql.SqlNode;
import org.apache.calcite.sql.SqlWriter;
import org.apache.calcite.sql.parser.SqlParserPos;
import org.apache.calcite.sql.util.SqlShuttle;
import org.apache.calcite.sql.util.SqlString;
import org.apache.calcite.util.Litmus;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;

/**
 * Named parameters are written {@code :name}, standard SQL's host-variable form. Calcite's parser
 * knows only positional {@code ?} markers, so names are turned into markers before parsing
 * ({@link #mark}) and back after Calcite writes SQL ({@link #unmark}), using the order of markers
 * Calcite reports in {@link SqlString#getDynamicParameters()}. Text inside quotes and comments is
 * never touched.
 *
 * <p>SQL assembled from several separately parsed pieces (the design grid's cells) cannot tell its
 * markers apart by number, since each parse numbers its own from 0, so a parsed piece keeps each
 * parameter's name in the node ({@link Marked#named}, {@link Param}).
 */
public final class NamedParameters {

    /**
     * SQL with {@code ?} markers, and the name of each marker in order.
     *
     * @param markers where each marker is in {@code sql}, in order
     */
    public record Marked(String sql, List<String> names, List<Integer> markers) {

        public Marked {
            names = List.copyOf(names);
            markers = List.copyOf(markers);
        }

        /**
         * The position in the text as written of a position in {@link #sql()}: a parser's error
         * position maps back to what the user typed. A marker maps to its name's colon.
         */
        public int original(int offset) {
            int shift = 0;
            for (int i = 0; i < markers.size() && markers.get(i) < offset; i++) {
                shift += names.get(i).length();
            }
            return offset + shift;
        }

        /** The node parsed from {@link #sql()}, with each marker a {@link Param} that keeps its name. */
        public SqlNode named(SqlNode node) {
            return node.accept(new SqlShuttle() {
                @Override
                public SqlNode visit(SqlDynamicParam param) {
                    return new Param(names.get(param.getIndex()), param.getIndex(), param.getParserPosition());
                }
            });
        }
    }

    /**
     * A parameter marker that keeps its name: Calcite writes it as {@code :name}, and two with the same
     * name are the same parameter wherever each was parsed. The validator types it like any marker.
     */
    public static final class Param extends SqlDynamicParam {

        private final String name;

        Param(String name, int index, SqlParserPos pos) {
            super(index, pos);
            this.name = name;
        }

        public String name() {
            return name;
        }

        @Override
        public void unparse(SqlWriter writer, int leftPrec, int rightPrec) {
            writer.print(":" + name);
            writer.setNeedWhitespace(true);
        }

        @Override
        public SqlNode clone(SqlParserPos pos) {
            return new Param(name, getIndex(), pos);
        }

        @Override
        public boolean equalsDeep(SqlNode node, Litmus litmus) {
            return node instanceof Param that && that.name.equals(name) ? litmus.succeed()
                    : litmus.fail("{} != {}", this, node);
        }
    }

    private NamedParameters() {
    }

    /** @throws ParameterException for a bare {@code ?}: parameters have names */
    public static Marked mark(String sql) {
        StringBuilder out = new StringBuilder();
        List<String> names = new ArrayList<>();
        List<Integer> markers = new ArrayList<>();
        int i = 0;
        while (i < sql.length()) {
            int skipped = skipQuotedOrComment(sql, i);
            if (skipped > i) {
                out.append(sql, i, skipped);
                i = skipped;
                continue;
            }
            char c = sql.charAt(i);
            if (c == '?') {
                throw new ParameterException("Write parameters as :name, for example :MinTotal.");
            }
            if (c == ':' && i + 1 < sql.length() && isNameStart(sql.charAt(i + 1))
                    && (i == 0 || sql.charAt(i - 1) != ':')) {
                int end = i + 1;
                while (end < sql.length() && isNamePart(sql.charAt(end))) end++;
                names.add(sql.substring(i + 1, end));
                markers.add(out.length());
                out.append('?');
                i = end;
                continue;
            }
            out.append(c);
            i++;
        }
        return new Marked(out.toString(), names, markers);
    }

    /** Calcite's SQL with each marker written back as {@code :name}. */
    public static String unmark(SqlString sql, IntFunction<String> nameOfIndex) {
        List<Integer> order = sql.getDynamicParameters() == null ? List.of() : sql.getDynamicParameters();
        return unmark(sql.getSql(), order, nameOfIndex);
    }

    static String unmark(String text, List<Integer> order, IntFunction<String> nameOfIndex) {
        StringBuilder out = new StringBuilder();
        int marker = 0;
        int i = 0;
        while (i < text.length()) {
            int skipped = skipQuotedOrComment(text, i);
            if (skipped > i) {
                out.append(text, i, skipped);
                i = skipped;
                continue;
            }
            char c = text.charAt(i);
            if (c == '?' && marker < order.size()) {
                out.append(':').append(nameOfIndex.apply(order.get(marker++)));
            } else {
                out.append(c);
            }
            i++;
        }
        return out.toString();
    }

    private static boolean isNameStart(char c) {
        return Character.isLetter(c) || c == '_';
    }

    private static boolean isNamePart(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    /** The index after a quoted string, quoted identifier or comment starting at {@code i}; {@code i} if none. */
    private static int skipQuotedOrComment(String s, int i) {
        char c = s.charAt(i);
        if (c == '\'' || c == '"') {
            int j = i + 1;
            while (j < s.length()) {
                if (s.charAt(j) == c) {
                    if (j + 1 < s.length() && s.charAt(j + 1) == c) {
                        j += 2;
                        continue;
                    }
                    return j + 1;
                }
                j++;
            }
            return s.length();
        }
        if (c == '-' && i + 1 < s.length() && s.charAt(i + 1) == '-') {
            int end = s.indexOf('\n', i);
            return end < 0 ? s.length() : end;
        }
        if (c == '/' && i + 1 < s.length() && s.charAt(i + 1) == '*') {
            int end = s.indexOf("*/", i + 2);
            return end < 0 ? s.length() : end + 2;
        }
        return i;
    }
}
