package dev.mars.querystudio.server.application.queries;

import dev.mars.querystudio.server.application.library.RequestScope;
import dev.mars.querystudio.server.application.queries.ProjectFiles.Header;
import dev.mars.querystudio.server.application.library.QueryData.QueryView;

import java.util.List;
import java.util.Set;

/** A candidate project's versions stay outside the live library until publication. */
public interface ProjectLibrary {
    void stage(RequestScope scope, int position, QueryView version);
    void publish(RequestScope scope, Header header, int count);
    List<QueryView> history(RequestScope scope, Set<String> connections);
}
