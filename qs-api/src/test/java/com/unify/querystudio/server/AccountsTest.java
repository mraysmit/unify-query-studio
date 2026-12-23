package com.unify.querystudio.server;

import com.unify.querystudio.testkit.NorthstarDatabase;
import io.agroal.api.AgroalDataSource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;

/** Work belongs to an account's permanent ID. The user name is only shown, because it can change or pass to someone else (A3). */
@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class AccountsTest {
    private static final String SQL = "SELECT \"Orders\".\"order_id\" FROM \"Orders\"";
    private static final String QUERIES = "/api/queries", PERSONAL = "/api/personal", WORKSPACES = "/api/v1/workspaces";

    @Inject
    AgroalDataSource db;

    private static String account() {
        return UUID.randomUUID().toString();
    }

    private static RequestSpecification as(String account, String name) {
        return given().auth().oauth2(Users.account(account, name, "user")).contentType(ContentType.JSON);
    }

    private static Map<String, Object> query(String connection, Integer baseVersion) {
        var body = new HashMap<String, Object>(Map.of("name", "Mine", "connectionId", connection, "sql", SQL, "layout", Map.of()));
        if (baseVersion != null) body.put("baseVersion", baseVersion);
        return body;
    }

    private static String save(RequestSpecification user, String connection) {
        return user.body(query(connection, null)).post(QUERIES).then().statusCode(201).extract().path("id");
    }

    @Test
    void aRenamedAccountKeepsItsWork_andAReusedNameInheritsNothing() {
        String carol = account(), successor = account();
        String id = save(as(carol, "carol"), "northstar");
        String workspace = as(carol, "carol").body(Map.of("connectionId", "northstar")).post(WORKSPACES).then().extract().path("id");
        as(carol, "carol.jones").get(QUERIES).then().statusCode(200).body("id", contains(id));
        as(carol, "carol.jones").get(WORKSPACES).then().statusCode(200).body("id", contains(workspace));
        as(successor, "carol").get(QUERIES).then().statusCode(200).body("$", empty());
        as(successor, "carol").get(WORKSPACES).then().statusCode(200).body("$", empty());
        as(successor, "carol").get(QUERIES + "/" + id).then().statusCode(404);
        String scope = as(carol, "carol").get(PERSONAL).then().extract().path("historyScope");
        as(carol, "carol.jones").get(PERSONAL).then().body("historyScope", equalTo(scope));
        as(successor, "carol").get(PERSONAL).then().body("historyScope", not(equalTo(scope)));
    }

    @Test
    void historyAndConflictsShowTheNameTheAuthorHadWhenSaving() {
        String carol = account();
        String id = save(as(carol, "carol"), "northstar");
        as(carol, "carol.jones").body(query("northstar", 1)).put(QUERIES + "/" + id).then().statusCode(200);
        as(carol, "carol.jones").get(QUERIES + "/" + id + "/versions").then().body("author", contains("carol.jones", "carol"));
        as(carol, "carol").body(query("northstar", 1)).put(QUERIES + "/" + id).then().statusCode(409)
                .body("current.author", equalTo("carol.jones"));
    }

    @Test
    void anAuditEventHoldsTheAccountAndItsNameAtTheTime() throws SQLException {
        String carol = account(), run = UUID.randomUUID().toString();
        as(carol, "carol").body(Map.of("runId", run, "sql", SQL, "maxRows", 5)).post("/api/connections/northstar/runs").then().statusCode(200);
        assertThat(single("SELECT account || ' ' || user_name FROM audit_event WHERE run_id = '" + run + "'")).isEqualTo(carol + " carol");
    }

    /**
     * Earlier releases built a personal database's ID from the user name, and queries and project files hold that ID.
     * Here an account whose permanent ID is that name stands in for the earlier release.
     */
    @Test
    void aLinkedAccountReconnectsAPersonalDatabaseToItsOlderQueriesAndProjects(@TempDir Path directory) throws Exception {
        byte[] file = Files.readAllBytes(NorthstarDatabase.create(directory.resolve("mine.db")));
        byte[] unused = Files.readAllBytes(NorthstarDatabase.create(directory.resolve("unused.db")));
        unused[60] = 7; // the header's user version: another database, with nothing saved on it
        String former = "former-" + account(), carol = account(), successor = account();
        String connection = connect(as(former, former), file, null), other = connect(as(former, former), unused, null);
        String id = save(as(former, former), connection);
        for (String saved : new String[]{connection, other}) as(former, former).delete(PERSONAL + "/" + saved).then().statusCode(204);
        try (var c = db.getConnection(); var s = c.createStatement()) {
            s.execute("INSERT INTO former_owner (name) VALUES ('" + former + "')");
            s.execute("SELECT link_former_owner('" + former + "', '" + carol + "')");
        }
        assertThat(connect(as(carol, "carol"), file, null)).isEqualTo(connection);
        as(carol, "carol").get(QUERIES).then().body("id", contains(id));
        as(carol, "carol").get("/api/connections/" + connection + "/catalog").then().statusCode(200);
        // A project file names its database, whether or not a query is saved on it here.
        assertThat(connect(as(carol, "carol"), unused, other)).isEqualTo(other);
        assertThat(connect(as(successor, former), file, null)).isNotEqualTo(connection);
        as(successor, former).get(QUERIES).then().body("id", not(hasItem(id)));
    }

    private static String connect(RequestSpecification user, byte[] file, String expected) {
        String url = PERSONAL + "/sqlite?name=Mine&upload=" + UUID.randomUUID() + "&offset=0&total=" + file.length;
        if (expected != null) user.header("X-Query-Studio-Reconnect", expected);
        return user.contentType("application/octet-stream").body(file).post(url).then().statusCode(200).extract().path("id");
    }

    private String single(String sql) throws SQLException {
        try (var c = db.getConnection(); var s = c.createStatement(); var rows = s.executeQuery(sql)) {
            assertThat(rows.next()).isTrue();
            return rows.getString(1);
        }
    }
}
