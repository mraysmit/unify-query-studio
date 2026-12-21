package com.unify.querystudio.server.ui;

import com.unify.querystudio.server.browser.DemoSafetyCases;
import com.unify.querystudio.server.browser.DesignerPage;
import com.unify.querystudio.server.NorthstarConnection;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;

@QuarkusTest
@DesignerPage("/")
@TestProfile(DemoSafetyCases.Samples.class)
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class DemoSafetyTest extends DemoSafetyCases {
}
