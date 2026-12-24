package dev.lyn;

import dev.lyn.cache.LynCache;
import dev.lyn.http.LynApp;
import dev.lyn.schedule.LynSchedule;
import dev.lyn.studio.Activity;
import dev.lyn.util.Java8;

import java.nio.file.*;
import java.time.ZonedDateTime;
import java.util.*;

import static dev.lyn.TestKit.*;

/** A mistake in one task stops neither the app nor the other tasks, and a lock belongs to the run that took it. */
public final class ScheduleTest {
    private ScheduleTest() {}

    public static int runAll() throws Exception {
        return run(ScheduleTest::nextRunIsTheFirstDueMinute, ScheduleTest::timesThatArent, ScheduleTest::problemsAreNoted, ScheduleTest::aLockThatCantBeTaken, ScheduleTest::aLockThatExpired,
            ScheduleTest::freeBeforeItShows, ScheduleTest::aTaskThatDeletesItsRequest, ScheduleTest::folderOfADeadServer);
    }

    private static final ZonedDateTime AT = ZonedDateTime.parse("2026-01-05T03:05Z");
    private static final String HOME = "public LynNode Home() { return (<h1>Home</h1>); }";

    private static void timesThatArent() throws Exception {
        for (String bad : new String[] { "noon", "", "12:xx", "03:00:00", "24:00", "12:60", "1 2", "-1:00", "1", ":", null }) {
            String said = stderr(() -> LynSchedule.dailyAt("report", bad, () -> { }));
            LynSchedule.Task t = LynSchedule.tasks().get(0);
            eq("\"" + bad + "\" isn't a time of the day (HH:MM, 00:00 to 23:59)", t.problem(), "what is wrong");
            has(said, "[lyn] the scheduled task report never runs: \"" + bad + "\" isn't a time of the day", "said when it is registered");
            eq(null, t.nextRun(AT), "it never runs");
            eq(0, LynSchedule.dueTasks(ZonedDateTime.parse("2026-01-05T02:01Z")).size(), "nor is it due: " + bad);
            LynSchedule.reset();
        }
        for (String good : new String[] { "03:05", "3:5", " 03:05 " }) eq("5 3 * * *", LynSchedule.dailyAt("report", good, () -> { }).expression(), good);
        eq("59 23 * * 7", LynSchedule.weekly("report", 7, "23:59", () -> { }).expression(), "weekly");
        eq(null, LynSchedule.tasks().get(3).problem(), "Sunday is 0 or 7");
        String said = stderr(() -> {
            LynSchedule.weekly("report", 9, "10:00", () -> { });
            LynSchedule.weekly("report", 1, "ten", () -> { });
            LynSchedule.hourly("report", 75, () -> { });
        });
        eq("the day of the week 9 isn't between 0 and 7", LynSchedule.tasks().get(4).problem(), "a day there is none of");
        has(said, "\"ten\" isn't a time of the day", "weekly");
        has(said, "the minute 75", "hourly");
        LynSchedule.reset();
        // The app starts all the same
        LynApp app = app("ui/pages/index.lynj", HOME, "app/AppSetup.java", "package dev.lyn.compiled;\nimport dev.lyn.schedule.LynSchedule;\n"
            + "public class AppSetup { public static void configure(dev.lyn.http.LynApp app) { LynSchedule.dailyAt(\"report\", \"noon\", () -> { }); LynSchedule.everyMinute(\"other\", () -> { }); } }");
        eq(200, get(app, "/").status, "the app runs");
        List<Map<String, Object>> tasks = list(studioOk(app, "schedules", null), "tasks");
        eq("\"noon\" isn't a time of the day (HH:MM, 00:00 to 23:59)", tasks.get(0).get("problem"), "Studio says why the one doesn't");
        eq(null, tasks.get(1).get("problem"), "and the other does");
        LynSchedule.reset();
    }

    private static void problemsAreNoted() throws Exception {
        Path cache = folder();
        new Activity(cache).renew();
        Activity.keepIn(cache);
        List<String> ran = new ArrayList<>();
        String said = stderr(() -> {
            LynSchedule.cron("typo", "* * * * MON", () -> ran.add("typo"));
            LynSchedule.dailyAt("noon", "noon", () -> ran.add("noon"));
            LynSchedule.everyMinute("works", () -> ran.add("works"));
            eq(Java8.listOf("works"), LynSchedule.runDue(AT), "the others run");
        });
        eq(Java8.listOf("works"), ran, "and only those");
        eq(2, said.split("\n").length, "one line each: " + said);
        for (int i = 0; i < 2; i++) {
            Activity.LastRun last = LynSchedule.tasks().get(i).lastRun();
            eq("failed " + LynSchedule.tasks().get(i).problem(), last.status() + " " + last.error, "noted as failed, with the reason");
            Activity.TaskState kept = new Activity(cache).runs().get(LynSchedule.keys(LynSchedule.tasks()).get(i));
            eq("failed " + LynSchedule.tasks().get(i).problem(), kept.last.status() + " " + kept.last.error, "for the server's process too");
            ok(!kept.running, "it doesn't run");
        }
        Activity.keepIn(null);
        LynSchedule.reset();
    }

    private static void aLockThatCantBeTaken() {
        LiveEventsTest.Plain store = new LiveEventsTest.Plain();
        LynCache.use(store);
        List<String> ran = new ArrayList<>();
        LynSchedule.everyMinute("one server", () -> ran.add("one server")).onOneServer();
        LynSchedule.everyMinute("alone", () -> ran.add("alone")).withoutOverlapping();
        LynSchedule.everyMinute("free", () -> ran.add("free"));
        store.writesFail = true;
        Throwable e = thrown(() -> LynSchedule.runDue(AT));
        eq(Java8.listOf("free"), ran, "a task without a lock runs all the same");
        has(e.getMessage(), "the scheduled task one server didn't run: its lock can't be taken: no answer", "the first is named");
        has(e.getSuppressed()[0].getMessage(), "the scheduled task alone didn't run", "and the second");
        for (int i = 0; i < 2; i++) {
            Activity.LastRun last = LynSchedule.tasks().get(i).lastRun();
            eq("failed Not run: its lock can't be taken: no answer from redis://••••••••@cache.internal", last.status() + " " + last.error, "noted as failed, without the password");
        }
        store.writesFail = false;
        LynSchedule.runDue(AT);
        eq(Java8.listOf("free", "one server", "alone", "free"), ran, "the next time they run");
        eq("ran", LynSchedule.tasks().get(0).lastRun().status(), "and that is noted");

        // Giving it back fails: what the task did counts, and the lock expires by itself
        store.forgets = () -> { throw new IllegalStateException("gone away"); };
        try {
            String said = stderr(() -> ok(LynSchedule.runNow(LynSchedule.tasks().get(1)), "it ran"));
            has(said, "[lyn] the lock of the scheduled task alone stays until it expires: gone away", "and the terminal says so");
            eq("ran", LynSchedule.tasks().get(1).lastRun().status(), "it didn't fail");
        } catch (Exception unexpected) {
            throw new IllegalStateException(unexpected);
        }
        LynSchedule.reset();
        LynCache.reset();
    }

    /** A run that lives longer than its lock doesn't free the one of the run after it. */
    private static void aLockThatExpired() throws Exception {
        try (FakeRedis server = new FakeRedis()) {
            for (LynCache.Store store : new LynCache.Store[] { new LynCache.MemoryStore(), new LynCache.FileStore(folder()), new LiveEventsTest.Plain(), new LynCache.RedisStore("127.0.0.1", server.port, null, null) }) {
                String kind = store.getClass().getSimpleName(), key = "lyn:schedule:running:long";
                LynCache.use(store);
                LynSchedule.Task t = LynSchedule.everyMinute("long", () -> {
                    store.forget(key); // it expired …
                    ok(store.add(key, "of another run", 60), "… and another process took it, " + kind);
                }).withoutOverlapping();
                ok(LynSchedule.runNow(t), "it ran");
                eq("of another run", store.get(key), "the other's lock stays, " + kind);
                LynSchedule.endedBadly(t, "of a run that died");
                eq("of another run", store.get(key), "also when Studio finds that a run died");
                if (store.shared()) {
                    LynSchedule.endedBadly(t, "of another run");
                    eq(null, store.get(key), "that run's own is given back");
                }
                LynSchedule.reset();
            }
        }
        LynCache.reset();
    }

    /** Who sees that a run ended can start the next one. */
    private static void freeBeforeItShows() throws Exception {
        List<String> seen = new ArrayList<>();
        LiveEventsTest.Plain store = new LiveEventsTest.Plain();
        LynCache.use(store);
        for (boolean fails : new boolean[] { false, true }) {
            LynSchedule.Task t = LynSchedule.everyMinute("report", () -> { if (fails) throw new IllegalStateException("no"); }).withoutOverlapping();
            store.forgets = () -> seen.add(t.lastRun() + " " + t.isRunning());
            try { LynSchedule.runNow(t); } catch (IllegalStateException no) { /* fails */ }
            ok(t.lastRun() != null && !t.isRunning(), "then it shows as ended");
            LynSchedule.reset();
        }
        eq(Java8.listOf("null true", "null true"), seen, "the lock was given back before that, once each");
        LynCache.reset();
    }

    private static LynApp runner(Path dir) throws Exception {
        LynApp app = open(dir);
        return app;
    }

    private static void aTaskThatDeletesItsRequest() throws Exception {
        Path dir = project("ui/pages/index.lynj", HOME, "app/AppSetup.java", String.join("\n",
            "package dev.lyn.compiled;",
            "import dev.lyn.schedule.LynSchedule; import java.io.File;",
            "public class AppSetup { public static void configure(dev.lyn.http.LynApp app) {",
            "  dev.lyn.cache.LynCache.use(new dev.lyn.cache.LynCache.FileStore(app.config().root.resolve(\"locks\")));",
            "  LynSchedule.everyMinute(\"clean-up\", () -> {",
            "    for (File d : new File(System.getProperty(\"java.io.tmpdir\")).listFiles()) if (d.getName().startsWith(\"lyn-run-now-\")) for (File f : d.listFiles()) f.delete();",
            "    if (app.config().root.resolve(\"die\").toFile().exists()) Runtime.getRuntime().halt(9);",
            "  }).withoutOverlapping();",
            "} }"));
        LynApp app = runner(dir);
        String id = String.valueOf(list(studioOk(app, "schedules", null), "tasks").get(0).get("id"));
        String removed = "The task removed the file Studio keeps for this run";
        for (int i = 0; i < 2; i++) {
            if (i == 1) write(dir, "die", "");
            Map<String, Object> res = studioOk(app, "schedules/run", map("id", id));
            eq("false failed " + removed, res.get("ok") + " " + res.get("status") + " " + res.get("error"), "it says what happened");
            Map<String, Object> last = in(list(studioOk(app, "schedules", null), "tasks").get(0), "lastRun");
            eq("failed " + removed, last.get("status") + " " + last.get("error"), "also as the last run");
            eq(null, LynCache.store().get("lyn:schedule:running:clean-up"), "its lock is free, also when it died");
        }
        LynSchedule.reset();
        LynCache.reset();
    }

    /** A server that was killed left its request and its demo's files: who starts next deletes them. */
    private static void folderOfADeadServer() throws Exception {
        Path tmp = folder();
        long old = System.currentTimeMillis() - 120_000;
        for (String name : new String[] { "lyn-run-now-1", "lyn-studio-demo-1", "lynj-build-1-1", "lyn-run-now-new", "lyn-other-1" }) {
            write(tmp, name + "/" + BuildDirs.LOCK_FILE, "");
            write(tmp, name + "/run.json", "{}");
            if (!name.endsWith("new")) Files.setLastModifiedTime(tmp.resolve(name), java.nio.file.attribute.FileTime.fromMillis(old));
        }
        eq(3, BuildDirs.sweepAbandoned(tmp), "the three kinds of folders");
        ok(Files.exists(tmp.resolve("lyn-run-now-new")) && Files.exists(tmp.resolve("lyn-other-1")), "not one that was made just now, nor another program's");
        Path mine = BuildDirs.temp(BuildDirs.RUN_NOW), demo = BuildDirs.temp(BuildDirs.DEMO);
        ok(Files.isRegularFile(mine.resolve(BuildDirs.LOCK_FILE)), "a folder says that it is in use");
        BuildDirs.releaseAll();
        ok(Files.exists(mine) && !Files.exists(demo), "when the server stops, the task's process may still have to read its request");
        BuildDirs.release(mine);
        ok(!Files.exists(mine), "it goes when it has ended");
    }

    /** The next run is the first minute that is due, on the nights the clocks change too (Lord Howe's move by 30 minutes). */
    private static void nextRunIsTheFirstDueMinute() {
        String[] nights = { "2026-03-07T23:00 America/New_York", "2026-10-31T23:00 America/New_York", "2026-04-04T23:00 Australia/Lord_Howe", "2026-10-03T23:00 Australia/Lord_Howe",
            "2026-09-05T22:00 America/Santiago", "2026-05-01T23:00 +05:45" };
        for (String night : nights) {
            java.time.ZoneId zone = java.time.ZoneId.of(night.split(" ")[1]);
            java.time.ZonedDateTime start = java.time.LocalDateTime.parse(night.split(" ")[0]).atZone(zone).plusSeconds(17);
            for (String line : new String[] { "0 0 * * *", "45 1 * * *", "30 2 * * *", "*/7 * * * *", "15 */2 * * *", "10-20 1,2 * * 0", "0 1-4 */2 * 1" }) {
                for (int after = 0; after < 5 * 60; after += 41) {
                    java.time.ZonedDateTime now = start.plusMinutes(after), want = now.plusSeconds(43);
                    while (!LynSchedule.matches(line, want)) want = want.plusMinutes(1);
                    eq(want, LynSchedule.nextRun(line, now), line + " after " + now);
                }
            }
        }
        java.time.ZonedDateTime late = java.time.ZonedDateTime.parse("2096-03-01T00:00Z");
        eq(java.time.ZonedDateTime.parse("2104-02-29T00:00Z"), LynSchedule.nextRun("0 0 29 2 *", late), "2100 is no leap year");
        eq(null, LynSchedule.nextRun("0 0 31 2 *", late), "a day that never comes");
    }
}
