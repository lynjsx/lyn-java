package dev.lyn;

import dev.lyn.auth.LynAuth;
import dev.lyn.cache.LynCache;
import dev.lyn.db.LynDb;
import dev.lyn.env.LynEnv;
import dev.lyn.http.LynApp;
import dev.lyn.http.LynRequest;
import dev.lyn.http.LynResponse;
import dev.lyn.json.LynJson;
import dev.lyn.mail.LynMail;
import dev.lyn.queue.LynQueue;
import dev.lyn.runtime.LiveHub;
import dev.lyn.schedule.LynSchedule;
import dev.lyn.studio.Activity;
import dev.lyn.util.Java8;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** What the test classes share: checks that count, projects in folders that are deleted again, and requests to an app. */
public final class TestKit {
    private static int assertions = 0;
    private static final List<Path> MADE = new ArrayList<>();
    private static final List<LynApp> APPS = new ArrayList<>();

    private TestKit() {}

    public interface Work { void run() throws Exception; }

    /** Runs the parts, each with the settings of a program that just started, and leaves nothing: no folder, no app, no setting. Returns how much was checked. */
    public static int run(Work... parts) throws Exception {
        assertions = 0;
        try {
            for (Work w : parts) { reset(); w.run(); }
        } finally {
            for (LynApp app : APPS) app.project().close();
            APPS.clear();
            reset();
            for (Path p : MADE) BuildDirs.deleteTree(p);
            MADE.clear();
        }
        return assertions;
    }

    public static void reset() {
        Activity.keepIn(null);
        LiveHub.resetGlobal();
        LynSchedule.reset();
        LynMail.reset();
        LynAuth.reset();
        LynDb.reset();
        LynCache.reset();
        LynQueue.reset();
        LynEnv.clear();
        Permissions.reset();
        dev.lyn.admin.AdminPanel.clearRateLimits();
    }

    public static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError("Assertion failed: " + msg);
    }

    public static void eq(Object expected, Object actual, String msg) {
        assertions++;
        if (expected instanceof Integer && actual instanceof Long) expected = ((Integer) expected).longValue();
        if (!Objects.equals(expected, actual)) throw new AssertionError(msg + " — expected <" + expected + "> but got <" + actual + ">");
    }

    public static void has(String text, String part, String msg) { ok(text != null && text.contains(part), msg + ": no <" + part + "> in <" + text + ">"); }

    public static void hasNot(String text, String part, String msg) { ok(text == null || !text.contains(part), msg + ": <" + part + "> is in <" + text + ">"); }

    /** What the work throws. */
    public static Throwable thrown(Work w) {
        try { w.run(); } catch (Throwable e) { assertions++; return e; }
        throw new AssertionError("nothing was thrown");
    }

    /** What the work writes to stderr. */
    public static String stderr(Work w) throws Exception {
        PrintStream err = System.err;
        ByteArrayOutputStream said = new ByteArrayOutputStream();
        System.setErr(new PrintStream(said, true, "UTF-8"));
        try { w.run(); } finally { System.setErr(err); }
        return said.toString("UTF-8");
    }

    public static Path folder() throws Exception {
        Path dir = Files.createTempDirectory("lynj-kit-").toRealPath();
        MADE.add(dir);
        return dir;
    }

    /** A project of these files: name, text, name, text … */
    public static Path project(String... files) throws Exception {
        Path dir = folder();
        for (int i = 0; i < files.length; i += 2) write(dir, files[i], files[i + 1]);
        return dir;
    }

    public static void write(Path dir, String name, String text) throws Exception {
        Path p = dir.resolve(name);
        Files.createDirectories(p.getParent());
        Java8.writeString(p, text);
    }

    public static LynApp app(String... files) throws Exception { return open(project(files)); }

    public static LynApp open(Path dir) throws Exception {
        LynApp app = LynApp.fromDir(dir);
        APPS.add(app);
        return app;
    }

    /** A request of somebody who connects from {@code peer}; {@code body} null is a GET. */
    public static LynResponse send(LynApp app, String peer, String url, Object body, String... headers) {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Host", "localhost:8080");
        if (body != null) h.put("Content-Type", "application/json");
        for (int i = 0; i < headers.length; i += 2) h.put(headers[i], headers[i + 1]);
        int q = url.indexOf('?');
        return app.handle(new LynRequest(body == null ? "GET" : "POST", q < 0 ? url : url.substring(0, q), q < 0 ? "" : url.substring(q + 1), h,
            body == null ? null : (body instanceof String ? (String) body : LynJson.stringify(body)).getBytes(StandardCharsets.UTF_8), peer));
    }

    public static LynResponse get(LynApp app, String url, String... headers) { return send(app, "127.0.0.1", url, null, headers); }

    /** Calls an action of Studio. */
    public static LynResponse studio(LynApp app, String action, Object body) {
        return send(app, "127.0.0.1", "/_lyn/studio/api/" + action, body, "X-Lyn-Studio", "1");
    }

    public static Map<String, Object> studioOk(LynApp app, String action, Object body) {
        LynResponse res = studio(app, action, body);
        eq(200, res.status, action + " " + body + ": " + res.body());
        return LynJson.parseObject(res.body());
    }

    public static void refused(LynApp app, String action, Object body, int status, String error) {
        LynResponse res = studio(app, action, body);
        eq(status + " " + error, res.status + " " + LynJson.parseObject(res.body()).get("error"), action + " with " + body);
    }

    public static Map<String, Object> map(Object... kv) { return Java8.linkedMap(kv); }

    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> list(Object of, String name) { return (List<Map<String, Object>>) ((Map<String, Object>) of).get(name); }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> in(Object of, String name) { return (Map<String, Object>) ((Map<String, Object>) of).get(name); }

    private static final Set<Integer> GIVEN = new HashSet<>();

    /** A port nothing listens on, and that this wasn't asked for before. */
    public static int freePort() throws Exception {
        while (true) {
            try (java.net.ServerSocket ss = new java.net.ServerSocket(0)) { if (GIVEN.add(ss.getLocalPort())) return ss.getLocalPort(); }
        }
    }

    /** {@code lynj} with these arguments until it says {@code ready}; then what it said, and it is stopped. */
    public static String served(String ready, Work while_, String... args) throws Exception {
        ByteArrayOutputStream said = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(said, true, "UTF-8");
        Thread t = new Thread(() -> dev.lyn.cli.LynCli.run(args, out, out));
        t.setDaemon(true);
        t.start();
        try {
            for (long end = System.nanoTime() + 60_000_000_000L; t.isAlive() && !said.toString("UTF-8").contains(ready) && System.nanoTime() < end; ) Thread.sleep(20);
            has(said.toString("UTF-8"), ready, "lynj " + String.join(" ", args));
            while_.run();
        } finally {
            t.interrupt();
            t.join(20_000);
        }
        return said.toString("UTF-8");
    }

    /** Runs {@code lynj} with these arguments: its exit code, a colon and what it printed. */
    public static String lynj(String... args) throws Exception {
        ByteArrayOutputStream said = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(said, true, "UTF-8");
        return dev.lyn.cli.LynCli.run(args, out, out) + ":" + said.toString("UTF-8");
    }

    /** Waits up to twenty seconds: a computer that is busy may take some. */
    public static void until(java.util.function.BooleanSupplier done, String msg) throws Exception {
        for (long end = System.nanoTime() + 20_000_000_000L; !done.getAsBoolean() && System.nanoTime() < end; ) Thread.sleep(10);
        ok(done.getAsBoolean(), msg);
    }
}
