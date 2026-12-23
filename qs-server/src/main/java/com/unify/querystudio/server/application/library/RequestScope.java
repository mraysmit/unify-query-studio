package com.unify.querystudio.server.application.library;

import com.unify.querystudio.server.application.Actor;

import java.util.Objects;
import java.util.UUID;

/**
 * Who is asking, and which of their libraries they are working in: an open project, or the
 * standalone library when {@code project} is empty. {@code attempt} names a pending connection
 * registration, whose databases only this caller's own requests can see. {@code request} identifies the
 * request in the log and in audit events, when it came from outside.
 */
public record RequestScope(Actor actor, String project, UUID attempt, UUID request) {
    public RequestScope {
        Objects.requireNonNull(actor);
        if (!project.isEmpty()) {
            UUID id = UUID.fromString(project);
            if (!id.toString().equalsIgnoreCase(project)) throw new IllegalArgumentException("Invalid project");
            project = id.toString();
        }
    }

    public RequestScope(Actor actor, String project) {
        this(actor, project, null, null);
    }

    public String owner() {
        return actor.subject();
    }

    /** The same user in the same library, whatever roles each request carried. */
    public boolean sameLibrary(RequestScope other) {
        return owner().equals(other.owner()) && project.equals(other.project);
    }
}
