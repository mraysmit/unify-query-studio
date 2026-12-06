package com.unify.querystudio.server;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import io.restassured.http.ContentType;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static io.restassured.RestAssured.given;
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
        assertThat(median("northstar", DesignResourceTest.completedOrders(">= 100", "total"), "user"))
                .as("median milliseconds").isLessThan(200);
    }

    @Test
    void aTypicalDesignOnPostgresqlCompilesWithin200Milliseconds() {
        String design = DesignResourceTest.completedOrders(">= 100", "total")
                .replace("\"table\": [\"Customers\"]", "\"table\": [\"public\", \"Customers\"]")
                .replace("\"table\": [\"Orders\"]", "\"table\": [\"public\", \"Orders\"]");
        assertThat(median("northstar-pg", design, "pg")).as("median milliseconds").isLessThan(200);
    }

    @Test
    void aTypicalDesignOnALargeCatalogCompilesWithin200Milliseconds_onlyItsTablesAreRead() {
        String design = """
                {
                  "sources": [{"alias": "t0", "table": ["t0"]}, {"alias": "t1", "table": ["t1"]}],
                  "joins": [{"type": "INNER", "left": {"source": "t0", "column": "id"},
                             "right": {"source": "t1", "column": "parent_id"}}],
                  "columns": [{"id": "a", "table": "t0", "field": "c0"}, {"id": "b", "table": "t1", "field": "c1"}],
                  "criteria": [{"b": ">= 10"}]
                }""";
        assertThat(median("large", design, "perf")).as("median milliseconds on " + LargeCatalog.TABLES + " tables")
                .isLessThan(200);
    }

    @Test
    void theTableListOfALargeCatalogLoadsWithin200Milliseconds_onlyItsNamesAreRead() {
        List<Long> times = new ArrayList<>();
        for (int i = 0; i < WARM_UP + MEASURED; i++) {
            long time = given().auth().oauth2(Users.token("alice", "perf"))
                    .when().get("/api/connections/large/catalog")
                    .then().statusCode(200).extract().time();
            if (i >= WARM_UP) {
                times.add(time);
            }
        }
        times.sort(null);
        long median = times.get(MEASURED / 2);
        System.out.println("F2 on large: catalog median " + median + " ms, slowest " + times.getLast() + " ms");
        assertThat(median).as("median milliseconds for " + LargeCatalog.TABLES + " tables").isLessThan(200);
    }

    /** The median time of design:compile, after warming up. */
    static long median(String connection, String design, String group) {
        List<Long> times = new ArrayList<>();
        for (int i = 0; i < WARM_UP + MEASURED; i++) {
            long time = given().urlEncodingEnabled(false).auth().oauth2(Users.token("alice", group))
                    .contentType(ContentType.JSON).body(design)
                    .when().post("/api/connections/" + connection + "/design:compile")
                    .then().statusCode(200).extract().time();
            if (i >= WARM_UP) {
                times.add(time);
            }
        }
        times.sort(null);
        long median = times.get(MEASURED / 2);
        System.out.println("N5 on " + connection + ": design:compile median " + median + " ms, slowest " + times.getLast() + " ms");
        return median;
    }
}
