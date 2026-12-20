package com.unify.querystudio.server;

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
import java.util.TreeSet;
import java.util.spi.ToolProvider;

import static org.assertj.core.api.Assertions.assertThat;

/** Read compiled references with the JDK, including fully qualified types and nested REST records. */
class ServerArchitectureTest {
    private static final String SERVER = "com.unify.querystudio.server.";

    @Test
    void noServerCodeIsLeftOutsideTheApplicationHttpAndInfrastructurePackages() throws Exception {
        Path root = Path.of("target/classes/com/unify/querystudio/server");
        try (var classes = Files.list(root)) {
            assertThat(classes.filter(Files::isRegularFile).map(path -> path.getFileName().toString())
                    .filter(name -> name.endsWith(".class")).toList()).isEmpty();
        }
        for (String service : new String[]{"preview/PreviewService", "design/DesignService", "design/CatalogService", "design/SqlService"}) {
            assertThat(root.resolve("application/" + service + ".class")).isRegularFile();
        }
    }

    @Test
    void serverUsesOnlyDeclaredDependencies() {
        assertThat(violations(Path.of("target/classes/com/unify/querystudio/server"))).isEmpty();
    }

    @Test
    void rejectsReverseDependenciesAndNewLegacyExceptions(@TempDir Path classes) throws Exception {
        fixture(classes, "application.library.Save",
                "jakarta.ws.rs.WebApplicationException", "io.vertx.ext.web.RoutingContext",
                "java.sql.Connection", SERVER + "http.Queries$Request", SERVER + "infrastructure.Store",
                SERVER + "SavedQueriesResource$QueryView");
        fixture(classes, "infrastructure.Store", SERVER + "http.Queries", "java.sql.Connection");
        fixture(classes, "http.Queries", SERVER + "application.library.Save", "javax.sql.DataSource");
        fixture(classes, "NewLegacyClass", "java.lang.String");
        fixture(classes, "JsonValues", "io.vertx.core.Vertx");
        assertThat(violations(classes)).containsExactlyInAnyOrder(
                "application.library.Save -> jakarta.ws.rs.WebApplicationException",
                "application.library.Save -> io.vertx.ext.web.RoutingContext",
                "application.library.Save -> java.sql.Connection",
                "application.library.Save -> http.Queries",
                "application.library.Save -> infrastructure.Store",
                "application.library.Save -> SavedQueriesResource",
                "infrastructure.Store -> http.Queries",
                "http.Queries -> javax.sql.DataSource",
                "unclassified: NewLegacyClass",
                "JsonValues -> io.vertx.core.Vertx");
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

    private static Set<String> violations(Path classes) {
        var text = new StringWriter();
        var out = new PrintWriter(text);
        int status = ToolProvider.findFirst("jdeps").orElseThrow()
                .run(out, out, "-verbose:class", "-filter:none", classes.toString());
        assertThat(status).as(text.toString()).isZero();
        var issues = new TreeSet<String>();
        int edges = 0;
        for (String line : text.toString().lines().toList()) {
            String[] parts = line.strip().split("\\s+");
            if (parts.length < 3 || !parts[0].startsWith(SERVER) || !parts[1].equals("->")) continue;
            edges++;
            check(topLevel(parts[0]), topLevel(parts[2]), issues);
        }
        assertThat(edges).as("server references in %s", classes).isPositive();
        return issues;
    }

    private static String topLevel(String name) {
        String outer = name.split("\\$", 2)[0];
        return outer.startsWith(SERVER) ? outer.substring(SERVER.length()) : outer;
    }

    // Only the named top-level classes (and their nested types) retain legacy dependencies.
    // The values list the existing server classes and restricted libraries each one may use.
    private static final Map<String, String> LEGACY = Map.ofEntries(
            // M15: request context and repository
            Map.entry("SavedQueriesResource", "Catalogs DiagnosticJson RunsResource http.LibraryRequest TargetDatabases jakarta.ws.rs java.sql"),
            Map.entry("JsonValues", ""),
            // M16: connections, identity and pools
            Map.entry("ConnectionsResource", "PersonalConnections QueryStudioConfig TargetDatabases jakarta.ws.rs"),
            Map.entry("DevSignIn", "QueryStudioConfig io.vertx"),
            Map.entry("SignInTenants", "io.vertx"),
            Map.entry("PersonalConnections", "ConnectionsResource PersonalResource QueryStudioConfig http.ConnectionRequest infrastructure.PoolFactory io.agroal java.sql javax.sql"),
            Map.entry("PersonalResource", "ConnectionsResource PersonalConnections jakarta.ws.rs"),
            Map.entry("QueryStudioConfig", ""),
            Map.entry("TargetDatabases", "PersonalConnections QueryStudioConfig infrastructure.PoolFactory io.agroal jakarta.ws.rs java.sql"),
            // M17: design and catalog
            Map.entry("CatalogResource", "Catalogs TargetDatabases jakarta.ws.rs java.sql"),
            Map.entry("Catalogs", "http.LibraryRequest TargetDatabases java.sql"),
            Map.entry("DesignJson", ""),
            Map.entry("DesignResource", "AuditLog Catalogs DesignJson DiagnosticJson QueryStudioConfig http.LibraryRequest TargetDatabases jakarta.ws.rs java.sql"),
            Map.entry("DiagnosticJson", ""),
            Map.entry("FunctionsResource", "TargetDatabases jakarta.ws.rs"),
            Map.entry("SqlResource", "Catalogs DesignJson DiagnosticJson TargetDatabases jakarta.ws.rs java.sql"),
            // M18: execution and audit
            Map.entry("AuditLog", "io.agroal java.sql"),
            Map.entry("DatabaseErrors", "RunsResource jakarta.ws.rs org.jboss.resteasy java.sql"),
            Map.entry("RunCancelResource", "Runs jakarta.ws.rs"),
            Map.entry("Runs", ""),
            Map.entry("RunsResource", "AuditLog Catalogs DiagnosticJson JsonValues QueryStudioConfig Runs http.LibraryRequest TargetDatabases jakarta.ws.rs java.sql"));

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
        boolean http = HTTP.contains(dependency) || to.startsWith("http.");
        boolean infrastructure = to.startsWith("infrastructure.");
        boolean forbidden;
        if (from.startsWith("application.")) {
            forbidden = http || sql || infrastructure || LEGACY.containsKey(to)
                    || to.startsWith("io.quarkus.") || to.startsWith("jakarta.enterprise.");
        } else if (from.startsWith("http.")) {
            forbidden = infrastructure || sql || LEGACY.containsKey(to);
        } else if (from.startsWith("infrastructure.")) {
            forbidden = http || LEGACY.containsKey(to);
        } else if (LEGACY.containsKey(from)) {
            forbidden = (sql || http || infrastructure || LEGACY.containsKey(to))
                    && !Set.of(LEGACY.get(from).split(" ")).contains(dependency);
        } else {
            issues.add("unclassified: " + from);
            return;
        }
        if (forbidden) issues.add(from + " -> " + to);
    }
}
