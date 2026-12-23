package com.unify.querystudio.server.bootstrap;

import io.quarkus.oidc.TenantResolver;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * Two ways in, one identity provider. The designer page signs in through the browser (the
 * authorization code flow; the "web" tenant) and then calls the API with its session cookie. Every
 * other API client sends a bearer token (the default tenant), and an API call with neither is
 * refused with 401, never redirected to a login page.
 */
@ApplicationScoped
public class SignInTenants implements TenantResolver {

    /** Quarkus names the session cookie after the tenant; large sessions are split into chunks. */
    static final String SESSION_COOKIE = "q_session_web";

    @Override
    public String resolve(RoutingContext context) {
        boolean api = context.normalizedPath().startsWith("/api/") || context.normalizedPath().equals("/q/openapi");
        if (!api) {
            return "web";
        }
        if (context.request().getHeader("Authorization") != null) {
            return null;
        }
        boolean session = context.request().cookies().stream().anyMatch(c -> c.getName().startsWith(SESSION_COOKIE));
        return session ? "web" : null;
    }
}
