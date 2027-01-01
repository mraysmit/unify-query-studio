package dev.mars.querystudio.api;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

/** Opt-in, read-only checks for an existing deployment. Run each check separately from the build host. */
class DeploymentReadinessIT {
    @Test
    void requiredServices() throws Exception {
        application(origin(setting("QS_CHECK_ORIGIN")), token());
    }

    @Test
    void optionalTarget() throws Exception {
        target(origin(setting("QS_CHECK_ORIGIN")), token(), setting("QS_CHECK_TARGET"));
    }

    private static String setting(String key) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Missing " + key);
        return value;
    }

    static URI origin(String address) {
        URI uri;
        try {
            uri = URI.create(address);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("Invalid deployment origin");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                || uri.getQuery() != null || uri.getFragment() != null
                || !(uri.getPath().isEmpty() || "/".equals(uri.getRawPath()))) {
            throw new IllegalArgumentException("Expected the HTTPS origin of Query Studio");
        }
        return uri;
    }

    private static String token() throws IOException {
        String token = Files.readString(Path.of(setting("QS_CHECK_TOKEN_FILE"))).strip();
        if (!token.matches("[A-Za-z0-9_.-]+")) throw new IllegalArgumentException("Expected one bearer token");
        return token;
    }

    void application(URI origin, String token) throws Exception {
        var response = read(origin.resolve("/api/queries/revision"), token, "Application database");
        if (!response.path("revision").isIntegralNumber()) throw new AssertionError("Missing library revision");
    }

    void target(URI origin, String token, String id) throws Exception {
        if (!id.matches("[A-Za-z0-9_-][A-Za-z0-9_.-]*")) throw new IllegalArgumentException("Invalid target ID");
        var response = read(origin.resolve("/api/connections/" + id + "/catalog"), token, "Target catalog");
        if (!response.path("tables").isArray()) throw new AssertionError("Missing target catalog");
    }

    private static JsonNode read(URI uri, String token, String label) throws Exception {
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(15))
                .header("Authorization", "Bearer " + token).header("Accept", "application/json").GET().build();
        try (var client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(5)).build()) {
            long start = System.nanoTime();
            var reply = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            System.out.printf("%s HTTP %d in %d ms%n", label, reply.statusCode(),
                    Duration.ofNanos(System.nanoTime() - start).toMillis());
            if (reply.statusCode() != 200) throw new AssertionError(label + " returned HTTP " + reply.statusCode());
            try {
                return new ObjectMapper().readTree(reply.body());
            } catch (tools.jackson.core.JacksonException malformed) {
                throw new AssertionError(label + " returned invalid JSON");
            }
        }
    }
}
