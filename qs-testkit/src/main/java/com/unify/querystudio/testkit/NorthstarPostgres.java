package com.unify.querystudio.testkit;

import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

/**
 * The Northstar sample data on PostgreSQL, in schema {@code public}, with PostgreSQL's own types
 * (integer, date, boolean, text). One PostgreSQL server runs in a container for all the tests in a
 * JVM; each {@link #create()} makes a database of its own on it. Testcontainers removes the
 * container when the JVM exits.
 */
public final class NorthstarPostgres {

    /** The PostgreSQL version Query Studio is tested against. */
    public static final String IMAGE = "postgres:18-alpine";

    private static PostgreSQLContainer server;
    private static int databases;

    private NorthstarPostgres() {
    }

    /**
     * Creates a new database holding the Northstar data.
     *
     * @return its JDBC URL, user and password included
     */
    public static synchronized String create() {
        String name = "northstar_" + ++databases;
        try {
            try (Connection admin = DriverManager.getConnection(url("postgres"))) {
                admin.createStatement().execute("CREATE DATABASE " + name);
            }
            String url = url(name);
            try (Connection c = DriverManager.getConnection(url)) {
                NorthstarDatabase.load(c, NorthstarDatabase.Flavour.POSTGRES);
            }
            return url;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (SQLException e) {
            throw new IllegalStateException("Could not create the Northstar database " + name, e);
        }
    }

    /** The JDBC URL of a database on the shared server, user and password included. */
    public static synchronized String url(String database) {
        PostgreSQLContainer s = server();
        return "jdbc:postgresql://" + s.getHost() + ":" + s.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT)
                + "/" + database + "?user=" + s.getUsername() + "&password=" + s.getPassword();
    }

    private static PostgreSQLContainer server() {
        if (server == null) {
            server = new PostgreSQLContainer(IMAGE);
            server.start();
        }
        return server;
    }
}
