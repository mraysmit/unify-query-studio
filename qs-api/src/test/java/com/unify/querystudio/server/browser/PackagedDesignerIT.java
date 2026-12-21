package com.unify.querystudio.server.browser;

import com.unify.querystudio.server.NorthstarConnection;
import com.unify.querystudio.testkit.NorthstarPostgres;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusIntegrationTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/** Run against the packaged JVM process with disposable application and target databases. */
@QuarkusIntegrationTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
@QuarkusTestResource(value = PackagedDesignerIT.TestSettings.class, restrictToAnnotatedClass = true)
class PackagedDesignerIT extends BrowserTest {
    public static class TestSettings implements QuarkusTestResourceLifecycleManager {
        @Override
        public Map<String, String> start() {
            return Map.of(
                    "quarkus.http.host", "localhost",
                    "quarkus.datasource.jdbc.url", NorthstarPostgres.url("postgres"),
                    "quarkus.oidc.auth-server-url", "${keycloak.url}/realms/quarkus/",
                    "quarkus.oidc.client-id", "quarkus-service-app",
                    "quarkus.oidc.credentials.secret", "secret",
                    "quarkus.oidc.token.issuer", "https://server.example.com",
                    "quarkus.oidc.web.token.issuer", "any");
        }

        @Override public void stop() {}
    }

    private String path;
    @Override String designerPath() { return path; }

    @Test void access() { verifyFileMenu("/"); }
    @Test void unify() { verifyFileMenu("/unify.html"); }

    private void verifyFileMenu(String route) {
        path = route;
        var actions = new java.util.ArrayList<Object>();
        page.onRequest(r -> {
            if (r.url().endsWith("/commands")) actions.add((new tools.jackson.databind.ObjectMapper().readValue(r.postData(), java.util.Map.class)).get("action"));
        });
        emptyDesign();
        newDesignFromFile();
        addTable("Customers");
        addField("Customers", "city");
        assertThat(sql()).containsText("city");
        String name = unique("Cities");
        var writes = new AtomicInteger();
        page.route("**/api/v1/workspaces/*/commands", request -> {
            var body = new tools.jackson.databind.ObjectMapper().readValue(request.request().postData(), java.util.Map.class);
            if (!"SAVE".equals(body.get("action")) || body.get("decision") == null) {
                request.resume();
                return;
            }
            var committed = request.fetch();
            org.assertj.core.api.Assertions.assertThat(committed.status()).isEqualTo(200);
            committed.dispose();
            writes.incrementAndGet();
            request.abort();
        });
        fromFile("backstageSave");
        page.locator("#saveName").fill(name);
        page.locator("#confirmSave").click();
        var saved = page.locator("#savedQueries .saved-query").getByText(name);
        assertThat(saved).isVisible();
        reload();
        assertThat(saved).isVisible();
        saved.dblclick();
        assertThat(sql()).containsText("city");
        assertThat(card("Customers")).isVisible();
        fromFile("historyButton");
        assertThat(page.locator("#dialogBody .version")).hasCount(1);
        org.assertj.core.api.Assertions.assertThat(actions).containsSubsequence("NEW", "EDIT", "SAVE", "SAVE", "OPEN");
        org.assertj.core.api.Assertions.assertThat(writes.get()).isEqualTo(1);
    }
}
