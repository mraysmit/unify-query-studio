package com.unify.querystudio.server;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Server configuration. Connections exist only here: clients name a connection by its ID and never
 * see or send a JDBC URL (technical design, security model).
 */
@ConfigMapping(prefix = "qs")
public interface QueryStudioConfig {

    /** Configured target databases, by ID. */
    Map<String, Connection> connections();

    /** Bounds on every run. */
    Run run();

    /** The pool of connections kept for each target database. */
    Pool pool();

    /** Settings that apply in dev mode only. */
    Dev dev();

    interface Connection {
        /** Name shown to users. */
        String name();

        /** A {@code DialectSupport} ID, such as {@code sqlite}. */
        String dialect();

        String jdbcUrl();

        /** Groups that may see this connection, its catalog, and design against it. None configured: nobody. */
        Optional<Set<String>> useRoles();

        /** Groups that may also run queries on it. None configured: nobody. */
        Optional<Set<String>> runRoles();
    }

    interface Pool {
        /** The most connections kept open to one target database. */
        @WithDefault("8")
        int maxSize();

        /** How long a request waits for a free connection before it fails. */
        @WithDefault("PT5S")
        Duration acquisitionTimeout();
    }

    interface Run {
        /** The most rows a preview may ask for; larger requests are reduced to this. */
        @WithDefault("1000")
        int maxRows();

        /** How long a statement may run before it is stopped. */
        @WithDefault("PT30S")
        Duration timeout();
    }

    interface Dev {
        /** Dev mode's sign-in ({@code DevSignIn}): every request signed in as one user, without the login page. */
        SignIn signIn();

        interface SignIn {
            /** Off: dev mode uses the identity provider's sign-in, as production does. */
            @WithDefault("true")
            boolean enabled();

            /** The user every request is signed in as. */
            @WithDefault("dev")
            String user();

            /** That user's groups, as {@code use-roles} and {@code run-roles} name them. */
            @WithDefault("user")
            List<String> roles();
        }
    }
}
