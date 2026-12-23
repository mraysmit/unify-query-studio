package com.unify.querystudio.server;

import com.unify.querystudio.server.bootstrap.DevSignIn;
import com.unify.querystudio.server.infrastructure.QueryStudioConfig;

import io.quarkus.arc.profile.IfBuildProfile;
import io.quarkus.security.identity.SecurityIdentity;
import io.quarkus.vertx.http.runtime.security.HttpAuthenticationMechanism;
import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfig;
import io.smallrye.config.SmallRyeConfigBuilder;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Dev mode signs every request in as one user, so the designer opens without the login page. It must
 * never reach production or the tests, which sign in through the identity provider's page.
 */
class DevSignInTest {

    DevSignIn signIn(boolean enabled) {
        return new DevSignIn() {
            @Override
            protected Settings settings() {
                return new Settings(enabled, "dev", List.of("user", "finance"));
            }
        };
    }

    @Test
    void everyRequestIsSignedInAsTheConfiguredUserWithItsRoles() {
        SecurityIdentity identity = signIn(true).authenticate(null, null).await().indefinitely();
        assertThat(identity.getPrincipal().getName()).isEqualTo("dev");
        assertThat(identity.getRoles()).containsExactlyInAnyOrder("user", "finance");
    }

    @Test
    void turnedOff_itSignsNobodyIn_andTheRealSignInTakesOver() {
        assertThat(signIn(false).authenticate(null, null).await().indefinitely()).isNull();
    }

    @Test
    void itsSettingsAreInTheServerConfiguration_userDevWithRoleUserByDefault() {
        SmallRyeConfig config = new SmallRyeConfigBuilder().withMapping(QueryStudioConfig.class)
                .withSources(new PropertiesConfigSource(Map.of("qs.dev.sign-in.enabled", "false"), "test", 500)).build();
        QueryStudioConfig.Dev.SignIn settings = config.getConfigMapping(QueryStudioConfig.class).dev().signIn();
        assertThat(settings.enabled()).isFalse();
        assertThat(settings.user()).isEqualTo("dev");
        assertThat(settings.roles()).containsExactly("user");
    }

    @Test
    void itIsBuiltIntoDevModeOnly() {
        assertThat(DevSignIn.class.getAnnotation(IfBuildProfile.class)).isNotNull()
                .extracting(IfBuildProfile::value).isEqualTo("dev");
    }

    @Test
    void itIsTriedBeforeTheIdentityProvidersSignIn() {
        assertThat(signIn(true).getPriority()).isGreaterThan(HttpAuthenticationMechanism.DEFAULT_PRIORITY);
    }
}
