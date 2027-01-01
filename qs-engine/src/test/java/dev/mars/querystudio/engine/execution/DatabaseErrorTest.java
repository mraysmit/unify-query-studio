package dev.mars.querystudio.engine.execution;

import org.junit.jupiter.api.Test;

import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;

class DatabaseErrorTest {
    @Test
    void onlyStructuredCodesSurviveDriverAndExecutionFailures() {
        var failure = new QueryFailedException(new SQLException("sensitive value", "invalid state with data", 19));
        assertThat(DatabaseError.from(failure)).isEqualTo(new DatabaseError(null, 19));
        assertThat(DatabaseError.from(new SQLException("sensitive value", null, 1))).isEqualTo(new DatabaseError(null, 1));
        assertThat(DatabaseError.from(new SQLException("sensitive value", "22P02"))).isEqualTo(new DatabaseError("22P02", null));
        assertThat(DatabaseError.from(new IllegalStateException("sensitive value"))).isNull();
    }
}
