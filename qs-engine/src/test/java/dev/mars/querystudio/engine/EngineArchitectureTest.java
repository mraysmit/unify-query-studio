package dev.mars.querystudio.engine;

import org.junit.jupiter.api.Test;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.spi.ToolProvider;

import static org.assertj.core.api.Assertions.assertThat;

class EngineArchitectureTest {
    private static final String ENGINE = "dev.mars.querystudio.engine.";

    // Keep the former Maven dependency directions. The permitted graph is acyclic.
    private static final Map<String, Set<String>> ALLOWED = Map.of(
            "dialects", Set.of(),
            "catalog", Set.of("dialects"),
            "compiler", Set.of("dialects"),
            "design", Set.of("compiler", "dialects"),
            "execution", Set.of("compiler", "dialects"));

    @Test
    void compiledPackagesRespectEngineBoundaries() {
        var text = new StringWriter();
        var out = new PrintWriter(text);
        int status = ToolProvider.findFirst("jdeps").orElseThrow().run(out, out,
                "-verbose:package", "-filter:none", "target/classes");
        assertThat(status).as(text.toString()).isZero();

        var packages = new TreeSet<String>();
        var violations = new TreeSet<String>();
        for (String line : text.toString().lines().toList()) {
            String[] parts = line.strip().split("\\s+");
            if (parts.length < 3 || !parts[1].equals("->") || parts[0].equals("classes")) continue;
            assertThat(parts[0]).startsWith(ENGINE);
            String from = parts[0].substring(ENGINE.length());
            packages.add(from);
            String to = parts[2];
            if (!to.startsWith("dev.mars.") || to.equals(parts[0])) continue;
            if (!to.startsWith(ENGINE) || !ALLOWED.getOrDefault(from, Set.of()).contains(to.substring(ENGINE.length()))) {
                violations.add(parts[0] + " -> " + to);
            }
        }
        assertThat(packages).containsExactlyInAnyOrderElementsOf(ALLOWED.keySet());
        assertThat(violations).isEmpty();
    }
}
