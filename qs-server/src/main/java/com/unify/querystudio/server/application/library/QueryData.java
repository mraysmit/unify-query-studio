package com.unify.querystudio.server.application.library;

import com.unify.querystudio.compiler.Drift;
import com.unify.querystudio.compiler.FieldReference;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Values shared by the saved-query use cases and their persistence port. */
public final class QueryData {
    private QueryData() {}

    public record SaveRequest(String name, String connectionId, String sql, Map<String, Object> layout,
                              Integer baseVersion, String description) {}

    public record QueryView(String id, String name, String description, String connectionId, int version, String sql,
                     Map<String, Object> layout, String author, Instant savedAt, List<Drift.Change> drift,
                     List<FieldReference> references) {
        public QueryView withDrift(List<Drift.Change> changes) {
            return new QueryView(id, name, description, connectionId, version, sql, layout, author, savedAt, changes, references);
        }
    }

    public record Summary(String id, String name, String description, String connectionId, int version) {}
    public record Write(UUID id, String signature) {}
    public record Receipt(UUID id, int version) {}
    public sealed interface Update {}
    public record Saved(int version) implements Update {}
    public record Stale(QueryView current) implements Update {}
    public record NotFound() implements Update {}
    public static class Conflict extends RuntimeException {}
}
