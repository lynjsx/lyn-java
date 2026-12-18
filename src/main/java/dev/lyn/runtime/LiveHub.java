package dev.lyn.runtime;

import dev.lyn.compiler.FileCompiler;

import java.util.*;

/** Thread-safe realtime LiveHub backing `live()`, ETag 304 polling, and SSE streams (Java 8+). */
public final class LiveHub {
    public static final class Event {
        private final long id;
        private final String channel;
        private final Object payload;
        private final long ts;

        public Event(long id, String channel, Object payload, long ts) {
            this.id = id;
            this.channel = channel;
            this.payload = payload;
            this.ts = ts;
        }

        public long id() { return id; }
        public String channel() { return channel; }
        public Object payload() { return payload; }
        public long ts() { return ts; }
    }

    private static volatile LiveHub GLOBAL = new LiveHub();

    public static LiveHub global() { return GLOBAL; }
    public static void resetGlobal() {
        GLOBAL.shareThrough(null);
        GLOBAL = new LiveHub();
    }

    private long cursor = 0;
    private final int maxEvents;
    private final LinkedList<Event> events = new LinkedList<>();
    private final Set<String> allowed = new HashSet<>();
    private boolean allowAll = true;
    private volatile java.util.function.BiPredicate<String, Object> authorizer;

    public LiveHub() { this(500); }
    public LiveHub(int maxEvents) { this.maxEvents = maxEvents; }

    public synchronized LiveHub allow(String... channels) {
        this.allowAll = false;
        this.allowed.addAll(Arrays.asList(channels));
        return this;
    }

    /**
     * Framework channels that list other users' data (every queued job): never subscribable over /_lyn/live
     * unless the app names them in allow(...) explicitly, even when every other channel is open.
     */
    public static final Set<String> RESERVED = Collections.unmodifiableSet(new HashSet<>(Arrays.asList("jobs")));

    public synchronized boolean isAllowed(String channel) {
        if (RESERVED.contains(channel)) return allowed.contains(channel);
        if (allowAll || allowed.contains(channel)) return true;
        int idx = channel.indexOf(':');
        if (idx > 0) {
            String prefix = channel.substring(0, idx);
            return allowed.contains(prefix) || allowed.contains(prefix + ":*");
        }
        return false;
    }

    /**
     * Per-user channel authorization for /_lyn/live subscriptions, e.g.
     * {@code hub.authorize((ch, user) -> !ch.startsWith("user:") || ch.equals("user:" + idOf(user)))}.
     */
    public LiveHub authorize(java.util.function.BiPredicate<String, Object> check) {
        this.authorizer = check;
        return this;
    }

    public boolean isAuthorized(String channel, Object user) {
        java.util.function.BiPredicate<String, Object> a = authorizer;
        return a == null || a.test(channel, user);
    }

    // ---- Several processes: events through a shared cache store ----

    private static final String SEQ = "lyn:live:seq", EVENT = "lyn:live:";
    private static final int KEEP_SECONDS = 300;
    private static final long POLL_MS = 200, GAP_MS = 2000;
    private volatile dev.lyn.cache.LynCache.Store shared;
    private Thread puller;
    /** Guards pull(): never held together with a render or a notify on this hub, which a slow store would stall. */
    private final Object pullLock = new Object();
    private long gapAt, gapSince, warnedAt;

    /**
     * Sends every event through a store all nodes use (RedisStore, or a FileStore directory on one machine), so a
     * notify in one process reaches visitors of the others: {@code LiveHub.global().shareThrough(LynCache.store())} in
     * AppSetup. A thread reads new events five times a second. Null stops it.
     */
    public LiveHub shareThrough(dev.lyn.cache.LynCache.Store store) {
        if (store != null && !store.shared()) {
            throw new IllegalArgumentException("shareThrough needs a store several processes share (RedisStore or FileStore), not " + store.getClass().getSimpleName());
        }
        Thread old;
        synchronized (pullLock) {
            old = puller;
            puller = null;
            shared = store;
            if (store != null) {
                long seq = seqOf(store);
                synchronized (this) { cursor = seq; events.clear(); }
                Thread t = new Thread(() -> {
                    while (shared == store) {
                        try { pull(); } catch (RuntimeException e) { warnShared(e); }
                        try { Thread.sleep(POLL_MS); } catch (InterruptedException stop) { return; }
                    }
                }, "lyn-live-shared");
                t.setDaemon(true);
                t.start();
                puller = t;
            }
        }
        if (old != null) old.interrupt();
        return this;
    }

    private static long seqOf(dev.lyn.cache.LynCache.Store store) {
        Object v = store.get(SEQ);
        return v instanceof Number ? ((Number) v).longValue() : 0L;
    }

    /** Reads the events other processes (and this one) added since the last one seen, in order. */
    private void pull() {
        synchronized (pullLock) {
            dev.lyn.cache.LynCache.Store store = shared;
            if (store == null) return;
            long seq = seqOf(store);
            long at = cursor();
            if (seq < at) { // the store was emptied: start again with it
                synchronized (this) { cursor = seq; events.clear(); }
                return;
            }
            for (long n = Math.max(at + 1, seq - maxEvents + 1); n <= seq; n++) {
                Object raw = store.get(EVENT + n);
                if (!(raw instanceof Map<?, ?>)) {
                    // Numbered but not written yet by another process; given up on after a while (it may have died)
                    long now = System.currentTimeMillis();
                    if (gapAt != n) { gapAt = n; gapSince = now; }
                    if (now - gapSince < GAP_MS) return;
                    synchronized (this) { cursor = n; }
                    continue;
                }
                Map<?, ?> m = (Map<?, ?>) raw;
                synchronized (this) {
                    cursor = n;
                    add(new Event(n, String.valueOf(m.get("channel")), m.get("payload"), ((Number) m.get("ts")).longValue()));
                }
            }
        }
    }

    private void warnShared(RuntimeException e) {
        long now = System.currentTimeMillis();
        if (now - warnedAt < 60_000L) return;
        warnedAt = now;
        System.err.println("[lyn] live events aren't shared: the cache store can't be reached: " + dev.lyn.util.LogText.line(e.getMessage()));
    }

    private void add(Event ev) {
        events.addLast(ev);
        while (events.size() > maxEvents) events.removeFirst();
    }

    public Event notify(String channel, Object payload) {
        dev.lyn.cache.LynCache.Store store = shared;
        if (store != null) {
            try {
                long now = System.currentTimeMillis();
                long n = store.increment(SEQ, 1, null);
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("channel", channel);
                m.put("payload", payload);
                m.put("ts", now);
                store.put(EVENT + n, m, KEEP_SECONDS);
                pull();
                return new Event(n, channel, payload, now);
            } catch (RuntimeException e) {
                warnShared(e); // this process's visitors still get it, below
            }
        }
        return notifyLocal(channel, payload);
    }

    private synchronized Event notifyLocal(String channel, Object payload) {
        cursor++;
        Event ev = new Event(cursor, channel, payload, System.currentTimeMillis());
        add(ev);
        return ev;
    }

    public synchronized long cursor() { return cursor; }

    public synchronized List<Map<String, Object>> since(long afterCursor, List<String> channels) {
        List<Map<String, Object>> out = new ArrayList<>();
        // No channels requested: no events. Never fall back to "every channel" (that would bypass allow()/authorize()).
        if (channels == null || channels.isEmpty()) return out;
        Set<String> want = new HashSet<String>(channels);
        for (Event ev : events) {
            if (ev.id() <= afterCursor) continue;
            if (!want.contains(ev.channel())) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", ev.id());
            m.put("channel", ev.channel());
            m.put("payload", ev.payload());
            m.put("ts", ev.ts());
            out.add(m);
        }
        return out;
    }

    public synchronized String etagFor(List<String> channels) {
        List<String> sorted = new ArrayList<>(channels == null ? Collections.<String>emptyList() : channels);
        Collections.sort(sorted);
        String key = String.join(",", sorted) + ":" + cursor;
        return "\"" + FileCompiler.sha1Hex(key).substring(0, 16) + "\"";
    }

    public synchronized Map<String, Object> stats() {
        Set<String> chs = new TreeSet<>();
        for (Event ev : events) chs.add(ev.channel());
        List<Map<String, Object>> recent = new ArrayList<>();
        int start = Math.max(0, events.size() - 20);
        for (int i = events.size() - 1; i >= start; i--) {
            Event ev = events.get(i);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", ev.id());
            m.put("channel", ev.channel());
            m.put("payload", ev.payload());
            m.put("ts", ev.ts());
            recent.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("cursor", cursor);
        out.put("channels", new ArrayList<>(chs));
        out.put("events", recent);
        return out;
    }
}
