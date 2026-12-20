package com.unify.querystudio.server.application.connections;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** One owner per registry. Each published set is replaced under one lock. */
public final class TargetRegistry<T> {
    private static final long TTL = 600_000;
    private static final int LIMIT = 8;

    public static final class Problem extends RuntimeException {
        public final int status;
        public Problem(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    private static final class Attempt<T> {
        String status = "pending";
        final Map<String,T> staged = new HashMap<>();
        long expires;
    }

    private final Map<String,T> live = new HashMap<>();
    private final Map<UUID,Attempt<T>> attempts = new HashMap<>();
    private final LongSupplier now;
    private final Consumer<T> release;

    public TargetRegistry(LongSupplier now, Consumer<T> release) {
        this.now = now;
        this.release = release;
    }

    public synchronized void begin(UUID id) {
        if (id == null) return;
        expire();
        if (!attempts.containsKey(id)) {
            if (attempts.size() >= 128 || attempts.values().stream().filter(a -> a.status.equals("pending")).count() >= LIMIT) {
                throw new Problem(409, "Too many pending connections. Try again later.");
            }
            attempts.put(id, new Attempt<>());
        }
        Attempt<T> a = attempts.get(id);
        if (!a.status.equals("pending")) throw new Problem(409, "This attempt has already finished.");
        a.expires = now.getAsLong() + TTL;
    }

    public synchronized T find(UUID attempt, String id) {
        expire();
        var a = attempts.get(attempt);
        return a == null ? live.get(id) : a.staged.getOrDefault(id, live.get(id));
    }

    public synchronized Set<String> ids() { return Set.copyOf(live.keySet()); }

    public synchronized void forget(String id) {
        T value = live.remove(id);
        if (value == null) throw new Problem(404, "Connection unavailable.");
        release.accept(value);
    }

    public synchronized void stage(UUID id, String key, T value) {
        if (id == null) {
            publish(Map.of(key, value));
            return;
        }
        var a = get(id);
        if (!a.status.equals("pending")) throw new Problem(409, "This attempt has already finished.");
        if (!a.staged.containsKey(key) && attempts.values().stream().mapToInt(it -> it.staged.size()).sum() >= LIMIT) {
            throw new Problem(409, "Too many staged connections.");
        }
        var old = a.staged.put(key, value);
        if (old != null) release.accept(old);
    }

    private void publish(Map<String,T> entries) {
        var keys = new HashSet<>(live.keySet());
        keys.addAll(entries.keySet());
        if (keys.size() > LIMIT) throw new Problem(409, "Forget a personal connection before adding another. The limit is eight.");
        var previous = new HashMap<>(live);
        live.putAll(entries);
        for (String key : entries.keySet()) if (previous.containsKey(key)) release.accept(previous.get(key));
    }

    private Attempt<T> get(UUID id) {
        expire();
        var a = attempts.get(id);
        if (a == null) throw new Problem(404, "Unknown registration attempt.");
        return a;
    }

    public synchronized String status(UUID id) { return get(id).status; }

    public synchronized String commit(UUID id) {
        var a = get(id);
        if (a.status.equals("pending")) {
            if (a.staged.isEmpty()) throw new Problem(409, "The connection is not ready.");
            publish(a.staged);
            a.staged.clear();
            a.status = "committed";
            a.expires = now.getAsLong() + TTL;
        }
        return a.status;
    }

    public synchronized String cancel(UUID id) {
        var a = get(id);
        discard(a);
        return a.status;
    }

    private void discard(Attempt<T> a) {
        if (!a.status.equals("pending")) return;
        a.status = "cancelled";
        a.expires = now.getAsLong() + TTL;
        a.staged.values().forEach(release);
        a.staged.clear();
    }

    public synchronized void expire() {
        long time = now.getAsLong();
        attempts.values().removeIf(a -> {
            if (time < a.expires) return false;
            if (!a.status.equals("pending")) return true;
            discard(a);
            return false;
        });
    }

    public synchronized void close() {
        attempts.values().forEach(this::discard);
        attempts.clear();
        live.values().forEach(release);
        live.clear();
    }
}
