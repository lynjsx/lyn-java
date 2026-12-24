package dev.lyn;

import dev.lyn.cache.LynCache;
import dev.lyn.http.LynApp;
import dev.lyn.http.LynResponse;
import dev.lyn.json.LynJson;
import dev.lyn.runtime.LiveHub;
import dev.lyn.schedule.LynSchedule;
import dev.lyn.util.Java8;

import java.util.*;

import static dev.lyn.TestKit.*;

/** The numbers of live events never start over and none is skipped, in memory and through a store; and what a store keeps when it is emptied. */
public final class LiveEventsTest {
    private LiveEventsTest() {}

    public static int runAll() throws Exception {
        return run(LiveEventsTest::anotherProcess, LiveEventsTest::theAnswerIsOfOneMoment, LiveEventsTest::whileThePageIsMade, LiveEventsTest::stats,
            LiveEventsTest::throughFiles, LiveEventsTest::throughAStoreOfTheApp, LiveEventsTest::throughRedis, LiveEventsTest::throughARealRedis,
            LiveEventsTest::redisIsDown, LiveEventsTest::redisTakesAnEventAndIsGone, LiveEventsTest::emptyingFilesAndMemory, LiveEventsTest::locksWithAMark, LiveEventsTest::prefixes);
    }

    private static final List<String> ORDERS = Collections.singletonList("orders");

    private static List<Object> payloads(LiveHub hub, long since) {
        List<Object> out = new ArrayList<>();
        for (Map<String, Object> ev : hub.since(since, ORDERS)) out.add(ev.get("payload"));
        return out;
    }

    /** A page that is open while the server restarts goes on hearing. */
    private static void anotherProcess() throws Exception {
        LiveHub before = new LiveHub();
        for (int i = 0; i < 5; i++) before.notify("orders", i);
        long seen = before.cursor();
        ok(seen >= System.currentTimeMillis() - 5000, "numbers are at least the clock's milliseconds");
        Thread.sleep(50);
        long now = System.currentTimeMillis();
        ok(new LiveHub().cursor() >= now && before.notify("orders", "later").id() >= now, "also those of a process that runs for long: another one's aren't ahead");
        seen = before.cursor();
        Thread.sleep(20);
        LiveHub after = new LiveHub();
        ok(after.cursor() > seen, "a new process's numbers are higher: " + after.cursor() + " after " + seen);
        LiveHub.News news = after.news(seen, Arrays.asList("orders", "stock"));
        eq("orders null stock null", news.events.get(0).get("channel") + " " + news.events.get(0).get("payload") + " " + news.events.get(1).get("channel") + " " + news.events.get(1).get("payload"),
            "it may have missed some: each channel may have changed");
        eq(0, after.news(news.cursor, Arrays.asList("orders", "stock")).events.size(), "it is told once");
        after.notify("orders", "new");
        eq(Java8.listOf("new"), payloads(after, seen), "the next event reaches it");
        ok(after.cursor() > news.cursor, "with a higher number");
        news = after.news(seen, Arrays.asList("orders", "stock"));
        eq("new null", news.events.get(0).get("payload") + " " + news.events.get(1).get("payload"), "a channel that has an event isn't told twice");
        eq(0, after.news(0, Collections.singletonList("stock")).events.size(), "somebody without a number has nothing to miss");

        // The same when so much happened that this process no longer has all of it
        LiveHub small = new LiveHub(3);
        long start = small.cursor();
        for (int i = 0; i < 4; i++) small.notify("orders", i);
        eq(4, small.news(start, Arrays.asList("orders", "stock")).events.size(), "three events, and stock may have had one that is gone");
        eq(0, small.news(start + 1_000_000_000L, ORDERS).events.size(), "nothing for a number that is ahead");
        List<Map<String, Object>> last = small.since(0, ORDERS);
        eq(3, last.size(), "the newest three are kept");
        eq(3, small.news(((Number) last.get(0).get("id")).longValue() - 1, Arrays.asList("orders", "stock")).events.size(), "who saw the one that is gone missed nothing");
    }

    private static void theAnswerIsOfOneMoment() throws Exception {
        LynApp app = app("ui/pages/index.lynj", "public LynNode Home() { return (<h1>Home</h1>); }");
        LiveHub hub = app.project().liveHub();
        long start = hub.cursor();
        hub.notify("orders", 1);
        for (String form : new String[] { "", "&stream=1" }) {
            String body = get(app, "/_lyn/live?channels=orders&cursor=" + start + form).body();
            has(body, "\"cursor\":" + hub.cursor(), "the newest number" + form);
            has(body, "\"payload\":1", "and the event" + form);
        }
        LynResponse res = get(app, "/_lyn/live?channels=orders&cursor=" + hub.cursor());
        eq(304, get(app, "/_lyn/live?channels=orders&cursor=" + hub.cursor(), "If-None-Match", res.header("ETag")).status, "nothing new");
        eq(200, get(app, "/_lyn/live?channels=orders&cursor=" + start, "If-None-Match", res.header("ETag")).status, "but for a page that is behind");
        // Many events while it is asked: none is after the number and missing in the answer
        Thread writer = new Thread(() -> { for (int i = 0; i < 400; i++) hub.notify("orders", i); });
        writer.start();
        long at = start;
        Set<Object> got = new HashSet<>();
        while (writer.isAlive() || at < hub.cursor()) {
            LiveHub.News news = hub.news(at, ORDERS);
            for (Map<String, Object> ev : news.events) got.add(ev.get("id"));
            at = news.cursor;
        }
        eq(401, got.size(), "every event is given once its number was passed");
    }

    /** What happens between a page's first line and its last must reach it. */
    private static void whileThePageIsMade() throws Exception {
        LynApp app = app("ui/pages/index.lynj", String.join("\n",
            "public List<String> orders() {",
            "    List<String> now = new ArrayList<>(java.util.Collections.singletonList(\"first\"));",
            "    dev.lyn.runtime.LiveHub.global().notify(\"orders\", null);",
            "    return now;",
            "}",
            "public LynNode Home() {",
            "    List<String> handed = orders();",
            "    return (<Orders start={handed} />);",
            "}"), "ui/components/Orders.lynj", String.join("\n",
            "public List<String> mine() {",
            "    dev.lyn.runtime.LiveHub.global().notify(\"orders\", null);",
            "    return new ArrayList<>(java.util.Collections.singletonList(\"first\"));",
            "}",
            "public LynNode Orders(List<String> start) {",
            "    List<String> list = live(\"orders\", mine());",
            "    return (<p>{list.size()}{start.size()}</p>);",
            "}"));
        LiveHub hub = LiveHub.global();
        long before = hub.cursor();
        String html = get(app, "/").body();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"cursor\":(\\d+)").matcher(html);
        ok(m.find(), "the page has a number: " + html);
        long page = Long.parseLong(m.group(1));
        eq(before, page, "from before its first value was read, also of one that a component around it read");
        eq(2, hub.since(page, ORDERS).size(), "both changes reach it");
    }

    @SuppressWarnings("deprecation")
    private static void stats() {
        LiveHub hub = new LiveHub();
        hub.notify("b", 1);
        hub.notify("a", 2);
        Map<String, Object> s = hub.stats();
        eq(hub.cursor(), s.get("cursor"), "stats() is there for apps that call it");
        eq(Java8.listOf("a", "b"), s.get("channels"), "its channels");
        eq(2, list(s, "events").get(0).get("payload"), "and events, newest first");
    }

    // ------------------------------------------------------------------------------------------------ Through a store

    private static void through(LynCache.Store store, Work empty) throws Exception {
        LiveHub a = new LiveHub(), b = new LiveHub();
        a.notify("orders", "own");
        long start = a.cursor();
        a.shareThrough(store);
        b.shareThrough(store);
        try {
            eq(1, a.inMemory().size(), "what this process had before stays");
            for (int i = 1; i <= 5; i++) a.notify("orders", i);
            until(() -> b.since(0, ORDERS).size() == 5, "another process has all of them");
            eq("[1, 2, 3, 4, 5]", payloads(b, 0).toString(), "in their order");
            eq(a.cursor(), b.cursor(), "one numbering for all");
            eq("[own, 1, 2, 3, 4, 5]", payloads(a, start - 1).toString(), "the sender's own visitors too");
            long seen = b.cursor();

            // Emptied (or a new, empty server): the numbers go on, and nothing that was heard is heard again
            empty.run();
            Thread.sleep(250);
            eq(seen, b.cursor(), "the number never goes back");
            eq(5, b.since(0, ORDERS).size(), "and no event is forgotten");
            a.publish("orders", "after");
            until(() -> b.cursor() > seen, "an open page hears the next one");
            eq(Java8.listOf("after"), payloads(b, seen), "and only that");

            // A process that starts now has numbers above those
            LiveHub c = new LiveHub().shareThrough(store);
            try {
                ok(c.cursor() >= seen, "a new process starts above them");
                eq("after", c.recent(1).get(0).payload(), "Studio sees what came before it started");
                b.publish("orders", "last");
                until(() -> payloads(c, 0).contains("last"), "and hears what follows");
                eq(1, c.since(0, ORDERS).size(), "not what came before");
            } finally {
                c.shareThrough(null);
            }

            // A lost one is told, not passed over in silence
            long at = b.cursor();
            store.put("lyn:live:last", at + 7, null);
            until(() -> b.cursor() > at, "b sees that there was one");
            eq("orders null", b.news(at, ORDERS).events.get(0).get("channel") + " " + b.news(at, ORDERS).events.get(0).get("payload"), "the page asks for its values again");
            a.publish("orders", "next");
            until(() -> payloads(b, at).contains("next"), "and goes on hearing");
        } finally {
            a.shareThrough(null);
            b.shareThrough(null);
        }
    }

    private static void throughFiles() throws Exception {
        java.nio.file.Path dir = folder();
        through(new LynCache.FileStore(dir), () -> {
            for (java.io.File f : dir.toFile().listFiles((d, name) -> name.endsWith(".cache"))) f.delete();
        });
    }

    /** A store that has only what LynCache.Store asks for. */
    static class Plain implements LynCache.Store {
        final LynCache.MemoryStore of = new LynCache.MemoryStore();
        volatile boolean readsFail, writesFail;
        Runnable forgets = () -> { };
        @Override public Object get(String key) { if (readsFail) throw new IllegalStateException("no answer"); return of.get(key); }
        @Override public Object put(String key, Object val, Integer ttl) { return of.put(key, val, ttl); }
        @Override public long increment(String key, long by, Integer ttl) { return of.increment(key, by, ttl); }
        @Override public boolean add(String key, Object val, Integer ttl) { if (writesFail) throw new IllegalStateException("no answer from redis://app:S3cr/et@1@cache.internal"); return of.add(key, val, ttl); }
        @Override public void forget(String key) { forgets.run(); of.forget(key); }
        @Override public void flush() { of.flush(); }
        @Override public boolean shared() { return true; }
    }

    private static void throughAStoreOfTheApp() throws Exception {
        Plain store = new Plain();
        through(store, () -> { for (LynCache.Listed e : store.of.entries(9999)) store.of.forget(e.key); });
        store.of.put("lyn:live:last:lock", "of somebody who died", 60);
        long t0 = System.nanoTime();
        has(thrown(() -> store.append("lyn:live:last", "x:", 1, map("a", 1), 60)).getMessage(), "isn't given back", "a lock that stays is given up on");
        ok(System.nanoTime() - t0 < 10_000_000_000L, "soon");
        Thread.currentThread().interrupt();
        has(thrown(() -> store.append("lyn:live:last", "x:", 1, map("a", 1), 60)).getMessage(), "interrupted", "or when the thread is stopped");
        ok(Thread.interrupted(), "which stays so");
        store.of.forget("lyn:live:last:lock");

        // The event is stored, and reading it back fails: this process's visitors have it at once, and it doesn't come twice
        LiveHub hub = new LiveHub().shareThrough(store);
        try {
            long at = hub.cursor();
            LynCache.Store stored = new Plain() {
                @Override public Object get(String key) { return store.get(key); }
                @Override public long append(String counter, String prefix, long least, Map<String, Object> entry, int ttl) {
                    long n = store.of.append(counter, prefix, least, entry, ttl);
                    store.readsFail = true;
                    return n;
                }
            };
            hub.shareThrough(stored);
            hub.publish("orders", "kept");
            eq(Java8.listOf("kept"), payloads(hub, at), "at once");
            store.readsFail = false;
            Thread.sleep(250);
            eq(Java8.listOf("kept"), payloads(hub, at), "once");
        } finally {
            hub.shareThrough(null);
        }
    }

    private static void throughRedis() throws Exception {
        try (FakeRedis server = new FakeRedis()) {
            through(new LynCache.RedisStore("127.0.0.1", server.port, null, "shop:"), () -> { server.values.clear(); server.seconds.clear(); });
            for (String key : server.values.keySet()) ok(key.startsWith("shop:lyn:live:"), "its keys have the store's prefix: " + key);
            for (Map.Entry<String, String> e : server.values.entrySet()) {
                if (e.getKey().contains(":event:")) eq(300L, server.seconds.get(e.getKey()), "events are kept for five minutes");
            }
            emptied(new LynCache.RedisStore("127.0.0.1", server.port, null, "shop:"));
        }
    }

    /** The same with a server that runs the Lua scripts: LYN_TEST_REDIS=host:port, which CI sets. Everything there is deleted. */
    private static void throughARealRedis() throws Exception {
        String at = System.getenv("LYN_TEST_REDIS");
        if (at == null || at.isEmpty()) {
            System.out.println("    (no LYN_TEST_REDIS=host:port: not run against a real Redis)");
            return;
        }
        String host = at.substring(0, at.indexOf(':'));
        int port = Integer.parseInt(at.substring(at.indexOf(':') + 1));
        for (String prefix : new String[] { "lyn-test:", "a[1]*:" }) {
            LynCache.RedisStore store = new LynCache.RedisStore(host, port, null, prefix);
            store.command("FLUSHALL");
            through(store, () -> store.command("FLUSHALL"));
            emptied(store);
            marks(store);
            eq(true, store.add("once", 1, 60), "SET NX");
            eq(false, store.add("once", 2, 60), "is taken");
            eq(5L, store.increment("n", 5, 60), "INCRBY");
            store.command("SET", "other", "1");
            store.flush();
            eq("1", store.command("GET", "other"), "another application's key stays");
            eq(null, store.get("n"), "its own go");
            store.command("FLUSHALL");
        }
    }

    /** The server takes an event, and is gone (or can't be read) before this process has read it back. */
    private static void redisTakesAnEventAndIsGone() throws Exception {
        LiveHub hub = new LiveHub();
        try (FakeRedis server = new FakeRedis()) {
            hub.shareThrough(new LynCache.RedisStore("127.0.0.1", server.port, null, "shop:"));
            server.failing.add("GET");
            stderr(() -> hub.notify("orders", "taken"));
            server.values.clear();
            server.failing.clear();
            eq(Java8.listOf("taken"), payloads(hub, 0), "its own visitors hear it");
            long seen = hub.cursor();
            hub.notify("orders", "next");
            eq(Java8.listOf("next"), payloads(hub, seen), "and the next one has a higher number");
        } finally {
            hub.shareThrough(null);
        }
    }

    /** The server isn't up when the app starts, comes, goes away and comes back. */
    private static void redisIsDown() throws Exception {
        FakeRedis first = new FakeRedis();
        int port = first.port;
        first.close();
        LynCache.RedisStore store = new LynCache.RedisStore("127.0.0.1", port, null, "shop:");
        LiveHub a = new LiveHub(), b = new LiveHub();
        try {
            String said = stderr(() -> {
                a.shareThrough(store);
                b.shareThrough(store);
                a.notify("orders", "alone");
            });
            has(said, "[lyn] live events aren't shared: the cache store can't be reached", "the app starts, and says it");
            eq(Java8.listOf("alone"), payloads(a, 0), "its own visitors hear it");
            long seen = a.cursor();
            FakeRedis up = new FakeRedis(port);
            try {
                // From a node whose clock is an hour behind, whose first number is lower than those of this process
                store.append("lyn:live:last", "lyn:live:event:", System.currentTimeMillis() - 3_600_000, map("channel", "orders", "payload", "behind", "ts", 1), 300);
                until(() -> a.cursor() > seen, "once it is up they hear each other");
                b.publish("orders", "together");
                until(() -> payloads(a, seen).size() == 2, "and the next one");
                eq(Java8.listOf("behind", "together"), payloads(a, seen), "with higher numbers");
                eq(Java8.listOf("alone", "behind", "together"), payloads(a, 0), "and what this process had isn't thrown away");
            } finally {
                up.close();
            }
            for (int i = 0; i < 3; i++) a.notify("orders", "outage " + i);
            long outage = a.cursor();
            FakeRedis again = new FakeRedis(port);
            try {
                Thread.sleep(250);
                eq(outage, a.cursor(), "the number stays");
                eq(6, a.since(0, ORDERS).size(), "the events of the outage are still there when it is back, empty");
                b.publish("orders", "back");
                until(() -> a.cursor() > outage, "and the next one is higher");
                eq(Java8.listOf("back"), payloads(a, outage), "heard once");
            } finally {
                again.close();
            }
        } finally {
            a.shareThrough(null);
            b.shareThrough(null);
        }
    }

    // ------------------------------------------------------------------------------------------------ Emptying a cache

    /** What the framework keeps stays: live events, a held lock, a rate limit, a nonce and a sign-out. */
    private static void emptied(LynCache.Store store) throws Exception {
        LiveHub hub = new LiveHub().shareThrough(store);
        try {
            hub.publish("orders", 1);
            until(() -> !hub.since(0, ORDERS).isEmpty(), "heard");
            long seen = hub.cursor();
            for (String key : new String[] { "lyn:schedule:running:x", "lyn:rate:1:x", "lyn:nonce:ab", "lyn:revoked:j", "lyn:revoked-sub:7", "prices", "lyn-prices" }) store.put(key, 1, 60);
            store.flush();
            for (String key : new String[] { "lyn:schedule:running:x", "lyn:rate:1:x", "lyn:nonce:ab", "lyn:revoked:j", "lyn:revoked-sub:7" }) ok(store.get(key) != null, key + " stays");
            eq(null, store.get("prices"), "the app's own go");
            eq(null, store.get("lyn-prices"), "also with such a name");
            hub.publish("orders", 2);
            until(() -> hub.cursor() > seen, "a page with an old number");
            eq("[2]", payloads(hub, seen).toString(), "gets the next event");
            eq("2 1", hub.recent(2).get(0).payload() + " " + hub.recent(2).get(1).payload(), "and the store has both");
        } finally {
            hub.shareThrough(null);
        }
    }

    private static void emptyingFilesAndMemory() throws Exception {
        java.nio.file.Path dir = folder();
        LynCache.FileStore files = new LynCache.FileStore(dir);
        emptied(files);
        // What lyn-java 0.7.2 wrote doesn't say its key, and what isn't JSON is nobody's
        write(dir, "aa.cache", "{\"val\":1,\"exp\":null}");
        write(dir, "bb.cache", "{");
        files.flush();
        ok(!java.nio.file.Files.exists(dir.resolve("aa.cache")) && !java.nio.file.Files.exists(dir.resolve("bb.cache")), "both go");
        LynCache.MemoryStore memory = new LynCache.MemoryStore();
        LynCache.use(memory);
        LynSchedule.everyMinute("report", () -> { LynCache.flush(); eq(false, LynSchedule.runNow(LynSchedule.tasks().get(0)), "the lock of a task that runs is held"); }).withoutOverlapping();
        ok(LynSchedule.runNow(LynSchedule.tasks().get(0)), "a task that empties the cache");
        ok(LynSchedule.runNow(LynSchedule.tasks().get(0)), "its own lock is free when it ended");
        LynSchedule.reset();
        LynCache.reset();
    }

    private static void marks(LynCache.Store store) {
        store.add("lock", "mine", 60);
        store.forget("lock", "another's");
        eq("mine", store.get("lock"), "a lock that is somebody else's stays");
        store.forget("lock", "mine");
        eq(null, store.get("lock"), "one's own is given back");
        store.forget("lock", "mine");
        eq(null, store.get("lock"), "nothing happens when it is gone");
    }

    private static void locksWithAMark() throws Exception {
        marks(new LynCache.MemoryStore());
        marks(new LynCache.FileStore(folder()));
        marks(new Plain());
        eq(3L, new LynCache.MemoryStore().append("n", "e:", 3, map("a", 1), 60), "numbers in memory");
        try (FakeRedis server = new FakeRedis()) { marks(new LynCache.RedisStore("127.0.0.1", server.port, null, null)); }
    }

    /** A prefix may be empty, or hold what Redis reads as a pattern. */
    private static void prefixes() throws Exception {
        try (FakeRedis server = new FakeRedis()) {
            LynCache.RedisStore odd = new LynCache.RedisStore("127.0.0.1", server.port, null, "a[1]:"), none = new LynCache.RedisStore("127.0.0.1", server.port, null, "");
            for (String key : new String[] { "x", "y", "z" }) odd.put(key, 1, null);
            for (String key : new String[] { "a1:x", "other" }) none.put(key, 1, null);
            none.flush();
            eq(5, server.values.size(), "without a prefix nothing is deleted: the server may hold more");
            odd.flush();
            eq(Java8.listOf("a1:x", "other"), new ArrayList<>(server.values.keySet()), "its own keys go, and only those");
        }
        ok(LynJson.stringify(map("a", 1)).startsWith("{\"a\""), "(the Redis script puts \"prev\" before the first name)");
    }
}
