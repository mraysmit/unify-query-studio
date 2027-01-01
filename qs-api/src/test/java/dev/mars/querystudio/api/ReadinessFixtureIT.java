package dev.mars.querystudio.api;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.junit.jupiter.api.Test;

import java.net.URI;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Exercise the operator checks against a real API, application database and SQLite catalog. */
@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class ReadinessFixtureIT {
    @TestHTTPResource("/") URI api;

    @Test
    void anUnavailableTargetDoesNotDetermineApplicationReadiness() throws Exception {
        var probe = new DeploymentReadinessIT();
        String token = Users.token("alice");
        probe.target(api, token, "northstar");
        assertThatThrownBy(() -> probe.target(api, token, "missing"))
                .isInstanceOf(AssertionError.class).hasMessage("Target catalog returned HTTP 404");
        probe.application(api, token);
    }

    @Test
    void rejectsAnUnauthenticatedReplyWithoutPrintingTheTokenOrResponseBody() {
        var probe = new DeploymentReadinessIT();
        assertThatThrownBy(() -> probe.application(api, "unusable"))
                .isInstanceOf(AssertionError.class).hasMessage("Application database returned HTTP 401");
    }

    @Test
    void deploymentRequiresAnHttpsOriginAndOneTargetId() {
        for (String address : new String[]{"http://host", "https://user@host", "https://host/app",
                "https://host?query", "https://host/#fragment", "https:///missing"}) {
            assertThatThrownBy(() -> DeploymentReadinessIT.origin(address))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new DeploymentReadinessIT().target(api, "unused", "../other"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
