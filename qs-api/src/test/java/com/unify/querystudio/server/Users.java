package com.unify.querystudio.server;

import io.quarkus.test.oidc.server.OidcWiremockTestResource;

import java.util.Set;

/** Bearer tokens signed by the test identity provider, issued for this application. */
public final class Users {
    /** This application's client ID at the test identity provider. */
    static final String APPLICATION = "quarkus-service-app";

    private Users() {
    }

    /** A token for a regular user: the "user" group may use and run the Northstar connection. */
    public static String token(String user) {
        return token(user, "user");
    }

    static String token(String user, String... groups) {
        return account(id(user), user, groups);
    }

    /** A token for the account with this permanent ID, which has this user name at the moment. */
    static String account(String id, String user, String... groups) {
        return OidcWiremockTestResource.generateJwtToken(user, Set.of(groups), id, "Bearer", Set.of(APPLICATION));
    }

    /** A user's permanent account ID. The browser signs in as alice, with the ID the test provider gives that account. */
    static String id(String user) {
        return user.equals("alice") ? "123456" : "account-of-" + user;
    }
}
