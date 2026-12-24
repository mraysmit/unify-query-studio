package dev.mars.querystudio.server.application.preview;

import dev.mars.querystudio.engine.execution.RunHandle;
import dev.mars.querystudio.server.application.library.RequestScope;
import jakarta.inject.Singleton;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Runs in progress, by run ID, so that the user who started one can cancel it. */
@Singleton
public class Runs {

    private static final class Running {
        private final RequestScope scope;
        private final UUID editor;
        private RunHandle handle;
        private boolean cancelled;
        Running(RequestScope scope, UUID editor) {
            this.scope = scope;
            this.editor = editor;
        }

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

    enum Reservation { RESERVED, ID_IN_USE, TOO_MANY }

    /**
     * @param editor the open query the run belongs to, or null
     * @param limit  how many runs one user may have at a time, in every project together
     */
    synchronized Reservation reserve(String runId, RequestScope scope, UUID editor, int limit) {
        if (running.containsKey(runId)) return Reservation.ID_IN_USE;
        if (running.values().stream().filter(r -> r.scope.owner().equals(scope.owner())).count() >= limit) return Reservation.TOO_MANY;
        running.put(runId, new Running(scope, editor));
        return Reservation.RESERVED;
    }

    /** Stops whatever an open query is running, once it has been closed. */
    public void stop(UUID editor) {
        for (var run : running.values()) if (editor.equals(run.editor)) run.cancel();
    }

    dev.mars.querystudio.engine.execution.RunResult await(String runId, RunHandle handle) {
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
