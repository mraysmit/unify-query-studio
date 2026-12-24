package dev.mars.querystudio.engine.design;

import org.junit.jupiter.api.Test;
import org.opentest4j.TestAbortedException;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A hunt keeps going past failures, keeps each kind once with its shortest design and count, and reports them all. */
class HuntTest {

    @Test
    void failuresAreKeptByKind_withTheShortestDesignAndACount_andReportedTogether_once() {
        Hunt hunt = new Hunt("A hunt");
        hunt.check("SQLite", "a longer design", () -> {
            throw new AssertionError("0 rows, where the grid means 12");
        });
        hunt.check("SQLite", "short", () -> {
            throw new AssertionError("0 rows, where the grid means 7\nmore detail");
        });
        hunt.check("PostgreSQL", "pg", () -> {
            throw new IllegalStateException("No SQL");
        });
        hunt.check("SQLite", "fine", () -> {
        });
        assertThatThrownBy(hunt::report).isInstanceOf(AssertionError.class)
                .hasMessageContaining("A hunt: 2 kinds of failure")
                .hasMessageContaining("---- 2 times; the shortest design:\nSQLite, AssertionError: # rows, where the grid means #\n0 rows, where the grid means 7\nmore detail\nthe design: short")
                .hasMessageContaining("---- 1 times; the shortest design:\nPostgreSQL, IllegalStateException: No SQL")
                .hasMessageNotContaining("a longer design");
        assertThatCode(hunt::report).doesNotThrowAnyException(); // reported once
    }

    @Test
    void aDesignTheCheckSetsAside_staysAside() {
        Hunt hunt = new Hunt("A hunt");
        assertThatThrownBy(() -> hunt.check("SQLite", "too large", () -> {
            throw new TestAbortedException("too large");
        })).isInstanceOf(TestAbortedException.class);
        assertThatCode(hunt::report).doesNotThrowAnyException();
    }
}
