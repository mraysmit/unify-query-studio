package com.unify.querystudio.server.application.design;

import com.unify.querystudio.server.application.connections.Targets;
import jakarta.inject.Inject;

import java.util.List;

/**
 * The functions Expression Builder offers for a connection (checklist G27): the standard SQL functions its
 * database runs, in groups, each with a template whose arguments are placeholders.
 */
@jakarta.inject.Singleton
public class FunctionsService {

    @Inject
    Targets databases;

    public record Function(String name, String template) {}
    public record Group(String name, List<Function> functions) {}

    public List<Group> functions(String id) {
        return databases.target(id).dialect().functions().stream()
                .map(group -> new Group(group.name(), group.functions().stream()
                        .map(f -> new Function(f.name(), f.template())).toList()))
                .toList();
    }
}
