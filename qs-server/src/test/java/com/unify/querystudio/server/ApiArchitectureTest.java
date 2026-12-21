package com.unify.querystudio.server;

import org.junit.jupiter.api.Test;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.util.spi.ToolProvider;

import static org.assertj.core.api.Assertions.assertThat;

class ApiArchitectureTest {
    @Test
    void apiPackagesOnlyHttpAndLoadsDesignerAssetsFromTheirOwnModule() {
        var classes = Path.of("target/classes");
        var root = classes.resolve("com/unify/querystudio/server");
        assertThat(root.resolve("http/SavedQueriesResource.class")).isRegularFile();
        assertThat(root.resolve("application")).doesNotExist();
        assertThat(root.resolve("infrastructure")).doesNotExist();
        assertThat(classes.resolve("META-INF/resources")).doesNotExist();
        for (var name : new String[]{"index.html", "unify.html", "js/bootstrap.js"}) {
            assertThat(getClass().getResource("/META-INF/resources/" + name)).as(name).isNotNull();
        }
    }

    @Test
    void resourcesUseTheServerFacadeOnly() {
        var text = new StringWriter();
        var out = new PrintWriter(text);
        int status = ToolProvider.findFirst("jdeps").orElseThrow().run(out, out,
                "-verbose:class", "-filter:none", "target/classes");
        assertThat(status).as(text.toString()).isZero();
        var dependencies = text.toString().lines().map(line -> line.strip().split("\\s+"))
                .filter(parts -> parts.length >= 3 && parts[0].startsWith("com.unify.querystudio.server.http."))
                .map(parts -> parts[2]).distinct().toList();
        assertThat(dependencies).isNotEmpty().noneMatch(type ->
                type.startsWith("java.sql.") || type.startsWith("javax.sql.") || type.startsWith("io.agroal.")
                || type.startsWith("org.postgresql.") || type.startsWith("org.sqlite.")
                || type.startsWith("org.apache.calcite.")
                || type.startsWith("com.unify.querystudio.") && !type.startsWith("com.unify.querystudio.server.http.")
                    && !type.startsWith("com.unify.querystudio.server.application.")
                || type.startsWith("com.unify.querystudio.server.application.library.QueryLibrary")
                || type.startsWith("com.unify.querystudio.server.application.design.Catalogs"));
    }
}
