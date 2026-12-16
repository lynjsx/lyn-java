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
        if (provided.size() > pTypes.length) {
            throw new HttpError(name + "() takes " + pTypes.length + " argument(s), got " + provided.size(), 400);
        }
        List<Param> declared = entry.params() != null ? entry.params() : Collections.<Param>emptyList();
        for (int i = 0; i < pTypes.length; i++) {
            Object raw = i < provided.size() ? provided.get(i) : null;
            String pname = i < declared.size() ? declared.get(i).name() : ("arg" + i);
            callArgs[i] = coerce(raw, pTypes[i], pname);
        }

        try {
            return entry.method().invoke(entry.target(), callArgs);
        } catch (InvocationTargetException ite) {
            Throwable cause = LynSourceMap.apply(ite.getCause());
            if (cause instanceof RuntimeException) throw (RuntimeException) cause;
            if (cause instanceof Error) throw (Error) cause;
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

    public static Object coerce(Object raw, Class<?> target) { return coerce(raw, target, "argument"); }

    /**
     * Converts a JSON/form value to a Java parameter type, strictly: integers must be whole and in range, decimals
     * finite, booleans a recognised word, and structured values must match the declared type. Anything else is a
     * 400 naming the parameter (never a silent wrap-around, a toString() of a map, or a 500).
     */
    public static Object coerce(Object raw, Class<?> target, String pname) {
        if (raw == null) {
            if (!target.isPrimitive()) return null;
            if (target == boolean.class) return false;
            if (target == char.class) return '\0';
            if (target == long.class) return 0L;
            if (target == double.class) return 0.0;
            if (target == float.class) return 0.0f;
            if (target == short.class) return (short) 0;
            if (target == byte.class) return (byte) 0;
            return 0;
        }
        Class<?> t = box(target);
        if (t.isInstance(raw) && !(raw instanceof Double && !isFinite((Double) raw))) return raw;
        try {
            if (t == String.class) {
                if (raw instanceof Map<?, ?> || raw instanceof Collection<?>) throw bad(pname, "a string");
                return String.valueOf(raw);
            }
            if (t == Integer.class) return (int) integral(raw, Integer.MIN_VALUE, Integer.MAX_VALUE, pname);
            if (t == Long.class) return integral(raw, Long.MIN_VALUE, Long.MAX_VALUE, pname);
            if (t == Short.class) return (short) integral(raw, Short.MIN_VALUE, Short.MAX_VALUE, pname);
            if (t == Byte.class) return (byte) integral(raw, Byte.MIN_VALUE, Byte.MAX_VALUE, pname);
            if (t == Double.class) return decimal(raw, pname);
            if (t == Float.class) {
                double d = decimal(raw, pname);
                if (Math.abs(d) > Float.MAX_VALUE) throw bad(pname, "a number in range");
                return (float) d;
            }
            if (t == Boolean.class) {
                if (raw instanceof Number) {
                    double d = ((Number) raw).doubleValue();
                    if (d == 0 || d == 1) return d == 1;
                    throw bad(pname, "a boolean");
                }
                String v = String.valueOf(raw).trim().toLowerCase(Locale.ROOT);
                if (v.equals("true") || v.equals("1") || v.equals("yes") || v.equals("on")) return true;
                if (v.equals("false") || v.equals("0") || v.equals("no") || v.equals("off") || v.isEmpty()) return false;
                throw bad(pname, "a boolean");
            }
            if (t == Character.class) {
                String v = String.valueOf(raw);
                if (v.length() != 1 || raw instanceof Map<?, ?> || raw instanceof Collection<?>) throw bad(pname, "a single character");
                return v.charAt(0);
            }
            if (t == java.math.BigDecimal.class) {
                if (raw instanceof Map<?, ?> || raw instanceof Collection<?>) throw bad(pname, "a number");
                return new java.math.BigDecimal(String.valueOf(raw).trim());
            }
            if (t == java.math.BigInteger.class) {
                if (raw instanceof Map<?, ?> || raw instanceof Collection<?>) throw bad(pname, "an integer");
                return new java.math.BigDecimal(String.valueOf(raw).trim()).toBigIntegerExact();
            }
            if (t.isEnum()) {
                String v = String.valueOf(raw).trim();
                for (Object c : t.getEnumConstants()) if (((Enum<?>) c).name().equals(v)) return c;
                throw bad(pname, "one of " + Arrays.toString(t.getEnumConstants()));
            }
        } catch (HttpError e) {
            throw e;
        } catch (RuntimeException e) {
            throw bad(pname, "a valid " + target.getSimpleName());
        }
        throw bad(pname, "a " + target.getSimpleName());
    }

    private static HttpError bad(String pname, String expected) {
        return new HttpError("Invalid value for '" + pname + "': expected " + expected, 400);
    }

    private static boolean isFinite(double d) { return !Double.isNaN(d) && !Double.isInfinite(d); }

    private static long integral(Object raw, long min, long max, String pname) {
        if (raw instanceof Map<?, ?> || raw instanceof Collection<?> || raw instanceof Boolean) throw bad(pname, "an integer");
        java.math.BigDecimal bd;
        if (raw instanceof Integer || raw instanceof Long || raw instanceof Short || raw instanceof Byte) {
            bd = java.math.BigDecimal.valueOf(((Number) raw).longValue());
        } else if (raw instanceof Number) {
            double d = ((Number) raw).doubleValue();
            if (!isFinite(d)) throw bad(pname, "an integer");
            bd = new java.math.BigDecimal(String.valueOf(raw));
        } else {
            bd = new java.math.BigDecimal(String.valueOf(raw).trim());
        }
        java.math.BigInteger bi;
        try { bi = bd.toBigIntegerExact(); } catch (ArithmeticException e) { throw bad(pname, "a whole number"); }
        if (bi.compareTo(java.math.BigInteger.valueOf(min)) < 0 || bi.compareTo(java.math.BigInteger.valueOf(max)) > 0) {
            throw bad(pname, "an integer between " + min + " and " + max);
        }
        return bi.longValue();
    }

    private static double decimal(Object raw, String pname) {
        if (raw instanceof Map<?, ?> || raw instanceof Collection<?> || raw instanceof Boolean) throw bad(pname, "a number");
        double d = raw instanceof Number ? ((Number) raw).doubleValue() : Double.parseDouble(String.valueOf(raw).trim());
        if (!isFinite(d)) throw bad(pname, "a finite number");
        return d;
    }

    private static Class<?> box(Class<?> c) {
        if (!c.isPrimitive()) return c;
        if (c == int.class) return Integer.class;
        if (c == long.class) return Long.class;
        if (c == double.class) return Double.class;
        if (c == float.class) return Float.class;
        if (c == boolean.class) return Boolean.class;
        if (c == short.class) return Short.class;
        if (c == byte.class) return Byte.class;
        if (c == char.class) return Character.class;
        return c;
    }
}
