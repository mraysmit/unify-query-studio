package dev.mars.querystudio.engine.compiler;

import org.apache.calcite.sql.SqlCall;
import org.apache.calcite.sql.SqlDynamicParam;
import org.apache.calcite.sql.SqlSelect;
import org.apache.calcite.sql.SqlNodeList;
import org.apache.calcite.sql.SqlBasicTypeNameSpec;
import org.apache.calcite.sql.SqlDataTypeSpec;
import org.apache.calcite.sql.util.SqlShuttle;
import org.apache.calcite.sql.fun.SqlStdOperatorTable;
import dev.mars.querystudio.engine.dialects.DialectSupport;
import org.apache.calcite.avatica.util.Casing;
import org.apache.calcite.avatica.util.Quoting;
import org.apache.calcite.config.CalciteConnectionConfigImpl;
import org.apache.calcite.config.CalciteConnectionProperty;
import org.apache.calcite.plan.Contexts;
import org.apache.calcite.plan.hep.HepPlanner;
import org.apache.calcite.plan.hep.HepProgramBuilder;
import org.apache.calcite.rel.RelHomogeneousShuttle;
import org.apache.calcite.rel.core.Aggregate;
import org.apache.calcite.rel.core.AggregateCall;
import org.apache.calcite.rel.rules.AggregateReduceFunctionsRule;
import org.apache.calcite.rel.RelNode;
import org.apache.calcite.rel.RelRoot;
import org.apache.calcite.rel.RelVisitor;
import org.apache.calcite.rel.core.Project;
import org.apache.calcite.rel.core.RelFactories;
import org.apache.calcite.rel.core.TableScan;
import org.apache.calcite.sql2rel.RelFieldTrimmer;
import org.apache.calcite.plan.RelOptUtil;
import org.apache.calcite.util.ImmutableBitSet;
import org.apache.calcite.rel.core.Filter;
import org.apache.calcite.rel.core.Join;
import org.apache.calcite.rel.rel2sql.RelToSqlConverter;
import org.apache.calcite.rel.type.RelDataType;
import org.apache.calcite.rel.type.RelDataTypeField;
import org.apache.calcite.rex.RexBuilder;
import org.apache.calcite.rex.RexCall;
import org.apache.calcite.rex.RexDynamicParam;
import org.apache.calcite.rex.RexLiteral;
import org.apache.calcite.rex.RexNode;
import org.apache.calcite.rex.RexShuttle;
import org.apache.calcite.rex.RexSubQuery;
import org.apache.calcite.rex.RexUtil;
import org.apache.calcite.runtime.CalciteContextException;
import org.apache.calcite.schema.SchemaPlus;
import org.apache.calcite.sql.SqlKind;
import org.apache.calcite.sql.SqlNode;
import org.apache.calcite.sql.parser.SqlParseException;
import org.apache.calcite.sql.parser.SqlParser;
import org.apache.calcite.sql.parser.SqlParserPos;
import org.apache.calcite.sql.type.SqlTypeName;
import org.apache.calcite.sql.util.SqlString;
import org.apache.calcite.sql2rel.SqlToRelConverter;
import org.apache.calcite.tools.FrameworkConfig;
import org.apache.calcite.tools.Frameworks;
import org.apache.calcite.tools.Planner;
import org.apache.calcite.tools.RelConversionException;
import org.apache.calcite.tools.ValidationException;
import org.apache.calcite.util.DateString;
import org.apache.calcite.util.TimeString;
import org.apache.calcite.util.TimestampString;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.List;
import java.util.Properties;

/**
 * Compiles canonical Calcite SQL into SQL for one target database, using Calcite end to end:
 * parse, validate against the connection's schema, convert to relational algebra, then write
 * target SQL with the dialect's {@code SqlDialect}. The result is the complete SQL, values written in,
 * and the same SQL with criteria values as bind parameters for preview runs. Aggregates the target
 * lacks are rewritten; otherwise the SQL means what the database says it means.
 *
 * <p>Instances are immutable and thread-safe; each compile uses its own {@link Planner}.
 */
public final class QueryCompiler {

    /** Canonical SQL: Calcite syntax, double-quoted identifiers kept exactly as the database names them. */
    public static final SqlParser.Config CANONICAL = SqlParser.config()
            .withQuoting(Quoting.DOUBLE_QUOTE)
            .withUnquotedCasing(Casing.UNCHANGED)
            .withQuotedCasing(Casing.UNCHANGED)
            .withCaseSensitive(true);

    /** The types a parameter can be declared as in the Parameters dialog, as Access's Query Parameters. */
    public static final Set<String> DECLARABLE = Set.of("VARCHAR", "INTEGER", "BIGINT", "DECIMAL", "DOUBLE", "DATE",
            "TIME", "TIMESTAMP", "BOOLEAN");

    private final FrameworkConfig config;
    private final CalciteConnectionConfigImpl connection;
    private final DialectSupport dialect;
    private final Map<String, SqlTypeName> parameterTypes;

    public QueryCompiler(SchemaPlus schema, DialectSupport dialect) {
        this(schema, dialect, Map.of());
    }

    private QueryCompiler(SchemaPlus schema, DialectSupport dialect, Map<String, SqlTypeName> parameterTypes) {
        this.dialect = dialect;
        this.parameterTypes = parameterTypes;
        Properties properties = new Properties();
        // The Planner takes NULL ordering from here, not from the validator config (phase 1 finding).
        properties.setProperty(CalciteConnectionProperty.DEFAULT_NULL_COLLATION.camelName(), dialect.nullCollation().name());
        this.connection = new CalciteConnectionConfigImpl(properties);
        this.config = Frameworks.newConfigBuilder()
                .parserConfig(CANONICAL)
                .defaultSchema(schema)
                .typeSystem(AverageTypeSystem.INSTANCE)
                .operatorTable(SampleAggregates.OPERATORS)
                // Otherwise IN lists of 20+ values become a join against VALUES.
                .sqlToRelConverterConfig(SqlToRelConverter.config().withInSubQueryThreshold(Integer.MAX_VALUE))
                .context(Contexts.of(connection))
                .build();
    }

    /**
     * This compiler with parameter types declared, as Access's Query Parameters dialog declares them: each use
     * of a declared parameter is cast to its type, so Calcite types it so and the target SQL shows the type.
     *
     * @param types type names by parameter name (without its colon), each one of {@link #DECLARABLE}
     * @throws CompilationException if a type is not one a parameter can be declared as
     */
    public QueryCompiler withParameterTypes(Map<String, String> types) {
        Map<String, SqlTypeName> declared = new HashMap<>();
        types.forEach((name, type) -> {
            if (!DECLARABLE.contains(type)) {
                throw new CompilationException(List.of(Diagnostic.whole(type + " is not a type a parameter can be declared as.")), null);
            }
            declared.put(name, SqlTypeName.valueOf(type));
        });
        return new QueryCompiler(config.getDefaultSchema(), dialect, Map.copyOf(declared));
    }

    public CompiledQuery compile(String canonicalSql) {
        try {
            NamedParameters.Marked marked = NamedParameters.mark(canonicalSql);
            // Saved queries the query uses add their parameters' names as they are expanded (SavedQuerySchema).
            ParameterNames register = new ParameterNames(marked.names());
            Planner planner = Frameworks.getPlanner(Frameworks.newConfigBuilder(config)
                    .context(Contexts.of(connection, register)).build());
            SqlNode parsed = exactVariances(typeParameters(planner.parse(marked.sql()), marked.names()));
            if (!parsed.isA(SqlKind.QUERY)) {
                throw new CompilationException(List.of(Diagnostic.whole("Only SELECT queries can be designed and run.")), null);
            }
            RelRoot root = planner.rel(planner.validate(parsed));
            List<String> names = register.names();
            RelNode complete = reduceUnsupportedAggregates(root.project());
            List<QueryParameter> prompts = prompts(complete, names);
            Parameters parameters = new Parameters(complete.getCluster().getRexBuilder(), names.size());
            SqlString sql = write(conditions(complete, parameters));
            List<BoundValue> ordered = new ArrayList<>();
            if (sql.getDynamicParameters() != null) {
                for (int index : sql.getDynamicParameters()) {
                    if (index < names.size()) {
                        String name = names.get(index);
                        QueryParameter prompt = prompts.stream().filter(p -> p.name().equals(name)).findFirst().orElseThrow();
                        ordered.add(new BoundValue(null, prompt.type(), name));
                    } else {
                        ordered.add(parameters.values.get(index - names.size()));
                    }
                }
            }
            List<ResultColumn> columns = new ArrayList<>();
            for (RelDataTypeField field : root.validatedRowType.getFieldList()) {
                columns.add(new ResultColumn(field.getName(), field.getType()));
            }
            String completeSql = NamedParameters.unmark(write(complete), names::get);
            return new CompiledQuery(normalise(completeSql), normalise(sql.getSql()), ordered, columns,
                    references(root.rel), prompts);
        } catch (SqlParseException e) {
            SqlParserPos p = e.getPos();
            throw new CompilationException(List.of(new Diagnostic(p.getLineNum(), p.getColumnNum(),
                    p.getEndLineNum(), p.getEndColumnNum(), firstLine(e.getMessage()))), e);
        } catch (ValidationException | RelConversionException | RuntimeException e) {
            // A saved query used as a source fails when Calcite reads its row type or expands it.
            SavedQuerySchema.InvalidSavedQueryException invalid = SavedQuerySchema.find(e);
            if (invalid != null) {
                throw new CompilationException(List.of(Diagnostic.whole(invalid.getMessage())), e);
            }
            switch (e) {
                case ParameterException p -> throw new CompilationException(List.of(Diagnostic.whole(p.getMessage())), p);
                case ValidationException v -> throw new CompilationException(List.of(diagnostic(v)), v);
                case RelConversionException r ->
                        throw new CompilationException(List.of(Diagnostic.whole(firstLine(r.getMessage()))), r);
                case RuntimeException r -> throw r;
                default -> throw new IllegalStateException(e);
            }
        }
    }

    /**
     * Casts each use of a declared parameter to its type. A parameter alone in a select list with no declared
     * type has nothing to type it, so it is cast to VARCHAR: text, as Access makes an undeclared parameter.
     */
    private SqlNode typeParameters(SqlNode query, List<String> names) {
        SqlNode typed = query.accept(new SqlShuttle() {
            @Override
            public SqlNode visit(SqlDynamicParam param) {
                SqlTypeName type = param.getIndex() < names.size() ? parameterTypes.get(names.get(param.getIndex())) : null;
                return type == null ? param : cast(param, type);
            }
        });
        typed.accept(new SqlShuttle() {
            @Override
            public SqlNode visit(SqlCall call) {
                if (call instanceof SqlSelect select) {
                    SqlNodeList items = select.getSelectList();
                    for (int i = 0; i < items.size(); i++) {
                        SqlNode item = items.get(i);
                        if (item instanceof SqlDynamicParam p) {
                            items.set(i, cast(p, SqlTypeName.VARCHAR));
                        } else if (item.getKind() == SqlKind.AS && ((SqlCall) item).operand(0) instanceof SqlDynamicParam p) {
                            ((SqlCall) item).setOperand(0, cast(p, SqlTypeName.VARCHAR));
                        }
                    }
                }
                return super.visit(call);
            }
        });
        return typed;
    }

    private static SqlNode cast(SqlNode value, SqlTypeName type) {
        SqlBasicTypeNameSpec spec = type == SqlTypeName.DECIMAL
                ? new SqlBasicTypeNameSpec(type, 19, 6, SqlParserPos.ZERO) // Calcite's bare DECIMAL has no decimals
                : new SqlBasicTypeNameSpec(type, SqlParserPos.ZERO);
        return SqlStdOperatorTable.CAST.createCall(SqlParserPos.ZERO, value, new SqlDataTypeSpec(spec, SqlParserPos.ZERO));
    }

    /**
     * Validates a query assembled from separately parsed parts, as the designer assembles one from its
     * cells, without writing it as text first: a validation error keeps the position of the part at
     * fault. Calcite's Planner validates only after a parse (learning test CalcitePositionsLearningTest),
     * so it parses a constant query first; the assembled query is what it validates.
     *
     * @throws CompilationException with the validator's message and position
     */
    public void validate(SqlNode query) {
        Planner planner = Frameworks.getPlanner(config);
        try {
            planner.parse("VALUES 1");
            planner.validate(query);
        } catch (SqlParseException e) {
            throw new IllegalStateException("A constant query must parse", e);
        } catch (ValidationException e) {
            throw new CompilationException(List.of(diagnostic(e)), e);
        } catch (RuntimeException e) {
            SavedQuerySchema.InvalidSavedQueryException invalid = SavedQuerySchema.find(e);
            if (invalid != null) {
                throw new CompilationException(List.of(Diagnostic.whole(invalid.getMessage())), e);
            }
            throw e;
        }
    }

    /**
     * The named parameters, typed by the validator from where each is used, once each: the query's own
     * in the order they first appear, then those of the saved queries it uses, outer before inner. A
     * name used in the query and in a saved query it uses is one parameter, as in Access. A name used
     * with two kinds of type is refused: one value cannot be both.
     */
    private static List<QueryParameter> prompts(RelNode rel, List<String> names) {
        Map<Integer, RelDataType> types = new HashMap<>();
        rel.accept(new RelHomogeneousShuttle() {
            @Override
            public RelNode visit(RelNode other) {
                RelHomogeneousShuttle rels = this;
                other.accept(new RexShuttle() {
                    @Override
                    public RexNode visitDynamicParam(RexDynamicParam param) {
                        types.putIfAbsent(param.getIndex(), param.getType());
                        return param;
                    }

                    /** An EXISTS (Unique Records) holds a query of its own. */
                    @Override
                    public RexNode visitSubQuery(RexSubQuery subQuery) {
                        subQuery.rel.accept(rels);
                        return super.visitSubQuery(subQuery);
                    }
                });
                return super.visit(other);
            }
        });
        Map<String, RelDataType> byName = new LinkedHashMap<>();
        for (int i = 0; i < names.size(); i++) {
            RelDataType type = types.get(i);
            if (type == null) {
                continue;
            }
            RelDataType seen = byName.putIfAbsent(names.get(i), type);
            if (seen != null && seen.getFamily() != type.getFamily()) {
                throw new CompilationException(List.of(Diagnostic.whole("The parameter :" + names.get(i)
                        + " is used as both " + seen.getSqlTypeName() + " and " + type.getSqlTypeName()
                        + "; use a parameter for each.")), null);
            }
        }
        List<QueryParameter> prompts = new ArrayList<>();
        byName.forEach((name, type) -> prompts.add(new QueryParameter(name, type)));
        return prompts;
    }

    /**
     * The fields of each table the query reads. Calcite's {@link RelFieldTrimmer} puts a projection of
     * just the fields used (in the select list, joins, criteria and sorts) above each table scan; a
     * scan left without one uses every field. Saved queries are views, so their tables count too.
     */
    private static List<FieldReference> references(RelNode rel) {
        RelNode trimmed = new RelFieldTrimmer(null, RelFactories.LOGICAL_BUILDER.create(rel.getCluster(), null))
                .trim(withoutSubQueries(rel));
        Set<FieldReference> refs = new LinkedHashSet<>();
        new RelVisitor() {
            @Override
            public void visit(RelNode node, int ordinal, RelNode parent) {
                if (node instanceof TableScan scan) {
                    List<RelDataTypeField> fields = scan.getRowType().getFieldList();
                    ImmutableBitSet used = parent instanceof Project project
                            ? RelOptUtil.InputFinder.bits(project.getProjects(), null)
                            : ImmutableBitSet.range(fields.size());
                    for (int i : used) {
                        RelDataTypeField f = fields.get(i);
                        refs.add(new FieldReference(scan.getTable().getQualifiedName(), f.getName(),
                                f.getType().getSqlTypeName().getName()));
                    }
                }
                super.visit(node, ordinal, parent);
            }
        }.go(trimmed);
        return List.copyOf(refs);
    }

    /**
     * The query with its subqueries (Unique Records' EXISTS) made correlates, by Calcite's {@code SubQueryRemoveRule}, so
     * the field trimmer sees every field read, those the subquery correlates on too (a correlate keeps the fields it
     * requires). It is not decorrelated: Calcite's decorrelator cannot take a correlated field compared with anything
     * but a field of the subquery, such as criteria on the outer table's field (F9).
     */
    private static RelNode withoutSubQueries(RelNode rel) {
        HepPlanner planner = new HepPlanner(new HepProgramBuilder()
                .addRuleInstance(org.apache.calcite.rel.rules.CoreRules.FILTER_SUB_QUERY_TO_CORRELATE)
                .addRuleInstance(org.apache.calcite.rel.rules.CoreRules.PROJECT_SUB_QUERY_TO_CORRELATE)
                .build());
        planner.setRoot(rel);
        return planner.findBestExp();
    }

    /** Target SQL, one clause per line; the dialect writes and escapes every literal. */
    private SqlString write(RelNode rel) {
        return SubqueryNames.keep(new RelToSqlConverter(dialect.sqlDialect()).visitRoot(typedEmptyRows(rel)).asStatement())
                .toSqlString(c -> c.withDialect(dialect.sqlDialect()).withClauseStartsLine(true).withIndentation(0));
    }

    /**
     * VAR_SAMP and STDDEV_SAMP where the database has neither (SQLite), as n·Σx² − (Σx)² over n(n − 1): for whole
     * numbers the top is exact, so equal variances come out equal. Calcite's own stand-in sums squares in floating point
     * and subtracts (Σx)²/n, so groups whose variance is the same came out a little apart, and sorted or compared
     * wrongly (finding F7). Fewer than two values give null, as the functions do.
     */
    private SqlNode exactVariances(SqlNode node) {
        boolean variance = !dialect.sqlDialect().supportsAggregateFunction(SqlKind.VAR_SAMP);
        boolean deviation = !dialect.sqlDialect().supportsAggregateFunction(SqlKind.STDDEV_SAMP);
        if (!variance && !deviation) {
            return node;
        }
        return node.accept(new org.apache.calcite.sql.util.SqlShuttle() {
            @Override
            public SqlNode visit(org.apache.calcite.sql.SqlCall call) {
                SqlNode visited = super.visit(call);
                if (!(visited instanceof org.apache.calcite.sql.SqlCall c) || c.operandCount() != 1 || c.getFunctionQuantifier() != null) {
                    return visited;
                }
                // Before validation a function is known by its name alone.
                String name = c.getOperator().getName();
                boolean var = name.equalsIgnoreCase("VAR_SAMP") && variance;
                boolean sd = name.equalsIgnoreCase("STDDEV_SAMP") && deviation;
                if (!var && !sd) {
                    return visited;
                }
                SqlParserPos pos = c.getParserPosition();
                SqlNode x = c.operand(0);
                java.util.function.Supplier<SqlNode> n = () -> SqlStdOperatorTable.COUNT.createCall(pos, x.clone(x.getParserPosition()));
                java.util.function.Supplier<SqlNode> sum = () -> SqlStdOperatorTable.SUM.createCall(pos, x.clone(x.getParserPosition()));
                SqlNode squares = SqlStdOperatorTable.SUM.createCall(pos,
                        SqlStdOperatorTable.MULTIPLY.createCall(pos, x.clone(x.getParserPosition()), x.clone(x.getParserPosition())));
                SqlNode top = SqlStdOperatorTable.MINUS.createCall(pos, SqlStdOperatorTable.MULTIPLY.createCall(pos, n.get(), squares),
                        SqlStdOperatorTable.MULTIPLY.createCall(pos, sum.get(), sum.get()));
                SqlNode real = SqlStdOperatorTable.CAST.createCall(pos, top, new org.apache.calcite.sql.SqlDataTypeSpec(
                        new org.apache.calcite.sql.SqlBasicTypeNameSpec(org.apache.calcite.sql.type.SqlTypeName.DOUBLE, pos), pos));
                SqlNode one = org.apache.calcite.sql.SqlLiteral.createExactNumeric("1", pos);
                SqlNode bottom = SqlStdOperatorTable.MULTIPLY.createCall(pos, n.get(), SqlStdOperatorTable.MINUS.createCall(pos, n.get(), one));
                SqlNode varianceOf = new org.apache.calcite.sql.fun.SqlCase(pos, null,
                        SqlNodeList.of(SqlStdOperatorTable.GREATER_THAN.createCall(pos, n.get(), one.clone(pos))),
                        SqlNodeList.of(SqlStdOperatorTable.DIVIDE.createCall(pos, real, bottom)),
                        org.apache.calcite.sql.SqlLiteral.createNull(pos));
                return var ? varianceOf : SqlStdOperatorTable.POWER.createCall(pos, varianceOf,
                        org.apache.calcite.sql.SqlLiteral.createExactNumeric("0.5", pos));
            }
        });
    }

    /**
     * Rows no criteria can meet: Calcite plans them as a VALUES with no rows, which it writes as one row of bare NULLs
     * that a false condition removes. PostgreSQL types a bare NULL in VALUES as text, so arithmetic on it fails (a
     * query that should return no rows fails instead). Written as a row of NULLs each cast to its column's type, with
     * the same false condition, every database runs it.
     */
    private static RelNode typedEmptyRows(RelNode rel) {
        return rel.accept(new RelHomogeneousShuttle() {
            @Override
            public RelNode visit(RelNode other) {
                if (other instanceof org.apache.calcite.rel.core.Values values && values.getTuples().isEmpty()) {
                    org.apache.calcite.rex.RexBuilder rex = values.getCluster().getRexBuilder();
                    // CASTs Calcite keeps as written: a bare null literal it writes as NULL whatever its type.
                    List<org.apache.calcite.rex.RexNode> nulls = values.getRowType().getFieldList().stream()
                            .map(f -> rex.makeAbstractCast(f.getType(), rex.makeNullLiteral(f.getType()), false)).toList();
                    RelNode row = org.apache.calcite.rel.logical.LogicalProject.create(
                            org.apache.calcite.rel.logical.LogicalValues.createOneRow(values.getCluster()), List.of(), nulls,
                            values.getRowType().getFieldNames());
                    return org.apache.calcite.rel.logical.LogicalFilter.create(row, rex.makeLiteral(false));
                }
                return super.visit(other);
            }
        });
    }

    /**
     * Aggregates the target cannot run (SQLite has no STDDEV_SAMP or VAR_SAMP) are rewritten by
     * Calcite's {@link AggregateReduceFunctionsRule} into SUM and COUNT arithmetic. Only the kinds the
     * dialect declares unsupported are reduced, so other databases keep their own functions.
     */
    private RelNode reduceUnsupportedAggregates(RelNode rel) {
        EnumSet<SqlKind> unsupported = EnumSet.noneOf(SqlKind.class);
        rel.accept(new RelHomogeneousShuttle() {
            @Override
            public RelNode visit(RelNode other) {
                if (other instanceof Aggregate aggregate) {
                    for (AggregateCall call : aggregate.getAggCallList()) {
                        SqlKind kind = call.getAggregation().getKind();
                        if (!dialect.sqlDialect().supportsAggregateFunction(kind)) {
                            unsupported.add(kind);
                        }
                    }
                }
                return super.visit(other);
            }
        });
        if (unsupported.isEmpty()) {
            return rel;
        }
        HepPlanner planner = new HepPlanner(new HepProgramBuilder()
                .addRuleInstance(AggregateReduceFunctionsRule.Config.DEFAULT.withFunctionsToReduce(unsupported).toRule())
                .build());
        planner.setRoot(rel);
        return planner.findBestExp();
    }

    /**
     * Applies a shuttle to the conditions of filters (WHERE, HAVING) and joins only. A condition that
     * is a bare literal (a cross join's ON TRUE) is not a criterion and is left alone.
     */
    private static RelNode conditions(RelNode rel, RexShuttle shuttle) {
        return rel.accept(new RelHomogeneousShuttle() {
            @Override
            public RelNode visit(RelNode other) {
                RelNode visited = super.visit(other);
                RexNode condition = switch (visited) {
                    case Filter f -> f.getCondition();
                    case Join j -> j.getCondition();
                    default -> null;
                };
                return condition == null || condition instanceof RexLiteral ? visited : visited.accept(shuttle);
            }
        });
    }

    /** Replaces literal values in conditions with bind parameters, remembering each value and type. */
    private static final class Parameters extends RexShuttle {
        private final RexBuilder rex;
        private final int named;
        private final List<BoundValue> values = new ArrayList<>();

        /** @param named the markers the query's named parameters already use (0 to named - 1) */
        Parameters(RexBuilder rex, int named) {
            this.rex = rex;
            this.named = named;
        }

        /**
         * A SEARCH (Calcite's folded range, such as {@code x > 0 OR x IS NULL}) is expanded so its
         * values can be bound. The expansion can nest an OR inside an OR, which a Filter refuses, so
         * every rebuilt call is flattened.
         */
        @Override
        public RexNode visitCall(RexCall call) {
            RexNode visited = call.getKind() == SqlKind.SEARCH
                    ? RexUtil.expandSearch(rex, null, call).accept(this)
                    : super.visitCall(call);
            return RexUtil.flatten(rex, visited);
        }

        /** The conditions of a subquery (Unique Records' EXISTS) bind their values too. */
        @Override
        public RexNode visitSubQuery(RexSubQuery subQuery) {
            RexSubQuery visited = (RexSubQuery) super.visitSubQuery(subQuery);
            return visited.clone(conditions(visited.rel, this));
        }

        @Override
        public RexNode visitLiteral(RexLiteral literal) {
            SqlTypeName type = literal.getTypeName();
            if (literal.isNull() || type == SqlTypeName.SYMBOL || type == SqlTypeName.SARG) {
                return literal;
            }
            values.add(new BoundValue(value(literal), literal.getType()));
            return rex.makeDynamicParam(literal.getType(), named + values.size() - 1);
        }

        private static Object value(RexLiteral literal) {
            return switch (literal.getTypeName().getFamily()) {
                case CHARACTER -> literal.getValueAs(String.class);
                case NUMERIC -> literal.getValueAs(BigDecimal.class);
                case BOOLEAN -> literal.getValueAs(Boolean.class);
                case DATE -> literal.getValueAs(DateString.class);
                case TIME -> literal.getValueAs(TimeString.class);
                case TIMESTAMP -> literal.getValueAs(TimestampString.class);
                case null, default -> literal.getValue2();
            };
        }
    }

    /** The validator's message and position, without Calcite's "From line …" prefix. */
    private static Diagnostic diagnostic(ValidationException e) {
        Throwable cause = e.getCause();
        if (cause instanceof CalciteContextException c) {
            String message = c.getCause() != null ? c.getCause().getMessage() : c.getMessage();
            return new Diagnostic(c.getPosLine(), c.getPosColumn(), c.getEndPosLine(), c.getEndPosColumn(), message);
        }
        return Diagnostic.whole(firstLine(e.getMessage()));
    }

    private static String firstLine(String message) {
        return message == null ? "" : message.lines().findFirst().orElse("").strip();
    }

    /** Calcite writes the platform line separator; output is identical on every OS. */
    private static String normalise(String sql) {
        return sql.replace("\r\n", "\n").strip();
    }
}
