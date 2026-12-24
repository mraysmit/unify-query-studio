package dev.mars.querystudio.engine.compiler;

import java.util.ArrayList;
import java.util.List;

/**
 * The name of every parameter marker in one compile, by the marker's index. The query's own markers
 * come first, numbered as Calcite's parser numbers them; each saved query the query uses then
 * reserves the next indexes for its markers ({@link #reserve}), since Calcite numbers a view's markers
 * from 0 again (learning test CalciteViewParametersLearningTest). A compile passes its register to the
 * saved queries it expands through the planner's context.
 *
 * <p>Not thread-safe: one compile, one thread.
 */
final class ParameterNames {

    private final List<String> names;

    ParameterNames(List<String> queryNames) {
        this.names = new ArrayList<>(queryNames);
    }

    /**
     * Reserves an index for each marker of a saved query, in order.
     *
     * @return the first: the saved query's marker {@code i} becomes {@code first + i}
     */
    int reserve(List<String> savedQueryNames) {
        int first = names.size();
        names.addAll(savedQueryNames);
        return first;
    }

    /** Every name so far, by index. */
    List<String> names() {
        return List.copyOf(names);
    }
}
