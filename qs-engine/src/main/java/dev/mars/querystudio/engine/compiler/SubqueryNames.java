package dev.mars.querystudio.engine.compiler;

import org.apache.calcite.sql.JoinConditionType;
import org.apache.calcite.sql.SqlBasicCall;
import org.apache.calcite.sql.SqlCall;
import org.apache.calcite.sql.SqlIdentifier;
import org.apache.calcite.sql.SqlJoin;
import org.apache.calcite.sql.SqlKind;
import org.apache.calcite.sql.SqlNode;
import org.apache.calcite.sql.SqlNodeList;
import org.apache.calcite.sql.SqlOrderBy;
import org.apache.calcite.sql.SqlSelect;
import org.apache.calcite.sql.fun.SqlStdOperatorTable;
import org.apache.calcite.sql.parser.SqlParserPos;
import org.apache.calcite.sql.validate.SqlValidatorUtil;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

/**
 * Columns named true or false in a subquery. SQLite ignores those names there (its {@code SELECT *} shows such a
 * column as {@code column1}) and reads an outer query's {@code "true"} as the text {@code 'true'}; Calcite writes such
 * subqueries where the database lacks a clause, as for Top Values as a percentage, so a crosstab's true and false
 * columns came back as text. In each subquery in a FROM they gain underscores until the name is unused. The query
 * around it refers to them so, and outputs them under their own names still.
 */
final class SubqueryNames {

    private static final SqlParserPos POS = SqlParserPos.ZERO;

    private SubqueryNames() {
    }

    /** The statement with its subqueries' true and false columns renamed, changed in place. */
    static SqlNode keep(SqlNode node) {
        switch (node) {
            case SqlSelect select -> keepIn(select);
            case SqlOrderBy orderBy -> keep(orderBy.query);
            case SqlCall call -> call.getOperandList().forEach(o -> {
                if (o != null) keep(o);
            });
            case SqlNodeList list -> list.forEach(n -> {
                if (n != null) keep(n);
            });
            default -> {
            }
        }
        return node;
    }

    private static boolean troublesome(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.equals("true") || lower.equals("false");
    }

    private static void keepIn(SqlSelect select) {
        // Inner queries first, so each renames its own columns before this one refers to them.
        Map<String, String> bare = new HashMap<>();
        Map<String, Map<String, String>> qualified = new HashMap<>();
        if (select.getFrom() != null) {
            fromItems(select.getFrom(), bare, qualified);
        }
        for (SqlNode clause : new SqlNode[] {select.getWhere(), select.getHaving(), select.getQualify()}) {
            if (clause != null) keep(clause);
        }
        select.getSelectList().forEach(item -> {
            if (item != null) keep(item);
        });
        if (bare.isEmpty()) {
            return;
        }
        SqlNodeList items = select.getSelectList();
        for (int i = 0; i < items.size(); i++) {
            SqlNode item = items.get(i);
            SqlNode renamed = rename(item, bare, qualified);
            if (item instanceof SqlIdentifier id && renamed != item) {
                // A column output as it is keeps its own name.
                renamed = SqlStdOperatorTable.AS.createCall(POS, renamed, new SqlIdentifier(id.names.getLast(), POS));
            }
            items.set(i, renamed);
        }
        select.setWhere(rename(select.getWhere(), bare, qualified));
        select.setGroupBy((SqlNodeList) rename(select.getGroup(), bare, qualified));
        select.setHaving(rename(select.getHaving(), bare, qualified));
        select.setQualify(rename(select.getQualify(), bare, qualified));
        select.setOrderBy((SqlNodeList) rename(select.getOrderList(), bare, qualified));
    }

    /** Each subquery in the FROM: kept itself, then its true and false columns renamed, noted under its alias. */
    private static void fromItems(SqlNode from, Map<String, String> bare, Map<String, Map<String, String>> qualified) {
        if (from instanceof SqlJoin join) {
            fromItems(join.getLeft(), bare, qualified);
            fromItems(join.getRight(), bare, qualified);
            if (!bare.isEmpty() && join.getConditionType() == JoinConditionType.ON) {
                // SqlJoin's sixth operand is the ON condition.
                join.setOperand(5, rename(join.getCondition(), bare, qualified));
            }
            return;
        }
        if (from instanceof SqlBasicCall as && as.getKind() == SqlKind.AS) {
            SqlNode query = as.operand(0);
            if (query instanceof SqlSelect || query instanceof SqlOrderBy) {
                keep(query);
                SqlSelect inner = query instanceof SqlOrderBy o ? (o.query instanceof SqlSelect s ? s : null) : (SqlSelect) query;
                if (inner == null) return;
                Map<String, String> names = new HashMap<>();
                SqlNodeList items = inner.getSelectList();
                var outputs = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
                for (int i = 0; i < items.size(); i++) {
                    outputs.add(SqlValidatorUtil.alias(items.get(i), i));
                }
                for (int i = 0; i < items.size(); i++) {
                    if (items.get(i) instanceof SqlBasicCall item && item.getKind() == SqlKind.AS
                            && item.operand(1) instanceof SqlIdentifier name && name.isSimple() && troublesome(name.getSimple())) {
                        String renamed = name.getSimple() + "_";
                        while (!outputs.add(renamed)) renamed += "_";
                        item.setOperand(1, new SqlIdentifier(renamed, POS));
                        names.put(name.getSimple().toLowerCase(Locale.ROOT), renamed);
                    }
                }
                if (!names.isEmpty()) {
                    bare.putAll(names);
                    qualified.put(((SqlIdentifier) as.operand(1)).getSimple().toLowerCase(Locale.ROOT), names);
                }
            }
        }
    }

    /** References to renamed columns, renamed; nested queries are left to their own scope. */
    private static SqlNode rename(SqlNode node, Map<String, String> bare, Map<String, Map<String, String>> qualified) {
        switch (node) {
            case null -> {
                return null;
            }
            case SqlIdentifier id -> {
                String last = id.names.getLast().toLowerCase(Locale.ROOT);
                if (id.names.size() == 1 && bare.containsKey(last)) {
                    return new SqlIdentifier(bare.get(last), id.getParserPosition());
                }
                if (id.names.size() == 2) {
                    Map<String, String> names = qualified.get(id.names.getFirst().toLowerCase(Locale.ROOT));
                    if (names != null && names.containsKey(last)) {
                        return new SqlIdentifier(List.of(id.names.getFirst(), names.get(last)), id.getParserPosition());
                    }
                }
                return id;
            }
            case SqlSelect select -> {
                return select;
            }
            case SqlNodeList list -> {
                for (int i = 0; i < list.size(); i++) {
                    list.set(i, rename(list.get(i), bare, qualified));
                }
                return list;
            }
            case SqlBasicCall call -> {
                List<SqlNode> operands = call.getOperandList();
                for (int i = 0; i < operands.size(); i++) {
                    // An AS keeps its name: only what it names is renamed.
                    if (call.getKind() == SqlKind.AS && i > 0) break;
                    SqlNode before = operands.get(i);
                    SqlNode after = rename(before, bare, qualified);
                    if (after != before) call.setOperand(i, after);
                }
                return call;
            }
            case SqlCall call -> {
                List<SqlNode> operands = call.getOperandList();
                for (int i = 0; i < operands.size(); i++) {
                    SqlNode before = operands.get(i);
                    SqlNode after = rename(before, bare, qualified);
                    if (after != before) call.setOperand(i, after);
                }
                return call;
            }
            default -> {
                return node;
            }
        }
    }
}
