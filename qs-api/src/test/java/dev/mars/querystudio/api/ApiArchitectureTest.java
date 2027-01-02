package dev.mars.querystudio.api;

import org.junit.jupiter.api.Test;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.spi.ToolProvider;
import java.util.stream.Stream;

import static java.util.stream.Collectors.toSet;
import static org.assertj.core.api.Assertions.assertThat;

class ApiArchitectureTest {
    @Test
    void apiPackagesOnlyHttpAndLoadsDesignerAssetsFromTheirOwnModule() {
        var classes = Path.of("target/classes");
        var root = classes.resolve("dev/mars/querystudio/api");
        assertThat(classes.resolve("dev/mars/querystudio/server")).doesNotExist();
        assertThat(root.resolve("http/SavedQueriesResource.class")).isRegularFile();
        assertThat(root.resolve("application")).doesNotExist();
        assertThat(root.resolve("infrastructure")).doesNotExist();
        assertThat(classes.resolve("META-INF/resources")).doesNotExist();
        for (var name : new String[]{"index.html", "unify.html", "js/bootstrap.js"}) {
            assertThat(getClass().getResource("/META-INF/resources/" + name)).as(name).isNotNull();
        }
    }

    private static final String API = "dev.mars.querystudio.api.";
    private static final String SERVER = "dev.mars.querystudio.server.";

    /**
     * All the server offers to the API: its use cases, then what they take and return. Add a type here only when
     * the API is meant to use it, and take it out when nothing does.
     */
    private static final Set<String> PERMITTED = Set.of(
            "connections.Connections", "connections.Personal",
            "design.CatalogService", "design.DesignService", "design.FunctionsService", "design.SqlService",
            "preview.PreviewService", "preview.Runs", "queries.SavedQueries", "queries.ProjectFiles",
            "workspace.Editors", "workspace.EditorRuns", "workspace.GridEditor", "workspace.Workspaces",
            "Actor", "Problem", "connections.DatabaseUnavailable", "library.RequestScope", "library.QueryData",
            "design.DesignEdits", "design.DesignJson", "design.DiagnosticJson", "design.GridChoices");

    private record Use(String from, String to) {
        boolean by(String part) { return from.startsWith(API + part + "."); }
        boolean of(String part) { return to.startsWith(SERVER + part + "."); }
    }

    /** Every reference in the compiled API, with nested types counted as the class that holds them. */
    private static List<Use> references() {
        var text = new StringWriter();
        var out = new PrintWriter(text);
        int status = ToolProvider.findFirst("jdeps").orElseThrow().run(out, out,
                "-verbose:class", "-filter:none", "target/classes");
        assertThat(status).as(text.toString()).isZero();
        var uses = text.toString().lines().map(line -> line.strip().split("\\s+"))
                .filter(parts -> parts.length >= 3 && parts[0].startsWith(API) && parts[1].equals("->"))
                .map(parts -> new Use(parts[0].split("\\$")[0], parts[2].split("\\$")[0])).distinct().toList();
        assertThat(uses).isNotEmpty();
        return uses;
    }

    @Test
    void resourcesUseOnlyThePermittedUseCases() {
        var used = references().stream().filter(use -> use.by("http") && use.of("application"))
                .map(use -> use.to().substring((SERVER + "application.").length())).collect(toSet());
        assertThat(used).containsExactlyInAnyOrderElementsOf(PERMITTED);
    }

    @Test
    void resourcesReachNoDatabaseEngineOrAdapter() {
        assertThat(references()).filteredOn(use -> use.by("http")).noneMatch(use ->
                Stream.of("java.sql.", "javax.sql.", "io.agroal.", "org.postgresql.", "org.sqlite.", "org.apache.calcite.")
                        .anyMatch(use.to()::startsWith)
                || use.to().startsWith("dev.mars.querystudio.") && !use.to().startsWith(API + "http.") && !use.of("application"));
    }

    @Test
    void signInAndWiringLiveInBootstrapWhichAloneMayReachInfrastructure() {
        assertThat(references()).allMatch(use -> use.by("http") || use.by("bootstrap"));
        assertThat(references()).filteredOn(use -> use.of("infrastructure")).allMatch(use -> use.by("bootstrap"));
        assertThat(references()).filteredOn(use -> use.by("http")).noneMatch(use ->
                use.to().startsWith("io.quarkus.oidc.") || use.to().startsWith("io.quarkus.vertx.http.runtime.security."));
    }
}
