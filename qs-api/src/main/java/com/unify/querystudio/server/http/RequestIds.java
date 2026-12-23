package com.unify.querystudio.server.http;

import io.quarkus.vertx.http.runtime.filters.Filters;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Singleton;
import org.jboss.logging.MDC;

import java.util.UUID;

/** Gives each API request an ID before sign-in is checked, so that any answer can be traced to the log. */
@Singleton
public class RequestIds {
    private static final String KEY = "requestId";
    /** Sign-in filters run at 200. */
    private static final int BEFORE_SIGN_IN = 1000;

    void register(@Observes Filters filters) {
        filters.register(context -> {
            if (context.normalizedPath().startsWith("/api/")) {
                var id = UUID.randomUUID();
                context.put(KEY, id);
                MDC.put(KEY, id.toString());
                context.response().putHeader("X-Request-ID", id.toString()).putHeader("Cache-Control", "no-store");
            }
            context.next();
        }, BEFORE_SIGN_IN);
    }

    static UUID of(RoutingContext context) {
        return context.get(KEY);
    }
}
