package com.unify.querystudio.server.unifyui;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;

/** The automated demo on PostgreSQL. */
@QuarkusTest
@TestProfile(OnPostgresql.class)
class DemoOnPostgresqlTest extends DemoTest {
}
