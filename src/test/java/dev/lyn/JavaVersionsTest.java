package dev.lyn;

import dev.lyn.auth.LynAuth;
import dev.lyn.runtime.LiveHub;
import dev.lyn.testing.LynAppTester;

import java.nio.file.*;
import java.util.*;

/** The demo apps in examples/. */
public final class JavaVersionsTest {
    private static int assertions = 0;

    private static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError(msg);
    }

    private static void eq(Object expected, Object actual, String msg) {
        assertions++;
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(msg + "\n  expected: " + expected + "\n  actual:   " + actual);
        }
    }

    public static int runAll() throws Exception {
        assertions = 0;
        try {
            rosterDeletesNothingForNull();
        } finally {
            resetAll();
        }
        return assertions;
    }

    /** What an app puts in the framework's own registries, so that the next app starts with none of it. */
    private static void resetAll() {
        AdminRegistry.reset();
        AdminGroups.reset();
        Permissions.reset();
        LynAuth.reset();
        LiveHub.resetGlobal();
    }

    private static Path example(String name) {
        return Paths.get("examples").toAbsolutePath().normalize().resolve(name);
    }

    /** The Java 8 store looped forever, with its lock held, when a call named no shift. */
    private static void rosterDeletesNothingForNull() throws Exception {
        resetAll();
        final LynAppTester app = LynAppTester.fromDir(example("roster"));
        final int[] status = {0};
        Thread call = new Thread(() -> status[0] = app.rpc("rosterDeleteShift", new Object[] {null}).status());
        call.setDaemon(true);
        call.start();
        call.join(30_000);
        ok(!call.isAlive(), "rosterDeleteShift(null) must answer");
        eq(500, status[0], "rosterDeleteShift(null) reports that there is no such shift");
    }
}
