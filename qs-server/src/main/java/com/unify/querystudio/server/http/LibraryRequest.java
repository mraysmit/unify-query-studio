package com.unify.querystudio.server.http;

import com.unify.querystudio.server.application.library.QueryLibrary;
import com.unify.querystudio.server.application.library.RequestScope;
import io.quarkus.security.identity.SecurityIdentity;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.context.RequestScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import tools.jackson.databind.ObjectMapper;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

@RequestScoped
public class LibraryRequest {
    @Inject SecurityIdentity identity;
    @Inject RoutingContext context;
    @Inject ObjectMapper json;

    private UUID header(String name) {
        var values = context.request().headers().getAll(name);
        if (values.isEmpty()) return null;
        String value = values.getFirst();
        try {
            UUID id = UUID.fromString(value);
            if (values.size() == 1 && id.toString().equalsIgnoreCase(value)) return id;
        } catch (IllegalArgumentException ignored) {
            // All invalid or ambiguous identifiers have the same client-facing error.
        }
        throw new BadRequestException("Invalid " + name);
    }

    public RequestScope scope() {
        UUID workspace = header("X-Query-Studio-Project");
        return new RequestScope(identity.getPrincipal().getName(), workspace == null ? "" : workspace.toString());
    }

    public QueryLibrary.Write write(String operation, Object body) {
        UUID id = header("X-Query-Studio-Write");
        if (id == null) return null;
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            byte[] signature = digest.digest(json.writeValueAsBytes(new Object[]{operation, body}));
            return new QueryLibrary.Write(id, HexFormat.of().formatHex(signature));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
