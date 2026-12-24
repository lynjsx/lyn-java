package dev.lyn;

import dev.lyn.json.LynJson;
import dev.lyn.queue.LynQueue;
import dev.lyn.runtime.LiveHub;
import dev.lyn.util.Java8;

import java.nio.file.*;
import java.util.*;

import static dev.lyn.TestKit.*;

/** A job that another worker has taken over isn't changed by the first one, and a job that can't be written is an error. */
public final class QueueTest {
    private QueueTest() {}

    public static int runAll() throws Exception {
        return run(QueueTest::aLateWorkerChangesNothing, QueueTest::aLateFailure, QueueTest::notWritten, QueueTest::changesThatCantBeWritten, QueueTest::endsWrittenLater, QueueTest::claimsThatCantBeWritten, QueueTest::againFromTheStart,
            QueueTest::progressByHand);
    }

    private static final String WAITS = "running, attempt 2";

    private static String onDisk(Path dir, String id) throws Exception {
        Map<String, Object> rec = LynJson.parseObject(Java8.readString(dir.resolve(id + ".json")));
        return rec.get("status") + ", attempt " + rec.get("attempts") + (rec.get("percent").equals(0L) || rec.get("percent").equals(0) ? "" : ", " + rec.get("percent") + " %");
    }

    /** Runs {@code meanwhile} in the handler of worker A after worker B has taken its job, whose lease ran out. */
    private static String late(Path dir, java.util.function.Consumer<LynQueue.JobContext> meanwhile) throws Exception {
        LynQueue.Manager a = new LynQueue.Manager(dir), b = new LynQueue.Manager(dir);
        String[] seen = { null, null, null };
        b.define("sync", 3, (payload, job) -> {
            seen[1] = read(dir, job.id);
            try { seen[2] = stderr(() -> meanwhile.accept(first[0])); } catch (Exception e) { throw new IllegalStateException(e); }
            seen[0] = read(dir, job.id);
            return "b";
        });
        a.define("sync", 3, (payload, job) -> {
            first[0] = job;
            b.workNext(System.currentTimeMillis() + 120_000); // two minutes later its lease has run out
            ok(!job.extendLease(), "it is told so");
            meanwhile.accept(job); // and B is done now
            return "a";
        });
        String id = a.dispatch("sync", map(), 0);
        String log = stderr(a::workNext);
        has(log, "after its lease ran out and another worker took it", "the end of A is dropped");
        eq(seen[1], seen[0], "B's record while A reports");
        eq("completed, attempt 2, 100 %", onDisk(dir, id), "B's end stays");
        eq("b", LynJson.parseObject(Java8.readString(dir.resolve(id + ".json"))).get("result"), "and its result");
        eq("b", a.progress(id).get("result"), "A knows it too");
        return seen[0];
    }

    private static final LynQueue.JobContext[] first = { null };

    private static String read(Path dir, String id) {
        try { return onDisk(dir, id); } catch (Exception e) { throw new IllegalStateException(e); }
    }

    private static void aLateWorkerChangesNothing() throws Exception {
        LiveHub hub = LiveHub.global();
        long before = hub.cursor();
        eq(WAITS, late(folder(), job -> job.progress(40, "A is at 40")), "A's progress isn't written");
        eq(WAITS, late(folder(), job -> job.progress(100, "A is done")), "nor that it is done");
        has(LynJson.stringify(LynQueue.manager().stats()), "\"queued\":0", "(another queue)");
        ok(hub.cursor() >= before, "events went out");
    }

    private static void aLateFailure() throws Exception {
        Path dir = folder();
        LynQueue.Manager a = new LynQueue.Manager(dir), b = new LynQueue.Manager(dir);
        b.define("sync", 3, (payload, job) -> "b");
        a.define("sync", 3, (payload, job) -> {
            b.workNext(System.currentTimeMillis() + 120_000);
            throw new IllegalStateException("too late");
        });
        String id = a.dispatch("sync", map(), 0);
        String log = stderr(a::workNext);
        has(log, "too late", "the terminal has the error");
        eq("completed, attempt 2, 100 %", onDisk(dir, id), "the job of B stays done");
    }

    /** dispatch() used to return an id of a job that no other process, and no restart, would ever know. */
    private static void notWritten() throws Exception {
        Path dir = folder();
        LynQueue.Manager q = new LynQueue.Manager(dir);
        BuildDirs.deleteTree(dir);
        Files.write(dir, new byte[0]); // a file where the folder was
        Throwable e = thrown(() -> q.dispatch("mail", map("to", "ann@x.example"), 0));
        has(e.getMessage(), "The job mail can't be written to " + dir, "it says so");
        has(thrown(() -> q.dispatch("mail", map(), 0, "daily")).getMessage(), "can't be written", "one with a key too");
        eq(0, q.stats().get("queued"), "it isn't in memory either");
        Files.delete(dir);
        Files.createDirectories(dir);
        String id = q.dispatch("mail", map(), 0);
        eq("queued, attempt 0", onDisk(dir, id), "and works again");
        LynQueue.Manager memory = new LynQueue.Manager(null);
        ok(memory.dispatch("mail", map(), 0) != null, "without a folder there is nothing to write");
    }

    private static void changesThatCantBeWritten() throws Exception {
        Path dir = folder();
        LynQueue.Manager q = new LynQueue.Manager(dir);
        q.define("long", 1, (payload, job) -> {
            for (int i = 1; i < 4; i++) job.progress(i * 10, "at " + i);
            return "done";
        });
        String id = q.dispatch("long", map(), 0);
        String log = stderr(() -> {
            BuildDirs.deleteTree(dir);
            Files.write(dir, new byte[0]);
            q.workNext();
        });
        int at = log.indexOf("job " + id + " can't be written to " + dir);
        ok(at >= 0 && log.indexOf("can't be written", at + 60 + dir.toString().length()) < 0, "said once, with the job: " + log);
        eq("completed", q.progress(id).get("status"), "memory goes on");
        Files.delete(dir);
        Files.createDirectories(dir);
        String next = q.dispatch("long", map(), 0);
        eq("", stderr(q::workNext), "nothing to say when it works again");
        eq("completed, attempt 1, 100 %", onDisk(dir, next), "written");
    }

    /** The folder is away while a job runs: its end is written when the folder is back, and it doesn't run again. */
    private static void endsWrittenLater() throws Exception {
        Path dir = folder(), away = dir.resolveSibling(dir.getFileName() + "-away");
        int[] ran = { 0 };
        LynQueue.Manager[] q = { new LynQueue.Manager(dir), new LynQueue.Manager(dir) };
        q[0].define("once", 1, (payload, job) -> {
            ran[0]++;
            try {
                Files.move(dir, away);
                Files.write(dir, new byte[0]);
            } catch (java.io.IOException e) { throw new IllegalStateException(e); }
            return "done";
        });
        q[1].define("once", 2, (payload, job) -> { ran[0]++; return "again"; });
        for (boolean taken : new boolean[] { false, true }) {
            String id = q[0].dispatch("once", map(), 0);
            stderr(q[0]::workNext);
            eq("completed", q[0].progress(id).get("status"), "memory has it");
            Files.delete(dir);
            Files.move(away, dir);
            eq("running, attempt 1", onDisk(dir, id), "the file doesn't");
            if (taken) { // another worker was faster: its news stay
                Map<String, Object> theirs = LynJson.parseObject(Java8.readString(dir.resolve(id + ".json")));
                theirs.putAll(map("status", "completed", "reservation", "theirs", "result", "again"));
                Java8.writePrivate(dir.resolve(id + ".json"), LynJson.stringify(theirs));
            }
            eq(null, q[0].workNext(System.currentTimeMillis() + 3_600_000), "nothing left to do");
            has(onDisk(dir, id), "completed", "written when the folder is there again");
            eq(taken ? "again" : "done", LynJson.parseObject(Java8.readString(dir.resolve(id + ".json"))).get("result"), "whose result");
            eq(null, q[1].workNext(System.currentTimeMillis() + 3_600_000), "nor for another worker");
        }
        eq(2, ran[0], "each job once");
    }

    /** A folder that can be read but not written: a job that can't be claimed doesn't run, or it would run for ever. */
    private static void claimsThatCantBeWritten() throws Exception {
        Path dir = folder();
        int[] ran = { 0 };
        LynQueue.Manager q = new LynQueue.Manager(dir);
        q.define("mail", 3, (payload, job) -> ++ran[0]);
        String id = q.dispatch("mail", map(), 0);
        if (!dir.toFile().setWritable(false) || Files.isWritable(dir)) return; // root, or Windows
        try {
            has(stderr(q::workAll), "can't be written", "it says so");
            eq(0, ran[0], "not run");
            eq("queued 0", q.progress(id).get("status") + " " + q.progress(id).get("attempts"), "it waits, with all its attempts");
        } finally {
            dir.toFile().setWritable(true);
        }
        q.workAll();
        eq("completed, attempt 1, 100 % 1", onDisk(dir, id) + " " + ran[0], "run when it can be written again");
    }

    private static void againFromTheStart() throws Exception {
        for (Path dir : new Path[] { null, folder() }) {
            LynQueue.Manager q = new LynQueue.Manager(dir);
            boolean[] works = { false };
            q.define("import", 1, (payload, job) -> { if (!works[0]) throw new IllegalStateException("no"); return job.attempts; });
            String id = q.dispatch("import", map(), 0);
            stderr(q::workNext);
            eq("failed 1", q.progress(id).get("status") + " " + q.progress(id).get("attempts"), "its only attempt");
            eq(id, q.retry(id), "the same job again, under its id");
            eq("queued 0 0", q.progress(id).get("status") + " " + q.progress(id).get("attempts") + " " + q.progress(id).get("percent"), "with all its attempts");
            works[0] = true;
            eq(1, q.workNext().get("result"), "and it runs");
            eq(null, q.retry(id), "one that didn't fail has nothing to retry");
        }
    }

    /** updateProgress by an app's own code, which holds no reservation: the newest record gets it. */
    private static void progressByHand() throws Exception {
        Path dir = folder();
        LynQueue.Manager a = new LynQueue.Manager(dir), b = new LynQueue.Manager(dir);
        String id = a.dispatch("sync", map(), 0);
        String[] seen = { null };
        b.define("sync", 3, (payload, job) -> { a.updateProgress(id, 30, null, null); seen[0] = read(dir, id); return "b"; });
        b.workNext();
        eq("running, attempt 1, 30 %", seen[0], "with B's reservation in it");
        eq("completed, attempt 1, 100 %", onDisk(dir, id), "so B can end it");
        a.updateProgress("job_none", 30, null, null); // a job nobody knows
    }
}
