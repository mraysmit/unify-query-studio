package dev.mars.querystudio.engine.design;

import dev.mars.querystudio.engine.compiler.NamedParameters;
import dev.mars.querystudio.engine.compiler.ParameterException;

import org.apache.calcite.avatica.util.Casing;
import org.apache.calcite.avatica.util.Quoting;
import org.apache.calcite.sql.SqlIdentifier;
import org.apache.calcite.sql.SqlKind;
import org.apache.calcite.sql.SqlNode;
import org.apache.calcite.sql.dialect.CalciteSqlDialect;
import org.apache.calcite.sql.parser.SqlParseException;
import org.apache.calcite.sql.parser.SqlParser;
import org.apache.calcite.sql.parser.SqlParserPos;
import org.apache.calcite.sql.util.SqlShuttle;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Grid cells hold standard SQL, parsed by Calcite with the canonical configuration
 * ({@code "identifier"}, {@code 'text'}, {@code DATE '2026-11-01'}). The one designer convention is
 * the implied left operand in a criteria cell: a segment that starts with an operator ({@code >= 100},
 * {@code IN (…)}, {@code LIKE '…'}, {@code IS NULL}) applies to the cell's column, and a bare value
 * means equality. Each top-level AND/OR segment gets the operand; BETWEEN's own AND is kept.
 *
 * <p>A cell that cannot be read is refused with the characters at fault ({@link CriteriaException#range()}):
 * the SQL handed to Calcite's parser is built with a map back to the cell's text, so the parser's
 * error position becomes a position in what the user typed.
 */
public final class CellSql {
    // Named parameters (:name) may appear wherever a value may; see NamedParameters.

    private static final SqlParser.Config CANONICAL = SqlParser.config()
            .withQuoting(Quoting.DOUBLE_QUOTE)
            .withUnquotedCasing(Casing.UNCHANGED)
            .withQuotedCasing(Casing.UNCHANGED)
            .withCaseSensitive(true);

    private static final String OPERAND = "$operand$";
    private static final Pattern ENCOUNTERED = Pattern.compile("Encountered \"(.*?)\"( at|$)");
    private static final Set<String> COMPARISONS = Set.of(">=", "<=", "<>", "!=", "=", ">", "<");
    private static final Set<String> OPERATOR_WORDS = Set.of("LIKE", "IN", "BETWEEN", "IS", "NOT");
    private static final Set<SqlKind> PREDICATES = EnumSet.of(SqlKind.LIKE, SqlKind.IN, SqlKind.NOT_IN, SqlKind.BETWEEN,
            SqlKind.IS_NULL, SqlKind.IS_NOT_NULL, SqlKind.EXISTS, SqlKind.NOT, SqlKind.AND, SqlKind.OR);

    private CellSql() {
    }

    /** A Field cell's expression. */
    public static SqlNode expression(String text) {
        return expression(text, 1);
    }

    /**
     * A Field cell's expression, parsed on {@code line}: every position in it is on that line, so a
     * query assembled from several cells shows which cell a validation error is in ({@link #range}).
     */
    public static SqlNode expression(String text, int line) {
        if (text == null || text.isBlank()) {
            throw new CriteriaException("The Field cell is empty.");
        }
        return parse(field(text), line);
    }

    /**
     * @param column the expression the implied operand stands for: the column, or its aggregate when
     *               the criterion applies to a total
     * @return the predicate, or {@code null} when the cell is empty
     */
    public static SqlNode predicate(String cell, SqlNode column) {
        return predicate(cell, column, 1);
    }

    /** A criteria cell's predicate, parsed on {@code line}, as {@link #expression(String, int)}. */
    public static SqlNode predicate(String cell, SqlNode column, int line) {
        if (cell == null || cell.isBlank()) {
            return null;
        }
        Mapped sql = criteria(cell);
        return substitute(parse(sql, line), sql.operand, column);
    }

    /**
     * The characters of a cell under a position the validator reported in it.
     *
     * @param criteria a criteria cell, else a Field cell
     * @param line     the line the cell was parsed on
     * @return the range, or null when the position is not in this cell
     */
    public static CellRange range(String cell, boolean criteria, int line, SqlParserPos pos) {
        if (cell == null || cell.isBlank() || pos == null || pos.getLineNum() < line
                || pos.getLineNum() > line + cell.chars().filter(c -> c == '\n').count()) {
            return null;
        }
        Mapped sql = criteria ? criteria(cell) : field(cell);
        try {
            return sql.range(NamedParameters.mark(sql.text.toString()), line, pos, List.of());
        } catch (ParameterException e) {
            return null;
        }
    }

    private static Mapped field(String text) {
        Mapped sql = new Mapped(text);
        sql.copy(0, text.length());
        return sql;
    }

    /** The SQL a criteria cell stands for, with the implied operand put in. */
    private static Mapped criteria(String cell) {
        List<Token> tokens = tokenize(cell);
        Mapped sql = new Mapped(cell);
        List<Token> segment = new ArrayList<>();
        Token joiner = null;
        int depth = 0;
        boolean betweenPending = false;
        for (Token t : tokens) {
            if (t.text().equals("(")) depth++;
            if (t.text().equals(")")) depth--;
            if (depth == 0 && t.isWord("BETWEEN")) betweenPending = true;
            if (depth == 0 && (t.isWord("AND") || t.isWord("OR"))) {
                if (betweenPending && t.isWord("AND")) {
                    betweenPending = false;
                } else {
                    segment(segment, sql, t);
                    sql.insert(" ");
                    sql.add(t.text().toUpperCase(Locale.ROOT), t.start());
                    sql.insert(" ");
                    segment = new ArrayList<>();
                    joiner = t;
                    continue;
                }
            }
            segment.add(t);
        }
        segment(segment, sql, joiner);
        return sql;
    }

    /**
     * The cell with every name that starts with the source {@code from} (a qualified name's first part)
     * changed to {@code to}, quoted; the rest of the text stays as typed, strings included. A cell that is
     * empty or cannot be read is left as it is.
     *
     * @param criteria whether the cell is a criteria cell, which may leave out its column
     */
    public static String renameSource(String cell, boolean criteria, String from, String to) {
        if (cell == null || cell.isBlank()) {
            return cell;
        }
        Mapped sql;
        NamedParameters.Marked marked;
        SqlNode node;
        try {
            sql = criteria ? criteria(cell) : field(cell);
            marked = NamedParameters.mark(sql.text.toString());
            node = SqlParser.create(marked.sql(), CANONICAL).parseExpression();
        } catch (CriteriaException | ParameterException | SqlParseException e) {
            return cell;
        }
        List<CellRange> names = new ArrayList<>();
        node.accept(new SqlShuttle() {
            @Override
            public SqlNode visit(SqlIdentifier id) {
                if (id.names.size() > 1 && id.names.getFirst().equals(from)) {
                    names.add(sql.range(marked, 1, id.getComponentParserPosition(0), List.of()));
                }
                return id;
            }
        });
        StringBuilder renamed = new StringBuilder(cell);
        String quoted = "\"" + to.replace("\"", "\"\"") + "\"";
        names.stream().sorted(java.util.Comparator.comparingInt(CellRange::start).reversed())
                .forEach(r -> renamed.replace(r.start(), r.end(), quoted));
        return renamed.toString();
    }

    /** SQL as cell text: Calcite's own SQL, on one line. */
    public static String text(SqlNode node) {
        return node.toSqlString(c -> c.withDialect(CalciteSqlDialect.DEFAULT)).getSql()
                .replaceAll("\\s*\\R\\s*", " ").strip();
    }

    /**
     * One segment, with the column's placeholder where the cell leaves it out.
     *
     * @param near the AND or OR beside the segment, blamed when the segment is empty
     */
    private static void segment(List<Token> tokens, Mapped sql, Token near) {
        if (tokens.isEmpty()) {
            if (near == null) {
                throw new CriteriaException("A comment alone is not a criterion.", new CellRange(0, sql.cell.length()), null);
            }
            throw new CriteriaException("Something is missing around AND or OR.",
                    new CellRange(near.start(), near.end()), null);
        }
        Token first = tokens.getFirst();
        int from = first.start();
        int to = tokens.getLast().end();
        String operand = "\"" + sql.operand + "\"";
        if (COMPARISONS.contains(first.text()) || first.isWordIn(OPERATOR_WORDS)) {
            sql.insert(operand + " ");
        } else if (!isPredicate(sql.cell.substring(from, to))) {
            sql.insert(operand + " = ");
        }
        sql.copy(from, to);
    }

    private static boolean isPredicate(String sql) {
        try {
            SqlKind kind = SqlParser.create(NamedParameters.mark(sql).sql(), CANONICAL).parseExpression().getKind();
            return kind.belongsTo(SqlKind.COMPARISON) || PREDICATES.contains(kind);
        } catch (SqlParseException | ParameterException e) {
            return false;
        }
    }

    /** Parses on {@code line}: the text is preceded by newlines, so the parser counts from there. */
    private static SqlNode parse(Mapped sql, int line) {
        NamedParameters.Marked marked;
        try {
            marked = NamedParameters.mark(sql.text.toString());
        } catch (ParameterException e) {
            throw new CriteriaException(e.getMessage(), e);
        }
        try {
            return marked.named(SqlParser.create("\n".repeat(line - 1) + marked.sql(), CANONICAL).parseExpression());
        } catch (SqlParseException e) {
            throw new CriteriaException(message(e), sql.range(marked, line, e.getPos(), encountered(e)), e);
        }
    }

    /** The parser's first line, without its position in SQL the user never typed. */
    private static String message(SqlParseException e) {
        String first = e.getMessage() == null ? "" : e.getMessage().lines().findFirst().orElse("");
        String message = first.replaceAll("\\s*at line \\d+, column \\d+\\.?", "").replaceAll("\\s{2,}", " ").strip();
        return message.isEmpty() ? "The cell cannot be read." : message;
    }

    /**
     * The tokens the parser names in "Encountered "* )"": its position covers only the first, but the
     * fault is in the sequence, so all of them are underlined. Empty when it names none.
     */
    private static List<String> encountered(SqlParseException e) {
        Matcher m = ENCOUNTERED.matcher(e.getMessage() == null ? "" : e.getMessage().lines().findFirst().orElse(""));
        if (!m.find()) {
            return List.of();
        }
        return Arrays.stream(m.group(1).split(" ")).filter(t -> !t.isEmpty() && !t.equals("<EOF>")).toList();
    }

    private static SqlNode substitute(SqlNode node, String operand, SqlNode column) {
        return node.accept(new SqlShuttle() {
            @Override
            public SqlNode visit(SqlIdentifier id) {
                return id.isSimple() && id.getSimple().equals(operand) ? column.clone(SqlParserPos.ZERO) : id;
            }
        });
    }

    // ------------------------------------------------------------------ positions

    /**
     * The SQL built from a cell, with each character's position in the cell; text the designer adds
     * (the implied operand, spaces) has none.
     */
    private static final class Mapped {
        private final String cell;
        private final String operand;
        private final StringBuilder text = new StringBuilder();
        private final List<Integer> origin = new ArrayList<>();

        Mapped(String cell) {
            this.cell = cell;
            // Substitution must never replace a field name that was already in the cell.
            String name = OPERAND;
            for (int suffix = 1; cell.contains(name); suffix++) name = OPERAND + suffix;
            this.operand = name;
        }

        void copy(int from, int to) {
            add(cell.substring(from, to), from);
        }

        void add(String s, int at) {
            for (int i = 0; i < s.length(); i++) {
                text.append(s.charAt(i));
                origin.add(at + i);
            }
        }

        void insert(String s) {
            for (int i = 0; i < s.length(); i++) {
                text.append(s.charAt(i));
                origin.add(-1);
            }
        }

        /**
         * The cell's characters under a parser position in the marked SQL, extended over the tokens the
         * parser names; at least one character.
         */
        CellRange range(NamedParameters.Marked marked, int line, SqlParserPos pos, List<String> tokens) {
            if (pos == null || pos.getLineNum() < line) {
                return null;
            }
            String sql = marked.sql();
            int start = offset(sql, pos.getLineNum() - line + 1, pos.getColumnNum());
            int end = offset(sql, pos.getEndLineNum() - line + 1, pos.getEndColumnNum()); // inclusive
            int at = start;
            for (String token : tokens) {
                while (at < sql.length() && Character.isWhitespace(sql.charAt(at))) at++;
                if (!sql.startsWith(token, at)) {
                    break;
                }
                at += token.length();
                end = Math.max(end, at - 1);
            }
            int from = cellPosition(marked.original(start), +1);
            int to = cellPosition(marked.original(end + 1) - 1, -1);
            if (from < 0 || from >= cell.length()) {
                from = lastCharacter(); // past the end: something is missing there
            }
            if (to < from) {
                to = from;
            }
            return new CellRange(from, Math.min(to, cell.length() - 1) + 1);
        }

        /** The cell position of a position in the built SQL; inserted text moves to the nearest copied character. */
        private int cellPosition(int at, int direction) {
            if (at >= origin.size()) {
                return -1;
            }
            for (int i = Math.max(at, 0); i >= 0 && i < origin.size(); i += direction) {
                if (origin.get(i) >= 0) {
                    return origin.get(i);
                }
            }
            for (int i = Math.max(at, 0); i >= 0 && i < origin.size(); i -= direction) {
                if (origin.get(i) >= 0) {
                    return origin.get(i);
                }
            }
            return -1;
        }

        private int lastCharacter() {
            int last = cell.length() - 1;
            while (last > 0 && Character.isWhitespace(cell.charAt(last))) last--;
            return last;
        }

        /** A 1-based line and column as a 0-based offset. */
        private static int offset(String s, int line, int column) {
            int at = 0;
            for (int l = 1; l < line; l++) {
                int next = s.indexOf('\n', at);
                if (next < 0) {
                    return s.length();
                }
                at = next + 1;
            }
            return at + column - 1;
        }
    }

    // ------------------------------------------------------------------ tokens

    /**
     * Find top-level AND/OR and the first word without splitting quoted text or parameter names.
     *
     * @param start where the token starts in the cell
     */
    private record Token(String text, boolean quoted, int start) {
        int end() {
            return start + text.length();
        }

        boolean isWord(String word) {
            return !quoted && text.equalsIgnoreCase(word);
        }

        boolean isWordIn(Set<String> words) {
            return !quoted && words.contains(text.toUpperCase(Locale.ROOT));
        }
    }

    private static List<Token> tokenize(String s) {
        List<Token> tokens = new ArrayList<>();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            int start = i;
            // A segment copies the original span between its first and last tokens. Leave trailing
            // comments out of that span so a line comment cannot consume the next AND or OR.
            if (Character.isWhitespace(c)) {
                i++;
            } else if (s.startsWith("--", i)) {
                while (i < s.length() && s.charAt(i) != '\n' && s.charAt(i) != '\r') i++;
            } else if (s.startsWith("/*", i)) {
                int end = s.indexOf("*/", i + 2);
                if (end < 0) {
                    throw new CriteriaException("Close the comment with */.", new CellRange(i, s.length()), null);
                }
                i = end + 2;
            } else if (c == '\'' || c == '"') {
                i = closingQuote(s, i, c);
                tokens.add(new Token(s.substring(start, i), true, start));
            } else if (Character.isLetterOrDigit(c) || "_$.:".indexOf(c) >= 0) {
                i++; // Include a leading colon so :And and :Or remain parameter names.
                while (i < s.length() && (Character.isLetterOrDigit(s.charAt(i)) || "_$.".indexOf(s.charAt(i)) >= 0)) i++;
                tokens.add(new Token(s.substring(start, i), false, start));
            } else if (s.startsWith(">=", i) || s.startsWith("<=", i) || s.startsWith("<>", i) || s.startsWith("!=", i)
                    || s.startsWith("||", i)) {
                i += 2;
                tokens.add(new Token(s.substring(start, i), false, start));
            } else {
                i++;
                tokens.add(new Token(s.substring(start, i), false, start));
            }
        }
        return tokens;
    }

    /** The index after the closing quote; the quote doubled inside stands for itself. */
    private static int closingQuote(String s, int open, char quote) {
        int i = open + 1;
        while (i < s.length()) {
            if (s.charAt(i) == quote) {
                if (i + 1 < s.length() && s.charAt(i + 1) == quote) {
                    i += 2;
                    continue;
                }
                return i + 1;
            }
            i++;
        }
        int end = s.length();
        while (end > open + 1 && Character.isWhitespace(s.charAt(end - 1))) end--;
        throw new CriteriaException(quote == '\'' ? "Close the quote around the text." : "Close the quote around the name.",
                new CellRange(open, end), null);
    }
}
