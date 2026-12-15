package com.unify.querystudio.server;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import io.restassured.http.ContentType;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;

/**
 * The headers that keep the page from being framed or sniffed and limit where its scripts come from, and
 * the size of a request the server reads.
 */
@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class SecurityHeadersTest {

    @Test
    void thePageAndTheApiSendAContentSecurityPolicy_andRefuseFramingAndSniffing() {
        for (String path : new String[] {"/index.html", "/js/main.js", "/api/connections"}) {
            // The page's paths answer a request without a sign-in session with a redirect to sign in: its own
            // answer, not the identity provider's page, is what is checked.
            given().redirects().follow(false).auth().oauth2(Users.token("alice")).get(path).then()
                    .header("Content-Security-Policy", containsString("default-src 'self'"))
                    .header("Content-Security-Policy", containsString("script-src 'self'"))
                    .header("Content-Security-Policy", containsString("object-src 'none'"))
                    .header("Content-Security-Policy", containsString("frame-ancestors 'none'"))
                    .header("X-Frame-Options", equalTo("DENY"))
                    .header("X-Content-Type-Options", equalTo("nosniff"))
                    .header("Referrer-Policy", equalTo("no-referrer"));
        }
    }

    @Test
    void aRequestOverAQuarterOfAMegabyteIsRefused() {
        String sql = "SELECT 1 /*" + "x".repeat(300_000) + "*/";
        given().urlEncodingEnabled(false).auth().oauth2(Users.token("alice")).contentType(ContentType.JSON).body(Map.of("sql", sql))
                .post("/api/connections/northstar/sql:parse").then().statusCode(413);
    }
}
