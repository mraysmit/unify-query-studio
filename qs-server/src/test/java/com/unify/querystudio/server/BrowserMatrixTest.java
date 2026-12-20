package com.unify.querystudio.server;

import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.TestProfile;
import org.junit.jupiter.api.Test;
import org.junit.platform.engine.support.descriptor.MethodSource;
import org.junit.platform.launcher.TestPlan;
import org.junit.platform.launcher.core.LauncherConfig;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectPackage;

/** Record JUnit discovery, including inherited cases. Execution evidence comes from the browser runs. */
class BrowserMatrixTest {
    private static final String SERVER = BrowserMatrixTest.class.getPackageName();

    private TestPlan discoverBrowserTests() {
        // This nested discovery must not start Quarkus profiles or allocate another test database.
        var config = LauncherConfig.builder()
                .enableLauncherSessionListenerAutoRegistration(false)
                .enableLauncherDiscoveryListenerAutoRegistration(false)
                .build();
        var request = LauncherDiscoveryRequestBuilder.request()
                .selectors(selectPackage(SERVER + ".ui"), selectPackage(SERVER + ".unifyui"))
                .build();
        var thread = Thread.currentThread();
        var previous = thread.getContextClassLoader();
        try {
            thread.setContextClassLoader(getClass().getClassLoader());
            return LauncherFactory.create(config).discover(request);
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    @Test
    void preserveBrowserCasesOnBothRoutesAndProfiles() throws Exception {
        var plan = discoverBrowserTests();
        var routes = new TreeMap<String, TreeSet<String>>();
        var owners = new TreeMap<String, String>();
        for (var root : plan.getRoots()) {
            for (var test : plan.getDescendants(root)) {
                if (!test.isTest()) continue;
                var source = (MethodSource) test.getSource().orElseThrow();
                // Quarkus can discover each profile in a separate class loader. Read the annotations
                // through the same loader as TestProfile so they keep their Java type identity.
                Class<?> suite = Class.forName(source.getClassName(), false, getClass().getClassLoader());
                Class<?> base = Class.forName(suite.getPackageName() + ".BrowserTest");
                String route = base.getDeclaredField("root").getAnnotation(TestHTTPResource.class).value();
                var annotation = suite.getAnnotation(TestProfile.class);
                String profile = annotation == null ? "default" : annotation.value().getSimpleName();
                String row = String.join("\t", profile, suite.getSimpleName(), source.getMethodName(),
                        targets(profile, suite.getSimpleName(), source.getMethodName()));
                String owner = source.getJavaMethod().getDeclaringClass().getName();
                String previous = owners.putIfAbsent(row, owner);
                if (previous != null) {
                    assertThat(owner).as("both routes must inherit the same implementation of %s", row)
                            .isEqualTo(previous);
                }
                routes.computeIfAbsent(route, ignored -> new TreeSet<>()).add(row);
            }
        }
        var report = new ArrayList<String>();
        report.add("route\tprofile\tsuite\tmethod\ttargets");
        routes.forEach((route, rows) -> rows.forEach(row -> report.add(route + "\t" + row)));
        Files.write(Path.of("target/browser-matrix.tsv"), report);
        if (System.getProperty("ui.js-coverage") != null) {
            Files.write(CoverageRun.current().resolve("browser-matrix.tsv"), report);
        }

        assertThat(routes.keySet()).containsExactly("/", "/unify.html");
        var discovered = new TreeSet<String>();
        routes.forEach((route, rows) -> rows.forEach(row -> {
            String[] fields = row.split("\t");
            discovered.add(route + " " + fields[0] + ":" + fields[1] + " " + fields[2]);
        }));
        var baseline = Files.readAllLines(Path.of("src/test/resources/browser-baseline.tsv"));
        for (String line : baseline.subList(1, baseline.size())) {
            String[] fields = line.split("\t");
            var pages = fields[1].equals("both") ? routes.keySet() : java.util.Set.of(fields[1]);
            for (String page : pages) {
                for (String suite : fields[2].split(",")) {
                    String key = page + " " + suite + " " + fields[3];
                    assertThat(discovered.contains(key)).as("Missing M00 case %s", key).isTrue();
                }
            }
        }
        var access = routes.get("/");
        var unify = routes.get("/unify.html");
        assertThat(unify.removeIf(row -> row.contains("\tUnifyStyleTest\t"))).isTrue();
        assertThat(unify).containsExactlyElementsOf(access);
        // Minimums allow additional cases, but losing a PostgreSQL subclass must fail even on both pages.
        Map.of("default", 264, "OnPostgresql", 243, "TwoDatabases", 21, "Samples", 15)
                .forEach((profile, minimum) -> assertThat(access.stream()
                        .filter(row -> row.startsWith(profile + "\t")).count())
                        .as("discovered cases per page for %s", profile).isGreaterThanOrEqualTo(minimum));
    }

    private static String targets(String profile, String suite, String method) {
        if (suite.equals("ProjectTest") || suite.equals("NewConnectionTest")) {
            if (method.startsWith("f3_") || method.startsWith("c21_")) return "SQLite + personal PostgreSQL";
            if (method.startsWith("f2_") || method.startsWith("c20_") || method.startsWith("c23_")
                    || method.startsWith("c26_recentFilesFollow")) return "personal SQLite";
        }
        return switch (profile) {
            case "OnPostgresql" -> "PostgreSQL";
            case "TwoDatabases", "Samples" -> "SQLite + PostgreSQL";
            case "default" -> "SQLite";
            default -> throw new AssertionError("Unmapped browser profile " + profile);
        };
    }
}
