package com.unify.querystudio.server.infrastructure;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** The user names that work was stored under before it belonged to accounts, for those linked to an account (Flyway V11). */
@ApplicationScoped
public class FormerOwners {
    private final DataSource db;

    @Inject
    public FormerOwners(DataSource db) {
        this.db = db;
    }

    List<String> of(String account) {
        try (var c = db.getConnection(); var s = c.prepareStatement("SELECT name FROM former_owner WHERE account = ? ORDER BY name")) {
            s.setString(1, account);
            var names = new ArrayList<String>();
            try (var rows = s.executeQuery()) {
                while (rows.next()) names.add(rows.getString(1));
            }
            return names;
        } catch (SQLException e) {
            throw new IllegalStateException("The former user names could not be read", e);
        }
    }

    /** Whether the account has a query, in any project, on this connection. */
    boolean savedOn(String account, String connectionId) {
        try (var c = db.getConnection(); var s = c.prepareStatement(
                "SELECT EXISTS (SELECT 1 FROM saved_query WHERE owner = ? AND connection_id = ?)")) {
            s.setString(1, account);
            s.setString(2, connectionId);
            try (var row = s.executeQuery()) {
                row.next();
                return row.getBoolean(1);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("The saved queries could not be read", e);
        }
    }
}
