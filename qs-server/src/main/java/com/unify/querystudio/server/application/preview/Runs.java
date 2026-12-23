package com.unify.querystudio.server.application.preview;

import com.unify.querystudio.execution.RunHandle;
import com.unify.querystudio.server.application.library.RequestScope;
import jakarta.inject.Singleton;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Runs in progress, by run ID, so that the user who started one can cancel it. */
@Singleton
public class Runs {

    private static final class Running {
        private final RequestScope scope;
        private RunHandle handle;
        private boolean cancelled;
        Running(RequestScope scope) { this.scope = scope; }

        synchronized void attach(RunHandle handle) {
            this.handle = handle;
            if (cancelled) handle.cancel();
        }

        private boolean completed;

        synchronized boolean complete() {
            if (completed || cancelled) return false;
            completed = true;
            return true;
        }

        synchronized boolean cancel() {
            if (completed) return false;
            cancelled = true;
            if (handle != null) handle.cancel();
            return true;
        }
    }

    private final Map<String, Running> running = new ConcurrentHashMap<>();

    /** False when the ID is already in use. */
    boolean reserve(String runId, RequestScope scope) {
        return running.putIfAbsent(runId, new Running(scope)) == null;
    }

    com.unify.querystudio.execution.RunResult await(String runId, RunHandle handle) {
        running.get(runId).attach(handle);
        return handle.await();
    }

    boolean complete(String runId) {
        return running.get(runId).complete();
    }

    void finished(String runId) {
        running.remove(runId);
    }

    /** Cancels the run if this user started it; false otherwise, without saying whether it exists. */
    public boolean cancel(String runId, RequestScope scope) {
        Running r = running.get(runId);
        if (r == null || !r.scope.sameLibrary(scope)) {
            return false;
        }
        return r.cancel();
    }
}
