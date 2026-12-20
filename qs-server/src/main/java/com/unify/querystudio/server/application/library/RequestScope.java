package com.unify.querystudio.server.application.library;

import java.util.Objects;
import java.util.UUID;

/** Workspace names partition one authenticated owner's library. */
public record RequestScope(String owner, String workspace) {
    public RequestScope {
        Objects.requireNonNull(owner);
        if (!workspace.isEmpty()) {
            UUID id = UUID.fromString(workspace);
            if (!id.toString().equalsIgnoreCase(workspace)) throw new IllegalArgumentException("Invalid workspace");
            workspace = id.toString();
        }
    }
}
