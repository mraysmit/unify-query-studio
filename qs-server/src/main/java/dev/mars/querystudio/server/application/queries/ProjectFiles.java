package dev.mars.querystudio.server.application.queries;

import dev.mars.querystudio.server.application.Problem;
import dev.mars.querystudio.server.application.connections.Targets;
import dev.mars.querystudio.engine.compiler.FieldReference;
import dev.mars.querystudio.server.application.connections.Personal.ConnectionInfo;
import java.time.Instant;
import java.util.Map;
import dev.mars.querystudio.server.application.library.QueryData.QueryView;
import dev.mars.querystudio.server.application.library.RequestScope;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Query Studio V1 projects. Imported SQL is historical data and is never executed here. */
@Singleton
public class ProjectFiles {
    public record Settings(Boolean showTableNames, Boolean autoJoin, Boolean outputAllFields) {}
    public record Header(String format, int version, UUID id, String name, String activeConnection,
                  List<ConnectionInfo> connections, Settings settings) {}
    public record Version(int version, String sql, Map<String, Object> layout, String author, Instant savedAt,
                   List<FieldReference> references) {}
    public record Query(String id, String connectionId, String name, String description, List<Version> versions) {}
    public record Document(String format, int version, UUID id, String name, String activeConnection,
                    List<ConnectionInfo> connections, Settings settings, List<Query> queries) {}

    private final ProjectLibrary library;
    private final Targets targets;

    @Inject
    public ProjectFiles(ProjectLibrary library, Targets targets) {
        this.library = library;
        this.targets = targets;
    }

    public void stage(RequestScope scope, int position, QueryView v) {
        if (scope.project().isEmpty() || position < 0 || v == null || blank(v.id()) || blank(v.connectionId())
                || blank(v.name()) || v.name().length() > 255 || blank(v.sql()) || v.savedAt() == null
                || v.version() < 1 || v.references() == null || v.references().stream().anyMatch(r ->
                r == null || r.table().isEmpty() || r.table().stream().anyMatch(ProjectFiles::blank)
                        || blank(r.column()) || blank(r.type()))) throw invalid();
        String id;
        try {
            id = UUID.fromString(v.id()).toString();
        } catch (IllegalArgumentException ex) {
            throw invalid();
        }
        if (!id.equalsIgnoreCase(v.id())) throw invalid();
        targets.target(scope, v.connectionId());
        library.stage(scope, position, new QueryView(id, v.name(), v.description(), v.connectionId(), v.version(),
                v.sql(), ProjectLayout.portable(v.layout()), scope.actor().name(), v.savedAt(), null, v.references()));
    }

    public void publish(RequestScope scope, Header header, int count) {
        if (scope.project().isEmpty() || count < 0) throw invalid();
        check(scope, header);
        library.publish(scope, header, count);
    }

    /** One database statement supplies all histories. A standalone export includes only the chosen targets. */
    public Document snapshot(RequestScope scope, Header header) {
        Set<String> included = check(scope, header);
        var queries = new ArrayList<Query>();
        for (var row : library.history(scope)) {
            if (!included.contains(row.connectionId())) {
                if (!scope.project().isEmpty()) throw invalid();
                continue;
            }
            if (row.version() == 1) {
                queries.add(new Query(row.id(), row.connectionId(), row.name(), row.description(), new ArrayList<>()));
            }
            if (queries.isEmpty() || !queries.getLast().id().equals(row.id())
                    || queries.getLast().versions().size() + 1 != row.version()) throw invalid();
            queries.getLast().versions().add(new Version(row.version(), row.sql(), ProjectLayout.portable(row.layout()),
                    row.author(), row.savedAt(), row.references()));
        }
        return new Document(header.format(), header.version(), header.id(), header.name(), header.activeConnection(),
                header.connections(), header.settings(), queries);
    }

    private Set<String> check(RequestScope scope, Header header) {
        if (header == null || !"Query Studio".equals(header.format()) || header.version() != 1 || header.id() == null
                || blank(header.name()) || header.name().length() > 100 || header.connections() == null
                || header.settings() == null || header.settings().autoJoin() == null || header.settings().showTableNames() == null
                || header.settings().outputAllFields() == null) throw invalid();
        var ids = new HashSet<String>();
        for (var connection : header.connections()) {
            if (connection == null || blank(connection.id()) || !ids.add(connection.id()) || blank(connection.name())) throw invalid();
            var actual = targets.describe(scope, connection.id());
            if (!actual.dialect().equals(connection.dialect()) || actual.personal() != connection.personal()
                    || !java.util.Objects.equals(actual.postgres(), connection.postgres())) throw invalid();
        }
        if (!ids.contains(header.activeConnection())) throw invalid();
        return ids;
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static Problem invalid() {
        return new Problem(Problem.Reason.INVALID_INPUT, "Invalid Query Studio project.");
    }
}
