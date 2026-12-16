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
    public static void resetGlobal() { GLOBAL = new LiveHub(); }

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

    public synchronized Event notify(String channel, Object payload) {
        cursor++;
        Event ev = new Event(cursor, channel, payload, System.currentTimeMillis());
        events.addLast(ev);
        while (events.size() > maxEvents) events.removeFirst();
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
