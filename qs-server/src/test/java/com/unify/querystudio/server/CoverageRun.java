package com.unify.querystudio.server;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/** The Maven coverage profile starts one capture shared by every Quarkus test profile. */
public final class CoverageRun {
    private CoverageRun() {}

    public static Path current() throws IOException {
        Path base = Path.of(System.getProperty("ui.js-coverage"));
        UUID id = UUID.fromString(Files.readString(base.resolve("current")));
        return base.resolve(id.toString());
    }
}
