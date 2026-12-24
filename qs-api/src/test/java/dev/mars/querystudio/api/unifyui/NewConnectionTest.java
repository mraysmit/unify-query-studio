package dev.mars.querystudio.api.unifyui;

import dev.mars.querystudio.api.browser.DesignerPage;
import dev.mars.querystudio.api.browser.NewConnectionCases;
import dev.mars.querystudio.api.NorthstarConnection;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;

@QuarkusTest
@DesignerPage("/unify.html")
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class NewConnectionTest extends NewConnectionCases {
}
