package com.unify.querystudio.server.unifyui;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;

/** The Output checklist items on PostgreSQL. */
@QuarkusTest
@TestProfile(OnPostgresql.class)
class OutputOnPostgresqlTest extends OutputTest {
}
