package com.unify.querystudio.server.unifyui;

import com.unify.querystudio.server.browser.ConnectingOnPostgresqlCases;
import com.unify.querystudio.server.browser.DesignerPage;
import com.unify.querystudio.server.browser.OnPostgresql;
import com.unify.querystudio.server.NorthstarConnection;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;

@QuarkusTest
@DesignerPage("/unify.html")
@TestProfile(OnPostgresql.class)
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class ConnectingOnPostgresqlTest extends ConnectingOnPostgresqlCases {
}
