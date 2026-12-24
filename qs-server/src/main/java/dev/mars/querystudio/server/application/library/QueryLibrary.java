package dev.mars.querystudio.server.application.library;

import dev.mars.querystudio.server.application.library.QueryData.*;
import dev.mars.querystudio.engine.compiler.FieldReference;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface QueryLibrary {
    record Write(UUID id, String signature) {}
    Write identify(UUID key, String operation, SaveRequest request);
    Optional<Receipt> receipt(RequestScope scope, Write write);

    UUID create(RequestScope scope, Write write, String name, String description, String connectionId, String sql,
                Map<String, Object> layout, List<FieldReference> references);
    Update update(UUID id, RequestScope scope, Write write, int baseVersion, String name, String description, String sql,
                  Map<String, Object> layout, List<FieldReference> references);
    void restore(RequestScope scope, UUID id, QueryView version);
    void closeProject(RequestScope scope);
    List<Summary> list(RequestScope scope);
    Optional<QueryView> latest(UUID id, RequestScope scope);
    Optional<QueryView> version(UUID id, RequestScope scope, Integer version);
    List<QueryView> versions(UUID id, RequestScope scope);
    Set<String> ids(RequestScope scope, String connectionId);
    Optional<String> connectionOf(UUID id, RequestScope scope);
    boolean delete(UUID id, RequestScope scope);
    long revision(RequestScope scope);
}
