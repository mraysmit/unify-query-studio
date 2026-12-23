package com.unify.querystudio.server.http;

import com.unify.querystudio.server.application.Actor;
import com.unify.querystudio.server.application.Problem;
import com.unify.querystudio.server.application.library.RequestScope;
import io.quarkus.security.identity.SecurityIdentity;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.context.RequestScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.jwt.JsonWebToken;

import java.util.UUID;

@RequestScoped
public class LibraryRequest {
    @Inject SecurityIdentity identity;
    @Inject RoutingContext context;

    UUID header(String name) {
        var values = context.request().headers().getAll(name);
        if (values.isEmpty()) return null;
        String value = values.getFirst();
        try {
            UUID id = UUID.fromString(value);
            if (values.size() == 1 && id.toString().equalsIgnoreCase(value)) return id;
        } catch (IllegalArgumentException ignored) {
            // All invalid or ambiguous identifiers have the same client-facing error.
        }
        throw new Problem(Problem.Reason.INVALID_INPUT, "Invalid " + name + " header.");
    }

    /** Every token names its account (application.properties). Only dev sign-in has no token: its user name stands in for the account. */
    private Actor actor() {
        var user = identity.getPrincipal();
        return new Actor(user instanceof JsonWebToken token ? token.getSubject() : user.getName(), user.getName(), identity.getRoles());
    }

    public RequestScope scope() {
        UUID project = header("X-Query-Studio-Project");
        return new RequestScope(actor(),
                project == null ? "" : project.toString(), header("X-Query-Studio-Attempt"), RequestIds.of(context));
    }

    public UUID writeId() {
        return header("X-Query-Studio-Write");
    }
}
