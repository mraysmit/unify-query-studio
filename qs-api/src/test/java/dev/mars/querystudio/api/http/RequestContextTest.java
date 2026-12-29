package dev.mars.querystudio.api.http;

import dev.mars.querystudio.api.NorthstarConnection;
import dev.mars.querystudio.api.Users;
import dev.mars.querystudio.api.bootstrap.DevSignIn;
import dev.mars.querystudio.server.application.library.RequestScope;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import io.vertx.ext.web.RoutingContext;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.equalTo;

@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class RequestContextTest {
    private static final String ROOT = "/api/test/request-context";

    /** Test-only routes use the normal authentication filter and request ID. */
    @Path(ROOT)
    public static class Fixture {
        @Inject RoutingContext context;

        @GET
        @Path("dev")
        public RequestScope dev() {
            var signIn = new DevSignIn() {
                @Override protected Settings settings() {
                    return new Settings(true, "local-designer", List.of("user", "finance"));
                }
            };
            var request = new LibraryRequest();
            request.context = context;
            request.identity = signIn.authenticate(context, null).await().indefinitely();
            return request.scope();
        }

        @GET
        @Path("unavailable")
        public Response unavailable() {
            throw new WebApplicationException("private host", Response.status(503)
                    .header("X-Internal", "private host").build());
        }
    }

    @Test
    void devSignInUsesTheConfiguredNameAsTheLibraryOwner() {
        var project = UUID.randomUUID().toString();
        var response = given().auth().oauth2(Users.token("alice")).header("X-Query-Studio-Project", project)
                .get(ROOT + "/dev");
        response.then().statusCode(200).body("actor.subject", equalTo("local-designer"))
                .body("actor.name", equalTo("local-designer")).body("actor.roles", containsInAnyOrder("user", "finance"))
                .body("project", equalTo(project)).body("request", equalTo(response.header("X-Request-ID")));
    }

    @Test
    void serverErrorsKeepTheRequestIdAndHideTransportDetails() {
        var response = given().auth().oauth2(Users.token("alice")).get(ROOT + "/unavailable");
        String request = response.header("X-Request-ID");
        assertThat(request).isNotBlank();
        response.then().statusCode(500).body("code", equalTo("INTERNAL")).body("retryable", equalTo(true))
                .body("requestId", equalTo(request));
        assertThat(response.header("X-Internal")).isNull();
        assertThat(response.asString()).doesNotContain("private host");
    }
}
