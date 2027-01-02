package dev.mars.querystudio.server.application.preview;

import dev.mars.querystudio.engine.execution.RunHandle;
import dev.mars.querystudio.server.application.execution.Execution.Limits;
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
        private final String database;
        private RunHandle handle;
        private boolean cancelled;
        Running(RequestScope scope, UUID editor, String database) {
            this.scope = scope;
            this.editor = editor;
            this.database = database;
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

    enum Reservation { RESERVED, ID_IN_USE, TOO_MANY, DATABASE_BUSY }

    /**
     * @param editor the open query the run belongs to, or null
     * @param limits per-user and aggregate limits for this database, across all projects
     */
    synchronized Reservation reserve(String runId, RequestScope scope, UUID editor, Limits limits) {
        if (running.containsKey(runId)) return Reservation.ID_IN_USE;
        int total = 0, owned = 0;
        for (Running active : running.values()) {
            if (!active.database.equals(limits.database())) continue;
            total++;
            if (active.scope.owner().equals(scope.owner())) owned++;
        }
        if (owned >= limits.perUser()) return Reservation.TOO_MANY;
        if (total >= limits.total()) return Reservation.DATABASE_BUSY;
        running.put(runId, new Running(scope, editor, limits.database()));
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
