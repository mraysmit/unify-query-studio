package com.unify.querystudio.server.application;

import java.util.Objects;
import java.util.Set;

/**
 * The signed-in user, as the transport verified them. Use cases read permissions from here only.
 *
 * @param subject the account's permanent ID, which owns its work
 * @param name    the user name, only for showing: it can change, or pass to someone else
 */
public record Actor(String subject, String name, Set<String> roles) {
    public Actor(String subject, Set<String> roles) {
        this(subject, subject, roles);
    }

    public Actor {
        Objects.requireNonNull(subject);
        Objects.requireNonNull(name);
        roles = Set.copyOf(roles);
    }

    public boolean inAny(Set<String> permitted) {
        return permitted.stream().anyMatch(roles::contains);
    }
}
