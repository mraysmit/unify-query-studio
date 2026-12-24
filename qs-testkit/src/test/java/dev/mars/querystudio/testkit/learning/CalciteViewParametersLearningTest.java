package dev.mars.querystudio.testkit.learning;

import org.apache.calcite.plan.Context;
import org.apache.calcite.plan.Contexts;
import org.apache.calcite.plan.RelOptTable;
import org.apache.calcite.rel.RelHomogeneousShuttle;
import org.apache.calcite.rel.RelNode;
import org.apache.calcite.rel.type.RelProtoDataType;
import org.apache.calcite.rex.RexDynamicParam;
import org.apache.calcite.rex.RexNode;
import org.apache.calcite.rex.RexShuttle;
import org.apache.calcite.schema.SchemaPlus;
import org.apache.calcite.schema.impl.ViewTable;
import org.apache.calcite.sql.type.SqlTypeName;
import org.apache.calcite.tools.Frameworks;
import org.apache.calcite.tools.Planner;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * How Calcite expands a view whose SQL has {@code ?} markers. A saved query with named parameters is
 * a view whose SQL is written with markers, since Calcite parses a view's SQL with its own parser,
 * which has no named parameters; the query that uses it must then tell the two sets of markers apart.
 */
class CalciteViewParametersLearningTest {

    static final RelProtoDataType TOTAL = f -> f.builder()
            .add("total", f.createTypeWithNullability(f.createSqlType(SqlTypeName.BIGINT), true)).build();

    /** A view that records each expansion, and the planner context it was expanded with. */
    static final class RecordingView extends ViewTable {
        final String name;
        final List<String> events;
        Context seen;

        RecordingView(String name, String sql, List<String> events) {
            super(Object[].class, TOTAL, sql, List.of(), List.of(name));
            this.name = name;
            this.events = events;
        }

        @Override
        public RelNode toRel(RelOptTable.ToRelContext context, RelOptTable table) {
            seen = context.getCluster().getPlanner().getContext();
            events.add("start " + name);
            RelNode rel = super.toRel(context, table);
            events.add("end " + name);
            return rel;
        }
    }

    static Planner planner(SchemaPlus schema, Context context) {
        return Frameworks.getPlanner(Frameworks.newConfigBuilder()
                .parserConfig(Fixture.canonicalParser())
                .defaultSchema(schema)
                .context(context)
                .build());
    }

    static List<Integer> markers(RelNode rel) {
        List<Integer> indexes = new ArrayList<>();
        rel.accept(new RelHomogeneousShuttle() {
            @Override
            public RelNode visit(RelNode other) {
                other.accept(new RexShuttle() {
                    @Override
                    public RexNode visitDynamicParam(RexDynamicParam param) {
                        indexes.add(param.getIndex());
                        return param;
                    }
                });
                return super.visit(other);
            }
        });
        return indexes;
    }

    @Test
    void aViewsMarkersAreNumberedFromZero_theSameNumbersAsTheQuerysOwn() throws Exception {
        SchemaPlus schema = Fixture.schema();
        schema.add("big", new RecordingView("big", "SELECT \"total\" FROM \"Orders\" WHERE \"total\" >= ?", new ArrayList<>()));
        Planner planner = planner(schema, Contexts.empty());
        RelNode rel = planner.rel(planner.validate(planner.parse(
                "SELECT \"b\".\"total\" FROM \"big\" AS \"b\" WHERE \"b\".\"total\" < ?"))).project();
        // Two different markers, one index: the view's cannot be told from the query's by number.
        assertThat(markers(rel)).containsExactlyInAnyOrder(0, 0);
    }

    @Test
    void theExpansionSeesThePlannersContext_soAQueryCanPassItsOwnStateToItsViews() throws Exception {
        SchemaPlus schema = Fixture.schema();
        RecordingView view = new RecordingView("big", "SELECT \"total\" FROM \"Orders\"", new ArrayList<>());
        schema.add("big", view);
        Object state = new Object();
        Planner planner = planner(schema, Contexts.of(state));
        planner.rel(planner.validate(planner.parse("SELECT \"b\".\"total\" FROM \"big\" AS \"b\"")));
        assertThat(view.seen.unwrap(Object.class)).isSameAs(state);
    }

    @Test
    void aViewInsideAViewIsExpandedWhileTheOuterViewIsBeingExpanded() throws Exception {
        SchemaPlus schema = Fixture.schema();
        List<String> events = new ArrayList<>();
        schema.add("inner", new RecordingView("inner", "SELECT \"total\" FROM \"Orders\" WHERE \"total\" >= ?", events));
        schema.add("outer", new RecordingView("outer", "SELECT \"i\".\"total\" FROM \"inner\" AS \"i\" WHERE \"i\".\"total\" < ?", events));
        Planner planner = planner(schema, Contexts.empty());
        RelNode rel = planner.rel(planner.validate(planner.parse("SELECT \"o\".\"total\" FROM \"outer\" AS \"o\""))).project();
        assertThat(events).containsExactly("start outer", "start inner", "end inner", "end outer");
        assertThat(markers(rel)).containsExactlyInAnyOrder(0, 0);
    }
}
