package dev.mars.querystudio.api.unifyui;

import dev.mars.querystudio.api.browser.OnPostgresql;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;

/** The Canvas checklist items on PostgreSQL. */
@QuarkusTest
@TestProfile(OnPostgresql.class)
class CanvasOnPostgresqlTest extends CanvasTest {
}
