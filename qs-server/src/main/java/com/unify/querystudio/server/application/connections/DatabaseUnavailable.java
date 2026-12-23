package com.unify.querystudio.server.application.connections;

/** A target database could not be reached. */
public final class DatabaseUnavailable extends RuntimeException {
    public DatabaseUnavailable(Throwable cause) {
        super(cause);
    }
}
