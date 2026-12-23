package dev.lyn;

import dev.lyn.db.LynDb;
import dev.lyn.runtime.LiveHub;
import dev.lyn.schedule.LynSchedule;
import dev.lyn.util.Java8;

import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.sql.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Regressions for the bug classes behind Lyn PHP's CI-only failures (lyn-php commits 930e277, a58d50f), checked in
 * lyn-java: notifications that must wait for COMMIT, cron across daylight-saving changes, and process-wide caches
 * that outlived a reset.
 */
public final class CiRegressionTest {
    private static int assertions = 0;

    public static void main(String[] args) throws Exception {
        int n = runAll();
        System.out.println("CiRegressionTest PASSED (" + n + " assertions)!");
    }

    public static int runAll() throws Exception {
        assertions = 0;
        runIsolated(CiRegressionTest::liveNotificationsWaitForCommit);
        runIsolated(CiRegressionTest::cronDaylightSaving);
        runIsolated(CiRegressionTest::permissionCacheFollowsTheDatabase);
        return assertions;
    }

    private interface Case { void run() throws Exception; }

    private static void runIsolated(Case c) throws Exception {
        resetAll();
        try {
            c.run();
        } finally {
            resetAll();
        }
    }

    private static void resetAll() {
        LynDb.reset();
        LiveHub.resetGlobal();
        Permissions.reset();
        LynSchedule.reset();
    }

    private static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError("CiRegressionTest assertion failed: " + msg);
    }

    private static void eq(Object expected, Object actual, String msg) {
        assertions++;
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(msg + " — expected <" + expected + "> but got <" + actual + ">");
        }
    }

    // ---------------------------------------------------------------------------------------------

    /**
     * Model writes publish their LiveHub notification only once the transaction commits: one begun by
     * Conn.transaction() (nested ones are SAVEPOINTs) or on the JDBC connection itself. ROLLBACK publishes nothing.
     */
    private static void liveNotificationsWaitForCommit() {
        FakeJdbc db = new FakeJdbc();
        LynDb.Conn conn = LynDb.connectJdbc(db.connection, "default");
        LynDb.Model orders = new LynDb.Model("orders", "orders").fillable("title");
        LiveHub hub = LiveHub.global();

        // No transaction: published at once
        orders.create(Java8.<String, Object>mapOf("title", "a"));
        eq(1L, (long) hub.inMemory().size(), "outside a transaction a write publishes at once");

        // Committed: nothing while open, once after COMMIT
        conn.transaction(() -> {
            orders.create(Java8.<String, Object>mapOf("title", "b"));
            ok(conn.inTransaction(), "inTransaction() inside transaction()");
            eq(1L, (long) hub.inMemory().size(), "inside a transaction a write publishes nothing");
        });
        eq(1, db.commits.get(), "transaction() commits");
        eq(2L, (long) hub.inMemory().size(), "after COMMIT the write publishes once");
        ok(!conn.inTransaction() && db.autoCommit.get(), "auto-commit is back on after COMMIT");

        // Rolled back: nothing, ever, and the exception reaches the caller
        try {
            conn.transaction(() -> {
                orders.create(Java8.<String, Object>mapOf("title", "c"));
                throw new IllegalStateException("boom");
            });
            ok(false, "the exception from the work is rethrown");
        } catch (IllegalStateException expected) {
            eq("boom", expected.getMessage(), "the work's own exception");
        }
        eq(1, db.rollbacks.get(), "transaction() rolls back on an exception");
        eq(2L, (long) hub.inMemory().size(), "after ROLLBACK nothing is published");
        ok(!conn.inTransaction() && db.autoCommit.get(), "auto-commit is back on after ROLLBACK");

        // Nested: a SAVEPOINT; a rolled-back inner level drops its own notification, the outer one still commits
        Object result = conn.transaction(() -> {
            orders.create(Java8.<String, Object>mapOf("title", "d"));
            conn.transaction(() -> orders.create(Java8.<String, Object>mapOf("title", "e")));
            try {
                conn.transaction(() -> {
                    orders.create(Java8.<String, Object>mapOf("title", "f"));
                    throw new IllegalArgumentException("inner");
                });
            } catch (IllegalArgumentException ignored) {
                // the outer transaction carries on
            }
            eq(2L, (long) hub.inMemory().size(), "nothing is published while the outer transaction is open");
            return "done";
        });
        eq("done", result, "transaction() returns the work's result");
        eq(2, db.savepoints.get(), "nested transaction() calls use SAVEPOINTs");
        eq(1, db.savepointRollbacks.get(), "a failing nested call rolls back to its SAVEPOINT");
        eq(4L, (long) hub.inMemory().size(), "after the outer COMMIT: the outer and the released inner write, not the rolled-back one");

        // Begun on the JDBC connection itself: the driver's flag is consulted too
        db.autoCommit.set(false);
        ok(conn.inTransaction(), "a transaction begun with setAutoCommit(false) is seen");
        orders.create(Java8.<String, Object>mapOf("title", "g"));
        eq(4L, (long) hub.inMemory().size(), "inside a transaction begun on the connection a write publishes nothing");
        conn.transaction(() -> orders.create(Java8.<String, Object>mapOf("title", "h")));
        eq(3, db.savepoints.get(), "transaction() inside it uses a SAVEPOINT");
        ok(!db.autoCommit.get(), "and leaves the connection's own transaction open");
        eq(4L, (long) hub.inMemory().size(), "nor does it publish while that transaction is open");
        db.autoCommit.set(true); // the app commits its own transaction
        conn.flushDeferred();
        eq(6L, (long) hub.inMemory().size(), "once it is over, both writes publish");
        conn.flushDeferred();
        eq(6L, (long) hub.inMemory().size(), "and only once");

        // The sqlite3 CLI driver holds a transaction in one sqlite3 process (AlignTest covers COMMIT/ROLLBACK)
        LynDb.Conn cli = new LynDb.Conn(":memory:", false, null);
        ok(!cli.inTransaction(), "the CLI driver is in no transaction outside transaction()");
        boolean[] inside = new boolean[1];
        cli.transaction(() -> { inside[0] = cli.inTransaction(); });
        ok(inside[0] && !cli.inTransaction(), "transaction() on the CLI driver opens one and ends it");
    }

    /** A JDBC connection that records transaction calls and answers Model's INSERT and SELECT. */
    private static final class FakeJdbc {
        final AtomicBoolean autoCommit = new AtomicBoolean(true);
        final AtomicInteger commits = new AtomicInteger();
        final AtomicInteger rollbacks = new AtomicInteger();
        final AtomicInteger savepoints = new AtomicInteger();
        final AtomicInteger savepointRollbacks = new AtomicInteger();
        final AtomicInteger nextId = new AtomicInteger();
        final Connection connection;

        FakeJdbc() {
            ClassLoader cl = CiRegressionTest.class.getClassLoader();
            Savepoint savepoint = (Savepoint) Proxy.newProxyInstance(cl, new Class<?>[] { Savepoint.class }, (p, m, a) -> null);
            connection = (Connection) Proxy.newProxyInstance(cl, new Class<?>[] { Connection.class }, (p, m, a) -> {
                switch (m.getName()) {
                    case "getAutoCommit": return autoCommit.get();
                    case "setAutoCommit": autoCommit.set((Boolean) a[0]); return null;
                    case "commit": commits.incrementAndGet(); return null;
                    case "rollback":
                        if (a == null || a.length == 0) rollbacks.incrementAndGet();
                        else savepointRollbacks.incrementAndGet();
                        return null;
                    case "setSavepoint": savepoints.incrementAndGet(); return savepoint;
                    case "releaseSavepoint": return null;
                    case "prepareStatement": return statement();
                    default: return null;
                }
            });
        }

        private PreparedStatement statement() {
            return (PreparedStatement) Proxy.newProxyInstance(CiRegressionTest.class.getClassLoader(),
                new Class<?>[] { PreparedStatement.class }, (p, m, a) -> {
                    switch (m.getName()) {
                        case "executeUpdate": return 1;
                        case "getGeneratedKeys": return rows(Collections.<Object>singletonList((long) nextId.incrementAndGet()));
                        case "executeQuery": return rows(Arrays.<Object>asList((long) nextId.get(), "row"));
                        default: return null;
                    }
                });
        }

        /** One row with the given column values (columns "id", "title"). */
        private static ResultSet rows(List<Object> values) {
            AtomicInteger at = new AtomicInteger(-1);
            ClassLoader cl = CiRegressionTest.class.getClassLoader();
            ResultSetMetaData md = (ResultSetMetaData) Proxy.newProxyInstance(cl, new Class<?>[] { ResultSetMetaData.class },
                (p, m, a) -> {
                    if ("getColumnCount".equals(m.getName())) return values.size();
                    if ("getColumnLabel".equals(m.getName())) return ((Integer) a[0]) == 1 ? "id" : "title";
                    return null;
                });
            return (ResultSet) Proxy.newProxyInstance(cl, new Class<?>[] { ResultSet.class }, (p, m, a) -> {
                switch (m.getName()) {
                    case "next": return at.incrementAndGet() < 1;
                    case "getMetaData": return md;
                    case "getObject": return values.get((Integer) a[0] - 1);
                    default: return null;
                }
            });
        }
    }

    // ---------------------------------------------------------------------------------------------

    private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
    private static final DateTimeFormatter HM_ZONE = DateTimeFormatter.ofPattern("HH:mm zzz", Locale.US);

    /** The New York wall-clock times (HH:mm EDT/EST) at which the entry is due, minute by minute from fromUtc. */
    private static List<String> runs(String expression, String fromUtc, int minutes) {
        List<String> out = new ArrayList<>();
        Instant start = Instant.parse(fromUtc);
        for (int i = 0; i < minutes; i++) {
            ZonedDateTime at = start.plusSeconds(60L * i).atZone(NEW_YORK);
            if (LynSchedule.matches(expression, at)) out.add(at.format(HM_ZONE));
        }
        return out;
    }

    /**
     * Daylight saving in America/New_York (Vixie cron rules): a fixed-time entry runs once on fall-back day and, on
     * spring-forward day, runs at 03:00 when its 02:xx time doesn't exist; an hourly entry follows the real clock.
     */
    private static void cronDaylightSaving() {
        // 2026-11-01: 01:00-01:59 happens twice in New York
        eq(Java8.listOf("01:30 EDT"), runs("30 1 * * *", "2026-11-01T04:00:00Z", 240), "fall back: a 01:30 job runs once");
        eq(Java8.listOf("00:00 EDT", "01:00 EDT", "01:00 EST", "02:00 EST"), runs("0 * * * *", "2026-11-01T04:00:00Z", 240),
            "fall back: an hourly job runs every real hour");
        // 2026-03-08: 02:00-02:59 doesn't exist in New York
        eq(Java8.listOf("03:00 EDT"), runs("30 2 * * *", "2026-03-08T05:00:00Z", 240), "spring forward: a 02:30 job runs at 03:00");
        eq(Java8.listOf("03:15 EDT"), runs("15 3 * * *", "2026-03-08T05:00:00Z", 240), "spring forward: a job after the gap is unaffected");

        // Through the task registry, as `lynj schedule:run` uses it
        AtomicInteger ran = new AtomicInteger();
        LynSchedule.dailyAt("dst", "01:30", ran::incrementAndGet);
        eq(Java8.listOf("dst"), LynSchedule.runDue(Instant.parse("2026-11-01T05:30:00Z").atZone(NEW_YORK)), "first 01:30 runs");
        eq(Collections.emptyList(), LynSchedule.runDue(Instant.parse("2026-11-01T06:30:00Z").atZone(NEW_YORK)), "repeated 01:30 doesn't");
        eq(1, ran.get(), "the task ran once");

        // Zones without a change in the window are unaffected, fixed offsets included
        ok(LynSchedule.matches("30 2 * * *", ZonedDateTime.of(2026, 3, 8, 2, 30, 0, 0, ZoneOffset.ofHours(2))), "fixed offset: 02:30 matches");
        ok(!LynSchedule.matches("30 2 * * *", ZonedDateTime.of(2026, 3, 8, 3, 0, 0, 0, ZoneOffset.ofHours(2))), "fixed offset: no catch-up at 03:00");
        ok(LynSchedule.matches("30 2 * * *", ZonedDateTime.of(2026, 7, 1, 2, 30, 0, 0, NEW_YORK)), "a summer day in New York");
    }

    // ---------------------------------------------------------------------------------------------

    /**
     * Permissions caches each user's permissions process-wide. Pointing LynDb at another database (LynDb.reset(),
     * a new connection: the next suite, tenant or database) must not serve the previous database's rows.
     */
    private static void permissionCacheFollowsTheDatabase() throws Exception {
        Path dir = Files.createTempDirectory("lynj-ci-perms-");
        try {
            Map<String, Object> user = Java8.<String, Object>mapOf("id", 7);

            LynDb.connect(dir.resolve("a.sqlite").toAbsolutePath().toString());
            Permissions.ensureTables();
            Map<String, Object> role = Permissions.createRole("Editor", "editor", "Edits posts", Java8.listOf("posts.edit"));
            Permissions.setUserRoles(7, Java8.listOf(((Number) role.get("id")).intValue()));
            eq(Java8.listOf("posts.edit"), Permissions.effectivePermissions(user), "database A grants posts.edit");
            eq(Java8.listOf("posts.edit"), Permissions.effectivePermissions(user), "served from the cache");

            // Another database, without Permissions.reset(): user 7 has no roles there
            LynDb.reset();
            LynDb.connect(dir.resolve("b.sqlite").toAbsolutePath().toString());
            Permissions.ensureTables();
            eq(Collections.emptyList(), Permissions.effectivePermissions(user), "database B doesn't see database A's cached permissions");
            ok(!Permissions.allowed("posts.edit", user), "nor allow them");
        } finally {
            LynDb.reset();
            for (String f : new String[] { "a.sqlite", "b.sqlite" }) Files.deleteIfExists(dir.resolve(f));
            Files.deleteIfExists(dir);
        }
    }
}
