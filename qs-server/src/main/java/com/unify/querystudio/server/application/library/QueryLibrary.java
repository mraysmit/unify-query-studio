package com.unify.querystudio.server.application.library;

import com.unify.querystudio.compiler.Drift;
import com.unify.querystudio.compiler.FieldReference;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface QueryLibrary {
    record QueryView(String id, String name, String description, String connectionId, int version, String sql,
                     Map<String, Object> layout, String author, Instant savedAt, List<Drift.Change> drift,
                     List<FieldReference> references) {
        public QueryView withDrift(List<Drift.Change> changes) {
            return new QueryView(id, name, description, connectionId, version, sql, layout, author, savedAt, changes, references);
        }
    }

    record Summary(String id, String name, String description, String connectionId, int version) {}
    record Write(UUID id, String signature) {}
    record Receipt(UUID id, int version) {}
    sealed interface Update {}
    record Saved(int version) implements Update {}
    record Stale(QueryView current) implements Update {}
    record NotFound() implements Update {}
    class Conflict extends RuntimeException {}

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
    Optional<Receipt> outcome(RequestScope scope, UUID writeId);
    long revision(RequestScope scope);
}
