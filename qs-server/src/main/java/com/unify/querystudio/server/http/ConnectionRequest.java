package com.unify.querystudio.server.http;

import io.quarkus.security.identity.SecurityIdentity;
import jakarta.enterprise.context.RequestScoped;
import jakarta.inject.Inject;
import java.util.Set;
import java.util.UUID;

@RequestScoped
public class ConnectionRequest implements com.unify.querystudio.server.application.connections.Personal.Access {
    @Inject SecurityIdentity identity;
    @Inject LibraryRequest headers;

    public String owner() { return identity.getPrincipal().getName(); }
    public boolean permitted(Set<String> roles) { return roles.stream().anyMatch(identity::hasRole); }
    public UUID attempt() { return headers.header("X-Query-Studio-Attempt"); }
}
