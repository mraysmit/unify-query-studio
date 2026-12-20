package com.unify.querystudio.server.application.connections;

import java.io.IOException;
import java.util.Set;
import java.util.UUID;

public interface Personal {
    interface Access {
        String owner();
        boolean permitted(Set<String> roles);
        UUID attempt();
    }
    record PostgresTarget(String host, int port, String database, String username) {}
    record ConnectionInfo(String id, String name, String dialect, boolean personal, PostgresTarget postgres) {}
    record Postgres(String name, String host, int port, String database, String username, String password) {
        @Override public String toString() { return "PostgreSQL connection request"; }
    }
    boolean enabled();
    String historyScope();
    ConnectionInfo postgres(Postgres input, String expected);
    ConnectionInfo sqlite(String name, UUID upload, long offset, long total, byte[] part, String expected) throws IOException;
    String commit(UUID attempt);
    String cancel(UUID attempt);
    String outcome(UUID attempt);
    void forget(String id);
}
