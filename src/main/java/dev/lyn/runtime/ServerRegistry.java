package dev.lyn.runtime;

import dev.lyn.LynErrors.HttpError;
import dev.lyn.compiler.Analyzer.*;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Registry of callable Java server RPC functions with auth, sliding-window rate limiting, and type coercion (Java 8+). */
public final class ServerRegistry {
    @FunctionalInterface
    public interface AuthChecker {
        boolean check(Object user, String ability);
    }

    public static final class Entry {
        private final String name;
        private final Object target;
        private final Method method;
        private final String file;
        private final int line;
        private final List<Param> params;
        private final AuthAnn auth;
        private final RateLimitAnn rateLimit;

        public Entry(String name, Object target, Method method, String file, int line,
                     List<Param> params, AuthAnn auth, RateLimitAnn rateLimit) {
            this.name = name;
            this.target = target;
            this.method = method;
            this.file = file;
            this.line = line;
            this.params = params;
            this.auth = auth;
            this.rateLimit = rateLimit;
        }

        public String name() { return name; }
        public Object target() { return target; }
        public Method method() { return method; }
        public String file() { return file; }
        public int line() { return line; }
        public List<Param> params() { return params; }
        public AuthAnn auth() { return auth; }
        public RateLimitAnn rateLimit() { return rateLimit; }
    }

    private final Map<String, Entry> fns = new LinkedHashMap<>();
    private final Map<String, Deque<Long>> rateCounts = new ConcurrentHashMap<>();
    private volatile AuthChecker authChecker;

    public void setAuthChecker(AuthChecker checker) { this.authChecker = checker; }

    public void register(Entry entry) { fns.put(entry.name(), entry); }
    public boolean has(String name) { return fns.containsKey(name); }
    public Entry get(String name) { return fns.get(name); }
    public List<Entry> all() {
        List<Entry> list = new ArrayList<>(fns.values());
        list.sort(Comparator.comparing(Entry::name));
        return list;
    }

    public Object invoke(String name, List<Object> args, Object user, String clientIp) {
        Entry entry = fns.get(name);
        if (entry == null) throw new HttpError("Unknown server function: " + name, 404);

        checkAuth(entry.auth(), user);
        checkRateLimit(name, entry.rateLimit(), clientIp);

        Class<?>[] pTypes = entry.method().getParameterTypes();
        Object[] callArgs = new Object[pTypes.length];
        List<Object> provided = args != null ? args : Collections.<Object>emptyList();
        for (int i = 0; i < pTypes.length; i++) {
            Object raw = i < provided.size() ? provided.get(i) : null;
            callArgs[i] = coerce(raw, pTypes[i]);
        }

        try {
            return entry.method().invoke(entry.target(), callArgs);
        } catch (InvocationTargetException ite) {
            Throwable cause = ite.getCause();
            if (cause instanceof RuntimeException) throw (RuntimeException) cause;
            throw new RuntimeException(cause != null ? cause.getMessage() : "RPC error", cause);
        } catch (Exception e) {
            throw new RuntimeException(e.getMessage(), e);
        }
    }

    /** Enforces an @Auth annotation (null: public). 401 for guests, 403 when the ability check fails. */
    public void checkAuth(AuthAnn auth, Object user) {
        if (auth == null) return;
        if (authChecker != null) {
            if (!authChecker.check(user, auth.ability())) {
                throw new HttpError(user != null ? "Forbidden" : "Authentication required", user != null ? 403 : 401);
            }
        } else if (user == null) {
            throw new HttpError("Authentication required", 401);
        }
    }

    /** Returns the HTTP status an @Auth check would fail with, or 0 when it passes. */
    public int authStatus(AuthAnn auth, Object user) {
        try {
            checkAuth(auth, user);
            return 0;
        } catch (HttpError e) {
            return e.status;
        }
    }

    /** Sliding-window rate limit keyed by name and client IP (null limit: no-op). */
    public void checkRateLimit(String name, RateLimitAnn limit, String clientIp) {
        if (limit == null) return;
        String key = name + "|" + (clientIp == null ? "127.0.0.1" : clientIp);
        long now = System.currentTimeMillis();
        long window = limit.perSeconds() * 1000L;
        if (rateCounts.size() > MAX_RATE_KEYS) pruneRateCounts(now);
        Deque<Long> q = rateCounts.computeIfAbsent(key, k -> new ArrayDeque<Long>());
        synchronized (q) {
            while (!q.isEmpty() && q.peekFirst() < now - window) q.pollFirst();
            if (q.size() >= limit.max()) {
                throw new HttpError("Rate limit exceeded for " + name + "()", 429);
            }
            q.addLast(now);
        }
    }

    private static final int MAX_RATE_KEYS = 10_000;
    /** Longest window kept for pruning: buckets idle longer than this are dropped. */
    private static final long PRUNE_IDLE_MS = 3_600_000L;

    private void pruneRateCounts(long now) {
        Iterator<Map.Entry<String, Deque<Long>>> it = rateCounts.entrySet().iterator();
        while (it.hasNext()) {
            Deque<Long> q = it.next().getValue();
            synchronized (q) {
                Long last = q.peekLast();
                if (last == null || last < now - PRUNE_IDLE_MS) it.remove();
            }
        }
    }

    int rateKeyCount() { return rateCounts.size(); }

    public static Object coerce(Object raw, Class<?> target) {
        if (raw == null) {
            if (target == int.class) return 0;
            if (target == long.class) return 0L;
            if (target == double.class) return 0.0;
            if (target == boolean.class) return false;
            return null;
        }
        if (target.isInstance(raw)) return raw;
        if (target == String.class) return String.valueOf(raw);
        if (target == int.class || target == Integer.class) {
            return raw instanceof Number ? ((Number) raw).intValue() : Integer.parseInt(String.valueOf(raw).trim());
        }
        if (target == long.class || target == Long.class) {
            return raw instanceof Number ? ((Number) raw).longValue() : Long.parseLong(String.valueOf(raw).trim());
        }
        if (target == double.class || target == Double.class) {
            return raw instanceof Number ? ((Number) raw).doubleValue() : Double.parseDouble(String.valueOf(raw).trim());
        }
        if (target == boolean.class || target == Boolean.class) {
            if (raw instanceof Boolean) return raw;
            String s = String.valueOf(raw).toLowerCase(Locale.ROOT);
            return s.equals("true") || s.equals("1") || s.equals("yes");
        }
        return raw;
    }
}
