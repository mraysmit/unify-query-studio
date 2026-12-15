package com.unify.querystudio.server.unifyui;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;

/** The Layout checklist items on PostgreSQL. */
@QuarkusTest
@TestProfile(OnPostgresql.class)
class LayoutOnPostgresqlTest extends LayoutTest {
}
