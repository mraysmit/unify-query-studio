package com.unify.querystudio.server.application.design;

import com.unify.querystudio.server.application.connections.Targets;
import com.unify.querystudio.dialects.Functions;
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

    public List<Functions.Group> functions(String id) {
        return databases.target(id).dialect().functions();
    }
}
