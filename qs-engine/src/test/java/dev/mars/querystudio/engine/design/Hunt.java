package dev.mars.querystudio.engine.design;

import org.opentest4j.TestAbortedException;

import java.util.Map;
import java.util.TreeMap;

/**
 * The findings of a hunt: a run of many fresh random designs, outside the build (`mvn -pl qs-engine test -Phunt`), for
 * faults the build's fixed designs miss. Unlike a property, which stops at its first failure, a hunt goes on: each
 * kind of failure (its exception and first line, numbers aside) is kept once, with the shortest design that shows it
 * and how often it came up, and all of them are reported at the end, so they can be fixed in one batch.
 */
final class Hunt {

    private record Finding(String report, int length, int count) {
    }

    private final String name;
    private final Map<String, Finding> findings = new TreeMap<>();

    Hunt(String name) {
        this.name = name;
    }

    /**
     * Runs one check of a design (where: the database, or what is checked); a failure is kept, not thrown. A design the
     * check sets aside (too large) stays aside.
     */
    void check(String where, Object design, Runnable check) {
        try {
            check.run();
        } catch (TestAbortedException e) {
            throw e;
        } catch (Throwable t) {
            String message = String.valueOf(t.getMessage());
            String kind = where + ", " + t.getClass().getSimpleName() + ": " + message.lines().findFirst().orElse("").replaceAll("\\d+", "#");
            String report = "%s\n%s\nthe design: %s".formatted(kind, message, design);
            synchronized (findings) {
                findings.merge(kind, new Finding(report, String.valueOf(design).length(), 1), (old, now) -> new Finding(
                        now.length() < old.length() ? now.report() : old.report(), Math.min(old.length(), now.length()), old.count() + 1));
            }
        }
    }

    /** Fails with every kind of failure found since the last report, if any. */
    void report() {
        if (findings.isEmpty()) {
            return;
        }
        StringBuilder all = new StringBuilder("%s: %d kinds of failure\n".formatted(name, findings.size()));
        findings.values().forEach(f -> all.append("\n---- %d times; the shortest design:\n%s\n".formatted(f.count(), f.report())));
        findings.clear();
        throw new AssertionError(all.toString());
    }
}
