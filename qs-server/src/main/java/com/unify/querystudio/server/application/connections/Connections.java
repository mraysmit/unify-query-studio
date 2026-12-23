package com.unify.querystudio.server.application.connections;

import com.unify.querystudio.server.application.library.RequestScope;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import java.util.List;

/** The databases a user can choose from. */
@Singleton
public class Connections {
    private final Targets targets;

    @Inject
    public Connections(Targets targets) {
        this.targets = targets;
    }

    /** The connections the user may use, personal ones included, in ID order. */
    public List<Personal.ConnectionInfo> list(RequestScope scope) {
        return targets.usable(scope).stream().sorted().map(id -> targets.describe(scope, id)).toList();
    }
}
