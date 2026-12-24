package dev.mars.querystudio.engine.dialects;

import java.util.List;

/**
 * The standard SQL functions Expression Builder offers, in groups, as Access's Builder lists its built-in
 * functions by category. Each has a template whose arguments are placeholders, «text» or «number», that the
 * user clicks and types over. A dialect bundle leaves out the ones its database cannot run.
 */
public final class Functions {

    /** A function as the Builder inserts it. */
    public record Function(String name, String template) {
    }

    /** A category of functions. */
    public record Group(String name, List<Function> functions) {
        public Group {
            functions = List.copyOf(functions);
        }
    }

    public static final List<Group> STANDARD = List.of(
            new Group("Text", List.of(
                    f("UPPER", "UPPER(«text»)"), f("LOWER", "LOWER(«text»)"), f("TRIM", "TRIM(«text»)"),
                    f("SUBSTRING", "SUBSTRING(«text» FROM «start» FOR «length»)"), f("CHAR_LENGTH", "CHAR_LENGTH(«text»)"),
                    f("POSITION", "POSITION(«search» IN «text»)"),
                    f("OVERLAY", "OVERLAY(«text» PLACING «replacement» FROM «start» FOR «length»)"))),
            new Group("Numbers", List.of(
                    f("ABS", "ABS(«number»)"), f("ROUND", "ROUND(«number», «places»)"), f("FLOOR", "FLOOR(«number»)"),
                    f("CEIL", "CEIL(«number»)"), f("MOD", "MOD(«number», «divisor»)"), f("POWER", "POWER(«number», «power»)"),
                    f("SQRT", "SQRT(«number»)"), f("EXP", "EXP(«number»)"), f("LN", "LN(«number»)"))),
            new Group("Dates and times", List.of(
                    f("CURRENT_DATE", "CURRENT_DATE"), f("CURRENT_TIMESTAMP", "CURRENT_TIMESTAMP"),
                    f("EXTRACT", "EXTRACT(YEAR FROM «date»)"))),
            new Group("Conversion and conditions", List.of(
                    f("CAST", "CAST(«value» AS VARCHAR)"), f("COALESCE", "COALESCE(«value», «otherwise»)"),
                    f("NULLIF", "NULLIF(«value», «other»)"), f("CASE", "CASE WHEN «condition» THEN «value» ELSE «otherwise» END"))),
            new Group("Aggregates", List.of(
                    f("SUM", "SUM(«number»)"), f("AVG", "AVG(«number»)"), f("MIN", "MIN(«value»)"), f("MAX", "MAX(«value»)"),
                    f("COUNT", "COUNT(«value»)"), f("COUNT(*)", "COUNT(*)"), f("STDDEV_SAMP", "STDDEV_SAMP(«number»)"),
                    f("VAR_SAMP", "VAR_SAMP(«number»)"))));

    private Functions() {
    }

    private static Function f(String name, String template) {
        return new Function(name, template);
    }
}
