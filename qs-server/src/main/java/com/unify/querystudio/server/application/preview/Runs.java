package com.unify.querystudio.server.application.preview;

import com.unify.querystudio.execution.RunHandle;
import jakarta.inject.Singleton;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Runs in progress, by run ID, so that the user who started one can cancel it. */
@Singleton
public class Runs {

    private static final class Running {
        private final String user;
        private RunHandle handle;
        private boolean cancelled;
        Running(String user) { this.user = user; }

        synchronized void attach(RunHandle handle) {
            this.handle = handle;
            if (cancelled) handle.cancel();
        }

        synchronized void cancel() {
            cancelled = true;
            if (handle != null) handle.cancel();
        }
    }

    private final Map<String, Running> running = new ConcurrentHashMap<>();

    /** False when the ID is already in use. */
    boolean reserve(String runId, String user) {
        return running.putIfAbsent(runId, new Running(user)) == null;
    }

    com.unify.querystudio.execution.RunResult await(String runId, RunHandle handle) {
        running.get(runId).attach(handle);
        return handle.await();
    }

    void finished(String runId) {
        running.remove(runId);
    }

    /** Cancels the run if this user started it; false otherwise, without saying whether it exists. */
    public boolean cancel(String runId, String user) {
        Running r = running.get(runId);
        if (r == null || !r.user.equals(user)) {
            return false;
        }
        r.cancel();
        return true;
    }
}
