package com.unify.querystudio.server;

import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import io.restassured.filter.Filter;
import io.restassured.filter.FilterContext;
import io.restassured.response.Response;
import io.restassured.specification.FilterableRequestSpecification;
import io.restassured.specification.FilterableResponseSpecification;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** Checks each answer the tests get from a documented operation against openapi.yaml. */
final class ContractCheck implements Filter {
    static final ContractCheck CONTRACT = new ContractCheck();

    record Operation(String id, String method, Pattern path, JsonNode responses) {}

    final List<Operation> operations = new ArrayList<>();
    /** "operation success" and "operation failure" for every answer checked in this JVM. */
    final Set<String> checked = ConcurrentHashMap.newKeySet();
    private final JsonNode contract;
    private final ObjectMapper json = new ObjectMapper();
    private final SchemaRegistry schemas = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);

    private ContractCheck() {
        contract = new YAMLMapper().readTree(ContractCheck.class.getResourceAsStream("/META-INF/openapi.yaml"));
        closed(contract.path("components"));
        contract.path("paths").properties().forEach(path -> path.getValue().properties().stream()
                .filter(e -> !e.getKey().equals("parameters")).forEach(e -> {
                    closed(e.getValue().path("responses"));
                    operations.add(new Operation(e.getValue().path("operationId").asString(), e.getKey().toUpperCase(),
                            Pattern.compile(path.getKey().replaceAll("\\{\\w+}", "[^/]+")), e.getValue().path("responses")));
                }));
    }

    /** A field the contract does not mention is a mistake in one of them, so the check does not allow any. */
    private static void closed(JsonNode node) {
        if (node instanceof ObjectNode object && object.path("properties").isObject() && !object.has("additionalProperties"))
            object.put("additionalProperties", false);
        node.forEach(ContractCheck::closed);
    }

    JsonNode at(String pointer) {
        var found = contract.at(pointer);
        assertThat(found.isMissingNode()).as(pointer).isFalse();
        return found;
    }

    private JsonNode resolved(JsonNode node) {
        return node.has("$ref") ? at(node.path("$ref").asString().substring(1)) : node;
    }

    @Override
    public Response filter(FilterableRequestSpecification request, FilterableResponseSpecification expected, FilterContext context) {
        var response = context.next(request, expected);
        String path = request.getDerivedPath();
        operations.stream().filter(o -> o.method().equals(request.getMethod()) && o.path().matcher(path).matches()).findFirst()
                .ifPresent(operation -> check(operation, response));
        return response;
    }

    private void check(Operation operation, Response response) {
        int status = response.statusCode();
        String what = operation.id() + " " + status;
        var documented = operation.responses().path(String.valueOf(status));
        if (documented.isMissingNode()) documented = operation.responses().path("default");
        assertThat(documented.isMissingNode()).as("%s is not in the contract", what).isFalse();
        var body = response.asString();
        var schema = resolved(documented).path("content").path("application/json").path("schema");
        // The identity layer answers a request without a valid sign-in before it reaches the API.
        if (schema.isMissingNode() || status == 401) {
            assertThat(body).as(what).isEmpty();
        } else {
            var root = json.createObjectNode();
            root.set("components", contract.path("components"));
            root.putArray("allOf").add(schema);
            var errors = schemas.getSchema(root).validate(json.readTree(body),
                    run -> run.executionConfig(config -> config.formatAssertionsEnabled(true)));
            assertThat(errors).as("%s answered %s", what, body).isEmpty();
        }
        checked.add(operation.id() + (status < 400 ? " success" : " failure"));
    }
}
