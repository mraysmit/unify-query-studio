package com.unify.querystudio.server.bootstrap;

import io.quarkus.arc.profile.IfBuildProfile;
import io.quarkus.security.identity.IdentityProviderManager;
import io.quarkus.security.identity.SecurityIdentity;
import io.quarkus.security.identity.request.AuthenticationRequest;
import io.quarkus.security.runtime.QuarkusPrincipal;
import io.quarkus.security.runtime.QuarkusSecurityIdentity;
import io.quarkus.vertx.http.runtime.security.ChallengeData;
import io.quarkus.vertx.http.runtime.security.HttpAuthenticationMechanism;
import io.smallrye.mutiny.Uni;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Dev mode only: every request is signed in as one user, so the designer opens without the identity
 * provider's login page. The bean is built into the dev profile alone, so production and the tests never
 * contain it; the tests keep signing in through the login page. It is tried before the identity
 * provider's sign-in. Its settings are {@code qs.dev.sign-in.*};
 * set {@code qs.dev.sign-in.enabled=false} to use the real sign-in in dev mode.
 */
@IfBuildProfile("dev")
@ApplicationScoped
public class DevSignIn implements HttpAuthenticationMechanism {

    @Inject
    @org.eclipse.microprofile.config.inject.ConfigProperty(name = "qs.dev.sign-in.enabled", defaultValue = "true")
    boolean enabled;
    @Inject
    @org.eclipse.microprofile.config.inject.ConfigProperty(name = "qs.dev.sign-in.user", defaultValue = "dev")
    String user;
    @Inject
    @org.eclipse.microprofile.config.inject.ConfigProperty(name = "qs.dev.sign-in.roles", defaultValue = "user")
    List<String> roles;

    /** Whether it signs requests in, as whom, and with which groups. */
    public record Settings(boolean enabled, String user, List<String> roles) {
    }

    protected Settings settings() {
        return new Settings(enabled, user, roles);
    }

    @Override
    public Uni<SecurityIdentity> authenticate(RoutingContext context, IdentityProviderManager identityProviderManager) {
        Settings settings = settings();
        if (!settings.enabled()) {
            return Uni.createFrom().nullItem();
        }
        return Uni.createFrom().item(QuarkusSecurityIdentity.builder()
                .setPrincipal(new QuarkusPrincipal(settings.user()))
                .addRoles(new HashSet<>(settings.roles()))
                .build());
    }

    @Override
    public Uni<ChallengeData> getChallenge(RoutingContext context) {
        return Uni.createFrom().nullItem();
    }

    @Override
    public Set<Class<? extends AuthenticationRequest>> getCredentialTypes() {
        return Set.of();
    }

    @Override
    public int getPriority() {
        return DEFAULT_PRIORITY + 1000;
    }
}
