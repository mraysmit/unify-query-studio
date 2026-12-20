package com.unify.querystudio.server.ui;

import com.unify.querystudio.server.browser.DesignerPage;
import com.unify.querystudio.server.browser.NewConnectionCases;
import com.unify.querystudio.server.NorthstarConnection;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;

@QuarkusTest
@DesignerPage("/")
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class NewConnectionTest extends NewConnectionCases {
}
