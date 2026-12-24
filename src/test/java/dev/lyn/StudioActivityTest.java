package dev.lyn;

import dev.lyn.auth.LynAuth;
import dev.lyn.cache.LynCache;
import dev.lyn.db.LynDb;
import dev.lyn.env.LynEnv;
import dev.lyn.http.DevServer;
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

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

/** Studio's Activity tab and named connections: the live channels, scheduled tasks with Run now, sent mail (docs/studio-api.md, checklist 8). */
@SuppressWarnings("unchecked")
public final class StudioActivityTest {
    private static int assertions = 0;

    public static void main(String[] args) throws Exception { System.out.println("StudioActivityTest PASSED (" + runAll() + " assertions)!"); }

    public static int runAll() throws Exception {
        assertions = 0;
        reset();
        try {
            cron();
            nextRuns();
            dueTasks();
            live();
            liveThroughAStore();
            schedules();
            runNow();
            mail();
            aServerRestarts();
            connections();
            masked();
            bindings();
            accountsHaveAnId();
            checked();
        } finally {
            reset();
        }
        return assertions;
    }

    private static void reset() {
        Activity.keepIn(null);
        LiveHub.resetGlobal();
        LynSchedule.reset();
        LynMail.reset();
        LynAuth.reset();
        LynDb.reset();
        LynCache.reset();
        LynQueue.reset();
        LynEnv.clear();
    }

    private static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError("Assertion failed: " + msg);
    }

    private static void eq(Object expected, Object actual, String msg) {
        assertions++;
        if (expected instanceof Integer && actual instanceof Long) expected = ((Integer) expected).longValue();
        if (!Objects.equals(expected, actual)) throw new AssertionError(msg + " — expected <" + expected + "> but got <" + actual + ">");
    }

    private static final String DOTS = "••••••••";

    private static Path project(String... files) throws Exception {
        Path dir = Files.createTempDirectory("lynj-activity-").toRealPath();
        for (int i = 0; i < files.length; i += 2) {
            Path p = dir.resolve(files[i]);
            Files.createDirectories(p.getParent());
            Java8.writeString(p, files[i + 1]);
        }
        return dir;
    }

    private static final String HOME = "public LynNode Home() { return (<h1>Home</h1>); }";

    private static LynResponse send(LynApp app, String action, Object body) {
        Map<String, String> headers = Java8.stringMap("Host", "localhost:8080", "X-Lyn-Studio", "1", "Content-Type", "application/json");
        int q = action.indexOf('?');
        String path = "/_lyn/studio/api/" + (q < 0 ? action : action.substring(0, q)), query = q < 0 ? "" : action.substring(q + 1);
        LynResponse res = app.handle(new LynRequest(body == null ? "GET" : "POST", path, query, headers, body == null ? null
            : (body instanceof String ? (String) body : LynJson.stringify(body)).getBytes(StandardCharsets.UTF_8), "127.0.0.1"));
        eq("no-store", res.header("Cache-Control"), action + " isn't stored");
        return res;
    }

    /** The answer of an action, as the contract says it is. */
    private static Map<String, Object> answer(LynApp app, String action, Object body) {
        LynResponse res = send(app, action, body);
        eq(200, res.status, action + ": " + res.body());
        Map<String, Object> out = LynJson.parseObject(res.body());
        eq(Collections.emptyList(), ContractShapes.problems(action, out), action + " answers as the contract says");
        return out;
    }

    private static Map<String, Object> get(LynApp app, String action) { return answer(app, action, null); }

    private static void refused(LynApp app, String action, Object body, int status, String error) {
        LynResponse res = send(app, action, body);
        eq(status + " " + error, res.status + " " + LynJson.parseObject(res.body()).get("error"), action + " with " + body);
    }

    private static List<Map<String, Object>> list(Map<String, Object> of, String name) { return (List<Map<String, Object>>) (List<?>) of.get(name); }

    private static Map<String, Object> body(Object... kv) { return Java8.linkedMap(kv); }

    /** The page finds an account by "id", also when the app's column has another name. */
    private static void accountsHaveAnId() throws Exception {
        LynApp app = LynApp.fromDir(project("ui/pages/index.lynj", HOME));
        String[][] cases = { { "uid", "{\"uid\":\"u-7\",\"name\":\"Ann\"}", "u-7" }, { "uid", "{\"id\":3,\"uid\":\"u-7\"}", "u-7" }, { "uid", "{\"id\":3,\"uid\":null}", "null" }, { "id", "{\"id\":7}", "7" }, { "uid", "{\"name\":\"Ann\"}", "null" } };
        for (String[] c : cases) {
            Map<String, Object> ann = LynJson.parseObject(c[1]);
            LynAuth.setTableConfig("users", c[0], "password");
            LynAuth.setCurrentUserResolver(() -> ann);
            LynAuth.setAccountsResolver(() -> Java8.listOf(ann, body(c[0], "u-8", "password", "x")));
            Map<String, Object> who = get(app, "impersonation");
            eq(c[2], String.valueOf(((Map<String, Object>) who.get("currentUser")).get("id")), "signed in as " + c[1]);
            List<Object> ids = new ArrayList<>();
            for (Map<String, Object> a : list(who, "accounts")) ids.add(String.valueOf(a.get("id")));
            eq(c[2].equals("null") ? Java8.listOf("u-8") : Java8.listOf(c[2], "u-8"), ids, "the accounts that can be picked, " + c[1]);
            ok(!LynJson.stringify(who).contains("password"), "without a password");
            app.handle(new LynRequest("GET", "/", "", Java8.stringMap("Host", "localhost:8080"), null, "127.0.0.1"));
            Map<String, Object> seen = (Map<String, Object>) ((Map<String, Object>) list(get(app, "profiler"), "entries").get(0).get("context")).get("user");
            eq(c[2], String.valueOf(seen == null ? null : seen.get("id")), "and in the profiler, " + c[1]);
            eq("u-8", String.valueOf(((Map<String, Object>) LynJson.parseObject(send(app, "impersonation/start", body("id", "u-8")).body()).get("currentUser")).get("id")), "it is the id that signs in");
        }
        LynAuth.reset();
        app.project().close();
    }

    // ------------------------------------------------------------------------------------------------ Schedules

    private static ZonedDateTime at(String text) { return ZonedDateTime.parse(text); }

    private static void cron() {
        String[][] bad = {
            { "not a cron", "\"not a cron\" isn't five fields (minute, hour, day of the month, month, day of the week)" },
            { "", "\"\" isn't five fields (minute, hour, day of the month, month, day of the week)" },
            { "@daily", "\"@daily\" isn't five fields (minute, hour, day of the month, month, day of the week)" },
            { "* * * * MON", "the day of the week \"MON\" can't be read" },
            { "* * * * 1,", "the day of the week \"\" can't be read" },
            { "x * * * *", "the minute \"x\" can't be read" },
            { "1/5 * * * *", "the minute \"1/5\" can't be read" },
            { "-1 * * * *", "the minute \"-1\" can't be read" },
            { "60 * * * *", "the minute 60 isn't between 0 and 59" },
            { "0 24 * * *", "the hour 24 isn't between 0 and 23" },
            { "0 0 0 * *", "the day of the month 0 isn't between 1 and 31" },
            { "0 0 1-32 * *", "the day of the month 32 isn't between 1 and 31" },
            { "0 0 * 13 *", "the month 13 isn't between 1 and 12" },
            { "0 0 * * 8", "the day of the week 8 isn't between 0 and 7" },
            { "0 0 * * 5-1", "the day of the week 5-1 ends before it starts" },
            { "*/0 * * * *", "the minute */0 has the step 0" },
            { "99999999999 * * * *", "the minute \"99999999999\" can't be read" },
        };
        for (String[] b : bad) {
            eq(b[1], LynSchedule.problem(b[0]), "what is wrong with " + b[0]);
            eq(false, LynSchedule.matches(b[0], at("2026-01-05T00:00Z")), "and it never matches: " + b[0]);
            eq(null, LynSchedule.nextRun(b[0], at("2026-01-05T00:00Z")), "nor runs next: " + b[0]);
        }
        eq("\"null\" isn't five fields (minute, hour, day of the month, month, day of the week)", LynSchedule.problem(null), "no expression");
        for (String good : new String[] { "* * * * *", " 0  3 * * * ", "*/10 8-18/2 1,15 1-6 0,7", "0 0 31 2 *", "59 23 31 12 7" }) eq(null, LynSchedule.problem(good), "nothing is wrong with " + good);

        String sunday = "2026-01-04T10:00Z", monday = "2026-01-05T10:00Z", saturday = "2026-01-03T10:00Z", friday = "2026-01-02T10:00Z";
        String[][] days = { { "7", sunday }, { "0", sunday }, { "5-7", friday }, { "5-7", saturday }, { "5-7", sunday }, { "0-1", sunday }, { "0-1", monday }, { "*/2", sunday }, { "*/7", sunday } };
        for (String[] d : days) ok(LynSchedule.matches("* * * * " + d[0], at(d[1])), d[0] + " is on " + at(d[1]).getDayOfWeek());
        String[][] others = { { "7", monday }, { "7", saturday }, { "5-7", monday }, { "1-6", sunday }, { "*/2", monday } };
        for (String[] d : others) ok(!LynSchedule.matches("* * * * " + d[0], at(d[1])), d[0] + " isn't on " + at(d[1]).getDayOfWeek());
        ok(LynSchedule.matches("5-20/5 * * * *", at("2026-01-05T10:15Z")) && !LynSchedule.matches("5-20/5 * * * *", at("2026-01-05T10:16Z")) && !LynSchedule.matches("5-20/5 * * * *", at("2026-01-05T10:25Z")), "steps in a range");
        ok(LynSchedule.matches("3-20/5 * * * *", at("2026-01-05T10:08Z")), "counted from its start");
    }

    private static void nextRuns() {
        String[][] cases = {
            { "* * * * *", "2026-01-05T10:00:30Z", "2026-01-05T10:01Z" },
            { "* * * * *", "2026-01-05T10:00:00Z", "2026-01-05T10:01Z" },
            { "0 3 * * *", "2026-01-05T03:00Z", "2026-01-06T03:00Z" },
            { "0 3 * * 7", "2026-01-05T03:00Z", "2026-01-11T03:00Z" },
            { "30 9 1 1 *", "2026-01-05T03:00Z", "2027-01-01T09:30Z" },
            { "0 0 29 2 *", "2028-02-29T00:00Z", "2032-02-29T00:00Z" },
            { "0 0 29 2 *", "2026-01-05T03:00Z", "2028-02-29T00:00Z" },
            { "59 23 31 12 *", "2026-12-31T23:59Z", "2027-12-31T23:59Z" },
            // New York: 02:00 to 03:00 is skipped on 8 March 2026, 01:00 to 02:00 comes twice on 1 November
            { "30 2 * * *", "2026-03-08T00:00-05:00[America/New_York]", "2026-03-08T03:00-04:00[America/New_York]" },
            { "30 2 8 3 *", "2026-03-08T00:00-05:00[America/New_York]", "2026-03-08T03:00-04:00[America/New_York]" },
            { "30 1 * * *", "2026-11-01T01:30-04:00[America/New_York]", "2026-11-02T01:30-05:00[America/New_York]" },
            // Santiago de Cuba (Havana): the clocks go forward at midnight, so the first minute of the day is 01:00
            { "15 0 * * *", "2026-03-07T12:00-05:00[America/Havana]", "2026-03-08T01:00-04:00[America/Havana]" },
            // Samoa had no 30 December 2011: the first minute after it
            { "0 12 30 12 *", "2011-12-29T12:00-10:00[Pacific/Apia]", "2011-12-31T00:00+14:00[Pacific/Apia]" },
        };
        for (String[] c : cases) {
            ZonedDateTime next = LynSchedule.nextRun(c[0], at(c[1]));
            eq(at(c[2]).toInstant(), next == null ? null : next.toInstant(), c[0] + " after " + c[1]);
            ok(LynSchedule.matches(c[0], next), "the scheduler's own rule agrees");
        }
        long t0 = System.nanoTime();
        eq(null, LynSchedule.nextRun("0 0 31 2 *", at("2026-01-05T03:00Z")), "31 February never comes");
        eq(at("2104-02-29T00:00Z").toInstant(), LynSchedule.nextRun("0 0 29 2 *", at("2096-03-01T00:00Z")).toInstant(), "2100 has no 29 February: the next one is eight years away");
        ok((System.nanoTime() - t0) / 1e6 < 2000, "and finding that out takes no time");
    }

    private static void dueTasks() {
        LynCache.reset();
        List<String> ran = Collections.synchronizedList(new ArrayList<>());
        java.io.PrintStream err = System.err;
        java.io.ByteArrayOutputStream said = new java.io.ByteArrayOutputStream();
        System.setErr(new java.io.PrintStream(said));
        try { LynSchedule.cron("typo\nx", "* * * * MON", () -> ran.add("typo")); } finally { System.setErr(err); }
        ok(said.toString().startsWith("[lyn] the scheduled task typo\\u000ax never runs: the day of the week \"MON\" can't be read"), "a typo is said when the task is registered: " + said);
        LynSchedule.everyMinute("fails", () -> { throw new IllegalStateException("first"); });
        LynSchedule.everyMinute("fails badly", () -> { throw new StackOverflowError("second"); });
        LynSchedule.everyMinute("same", () -> ran.add("a")).onOneServer().withoutOverlapping();
        LynSchedule.everyMinute("same", () -> ran.add("b")).onOneServer().withoutOverlapping();
        LynCache.use(shared(new HashMap<>()));
        Throwable thrown = null;
        try { LynSchedule.runDue(at("2026-01-05T10:00Z")); } catch (Throwable e) { thrown = e; }
        eq(Java8.listOf("a", "b"), ran, "a task that can't be read, one that fails and one of the same name stop no other");
        ok(thrown instanceof IllegalStateException && thrown.getMessage().equals("first") && thrown.getSuppressed()[0] instanceof StackOverflowError, "what they threw comes out at the end: " + thrown);
        ran.clear();
        try { LynSchedule.runDue(at("2026-01-05T10:00:59Z")); } catch (IllegalStateException again) { /* fails */ }
        eq(Collections.emptyList(), ran, "onOneServer: once a minute each");
        ok(LynSchedule.runNow(LynSchedule.tasks().get(3)), "Run now doesn't ask for that");
        try { LynSchedule.runDue(at("2026-01-05T10:01Z")); } catch (IllegalStateException again) { /* fails */ }
        eq(Java8.listOf("a", "a", "b"), ran, "nor does it count as the next minute's run");
        LynSchedule.Task busy = LynSchedule.tasks().get(4);
        LynCache.store().add("lyn:schedule:running:same#2", 1, 60);
        ok(!LynSchedule.runNow(busy), "but it takes the lock against overlapping");
        ok(LynSchedule.runNow(LynSchedule.tasks().get(3)), "which is the task's own, though another has its name");
        LynSchedule.reset();
        LynCache.reset();
    }

    /** A store several processes could share. */
    private static LynCache.Store shared(Map<String, Object> in) {
        return new LynCache.Store() {
            private final LynCache.MemoryStore of = new LynCache.MemoryStore();
            @Override public Object get(String key) { return of.get(key); }
            @Override public Object put(String key, Object val, Integer ttl) { return of.put(key, val, ttl); }
            @Override public long increment(String key, long by, Integer ttl) { return of.increment(key, by, ttl); }
            @Override public boolean add(String key, Object val, Integer ttl) { return of.add(key, val, ttl); }
            @Override public void forget(String key) { of.forget(key); }
            @Override public void flush() { of.flush(); }
            @Override public boolean shared() { return true; }
        };
    }

    // ------------------------------------------------------------------------------------------------- Live Hub

    private static void live() throws Exception {
        LiveHub.resetGlobal();
        LynApp app = LynApp.fromDir(project("ui/pages/index.lynj", HOME));
        LiveHub hub = app.project().liveHub();
        eq(LynJson.stringify(body("transport", "memory", "scope", "process", "history", "all", "payloads", true, "error", null, "channels", Java8.listOf(), "events", Java8.listOf())),
            LynJson.stringify(get(app, "live")), "nothing yet");
        eq(body("ok", true, "registered", true), answer(app, "live/send", body("channel", " orders ", "payload", "{\"b\": 9007199254740993, \"a\": \"</script>\"}")), "sent; any channel can be followed");
        eq("{\"b\":9007199254740993,\"a\":\"</script>\"}", LynJson.stringify(hub.since(0, Java8.listOf("orders")).get(0).get("payload")), "an open page gets it, the number exact");
        hub.allow("orders", "orders:*", "a:b:*");
        hub.notify("job:17", null);
        hub.notify("orders:5", Java8.repeat("é", 5000));
        Map<String, Object> l = get(app, "live");
        eq("[{\"name\":\"orders\",\"pattern\":false,\"subscribers\":null},{\"name\":\"orders:*\",\"pattern\":true,\"subscribers\":null},{\"name\":\"a:b:*\",\"pattern\":false,\"subscribers\":null},"
            + "{\"name\":\"orders:5\",\"pattern\":false,\"subscribers\":null},{\"name\":\"job:17\",\"pattern\":false,\"subscribers\":null}]", LynJson.stringify(l.get("channels")),
            "the registered ones as registered, then those with an event, the latest first");
        List<Map<String, Object>> events = list(l, "events");
        eq("orders:5 job:17 orders", events.get(0).get("channel") + " " + events.get(1).get("channel") + " " + events.get(2).get("channel"), "newest first");
        String big = String.valueOf(events.get(0).get("payload"));
        ok(big.endsWith("é…") && big.getBytes(StandardCharsets.UTF_8).length == 8192 - 1 + 3, "9 KiB are cut at 8, between two characters: " + big.getBytes(StandardCharsets.UTF_8).length);
        eq("null", events.get(1).get("payload"), "no payload is JSON's null");
        eq("{\"b\":9007199254740993,\"a\":\"</script>\"}", events.get(2).get("payload"), "as it was sent");
        long now = System.currentTimeMillis() / 1000;
        ok(Math.abs(((Number) events.get(2).get("createdAt")).longValue() - now) < 30, "in seconds");

        for (String none : new String[] { "", " \n", "null" }) answer(app, "live/send", body("channel", "orders", "payload", none));
        answer(app, "live/send", body("channel", "orders", "payload", null));
        eq("null", list(get(app, "live"), "events").get(0).get("payload"), "nothing is null");
        answer(app, "live/send", body("channel", "orders", "payload", "\"tab \\u0000 " + Java8.repeat("\\\\", 3) + "\""));
        eq("\"tab \\u0000 \\\\\\\\\\\\\"", list(get(app, "live"), "events").get(0).get("payload"), "a NUL in a text");
        eq(false, answer(app, "live/send", body("channel", "other")).get("registered"), "a channel no page can follow");
        eq(true, answer(app, "live/send", body("channel", "orders:9")).get("registered"), "one of a pattern");
        eq(false, answer(app, "live/send", body("channel", "jobs")).get("registered"), "the framework's own");
        int before = list(get(app, "live"), "events").size();
        refused(app, "live/send", body(), 400, "A channel is required");
        refused(app, "live/send", body("channel", "  ", "payload", "{"), 400, "A channel is required");
        refused(app, "live/send", body("channel", Java8.listOf("x")), 422, "\"channel\" must be text");
        refused(app, "live/send", body("channel", "orders", "payload", body("a", 1)), 422, "\"payload\" must be text");
        refused(app, "live/send", body("channel", "orders:*"), 422, "\"orders:*\" stands for many channels: write the name of one");
        refused(app, "live/send", body("channel", Java8.repeat("x", 200) + ":*"), 422, "\"" + Java8.repeat("x", 100) + "…\" stands for many channels: write the name of one");
        for (String bad : new String[] { "{", "nope", "{'a':1}", "01", "1.", ".5", "+1", "1e400", "-1e400", "[1,]", "{\"a\":1,}", "\"\\x\"", "\"a\nb\"", "\"open", "\"\\", "[1] 2", "\u00a0", "\0", "tru", "[" + Java8.repeat("[", 300) + Java8.repeat("]", 301), "NaN", "// x" }) {
            refused(app, "live/send", body("channel", "orders", "payload", bad), 422, "\"payload\" isn't valid JSON");
        }
        refused(app, "live/send", body("channel", "orders", "payload", "\"" + Java8.repeat("x", 65535) + "\""), 422, "\"payload\" is longer than 64 KiB");
        refused(app, "live/send", body("channel", "orders", "payload", Java8.repeat("é", 32769)), 422, "\"payload\" is longer than 64 KiB");
        eq(before, list(get(app, "live"), "events").size(), "nothing of that was sent");
        answer(app, "live/send", body("channel", "orders", "payload", "\"" + Java8.repeat("x", 65534) + "\""));
        eq(65534, String.valueOf(hub.inMemory().get(0).payload()).length(), "64 KiB are, uncut");

        for (int i = 0; i < 300; i++) hub.notify("c" + i, i);
        l = get(app, "live");
        eq("50 299 250", list(l, "events").size() + " " + list(l, "events").get(0).get("payload") + " " + list(l, "events").get(49).get("payload"), "the newest 50 events");
        eq("200 orders c299", list(l, "channels").size() + " " + list(l, "channels").get(0).get("name") + " " + list(l, "channels").get(3).get("name"), "and 200 channels, the registered ones first");
        app.project().close();
        LiveHub.resetGlobal();
    }

    private static void liveThroughAStore() throws Exception {
        LiveHub.resetGlobal();
        Path files = Files.createTempDirectory("lynj-live-");
        LynCache.FileStore store = new LynCache.FileStore(files);
        LiveHub other = new LiveHub().shareThrough(store);
        other.notify("before", 1);
        LynApp app = LynApp.fromDir(project("ui/pages/index.lynj", HOME));
        LiveHub hub = app.project().liveHub();
        hub.shareThrough(store);
        other.notify("orders", 2);
        hub.publish("orders", 3);
        Map<String, Object> l = get(app, "live");
        eq("file shared null", l.get("transport") + " " + l.get("scope") + " " + l.get("error"), "of all processes");
        eq("orders 3, orders 2, before 1", described(l), "also those of before this process started");
        ok(l.get("channels").toString().contains("before"), "and their channels");
        other.shareThrough(null);

        // Its address and password are in no answer when it is down, and nothing pretends that the event went out
        List<LynCache.Store> down = Java8.listOf(new LynCache.RedisStore("127.0.0.1", 1, "S3cr/et@1", "x:"), broken("can't reach redis://app:S3cr/et@1@cache.internal:6379/0"));
        for (LynCache.Store s : down) {
            hub.shareThrough(null);
            java.lang.reflect.Field field = LiveHub.class.getDeclaredField("shared");
            field.setAccessible(true);
            field.set(hub, s);
            String shown = send(app, "live", null).body();
            l = LynJson.parseObject(shown);
            eq(null, l.get("events"), "no events to list");
            ok(l.get("error") instanceof String && !shown.contains("S3cr") && !shown.contains("et@1"), "the reason, without the password: " + l.get("error"));
            LynResponse res = send(app, "live/send", body("channel", "orders", "payload", "1"));
            ok(res.status == 500 && LynJson.parseObject(res.body()).get("error").toString().startsWith("The event wasn't published: ") && !res.body().contains("S3cr"), "sending says so: " + res.body());
            int had = hub.inMemory().size();
            eq(false, hub.inMemory().get(0).payload().equals(1L), "and nobody got it");
            hub.notify("orders", 7); // the app's own notify goes on in this process
            eq(had + 1, hub.inMemory().size(), "the app's own notify reaches this process's visitors");
            field.set(hub, null);
            hub.shareThrough(store);
        }
        eq("redis", transport(app, hub, new LynCache.RedisStore("127.0.0.1", 1, null, null)), "Redis");
        eq("custom", transport(app, hub, broken("x")), "an anonymous class has no name");
        hub.shareThrough(null);
        app.project().close();
        LiveHub.resetGlobal();
    }

    private static String transport(LynApp app, LiveHub hub, LynCache.Store s) throws Exception {
        java.lang.reflect.Field field = LiveHub.class.getDeclaredField("shared");
        field.setAccessible(true);
        field.set(hub, s);
        try { return String.valueOf(get(app, "live").get("transport")); } finally { field.set(hub, null); }
    }

    private static String described(Map<String, Object> live) {
        List<String> out = new ArrayList<>();
        for (Map<String, Object> e : list(live, "events")) out.add(e.get("channel") + " " + e.get("payload"));
        return String.join(", ", out);
    }

    private static LynCache.Store broken(String why) {
        return new LynCache.Store() {
            private RuntimeException no() { return new IllegalStateException(why); }
            @Override public Object get(String key) { throw no(); }
            @Override public Object put(String key, Object val, Integer ttl) { throw no(); }
            @Override public long increment(String key, long by, Integer ttl) { throw no(); }
            @Override public boolean add(String key, Object val, Integer ttl) { throw no(); }
            @Override public void forget(String key) { throw no(); }
            @Override public void flush() { throw no(); }
            @Override public boolean shared() { return true; }
        };
    }

    // ------------------------------------------------------------------------------------------------ Schedules

    /** An app whose tasks write what they do to files; it is loaded here and, for Run now, by processes of their own. */
    private static Path scheduled() throws Exception {
        return project("lyn.json", "{\"name\":\"Shop\",\"sources\":{\"ui\":\"\"}}", "ui/pages/index.lynj", HOME, "app/AppSetup.java", String.join("\n",
            "package dev.lyn.compiled;",
            "import dev.lyn.http.LynApp; import dev.lyn.schedule.LynSchedule; import dev.lyn.auth.LynAuth; import dev.lyn.mail.LynMail; import java.nio.file.*;",
            "public class AppSetup {",
            "  public static void configure(LynApp app) {",
            "    Path dir = app.config().root;",
            "    dev.lyn.cache.LynCache.use(new dev.lyn.cache.LynCache.FileStore(dir.resolve(\"locks\")));",
            "    LynSchedule.dailyAt(\"clean-up\", \"03:00\", () -> note(dir, \"clean-up\"));",
            "    LynSchedule.hourly(\"fails\", 5, () -> { throw new IllegalStateException(\"no route to redis://app:S3cr/et@1@cache.internal\"); });",
            "    LynSchedule.hourly(\"exits\", 5, () -> { note(dir, \"exits\"); System.exit(3); });",
            "    LynSchedule.hourly(\"prints\", 5, () -> { System.out.println(\"printed by the task\"); System.err.println(\"to stderr\"); });",
            "    LynSchedule.hourly(\"slow\", 5, () -> { note(dir, \"slow\"); while (!Files.exists(dir.resolve(\"go\"))) pause(); });",
            "    LynSchedule.cron(\"bad\", \"* * * * MON\", () -> note(dir, \"bad\"));",
            "    LynSchedule.cron(\"never\", \"0 0 31 2 *\", () -> note(dir, \"never\"));",
            "    LynSchedule.hourly(\"clean-up\", 7, () -> note(dir, \"second clean-up\"));",
            "    LynSchedule.hourly(\"who\", 7, () -> note(dir, \"who \" + LynAuth.user() + \" \" + System.getProperty(\"lyn.test.option\")));",
            "    LynSchedule.hourly(\"mails\", 7, () -> LynMail.deliver(\"ann@x.example\", \"From a task\", null, \"x\"));",
            "    LynSchedule.hourly(\"threads\", 7, () -> new Thread(() -> { while (!Files.exists(dir.resolve(\"go\"))) pause(); note(dir, \"thread done\"); }).start());",
            "    LynSchedule.hourly(\"exclusive\", 7, () -> note(dir, \"exclusive\")).withoutOverlapping();",
            "    LynSchedule.hourly(\"silent\", 7, () -> { throw new IllegalStateException(); });",
            "    LynSchedule.hourly(\"exits alone\", 7, () -> { note(dir, \"exits alone\"); System.exit(5); }).withoutOverlapping();",
            "  }",
            "  static void pause() { try { Thread.sleep(20); } catch (InterruptedException e) { throw new IllegalStateException(e); } }",
            "  static void note(Path dir, String what) {",
            "    try { Files.write(dir.resolve(\"ran.txt\"), (what + \"\\n\").getBytes(\"UTF-8\"), StandardOpenOption.CREATE, StandardOpenOption.APPEND); } catch (java.io.IOException e) { throw new IllegalStateException(e); }",
            "  }",
            "}"));
    }

    private static Map<String, Object> task(LynApp app, String id) {
        for (Map<String, Object> t : list(get(app, "schedules"), "tasks")) if (id.equals(t.get("id"))) return t;
        throw new AssertionError("no task " + id);
    }

    private static List<String> ran(Path dir) throws Exception {
        Path f = dir.resolve("ran.txt");
        return Files.exists(f) ? Files.readAllLines(f) : new ArrayList<>();
    }

    private static void schedules() throws Exception {
        LynSchedule.reset();
        LynApp none = LynApp.fromDir(project("ui/pages/index.lynj", HOME));
        eq("{\"scope\":\"process\",\"tasks\":[]}", LynJson.stringify(get(none, "schedules")), "no tasks");
        none.project().close();

        Path dir = scheduled();
        LynApp app = LynApp.fromDir(dir);
        List<Map<String, Object>> tasks = list(get(app, "schedules"), "tasks");
        eq(14, tasks.size(), "as registered, one that can't be read among them");
        Map<String, Object> first = tasks.get(0);
        long next = ((Number) first.remove("nextRun")).longValue();
        ZonedDateTime when = Instant.ofEpochSecond(next).atZone(ZoneId.systemDefault());
        ok(when.isAfter(ZonedDateTime.now()) && when.isBefore(ZonedDateTime.now().plusDays(2)) && when.getMinute() == 0, "when it runs next: " + when);
        eq(LynJson.stringify(body("id", "0:clean-up", "name", "clean-up", "description", null, "expression", "0 3 * * *", "timezone", ZoneId.systemDefault().getId(), "problem", null,
            "running", false, "lastRun", null)), LynJson.stringify(first), "a task");
        eq("null the day of the week \"MON\" can't be read", tasks.get(5).get("nextRun") + " " + tasks.get(5).get("problem"), "one that can't be read says why");
        eq("null null", tasks.get(6).get("nextRun") + " " + tasks.get(6).get("problem"), "one that never comes");
        eq("7:clean-up", tasks.get(7).get("id"), "two of one name");

        // Without the store the runs of this process are known
        LynSchedule.runNow(LynSchedule.tasks().get(0));
        Map<String, Object> s = get(app, "schedules");
        eq("process ran", s.get("scope") + " " + ((Map<String, Object>) list(s, "tasks").get(0).get("lastRun")).get("status"), "a run of this process");
        // With it also those of others
        new Activity(app.config().cacheDir).renew();
        Activity.keepIn(app.config().cacheDir);
        List<String> keys = LynSchedule.keys(LynSchedule.tasks());
        Activity.Run going = Activity.keeping().runStarted(keys.get(7));
        s = get(app, "schedules");
        eq("shared false true", s.get("scope") + " " + list(s, "tasks").get(0).get("running") + " " + list(s, "tasks").get(7).get("running"), "the second clean-up runs somewhere");
        going.ended(Activity.LastRun.ended(Activity.now() + 5_000_000, 1, new RuntimeException("late")), keys);
        eq("late", ((Map<String, Object>) task(app, "7:clean-up").get("lastRun")).get("error"), "and failed there");
        eq("ran", ((Map<String, Object>) task(app, "0:clean-up").get("lastRun")).get("status"), "which isn't the first one's");
        LynSchedule.tasks().get(7).ran(Activity.LastRun.ended(Activity.now() - 3_600_000_000L, 1, null));
        eq("late", ((Map<String, Object>) task(app, "7:clean-up").get("lastRun")).get("error"), "this process's own run was before that one");
        LynSchedule.tasks().get(7).ran(Activity.LastRun.ended(Activity.now() + 60_000_000L, 1, null));
        eq("ran", ((Map<String, Object>) task(app, "7:clean-up").get("lastRun")).get("status"), "and this one after it");

        CountDownLatch running = new CountDownLatch(1), end = new CountDownLatch(1);
        LynSchedule.everyMinute("here", () -> { running.countDown(); try { end.await(); } catch (InterruptedException e) { throw new IllegalStateException(e); } });
        Thread t = new Thread(() -> LynSchedule.runNow(LynSchedule.tasks().get(14)));
        t.start();
        running.await();
        Activity.keepIn(null);
        eq(true, task(app, "14:here").get("running"), "a run in this process is known without the store too");
        end.countDown();
        t.join();
        eq("false ran", task(app, "14:here").get("running") + " " + ((Map<String, Object>) task(app, "14:here").get("lastRun")).get("status"), "and its end");
        app.project().close();
        LynSchedule.reset();
        LynCache.reset();
    }

    private static void runNow() throws Exception {
        Path dir = scheduled();
        LynApp app = LynApp.fromDir(dir);
        new Activity(app.config().cacheDir).renew();
        Activity.keepIn(app.config().cacheDir);
        refused(app, "schedules/run", body(), 400, "An id is required");
        refused(app, "schedules/run", body("id", ""), 400, "An id is required");
        refused(app, "schedules/run", body("id", null), 400, "An id is required");
        refused(app, "schedules/run", body("id", Java8.listOf("0:clean-up")), 422, "\"id\" must be text");
        for (Object id : new Object[] { "clean-up", "1:clean-up", "0:clean-up ", 0, "13:clean-up", "../../x" }) refused(app, "schedules/run", body("id", id), 404, "No task has this id");
        eq(Collections.emptyList(), ran(dir), "nothing ran");

        java.io.PrintStream out = System.out, err = System.err;
        java.io.ByteArrayOutputStream log = new java.io.ByteArrayOutputStream(), errors = new java.io.ByteArrayOutputStream();
        System.setProperty("lyn.test.option", "of the server only");
        LynAuth.login(body("id", 7, "name", "Ann"));
        System.setOut(new java.io.PrintStream(log, true));
        System.setErr(new java.io.PrintStream(errors, true));
        try {
            ExecutorService pool = Executors.newFixedThreadPool(3);
            // The same one twice at once, and another one beside them
            Future<Map<String, Object>> a = pool.submit(() -> answer(app, "schedules/run", body("id", "0:clean-up"))), b = pool.submit(() -> answer(app, "schedules/run", body("id", "0:clean-up"))),
                c = pool.submit(() -> answer(app, "schedules/run", body("id", "7:clean-up")));
            List<Object> both = Arrays.asList(a.get().get("status"), b.get().get("status"));
            both.sort(Comparator.comparing(String::valueOf));
            eq(Java8.listOf("ran", "skipped"), both, "one ran, one was skipped");
            Map<String, Object> skipped = a.get().get("status").equals("skipped") ? a.get() : b.get();
            eq(body("ok", false, "status", "skipped", "durationMs", null, "error", "Not run: it is still running"), skipped, "it says why");
            eq("ran", c.get().get("status"), "the other one ran");
            List<String> lines = ran(dir);
            Collections.sort(lines);
            eq(Java8.listOf("clean-up", "second clean-up"), lines, "each once");
            pool.shutdown();

            pool = Executors.newFixedThreadPool(3);
            Map<String, Future<Map<String, Object>>> more = new LinkedHashMap<>();
            for (String id : new String[] { "1:fails", "2:exits", "3:prints", "5:bad", "8:who", "9:mails", "12:silent" }) more.put(id, pool.submit(() -> answer(app, "schedules/run", body("id", id))));
            Map<String, Object> fails = more.get("1:fails").get();
            eq("false failed no route to redis://" + DOTS + "@cache.internal", fails.get("ok") + " " + fails.get("status") + " " + fails.get("error"), "one that throws");
            ok(fails.get("durationMs") instanceof Number, "how long it took");
            eq(body("ok", false, "status", "failed", "durationMs", null, "error", "The task ended its process (exit code 3)"), more.get("2:exits").get(), "one that ends its process");
            eq("ran", more.get("3:prints").get().get("status"), "one that prints");
            ok(!more.get("3:prints").get().toString().contains("printed"), "not into the answer");
            eq("ran", more.get("5:bad").get().get("status"), "one the scheduler can't run still runs when asked to");
            eq("ran", more.get("8:who").get().get("status"), "one that asks who is there");
            eq("ran", more.get("9:mails").get().get("status"), "one that sends mail");
            eq("java.lang.IllegalStateException", more.get("12:silent").get().get("error"), "a failure without a message");
            pool.shutdown();
            for (int i = 0; i < 100 && !(log.toString().contains("printed by the task") && errors.toString().contains("to stderr")); i++) Thread.sleep(20);
        } finally {
            System.setOut(out);
            System.setErr(err);
            LynAuth.logout();
            System.clearProperty("lyn.test.option");
        }
        ok(log.toString().contains("printed by the task") && errors.toString().contains("to stderr"), "what it prints is in the server's log");
        ok(ran(dir).contains("who null null"), "nobody is signed in there: " + ran(dir));
        eq("The task's process ended before it finished", ((Map<String, Object>) task(app, "2:exits").get("lastRun")).get("error"), "its last run failed");
        eq("ran", ((Map<String, Object>) task(app, "3:prints").get("lastRun")).get("status"), "a last run");
        eq("From a task", list(get(app, "mail"), "messages").get(0).get("subject"), "mail of another process is listed");

        // One that ended its process kept its lock against overlapping: the next run needs it
        for (int i = 1; i <= 2; i++) {
            eq("The task ended its process (exit code 5)", answer(app, "schedules/run", body("id", "13:exits alone")).get("error"), "run " + i);
            eq(i, Collections.frequency(ran(dir), "exits alone"), "it did run");
        }
        LynCache.store().add("lyn:schedule:running:exits alone", 1, 60);
        eq("skipped", answer(app, "schedules/run", body("id", "13:exits alone")).get("status"), "while the scheduler runs it, it isn't run");
        eq(false, LynCache.store().add("lyn:schedule:running:exits alone", 1, 60), "and the scheduler's lock stays");
        LynCache.store().forget("lyn:schedule:running:exits alone");
        // A lock in this process's memory is another one than the task's, which is in files
        LynCache.Store files = LynCache.store();
        LynCache.use(new LynCache.MemoryStore());
        LynCache.store().add("lyn:schedule:running:exits alone", 1, 60);
        eq("failed", answer(app, "schedules/run", body("id", "13:exits alone")).get("status"), "it ran, and exited");
        eq(false, LynCache.store().add("lyn:schedule:running:exits alone", 1, 60), "this process's lock stays");
        files.forget("lyn:schedule:running:exits alone");
        LynCache.use(files);
        eq(Arrays.asList("-Xmx1g", "-Dx=y", "-cp"), StudioActivity.jvmOptions(Arrays.asList("-Xmx1g", "-agentlib:jdwp=transport=dt_socket", "-javaagent:x.jar", "-Dx=y", "-Xdebug", "-Xrunjdwp:x",
            "-Dcom.sun.management.jmxremote.port=9010", "-cp")), "the server's own options, without those only one process can have");

        // Longer than Studio waits: it goes on
        long wait = StudioActivity.runNowSeconds;
        StudioActivity.runNowSeconds = 0;
        try {
            eq(body("ok", true, "status", "running", "durationMs", null, "error", null), answer(app, "schedules/run", body("id", "4:slow")), "the task goes on");
            eq("skipped", answer(app, "schedules/run", body("id", "4:slow")).get("status"), "and isn't started again");
        } finally {
            StudioActivity.runNowSeconds = wait;
        }
        for (int i = 0; i < 500 && !ran(dir).contains("slow"); i++) Thread.sleep(20);
        eq(true, task(app, "4:slow").get("running"), "the list says that it runs");
        LynApp restarted = LynApp.fromDir(dir);
        // (this process's LynSchedule now has the tasks twice; the ids of the first ones are the same)
        eq("skipped", answer(restarted, "schedules/run", body("id", "4:slow")).get("status"), "a server that was started anew doesn't run it twice either");
        restarted.project().close();
        Files.createFile(dir.resolve("go"));
        for (int i = 0; i < 500 && Boolean.TRUE.equals(task(app, "4:slow").get("running")); i++) Thread.sleep(20);
        eq("ran", ((Map<String, Object>) task(app, "4:slow").get("lastRun")).get("status"), "its end is noted, though nobody waited");
        eq(1, Collections.frequency(ran(dir), "slow"), "it ran once");

        // Threads the task leaves behind hold up nobody
        Files.delete(dir.resolve("go"));
        eq("ran", answer(app, "schedules/run", body("id", "10:threads")).get("status"), "answered while a thread of it goes on");
        ok(!ran(dir).contains("thread done"), "it still does");
        Files.createFile(dir.resolve("go"));
        for (int i = 0; i < 500 && !ran(dir).contains("thread done"); i++) Thread.sleep(20);
        ok(ran(dir).contains("thread done"), "to its end");

        // An app that doesn't start
        Path setup = dir.resolve("app/AppSetup.java");
        String good = Java8.readString(setup);
        Java8.writeString(setup, good.replace("Path dir = app.config().root;", "Path dir = app.config().root; if (true) throw new IllegalStateException(\"no password=S3cret here\");"));
        Map<String, Object> broken = answer(app, "schedules/run", body("id", "0:clean-up"));
        ok(broken.get("status").equals("failed") && broken.get("error").toString().contains("no password=" + DOTS), "says why: " + broken);
        Java8.writeString(setup, good.replace("Path dir = app.config().root;", "Path dir = app.config().root; if (true) System.exit(4);"));
        eq("The app ended before it ran the task (exit code 4): the server's log may say why", answer(app, "schedules/run", body("id", "0:clean-up")).get("error"), "one that ends at once");
        LynCache.store().add("lyn:schedule:running:exits alone", 1, 60);
        answer(app, "schedules/run", body("id", "13:exits alone"));
        eq(false, LynCache.store().add("lyn:schedule:running:exits alone", 1, 60), "it never had the lock, so it is still the scheduler's");
        LynCache.store().forget("lyn:schedule:running:exits alone");
        Java8.writeString(setup, good.replace("\"clean-up\"", "\"tidy\""));
        eq("`lynj schedule:run` doesn't know this task: register it in app/AppSetup.java", answer(app, "schedules/run", body("id", "0:clean-up")).get("error"), "one that doesn't have the task");
        Java8.writeString(setup, good);
        app.project().close();
        Activity.keepIn(null);
        LynSchedule.reset();

        LynCache.reset();

        inThisProcess(dir);
    }

    /** What the process of Run now does, called here. */
    private static void inThisProcess(Path dir) throws Exception {
        Path file = Files.createTempFile("lynj-run-", ".json"), cache = dir.resolve(".lyn-cache");
        List<String> did = new ArrayList<>();
        Runnable load = () -> { LynSchedule.reset(); LynSchedule.hourly("exclusive", 1, () -> did.add("x")).withoutOverlapping(); };
        String asked = "{\"id\":\"0:exclusive\"}";
        Java8.writeString(file, asked);
        eq(0, StudioActivity.runOne(file, cache, load), "it ran");
        Map<String, Object> res = LynJson.parseObject(Java8.readString(file));
        eq("ran null", res.get("status") + " " + res.get("error"), "it says so");
        ok(res.get("startedAt") instanceof Number && res.get("durationMs") instanceof Number, "and since when");
        LynCache.store().add("lyn:schedule:running:exclusive", 1, 60);
        Java8.writeString(file, asked);
        eq(0, StudioActivity.runOne(file, cache, load), "the scheduler runs it now");
        eq("skipped Not run: it is still running", LynJson.parseObject(Java8.readString(file)).get("status") + " " + LynJson.parseObject(Java8.readString(file)).get("error"), "skipped");
        eq(true, LynCache.get("lyn:schedule:running:exclusive") != null, "and its lock is left to it");
        LynCache.reset();
        Runnable other = new Activity(cache).once(Activity.taskKeys(Java8.listOf("exclusive")).get(0));
        Java8.writeString(file, asked);
        eq(0, StudioActivity.runOne(file, cache, load), "another Run now has it");
        eq("skipped", LynJson.parseObject(Java8.readString(file)).get("status"), "skipped too");
        other.run();
        LynCache.use(broken("redis://app:S3cr/et@1@h is down"));
        Java8.writeString(file, asked);
        eq(1, StudioActivity.runOne(file, cache, load), "its lock can't be asked for");
        eq("failed Not run: its lock can't be taken: redis://" + DOTS + "@h is down", LynJson.parseObject(Java8.readString(file)).get("status") + " " + LynJson.parseObject(Java8.readString(file)).get("error"), "it isn't run then");
        LynCache.reset();
        eq(1, did.size(), "once in all");
        Java8.writeString(file, asked);
        eq(0, StudioActivity.runOne(file, cache, () -> { load.run(); try { Files.delete(file); } catch (java.io.IOException e) { throw new IllegalStateException(e); } }), "nobody waits any more");
        eq("2 false", did.size() + " " + Files.exists(file), "it runs all the same, and the file isn't made again");
        LynSchedule.reset();
    }

    // ------------------------------------------------------------------------------------------------ Sent Mail

    private static void mail() throws Exception {
        LynApp app = LynApp.fromDir(project("ui/pages/index.lynj", HOME));
        eq("{\"scope\":\"shared\",\"messages\":[]}", LynJson.stringify(get(app, "mail")), "none");
        Activity.keepIn(app.config().cacheDir);
        LynMail.deliver("ann@x.example", "Shop <shop@x.example>", "Your link", "<a href='https://shop.example/reset/abc'>Reset</a>", "Reset");
        List<Map<String, Object>> all = list(get(app, "mail"), "messages");
        eq(1, all.size(), "one that the app sent after Studio was opened");
        Map<String, Object> row = all.get(0);
        ok(!row.containsKey("html") && !row.containsKey("text"), "the list has no bodies");
        Map<String, Object> m = get(app, "mail/message?id=" + row.get("id"));
        eq("<a href='https://shop.example/reset/abc'>Reset</a> Reset Shop <shop@x.example>", m.get("html") + " " + m.get("text") + " " + m.get("from"), "the message has");
        LynResponse res = send(app, "mail/message?id=" + row.get("id"), null);
        ok(res.header("Content-Type").startsWith("application/json"), "as JSON: no address serves its HTML as a page");
        refused(app, "mail/message", null, 400, "An id is required");
        refused(app, "mail/message?id=", null, 400, "An id is required");
        for (String id : new String[] { "7", "../../.env", "..%2Fon", "on", row.get("id") + ".json", row.get("id") + "%00", "%20" + row.get("id") }) refused(app, "mail/message?id=" + id, null, 404, "This mail is no longer kept");
        eq(body("ok", true), answer(app, "mail/clear", body()), "cleared");
        refused(app, "mail/message?id=" + row.get("id"), null, 404, "This mail is no longer kept");
        eq(Collections.emptyList(), get(app, "mail").get("messages"), "none left");
        Activity.keepIn(null);
        app.project().close();

        // In production none is kept, and Studio, where an app opens it there, has no section for it
        LynConfig prod = LynConfig.load(project("ui/pages/index.lynj", HOME));
        prod.dev = false;
        LynApp live = new LynApp(prod);
        live.studio(req -> true);
        List<Object> features = (List<Object>) get(live, "overview").get("features");
        ok(!features.contains("activity.mail") && features.contains("activity.schedules"), "no Sent Mail: " + features);
        ok(!Files.exists(prod.cacheDir.resolve("studio")), "and nothing says that Studio is in use");
        live.project().close();
    }

    /** The dev server makes this process keep, and what was kept is there after a restart. */
    private static void aServerRestarts() throws Exception {
        Path dir = project("lyn.json", "{\"name\":\"Shop\"}", "ui/pages/index.lynj", HOME);
        Path old = dir.resolve(".lyn-cache/studio/mail/1700000000000000-0000000a.json");
        Files.createDirectories(old.getParent());
        Java8.writeString(old, "{}");
        for (int round = 1; round <= 2; round++) {
            LynApp app = LynApp.fromDir(dir);
            DevServer server = new DevServer(app, "127.0.0.1", 0, true).start();
            try {
                LynSchedule.everyMinute("tick", () -> { });
                if (round == 1) {
                    ok(!Files.exists(old), "a mail of more than a day ago is gone when the server starts");
                    LynMail.deliver("ann@x.example", "Before the restart", null, "x");
                    LynSchedule.runDue();
                }
                String kept = fetch(server.baseUrl() + "/_lyn/studio/api/mail"), runs = fetch(server.baseUrl() + "/_lyn/studio/api/schedules");
                ok(kept.contains("Before the restart"), "through a real server, round " + round + ": " + kept);
                // The server's own threads compile too, a page with much in it as well
                Java8.writeString(dir.resolve("ui/pages/deep.lynj"), "public LynNode Deep() { return (" + Java8.repeat("<div>", 150) + "x" + Java8.repeat("</div>", 150) + "); }");
                ok(fetch(server.baseUrl() + "/_lyn/studio/api/diagnostics").contains("{\"file\":\"ui/pages/deep.lynj\",\"errors\":0,\"warnings\":0}"), "diagnostics");
                ok(fetch(server.baseUrl() + "/_lyn/studio/api/graph").contains("\"Deep\""), "and the graph");
                ok(runs.contains("\"status\":\"ran\"") && runs.contains("\"scope\":\"shared\""), "the last run too: " + runs);
            } finally {
                server.stop();
                app.project().close();
                Activity.keepIn(null);
                LynSchedule.reset();
            }
        }

        LynApp quiet = LynApp.fromDir(project("lyn.json", "{\"name\":\"Shop\",\"studio\":false}", "ui/pages/index.lynj", HOME));
        DevServer server = new DevServer(quiet, "127.0.0.1", 0, true).start();
        server.stop();
        eq(null, Activity.keeping(), "a server without Studio keeps nothing");
        ok(!Files.exists(quiet.config().cacheDir.resolve("studio")), "and makes nothing");
        ok(org.junit.fake.Runner.ask(() -> {
            try {
                LynApp tested = LynApp.fromDir(project("ui/pages/index.lynj", HOME));
                new DevServer(tested, "127.0.0.1", 0, true).start().stop();
                return Activity.keeping() == null;
            } catch (Exception e) { throw new IllegalStateException(e); }
        }), "nor does one that an app's tests start");
        quiet.project().close();
    }

    private static String fetch(String url) throws Exception {
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        c.setRequestProperty("X-Lyn-Studio", "1");
        eq(200, c.getResponseCode(), url);
        try (java.io.InputStream in = c.getInputStream()) { return new String(Java8.readAllBytes(in), StandardCharsets.UTF_8); }
    }

    // ---------------------------------------------------------------------------------------------- Connections

    private static String schema(String name) {
        return LynDb.connection(name).query("SELECT type, name, sql FROM sqlite_master ORDER BY name").toString() + LynDb.connection(name).query("PRAGMA journal_mode");
    }

    private static void connections() throws Exception {
        LynDb.reset();
        Path dir = project("lyn.json", "{\"name\":\"Shop\",\"sources\":{\"ui\":\"\"}}", "ui/pages/index.lynj", HOME, "database/migrations/M001Books.java", String.join("\n",
            "package dev.lyn.compiled;",
            "import dev.lyn.db.LynDb;",
            "public class M001Books implements LynDb.Migration {",
            "  public void up(LynDb.Conn db) { LynDb.Schema.create(\"books\", t -> t.id()); LynDb.table(\"orders\").insert(java.util.Collections.singletonMap(\"title\", \"by a migration\")); }",
            "  public void down(LynDb.Conn db) { LynDb.Schema.drop(\"books\"); }",
            "}"));
        LynApp app = LynApp.fromDir(dir);
        eq("{\"default\":null,\"connections\":[]}", LynJson.stringify(get(app, "db/connections")), "none");
        LynDb.connect(dir.resolve("reports.sqlite").toString(), "reports", false);
        eq("{\"default\":null,\"connections\":[{\"name\":\"reports\",\"driver\":\"sqlite\"}]}", LynJson.stringify(get(app, "db/connections")), "a second one is no default");
        eq(false, get(app, "db/tables").get("connected"), "and doesn't stand in for it");
        refused(app, "db/rows?table=sales", null, 400, "Database is not connected");
        LynDb.connect(dir.resolve("app.sqlite").toString());
        int[] opened = { 0 };
        LynDb.register("archive", () -> { opened[0]++; return new LynDb.Conn(dir.resolve("archive.sqlite").toString(), false, null); });
        eq("{\"default\":\"default\",\"connections\":[{\"name\":\"default\",\"driver\":\"sqlite\"},{\"name\":\"archive\",\"driver\":null},{\"name\":\"reports\",\"driver\":\"sqlite\"}]}",
            LynJson.stringify(get(app, "db/connections")), "the default first, then by name");
        eq("0 false", opened[0] + " " + Files.exists(dir.resolve("archive.sqlite")), "listing opens none");
        LynDb.connection().execute("CREATE TABLE orders (id INTEGER PRIMARY KEY, title TEXT)");
        LynDb.table("orders").insert(body("title", "of the shop"));
        LynDb.connection("reports").execute("CREATE TABLE sales (id INTEGER PRIMARY KEY, title TEXT)");
        LynDb.connection("reports").execute("CREATE TABLE orders (id INTEGER PRIMARY KEY, title TEXT)");
        LynDb.table("orders", "reports").insert(body("title", "of the reports"));
        String appBefore = schema("default"), reportsBefore = schema("reports");

        Map<String, Object> tables = get(app, "db/tables?connection=reports");
        eq("orders null, sales null", list(tables, "tables").get(0).get("name") + " " + list(tables, "tables").get(0).get("rows") + ", " + list(tables, "tables").get(1).get("name") + " " + list(tables, "tables").get(1).get("rows"),
            "its tables, not counted");
        List<LynDb.QueryRecord> asked = new ArrayList<>();
        Runnable stop = LynDb.recordQueries(asked);
        try { get(app, "db/tables?connection=reports"); } finally { stop.run(); }
        for (LynDb.QueryRecord q : asked) ok(!q.sql.toUpperCase(Locale.ROOT).contains("COUNT") && q.connection.equals("reports"), "no COUNT is sent, and nothing to the default: " + q.sql);
        eq(1, list(get(app, "db/tables?connection=default"), "tables").get(0).get("rows"), "the default's are counted");
        for (String same : new String[] { "db/rows?table=orders", "db/rows?table=orders&connection=", "db/rows?table=orders&connection=default" }) eq("of the shop", list(get(app, same), "items").get(0).get("title"), same);
        eq("of the reports", list(get(app, "db/rows?table=orders&connection=reports"), "items").get(0).get("title"), "its rows");
        refused(app, "db/rows?table=nope&connection=reports", null, 404, "Unknown table");
        for (Object same : new Object[] { null, "", "default" }) eq("of the shop", list(answer(app, "db/query", body("sql", "SELECT title FROM orders", "connection", same)), "rows").get(0).get("title"), "the default: " + same);
        eq("of the reports", list(answer(app, "db/query", body("sql", "SELECT title FROM orders", "connection", "reports")), "rows").get(0).get("title"), "a query there");
        ok(send(app, "db/query", body("sql", "DELETE FROM orders", "connection", "reports")).status == 403, "a write is refused there too");
        eq("of the shop", list(answer(app, "db/query?connection=reports", body("sql", "SELECT title FROM orders")), "rows").get(0).get("title"), "a mutation doesn't look at the address");

        Map<String, Object> m = get(app, "migrations?connection=reports");
        eq("false pending", m.get("runnable") + " " + list(m, "migrations").get(0).get("status"), "its migrations can be seen, not run");
        eq(true, get(app, "migrations").get("runnable"), "the default's can");
        for (String action : new String[] { "migrations/run", "migrations/rollback" }) refused(app, action, body("connection", "reports"), 422, "This app's migrations run on the default connection only");
        eq(appBefore, schema("default"), "all of it left the default as it was");
        eq(reportsBefore, schema("reports"), "and the other one");
        eq(1L, LynDb.connection().rowCount("orders"), "no row more");
        eq(Java8.listOf("M001Books"), answer(app, "migrations/run", body()).get("applied"), "on the default they run");
        eq(reportsBefore, schema("reports"), "which the other one never sees");
        answer(app, "migrations/rollback", body("connection", "default"));

        String unknown = "No connection is called \"nope\"";
        for (String action : new String[] { "db/tables?connection=nope", "db/rows?connection=nope", "migrations?connection=nope" }) refused(app, action, null, 404, unknown);
        for (String action : new String[] { "db/query", "migrations/run", "migrations/rollback" }) {
            refused(app, action, body("connection", "nope"), 404, unknown);
            refused(app, action, body("connection", Java8.listOf("reports")), 422, "\"connection\" must be text");
            refused(app, action, body("connection", "Reports"), 404, "No connection is called \"Reports\"");
            refused(app, action, body("connection", " reports"), 404, "No connection is called \" reports\"");
        }
        refused(app, "db/tables?connection=" + Java8.repeat("n", 300), null, 404, "No connection is called \"" + Java8.repeat("n", 100) + "…\"");

        // Opened by the first who asks, once, also when many ask at once
        get(app, "db/tables?connection=archive");
        get(app, "db/tables?connection=archive");
        eq(1, opened[0], "opened once");
        java.util.concurrent.atomic.AtomicInteger times = new java.util.concurrent.atomic.AtomicInteger();
        LynDb.register("busy", () -> { times.incrementAndGet(); try { Thread.sleep(50); } catch (InterruptedException e) { throw new IllegalStateException(e); } return new LynDb.Conn(dir.resolve("busy.sqlite").toString(), false, null); });
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<LynDb.Conn>> all = new ArrayList<>();
        for (int i = 0; i < 8; i++) all.add(pool.submit(() -> LynDb.connection("busy")));
        Set<LynDb.Conn> got = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Future<LynDb.Conn> f : all) got.add(f.get());
        pool.shutdown();
        eq("1 1", times + " " + got.size(), "eight threads, one connection");

        // One that can't be opened, and one that takes for ever
        LynDb.register("down", () -> { throw new IllegalStateException("no answer from postgres://app:S3cr/et@1@db.internal/x"); });
        refused(app, "db/tables?connection=down", null, 500, "no answer from postgres://" + DOTS + "@db.internal/x");
        LynDb.register("nothing", () -> null);
        refused(app, "db/tables?connection=nothing", null, 500, "The LynDb connection 'nothing' wasn't opened: its factory returned null");
        CountDownLatch never = new CountDownLatch(1);
        LynDb.register("stuck", () -> { try { never.await(); } catch (InterruptedException e) { /* ends */ } throw new IllegalStateException("too late"); });
        long give = LynStudio.openSeconds;
        LynStudio.openSeconds = 1;
        try {
            for (String action : new String[] { "db/tables?connection=stuck", "db/rows?table=x&connection=stuck", "migrations?connection=stuck" }) refused(app, action, null, 500, "The connection \"stuck\" didn't open within 1 seconds");
        } finally {
            LynStudio.openSeconds = give;
            never.countDown();
        }

        // The default one is down: said, not taken for an empty database
        LynDb.register(() -> { throw new IllegalStateException("password=S3cret refused"); });
        for (String action : new String[] { "db/tables", "db/rows?table=orders", "migrations" }) refused(app, action, null, 500, "password=" + DOTS + " refused");
        eq(false, get(app, "overview").get("dbConnected"), "the overview still answers");
        app.project().close();
        LynDb.reset();
    }

    // --------------------------------------------------------------------------------------------- Messages

    /** Every message Studio and the console show goes through {@link dev.lyn.studio.Mask}. */
    private static void masked() throws Exception {
        String secret = "redis://app:S3cr/et@1@cache.internal:6379";
        LynApp app = LynApp.fromDir(project("ui/pages/index.lynj", HOME));
        LynQueue.reset();
        LynQueue.define("sync", 1, (payload, job) -> {
            job.progress(10, "started");
            throw new IllegalStateException("can't reach " + secret, new java.io.IOException(Java8.repeat("deep ", 3000) + secret));
        });
        LynQueue.dispatch("sync", body("n", 1));
        LynQueue.dispatch("sync", body("n", 2), 3600);
        answer(app, "queue/work", body());
        String queue = send(app, "queue", null).body();
        eq(Collections.emptyList(), ContractShapes.problems("queue", LynJson.parse(queue)), "the queue");
        ok(queue.contains("can't reach redis://" + DOTS + "@cache.internal:6379"), "the error of a job: " + queue.substring(0, Math.min(1500, queue.length())));
        ok(!queue.contains("S3cr") && !queue.contains("et@1"), "without the password, in the trace and the progress too: " + queue.replaceAll("(deep )+", "deep "));
        LynQueue.reset();

        LynCache.use(new Listed("no " + secret));
        String cache = send(app, "cache", null).body();
        ok(cache.contains("no redis://" + DOTS + "@cache.internal:6379") && !cache.contains("S3cr"), "the cache: " + cache);
        LynResponse flush = send(app, "cache/flush", body());
        ok(flush.status == 500 && !flush.body().contains("S3cr") && flush.body().contains(DOTS), "a 500: " + flush.body());
        LynCache.reset();
        refused(app, "queue/retry", body("id", "app:S3cr/et@1@host"), 404, "No failed job has the id " + DOTS + "@host");
        for (String action : new String[] { "queue/retry", "queue/forget" }) {
            refused(app, action, body("id", 0), 404, "No failed job has the id 0");
            refused(app, action, body("id", ""), 400, "Specify a failed job id or all=true");
        }
        app.project().close();
    }

    /** The profiler shows a statement's values, but none that goes to a secret column or to one the statement doesn't name. */
    private static void bindings() throws Exception {
        Path dir = project("lyn.json", "{\"sources\":{\"ui\":\"\"}}", "ui/pages/index.lynj", String.join("\n", "public LynNode Home() {",
            "    LynDb.connection().execute(\"CREATE TABLE IF NOT EXISTS u (id INTEGER, token TEXT, note TEXT)\");",
            "    LynDb.connection().execute(\"INSERT INTO u (id, token, note) VALUES (1, ?, ?)\", Arrays.<Object>asList(\"t0k-one\", \"shown-one\"));",
            "    LynDb.connection().execute(\"INSERT INTO u VALUES (?, ?, ?)\", Arrays.<Object>asList(7, \"t0k-two\", \"n0te-two\"));",
            "    LynDb.connection().query(\"SELECT id FROM u WHERE \\\"token\\\" IN (?, ?) AND note = ?\", Arrays.<Object>asList(\"t0k-one\", 41, \"shown-two\"));",
            "    return (<b>x</b>);", "}"));
        LynDb.reset();
        LynDb.connect(dir.resolve("app.sqlite").toString());
        LynApp app = LynApp.fromDir(dir);
        eq(200, app.handle(new LynRequest("GET", "/", "", Java8.stringMap("Host", "localhost:8080"), null, "127.0.0.1")).status, "the page");
        List<Object> shown = new ArrayList<>();
        for (Map<String, Object> q : list(list(get(app, "profiler"), "entries").get(0), "queries")) if (!q.get("sql").toString().contains("sqlite_master")) shown.addAll((List<Object>) q.get("bindings"));
        eq(LynJson.stringify(Java8.listOf(DOTS, "shown-one", 7, DOTS, DOTS, DOTS, DOTS, "shown-two")), LynJson.stringify(shown), "the values shown");
        Java8.writeString(app.config().root.resolve("ui/pages/import.lynj"), "public LynNode Import() { LynDb.connection().query(\"SELECT '\" + dev.lyn.util.Java8.repeat(\"x\", 3000000) + \"' AS a, ? AS b\", java.util.Arrays.<Object>asList(\"s3cr3t\")); return (<p>x</p>); }");
        LynResponse big = app.handle(new LynRequest("GET", "/import", "", Java8.stringMap("Host", "localhost:8080"), null, "127.0.0.1"));
        eq(200, big.status, "a statement of 3 MB: " + big.body());
        Map<String, Object> last = null;
        for (Map<String, Object> q : list(list(get(app, "profiler"), "entries").get(0), "queries")) if (q.get("sql").toString().startsWith("SELECT 'xx")) last = q;
        eq("SELECT '" + Java8.repeat("x", 99_992) + "… (cut at 100,000 characters)", last.get("sql"), "is kept in part");
        eq(Java8.listOf(DOTS), last.get("bindings"), "and whose value is what isn't known");
        app.project().close();
        LynDb.reset();
    }

    private static final class Listed implements LynCache.Store, LynCache.Listing {
        private final String why;
        Listed(String why) { this.why = why; }
        @Override public Object get(String key) { return null; }
        @Override public Object put(String key, Object val, Integer ttl) { return val; }
        @Override public long increment(String key, long by, Integer ttl) { return by; }
        @Override public boolean add(String key, Object val, Integer ttl) { return true; }
        @Override public void forget(String key) { }
        @Override public void flush() { throw new IllegalStateException(why); }
        @Override public List<LynCache.Listed> entries(int limit) { throw new IllegalStateException(why); }
    }

    private static void checked() throws Exception {
        Path dir = project("lyn.json", "{\"name\":\"Shop\",\"sources\":{\"ui\":\"\"}}", "ui/pages/index.lynj", HOME, "ui/pages/about.lynj", HOME.replace("Home", "About"),
            "ui/pages/zoo.lynj", HOME.replace("Home", "Zoo"));
        LynApp app = LynApp.fromDir(dir);
        eq("[{\"file\":\"ui/pages/about.lynj\",\"errors\":0,\"warnings\":0},{\"file\":\"ui/pages/index.lynj\",\"errors\":0,\"warnings\":0},{\"file\":\"ui/pages/zoo.lynj\",\"errors\":0,\"warnings\":0}]",
            LynJson.stringify(get(app, "diagnostics").get("checked")), "each file, by name");
        Java8.writeString(dir.resolve("ui/pages/zoo.lynj"), "public LynNode Zoo() { return (<p>{one}{two}</p>); }");
        Java8.writeString(dir.resolve("ui/pages/index.lynj"), "public LynNode Home() { return (<p>{one}</p>); }");
        Java8.writeString(Files.createDirectories(dir.resolve("app")).resolve("Helper.java"), "package dev.lyn.compiled;\nclass Helper { Nope a; Nope b; Nope c; }");
        Map<String, Object> d = get(app, "diagnostics");
        eq("app/Helper.java 3, ui/pages/zoo.lynj 2, ui/pages/index.lynj 1, ui/pages/about.lynj 0", counted(d), "most errors first, a file that isn't a .lynj among them");
        Map<Object, Integer> inProblems = new HashMap<>();
        for (Map<String, Object> p : list(d, "problems")) inProblems.merge(p.get("file"), 1, Integer::sum);
        eq(3, inProblems.get("app/Helper.java"), "the numbers are those of the problems");
        eq(3L, ((Number) d.get("files")).longValue(), "files");
        app.project().close();
    }

    private static String counted(Map<String, Object> diagnostics) {
        List<String> out = new ArrayList<>();
        for (Map<String, Object> c : list(diagnostics, "checked")) out.add(c.get("file") + " " + c.get("errors"));
        return String.join(", ", out);
    }
}
