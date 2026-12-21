package com.unify.querystudio.server.application;

import java.util.Objects;

/** An expected application refusal. Only the transport assigns a response status. */
public final class Problem extends RuntimeException {
    public enum Reason { INVALID_INPUT, NOT_FOUND, FORBIDDEN, CONFLICT }

    public final Reason reason;

    public Problem(Reason reason, String message) {
        super(message);
        this.reason = Objects.requireNonNull(reason);
    }
}
