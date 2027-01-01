package dev.mars.querystudio.server.infrastructure;

import dev.mars.querystudio.server.application.Actor;
import dev.mars.querystudio.server.application.library.RequestScope;
import dev.mars.querystudio.testkit.NorthstarPostgres;
import io.smallrye.config.ConfigValidationException;
import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfigBuilder;
import org.junit.jupiter.api.Test;
import org.postgresql.Driver;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConfiguredTargetTest {
    private static final String PREFIX = "qs.connections.reports.";

    private static QueryStudioConfig config(Map<String, String> values) {
        return new SmallRyeConfigBuilder().addDefaultInterceptors().withMapping(QueryStudioConfig.class)
                .withSources(new PropertiesConfigSource(values, "fixture", 500)).build()
                .getConfigMapping(QueryStudioConfig.class);
    }

    @Test
    void deploymentExampleUsesSeparateCredentialsOnAReadOnlyPostgresPool() throws Exception {
        var properties = new Properties();
        try (var file = Files.newBufferedReader(Path.of("../docs/operations/application.properties.example"))) {
            properties.load(file);
        }
        var values = new HashMap<String, String>();
        properties.forEach((k,v) -> values.put(k.toString(), v.toString()));
        assertThat(values).containsEntry("quarkus.http.insecure-requests", "disabled")
                .containsEntry("quarkus.flyway.clean-disabled", "true")
                .containsEntry("quarkus.flyway.clean-at-start", "false")
                .containsEntry("qs.personal.loopback", "false")
                .containsEntry("qs.dev.sign-in.enabled", "false");
        String url = NorthstarPostgres.create();
        var login = Driver.parseURL(url, new Properties());
        values.put("REPORTS_JDBC_URL", url.substring(0, url.indexOf('?')));
        values.put("REPORTS_USER", login.getProperty("user"));
        values.put("REPORTS_PASSWORD", login.getProperty("password"));
        var config = config(values);
        assertThat(config.personal().roles()).isEmpty();
        var targets = new TargetDatabases(config, new PoolFactory(), null);
        var scope = new RequestScope(new Actor("designer", Set.of("report-runners")), "");
        try {
            var target = targets.target(scope, "reports");
            assertThat(target.config().jdbcUrl()).doesNotContain("password=", "user=");
            assertThat(targets.describe(scope, "reports").toString()).doesNotContain("jdbc:", "password=");
            for (int i = 0; i < 2; i++) {
                try (var connection = targets.open(target); var sql = connection.createStatement();
                     var rows = sql.executeQuery("SELECT current_setting('transaction_read_only'), count(*) FROM \"Customers\"")) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getString(1)).isEqualTo("on");
                    assertThat(rows.getInt(2)).isEqualTo(12);
                }
            }
        } finally {
            targets.close();
        }
    }

    @Test
    void incompleteTargetCredentialsAreRejectedDuringConfiguration() {
        for (String key : Set.of("username", "password")) {
            var values = Map.of(PREFIX + "name", "Reports", PREFIX + "dialect", "postgresql",
                    PREFIX + "jdbc-url", "jdbc:postgresql://localhost/reports", PREFIX + "credentials." + key, "fixture");
            assertThatThrownBy(() -> config(values)).isInstanceOf(ConfigValidationException.class)
                    .hasMessageContaining(PREFIX + "credentials." + (key.equals("password") ? "username" : "password"));
        }
    }
}
