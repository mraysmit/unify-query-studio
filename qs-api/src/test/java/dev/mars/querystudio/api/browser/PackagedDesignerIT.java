package dev.mars.querystudio.api.browser;

import dev.mars.querystudio.api.NorthstarConnection;
import dev.mars.querystudio.testkit.NorthstarPostgres;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusIntegrationTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.junit.jupiter.api.Test;

import com.microsoft.playwright.Route;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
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
        var json = new ObjectMapper();
        var stale = new AtomicBoolean(true);
        var actions = new java.util.ArrayList<String>();
        page.onRequest(r -> {
            if (r.url().endsWith("/commands")) actions.add(json.readTree(r.postData()).path("action").asString());
        });
        emptyDesign();
        newDesignFromFile();
        addTable("Customers");
        addField("Customers", "city");
        assertThat(sql()).containsText("city");
        String name = unique("Cities");
        var writes = new AtomicInteger();
        page.route("**/api/v1/workspaces/*/editors/*/commands", request -> {
            var body = json.readTree(request.request().postData());
            if (stale.getAndSet(false)) {
                // Exercise a real revision conflict before retrying the unchanged local design.
                var earlier = (tools.jackson.databind.node.ObjectNode) body;
                earlier.put("revision", 0);
                request.resume(new Route.ResumeOptions().setPostData(json.writeValueAsString(earlier)));
                return;
            }
            if (!"SAVE".equals(body.path("action").asString()) || body.path("decision").isNull()) {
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
        assertThat(toast()).containsText("The editor changed");
        assertThat(sql()).containsText("city");
        assertThat(card("Customers")).isVisible();
        assertThat(page.locator("#saveName")).isHidden();
        fromFile("backstageSave");
        page.locator("#saveName").fill(name);
        page.locator("#confirmSave").click();
        var saved = page.locator("#savedQueries .saved-query").getByText(name);
        assertThat(saved).isVisible();
        reload();
        assertThat(saved).isVisible();
        assertThat(page.locator("#queryName")).hasText(name);
        var tabs = page.locator("#queryTabs [role=tab]");
        assertThat(tabs).hasCount(2);
        closeCurrentQuery();
        assertThat(tabs).hasCount(1);
        assertThat(page.locator("#queryName")).hasText("Untitled query");
        closeCurrentQuery();
        assertThat(page.locator("#emptyNewQuery")).isVisible();
        saved.click();
        assertThat(sql()).containsText("city");
        assertThat(tabs).hasCount(1);
        assertThat(card("Customers")).isVisible();
        fromFile("historyButton");
        assertThat(page.locator("#dialogBody .version")).hasCount(1);
        org.assertj.core.api.Assertions.assertThat(actions).containsSubsequence("NEW", "SAVE", "SAVE", "OPEN").doesNotContain("EDIT");
        org.assertj.core.api.Assertions.assertThat(writes.get()).isEqualTo(1);
    }
}
