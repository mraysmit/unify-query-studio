package com.unify.querystudio.server.unifyui;

import com.unify.querystudio.server.browser.OnPostgresql;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;

/** The automated demo on PostgreSQL. */
@QuarkusTest
@TestProfile(OnPostgresql.class)
class DemoOnPostgresqlTest extends DemoTest {
}
