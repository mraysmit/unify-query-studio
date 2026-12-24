package dev.mars.querystudio.api.ui;

import dev.mars.querystudio.api.browser.DesignerPage;
import dev.mars.querystudio.api.browser.GridSqlCases;
import dev.mars.querystudio.api.NorthstarConnection;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;

@QuarkusTest
@DesignerPage("/")
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class GridSqlTest extends GridSqlCases {
}
