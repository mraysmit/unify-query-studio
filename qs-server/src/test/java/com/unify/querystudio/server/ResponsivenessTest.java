package com.unify.querystudio.server;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Requirement N5: design-to-SQL feedback under 200 ms for typical queries. Timed as the designer
 * sees it, from sending the design to receiving the SQL, after the server has warmed up; the median
 * is taken so one slow request (a garbage collection) does not decide it.
 */
@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class ResponsivenessTest {

    static final int WARM_UP = 10;
    static final int MEASURED = 21;

    @Test
    void aTypicalDesignCompilesWithin200Milliseconds() {
        String design = DesignResourceTest.completedOrders(">= 100", "total");
        List<Long> times = new ArrayList<>();
        for (int i = 0; i < WARM_UP + MEASURED; i++) {
            long time = DesignResourceTest.alice().body(design).when().post("/api/connections/northstar/design:compile")
                    .then().statusCode(200).extract().time();
            if (i >= WARM_UP) {
                times.add(time);
            }
        }
        times.sort(null);
        long median = times.get(MEASURED / 2);
        System.out.println("N5: design:compile median " + median + " ms, slowest " + times.getLast() + " ms");
        assertThat(median).as("median milliseconds").isLessThan(200);
    }
}
