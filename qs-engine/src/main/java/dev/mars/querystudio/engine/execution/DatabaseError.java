package dev.mars.querystudio.engine.execution;

import java.sql.SQLException;

/** Structured driver codes for reporting a failed operation without retaining its diagnostic text. */
public record DatabaseError(String sqlState, Integer vendorCode) {
    public DatabaseError {
        if (sqlState != null && !sqlState.matches("[0-9A-Z]{5}")) {
            sqlState = null;
        }
    }

    public static DatabaseError from(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql) {
                return new DatabaseError(sql.getSQLState(), sql.getErrorCode() == 0 ? null : sql.getErrorCode());
            }
        }
        return null;
    }
}
