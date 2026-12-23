package com.unify.querystudio.server.application;

import java.util.Objects;
import java.util.Set;

/** The signed-in user, as the transport verified them. Use cases read permissions from here only. */
public record Actor(String subject, Set<String> roles) {
    public Actor {
        Objects.requireNonNull(subject);
        roles = Set.copyOf(roles);
    }

    public boolean inAny(Set<String> permitted) {
        return permitted.stream().anyMatch(roles::contains);
    }
}
