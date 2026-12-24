package dev.mars.querystudio.engine.design;

import dev.mars.querystudio.engine.catalog.CatalogReader;
import dev.mars.querystudio.engine.compiler.QueryCompiler;
import dev.mars.querystudio.engine.dialects.DialectSupport;
import dev.mars.querystudio.testkit.NorthstarDatabase;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.ShrinkingMode;
import net.jqwik.api.Tag;
import net.jqwik.api.lifecycle.AfterProperty;
import net.jqwik.api.lifecycle.AfterContainer;
import net.jqwik.api.lifecycle.BeforeContainer;
import org.apache.calcite.rel.RelFieldCollation.Direction;
import org.apache.calcite.rel.RelReferentialConstraint;
import org.apache.calcite.rel.type.RelDataTypeFactory;
import org.apache.calcite.rel.type.RelDataTypeField;
import org.apache.calcite.rel.type.RelDataTypeSystem;
import org.apache.calcite.schema.SchemaPlus;
import org.apache.calcite.schema.lookup.LikePattern;
import org.apache.calcite.sql.JoinType;
import org.apache.calcite.sql.fun.SqlStdOperatorTable;
import org.apache.calcite.sql.type.SqlTypeFactoryImpl;
import org.apache.calcite.util.mapping.IntPair;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The round trip guarantee over generated designs (technical design, "Round trip guarantee"): SQL
 * the designer wrote comes back as the same SQL, character for character, through design → SQL →
 * design → SQL. Designs are generated from the Northstar catalog: sources joined along its foreign
 * keys (sometimes a second copy of a table, sometimes a source left unjoined), then grid columns of
 * every kind with totals, sorts, Show, aliases and criteria cells written for each column's type.
 * Every generated design must also compile, so the property only covers real queries.
 *
 * <p>When the property fails, jqwik shrinks the design to the smallest that still fails and prints
 * the seed; add that design to {@link SqlToDesignTest#designs()} as a fixed case.
 */
class DesignRoundTripProperties {

    // The build replays a fixed set of designs (a fixed seed), so it is repeatable and unrelated work is never stopped by a
    // newly found edge case; fresh random designs are the hunt's work (below). The seeds are those of the hunt of 2026-12-14,
    // which found nothing in 20,000 designs.
    @Property(tries = 300, seed = "-389174206806879415")
    void designSqlRoundTripsThroughTheDesignView(@ForAll("designs") DesignView original) {
        // Unique Records (G36) only matters with several sources, and crosstabs (G35) need their parts: some such
        // designs must come up (about 5% of each is usual).
        net.jqwik.api.statistics.Statistics.label("Unique Records over several sources")
                .collect(original.uniqueRecords() && original.sources().size() > 1);
        net.jqwik.api.statistics.Statistics.label("Unique Records over several sources")
                .coverage(c -> c.check(true).percentage(p -> p >= 1));
        net.jqwik.api.statistics.Statistics.label("Crosstab").collect(original.crosstab());
        net.jqwik.api.statistics.Statistics.label("A renamed source")
                .collect(original.sources().stream().anyMatch(s -> s.alias().startsWith("My ")));
        net.jqwik.api.statistics.Statistics.label("A renamed source").coverage(c -> c.check(true).percentage(p -> p >= 1));
        net.jqwik.api.statistics.Statistics.label("Crosstab").coverage(c -> c.check(true).percentage(p -> p >= 1));
        roundTrips(original);
    }

    private static void roundTrips(DesignView original) {
        String sql = DesignCompiler.compile(original, NorthstarDesigns.compiler).canonicalSql();
        SqlToDesign.Result back = SqlToDesign.toDesign(sql);
        assertThat(back).as("SQL the designer wrote is representable:%n%s", sql).isInstanceOf(SqlToDesign.Representable.class);
        assertThat(DesignToSql.toSql(((SqlToDesign.Representable) back).design())).isEqualTo(sql);
    }

    // ------------------------------------------------------------------ the hunt: mvn -pl qs-engine test -Phunt

    static final Hunt HUNT = new Hunt("The round-trip hunt");

    /** Fresh random designs, many more than the build's, every failure kept and reported at the end (see {@link Hunt}). */
    @Property(tries = 20_000, shrinking = ShrinkingMode.OFF)
    @Tag("hunt")
    void hunt_roundTrip(@ForAll("designs") DesignView original) {
        HUNT.check("round trip", original, () -> roundTrips(original));
    }

    @AfterProperty
    void reportTheHunt() {
        HUNT.report();
    }

    @Provide
    Arbitrary<DesignView> designs() {
        return NorthstarDesigns.designs();
    }
}
