package dev.mars.querystudio.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.spi.ToolProvider;

import static org.assertj.core.api.Assertions.assertThat;

/** Read compiled references with the JDK, including fully qualified types and nested REST records. */
class ServerArchitectureTest {
    private static final String SERVER = "dev.mars.querystudio.server.";

    @Test
    void noServerCodeIsLeftOutsideTheApplicationHttpAndInfrastructurePackages() throws Exception {
        Path root = Path.of("target/classes/dev/mars/querystudio/server");
        try (var classes = Files.list(root)) {
            assertThat(classes.filter(Files::isRegularFile).map(path -> path.getFileName().toString())
                    .filter(name -> name.endsWith(".class")).toList()).isEmpty();
        }
        for (String service : new String[]{"preview/PreviewService", "design/DesignService", "design/CatalogService", "design/SqlService"}) {
            assertThat(root.resolve("application/" + service + ".class")).isRegularFile();
        }
    }

    @Test
    void serverIsAnIndependentJavaLibrary() {
        var classes = Path.of("target/classes");
        assertThat(classes.resolve("dev/mars/querystudio/api")).doesNotExist();
        assertThat(classes.resolve("dev/mars/querystudio/server/http")).doesNotExist();
        assertThat(classes.resolve("META-INF/resources")).doesNotExist();
        assertThat(getClass().getClassLoader().getResource("jakarta/ws/rs/Path.class")).isNull();
        assertThat(getClass().getClassLoader().getResource("io/quarkus/runtime/Quarkus.class")).isNull();
    }

    @Test
    void serviceContractsReturnDomainOutcomesAndMeasurements() {
        var outcome = dev.mars.querystudio.server.application.preview.PreviewService.Result.class;
        var compile = dev.mars.querystudio.server.application.design.DesignService.Result.class;
        assertThat(outcome.getRecordComponents()).noneMatch(field -> field.getName().equals("status"));
        assertThat(compile.getRecordComponents()).noneMatch(field -> field.getName().equals("timing")
                && field.getType() == String.class);
    }

    @Test
    void serverUsesOnlyDeclaredDependencies() {
        assertThat(violations(Path.of("target/classes/dev/mars/querystudio/server"))).isEmpty();
    }

    @Test
    void rejectsReverseDependenciesAndNewLegacyExceptions(@TempDir Path classes) throws Exception {
        fixture(classes, "application.library.Save",
                "jakarta.ws.rs.WebApplicationException", "io.vertx.ext.web.RoutingContext",
                "java.sql.Connection", SERVER + "http.Queries$Request", SERVER + "infrastructure.Store",
                SERVER + "SavedQueriesResource$QueryView", "tools.jackson.databind.ObjectMapper",
                "com.fasterxml.jackson.annotation.JsonInclude");
        fixture(classes, "infrastructure.Store", SERVER + "http.Queries", "java.sql.Connection");
        fixture(classes, "http.Queries", SERVER + "application.library.Save", "javax.sql.DataSource",
                SERVER + "application.library.QueryLibrary", "dev.mars.querystudio.engine.compiler.QueryCompiler");
        fixture(classes, "NewLegacyClass", "java.lang.String");
        fixture(classes, "JsonValues", "io.vertx.core.Vertx");
        assertThat(violations(classes)).containsExactlyInAnyOrder(
                "application.library.Save -> jakarta.ws.rs.WebApplicationException",
                "application.library.Save -> io.vertx.ext.web.RoutingContext",
                "application.library.Save -> java.sql.Connection",
                "application.library.Save -> http.Queries",
                "application.library.Save -> infrastructure.Store",
                "application.library.Save -> SavedQueriesResource",
                "application.library.Save -> tools.jackson.databind.ObjectMapper",
                "application.library.Save -> com.fasterxml.jackson.annotation.JsonInclude",
                "infrastructure.Store -> http.Queries",
                "http.Queries -> javax.sql.DataSource",
                "http.Queries -> application.library.QueryLibrary",
                "http.Queries -> dev.mars.querystudio.engine.compiler.QueryCompiler",
                "cyclic package dependency: application.library",
                "cyclic package dependency: http",
                "cyclic package dependency: infrastructure",
                "unclassified: NewLegacyClass",
                "unclassified: JsonValues");
    }

    @Test
    void portsAndAdaptersPointInwards(@TempDir Path classes) throws Exception {
        fixture(classes, "http.Queries", SERVER + "application.library.Save", "jakarta.ws.rs.POST");
        fixture(classes, "application.library.Save", SERVER + "application.library.Repository", "java.util.UUID");
        fixture(classes, "infrastructure.Store", SERVER + "application.library.Repository", "java.sql.Connection");
        assertThat(violations(classes)).isEmpty();
    }

    private static void fixture(Path root, String name, String... references) throws Exception {
        ClassDesc owner = ClassDesc.of(SERVER + name);
        Path path = root.resolve((SERVER + name).replace('.', '/') + ".class");
        Files.createDirectories(path.getParent());
        ClassFile.of().buildTo(path, owner, builder -> {
            for (int i = 0; i < references.length; i++) {
                builder.withField("field" + i, ClassDesc.of(references[i]), 0);
            }
        });
    }

    @Test
    void rejectsIndirectApplicationPackageCycles(@TempDir Path classes) throws Exception {
        fixture(classes, "application.design.Compile", SERVER + "application.execution.Rows");
        fixture(classes, "application.execution.Rows", SERVER + "application.preview.Run");
        fixture(classes, "application.preview.Run", SERVER + "application.design.Catalog");
        assertThat(violations(classes)).contains("cyclic package dependency: application.design");
    }

    private static boolean reaches(Map<String, Set<String>> edges, String from, String target, Set<String> visited) {
        if (!visited.add(from)) return false;
        var dependencies = edges.getOrDefault(from, Set.of());
        return dependencies.contains(target) || dependencies.stream().anyMatch(next -> reaches(edges, next, target, visited));
    }

    private static Set<String> violations(Path classes) {
        var text = new StringWriter();
        var out = new PrintWriter(text);
        int status = ToolProvider.findFirst("jdeps").orElseThrow()
                .run(out, out, "-verbose:class", "-filter:none", classes.toString());
        assertThat(status).as(text.toString()).isZero();
        var issues = new TreeSet<String>();
        Map<String, Set<String>> packages = new TreeMap<>();
        int edges = 0;
        for (String line : text.toString().lines().toList()) {
            String[] parts = line.strip().split("\\s+");
            if (parts.length < 3 || !parts[0].startsWith(SERVER) || !parts[1].equals("->")) continue;
            edges++;
            String from = topLevel(parts[0]), to = topLevel(parts[2]);
            check(from, to, issues);
            if (parts[2].startsWith(SERVER) && from.contains(".") && to.contains(".")) {
                String source = from.substring(0, from.lastIndexOf('.'));
                String target = to.substring(0, to.lastIndexOf('.'));
                if (!source.equals(target)) packages.computeIfAbsent(source, key -> new TreeSet<>()).add(target);
            }
        }
        for (String name : packages.keySet()) {
            if (reaches(packages, name, name, new TreeSet<>())) issues.add("cyclic package dependency: " + name);
        }
        assertThat(edges).as("server references in %s", classes).isPositive();
        return issues;
    }

    private static String topLevel(String name) {
        String outer = name.split("\\$", 2)[0];
        return outer.startsWith(SERVER) ? outer.substring(SERVER.length()) : outer;
    }

    private static final Set<String> JDBC = Set.of("java.sql", "javax.sql", "io.agroal", "org.postgresql", "org.sqlite");
    private static final Set<String> HTTP = Set.of("jakarta.ws.rs", "io.vertx", "org.jboss.resteasy");

    private static String library(String type) {
        for (String prefix : JDBC) if (type.startsWith(prefix + ".")) return prefix;
        for (String prefix : HTTP) if (type.startsWith(prefix + ".")) return prefix;
        return type;
    }

    private static void check(String from, String to, Set<String> issues) {
        if (from.equals(to)) return;
        String dependency = library(to);
        boolean sql = JDBC.contains(dependency);
        boolean http = HTTP.contains(dependency) || to.startsWith("http.") || to.startsWith("dev.mars.querystudio.api.");
        boolean infrastructure = to.startsWith("infrastructure.");
        boolean unclassified = !to.contains(".") || to.startsWith("dev.mars.querystudio.server.");
        boolean forbidden;
        if (from.startsWith("application.")) {
            forbidden = http || sql || infrastructure || unclassified
                    || to.startsWith("io.quarkus.") || to.startsWith("jakarta.enterprise.")
                    || to.startsWith("tools.jackson.") || to.startsWith("com.fasterxml.jackson.");
        } else if (from.startsWith("http.")) {
            forbidden = infrastructure || sql || unclassified
                    || to.equals("application.library.QueryLibrary")
                    || to.equals("application.design.Catalogs")
                    || to.startsWith("dev.mars.querystudio.engine.compiler.");
        } else if (from.startsWith("infrastructure.")) {
            forbidden = http || unclassified;
        } else {
            issues.add("unclassified: " + from);
            return;
        }
        if (forbidden) issues.add(from + " -> " + to);
    }
}
