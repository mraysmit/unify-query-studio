package com.unify.querystudio.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.spi.ToolProvider;

import static org.assertj.core.api.Assertions.assertThat;

/** Read compiled references with the JDK, including fully qualified types and nested REST records. */
class ServerArchitectureTest {
    private static final String SERVER = "com.unify.querystudio.server.";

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

    private static void check(String from, String to, Set<String> issues) {
    }
}
