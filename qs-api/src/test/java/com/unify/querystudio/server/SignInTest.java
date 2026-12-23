package com.unify.querystudio.server;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import io.smallrye.jwt.build.Jwt;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static io.restassured.RestAssured.given;

/** Which bearer tokens the API accepts (A3). */
@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class SignInTest {

    private void answers(int status, String token) {
        given().auth().oauth2(token).get("/api/connections").then().statusCode(status);
    }

    @Test
    void aTokenIssuedForThisApplicationIsAccepted() {
        answers(200, Users.token("alice"));
        answers(200, OidcWiremockTestResource.generateJwtToken("alice", Set.of("user"), "123456", "Bearer",
                Set.of("another-application", Users.APPLICATION)));
    }

    @Test
    void aTokenIssuedForAnotherApplicationIsRefused() {
        answers(401, OidcWiremockTestResource.generateJwtToken("alice", Set.of("user"), "123456", "Bearer",
                Set.of("another-application")));
    }

    @Test
    void aTokenThatNamesNoApplicationOrNoAccountIsRefused() {
        var token = Jwt.preferredUserName("alice").groups("user").issuer("https://server.example.com");
        answers(401, token.subject("123456").jws().keyId("1").sign("privateKey.jwk"));
        answers(401, Jwt.preferredUserName("alice").groups("user").issuer("https://server.example.com")
                .audience(Users.APPLICATION).jws().keyId("1").sign("privateKey.jwk"));
    }

    @Test
    void aTokenThatDoesNotSayWhichApplicationItIsForIsRefused_thoughTheProviderKnowsIt() {
        answers(401, "alice"); // the test provider answers that this token is active, for user alice
    }
}
