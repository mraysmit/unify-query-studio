package com.unify.querystudio.server.application.connections;

import com.unify.querystudio.server.application.library.RequestScope;
import java.io.IOException;
import java.util.UUID;

public interface Personal {
    record PostgresTarget(String host, int port, String database, String username) {}
    record ConnectionInfo(String id, String name, String dialect, boolean personal, PostgresTarget postgres) {}
    record Postgres(String name, String host, int port, String database, String username, String password) {
        @Override public String toString() { return "PostgreSQL connection request"; }
    }
    boolean enabled(RequestScope scope);
    String historyScope(RequestScope scope);
    ConnectionInfo postgres(RequestScope scope, Postgres input, String expected);
    ConnectionInfo sqlite(RequestScope scope, String name, UUID upload, long offset, long total, byte[] part, String expected) throws IOException;
    String commit(RequestScope scope, UUID attempt);
    String cancel(RequestScope scope, UUID attempt);
    String outcome(RequestScope scope, UUID attempt);
    void forget(RequestScope scope, String id);
}
