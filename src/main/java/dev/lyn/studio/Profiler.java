package dev.lyn.studio;

import dev.lyn.compiler.Analyzer.Param;
import dev.lyn.db.LynDb;
import dev.lyn.http.LynRequest;
import dev.lyn.http.LynResponse;
import dev.lyn.json.LynJson;
import dev.lyn.runtime.ServerRegistry;
import dev.lyn.util.Java8;

import java.security.SecureRandom;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The last 80 requests for Lyn Studio's profiler: route, params, headers, active user, response, SQL statements and
 * error. Kept in this process's memory, only while Studio is on.
 *
 * <p>Sensitive headers (Cookie, Authorization, ...) and values under sensitive keys (password, token, secret, ...) are
 * hidden before they are kept. A server function's arguments are sent by position, so they are matched to its
 * parameter names first. Text that isn't JSON or a form is searched for {@code password=...} and the like. SQL values
 * and text are also hidden where they repeat a value hidden in the request; SQL values when they go to a sensitive
 * column or look like a password hash.
 */
public final class Profiler {
    private static final int MAX_ENTRIES = 80;
    private static final int MAX_BODY_CHARS = 4096;
    private static final int MAX_PARSED_RESPONSE = 256 * 1024;
    private static final int MAX_QUERIES = 50;
    private static final String MASK = "••••••••";
    private static final Set<String> REDACT_HEADERS = new HashSet<>(Arrays.asList("cookie", "set-cookie", "authorization",
        "x-csrf-token", "x-api-key", "proxy-authorization", "x-lyn-service-sig", "x-lyn-service-sig-v2", "x-lyn-service-sig-v3"));
    private static final String[] REDACT_KEYS = { "password", "passwd", "pwd", "passphrase", "secret", "token", "api_key", "apikey",
        "private_key", "privatekey", "credit_card", "creditcard", "cvv", "ssn" };
    private static final Pattern PASSWORD_HASH = Pattern.compile("\\$(?:2[abxy]|argon2i|argon2id)\\$.*|pbkdf2\\$.*", Pattern.DOTALL);
    /** A sensitive name and its value in plain text: password=x, "api_key": "x", X-Token: x, &lt;secret>x. */
    private static final Pattern SECRET_IN_TEXT = Pattern.compile(
        "([\\w.-]{0,40}(?:password|passwd|pwd|passphrase|secret|token|api_?key|private_?key|credit_?card|cvv|ssn|authorization)[\\w.-]{0,40}\\\\*[\"']?\\s*[:=>]\\s*)"
        + "(\\\\*\"(?:[^\"\\\\]|\\\\.)*+\"?|'[^']*+'?|(?:Bearer |Basic )?[^\\s,;&<>\"'{}\\[\\]]+)", Pattern.CASE_INSENSITIVE);
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final SecureRandom RNG = new SecureRandom();

    private final Deque<Map<String, Object>> entries = new ArrayDeque<>();
    private volatile Map<String, Object> lastCompile;

    /** What LynApp knows about a request besides the request and its response. */
    public static final class Details {
        /** kind (page, endpoint or rpc), pattern, handler and params; null when nothing matched. */
        public Map<String, Object> route;
        public Object user;
        public boolean impersonating;
        /** The context values the page set or read. */
        public Map<String, Object> context = Collections.emptyMap();
        public List<LynDb.QueryRecord> queries = Collections.emptyList();
        public String error;
    }

    public void record(LynRequest req, LynResponse res, double durationMs, Details d, ServerRegistry functions) {
        Set<String> secrets = new HashSet<>();
        Object body = body(req, secrets);
        Object rpc = null;
        if (body instanceof Map<?, ?> && (((Map<?, ?>) body).containsKey("fn") || ((Map<?, ?>) body).containsKey("batch"))) {
            body = redactRpc((Map<?, ?>) body, functions, secrets);
            rpc = body;
        }
        double sqlMs = 0;
        List<Map<String, Object>> queries = new ArrayList<>();
        for (LynDb.QueryRecord q : d.queries) {
            sqlMs += q.durationMs;
            if (queries.size() < MAX_QUERIES) {
                queries.add(Java8.linkedMap("sql", q.sql, "bindings", redactBindings(q, secrets), "rows", q.rows, "durationMs", round(q.durationMs)));
            }
        }
        Object routeParams = d.route == null ? null : d.route.get("params");
        Runtime vm = Runtime.getRuntime();

        Map<String, Object> e = new LinkedHashMap<>();
        e.put("id", String.format("%08x", RNG.nextInt()));
        e.put("time", LocalTime.now().format(CLOCK));
        e.put("timestamp", System.currentTimeMillis() / 1000.0);
        e.put("method", req.method);
        e.put("uri", req.path + (req.queryString.isEmpty() ? "" : "?" + redactQueryString(req.queryString)));
        e.put("path", req.path);
        e.put("ip", req.clientIp());
        e.put("status", res.status);
        e.put("durationMs", round(durationMs));
        e.put("memoryMb", round((vm.totalMemory() - vm.freeMemory()) / 1048576.0));
        e.put("route", sanitize(d.route, 0));
        e.put("params", Java8.linkedMap("query", queryParams(req), "route", sanitize(routeParams == null ? new LinkedHashMap<String, Object>() : routeParams, 0),
            "body", body, "rpc", rpc));
        e.put("headers", redactHeaders(req.headers));
        e.put("context", Java8.linkedMap("user", userSummary(d.user), "isImpersonating", d.impersonating, "values", sanitize(d.context, 0)));
        e.put("response", Java8.linkedMap("status", res.status, "size", res.bodyBytes.length, "headers", redactHeaders(res.headers), "preview", preview(res, secrets)));
        e.put("queryCount", d.queries.size());
        e.put("totalSqlMs", round(sqlMs));
        e.put("queries", queries);
        e.put("error", d.error);
        synchronized (entries) {
            entries.addFirst(e);
            while (entries.size() > MAX_ENTRIES) entries.removeLast();
        }
    }

    /** The recorded requests, newest first. */
    public List<Map<String, Object>> entries() {
        synchronized (entries) { return new ArrayList<>(entries); }
    }

    public void clear() {
        synchronized (entries) { entries.clear(); }
    }

    public void recordCompile(double durationMs, int compiledFiles, int totalFiles) {
        lastCompile = Java8.linkedMap("durationMs", round(durationMs), "compiledFiles", compiledFiles, "totalFiles", totalFiles,
            "time", LocalTime.now().format(CLOCK), "timestamp", System.currentTimeMillis() / 1000.0);
    }

    public Map<String, Object> lastCompile() { return lastCompile; }

    public static double round(double ms) { return Math.round(ms * 100.0) / 100.0; }

    private static Map<String, Object> queryParams(LynRequest req) {
        try {
            return asMap(sanitize(req.query(), 0));
        } catch (RuntimeException tooMany) {
            return new LinkedHashMap<>();
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object v) {
        return v instanceof Map<?, ?> ? (Map<String, Object>) v : new LinkedHashMap<String, Object>();
    }

    private static String redactQueryString(String qs) {
        StringBuilder out = new StringBuilder();
        for (String pair : qs.split("&", 200)) {
            int eq = pair.indexOf('=');
            if (out.length() > 0) out.append('&');
            if (eq > 0 && isSensitiveKey(pair.substring(0, eq))) out.append(pair, 0, eq + 1).append(MASK);
            else out.append(pair);
        }
        return cut(out.toString(), 1024);
    }

    private static Map<String, Object> userSummary(Object user) {
        if (!(user instanceof Map<?, ?>)) return null;
        Map<?, ?> u = (Map<?, ?>) user;
        Map<String, Object> out = new LinkedHashMap<>();
        for (String k : new String[] { "id", "name", "fullName", "email", "role", "status" }) {
            if (u.containsKey(k)) out.put(k, sanitize(u.get(k), 0));
        }
        return out.isEmpty() ? null : out;
    }

    private static Object body(LynRequest req, Set<String> secrets) {
        String ct = req.contentType().toLowerCase(Locale.ROOT);
        if (req.rawBytes.length == 0) return null;
        try {
            if (ct.startsWith("multipart/form-data")) {
                Map<String, Object> form = new LinkedHashMap<String, Object>(req.form());
                collectSecrets(form, null, secrets, 0);
                for (Map.Entry<String, dev.lyn.http.UploadedFile> f : req.files().entrySet()) form.put(f.getKey(), "(file)");
                return sanitize(form, 0);
            }
            String raw = req.rawBody();
            if (Java8.isBlank(raw)) return null;
            char first = raw.trim().charAt(0);
            if (ct.contains("json") || first == '{' || first == '[') {
                Object parsed = req.json();
                if (parsed instanceof Map<?, ?> || parsed instanceof List<?>) {
                    collectSecrets(parsed, null, secrets, 0);
                    return sanitize(parsed, 0);
                }
            }
            if (ct.contains("application/x-www-form-urlencoded")) {
                Map<String, String> form = req.form();
                collectSecrets(form, null, secrets, 0);
                return sanitize(form, 0);
            }
            return redactText(raw, secrets, MAX_BODY_CHARS);
        } catch (RuntimeException notWhatItSays) {
            return "(" + req.rawBytes.length + " bytes that could not be read as " + (ct.isEmpty() ? "text" : cut(ct, 80)) + ")";
        }
    }

    /** Text that has no keys to look at: the values of sensitive names in it, and what the request hid, are hidden. */
    static String redactText(String text, Set<String> secrets, int max) {
        // Some more than is shown, so that a value at the end isn't cut before it is recognized
        String s = SECRET_IN_TEXT.matcher(text.length() > max * 2 ? text.substring(0, max * 2) : text).replaceAll("$1" + MASK);
        for (String secret : secrets) if (secret.length() >= 4) s = s.replace(secret, MASK);
        return cut(s, max);
    }

    private static Object preview(LynResponse res, Set<String> secrets) {
        if (res.bodyBytes.length == 0) return null;
        String ct = String.valueOf(res.header("Content-Type")).toLowerCase(Locale.ROOT);
        if (ct.contains("json") && res.bodyBytes.length <= MAX_PARSED_RESPONSE) {
            try {
                Object parsed = LynJson.parse(res.body());
                if (parsed instanceof Map<?, ?> || parsed instanceof List<?>) return sanitize(parsed, 0);
            } catch (RuntimeException notJson) { /* shown as text */ }
        }
        if (!ct.contains("json") && !ct.startsWith("text/") && !ct.contains("xml") && !ct.contains("javascript")) return "(" + res.bodyBytes.length + " bytes)";
        return redactText(new String(res.bodyBytes, 0, Math.min(res.bodyBytes.length, 4096), java.nio.charset.StandardCharsets.UTF_8), secrets, 512);
    }

    /**
     * Hides the arguments of {"fn": ..., "args": [...]} (and of each call of a batch) by the function's parameter
     * names: the browser sends them by position, so nothing in the call says which one is a password.
     */
    private static Map<String, Object> redactRpc(Map<?, ?> payload, ServerRegistry functions, Set<String> secrets) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : payload.entrySet()) out.put(String.valueOf(e.getKey()), e.getValue());
        if (out.get("batch") instanceof List<?>) {
            List<Object> calls = new ArrayList<>();
            for (Object call : (List<?>) out.get("batch")) calls.add(call instanceof Map<?, ?> ? redactRpc((Map<?, ?>) call, functions, secrets) : call);
            out.put("batch", calls);
            return out;
        }
        if (!(out.get("fn") instanceof String) || !(out.get("args") instanceof List<?>)) return out;
        ServerRegistry.Entry fn = functions == null ? null : functions.get((String) out.get("fn"));
        List<Param> names = new ArrayList<>();
        // The request itself is a parameter that takes no argument
        if (fn != null && fn.params() != null) for (Param p : fn.params()) if (!String.valueOf(p.type()).endsWith("LynRequest")) names.add(p);
        List<Object> args = new ArrayList<>();
        for (Object value : (List<?>) out.get("args")) {
            Param p = names.isEmpty() ? null : names.get(Math.min(args.size(), names.size() - 1));
            // A function that isn't known can't be matched by name: keep nothing that could be a secret
            boolean hide = fn == null ? value instanceof String : p != null && isSensitiveKey(p.name());
            if (hide && value instanceof String && !((String) value).isEmpty()) secrets.add((String) value);
            args.add(hide ? MASK : value);
        }
        out.put("args", args);
        return out;
    }

    private static List<Object> redactBindings(LynDb.QueryRecord q, Set<String> secrets) {
        List<Object> out = new ArrayList<>();
        List<String> columns = q.bindings.isEmpty() ? Collections.<String>emptyList() : placeholderColumns(q.sql);
        for (int i = 0; i < q.bindings.size() && i < 100; i++) {
            Object v = q.bindings.get(i);
            String column = i < columns.size() ? columns.get(i) : null;
            boolean hide = (column != null && isSensitiveKey(column))
                || (v instanceof String && (secrets.contains(v) || PASSWORD_HASH.matcher((String) v).matches()));
            out.add(hide ? MASK : v instanceof CharSequence || v instanceof Number || v instanceof Boolean || v == null ? sanitize(v, 0) : cut(String.valueOf(v), 200));
        }
        return out;
    }

    private static final Pattern INSERT = Pattern.compile("^\\s*INSERT\\s+(?:OR\\s+\\w+\\s+)?INTO\\s+\\S+\\s*\\(([^)]*)\\)\\s*VALUES", Pattern.CASE_INSENSITIVE);
    private static final Pattern AFTER_VALUES = Pattern.compile("\\b(?:ON\\s+(?:DUPLICATE|CONFLICT)|RETURNING)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern COMPARED = Pattern.compile("([A-Za-z_][A-Za-z0-9_]*)[\"`\\]]?\\s*(?:=|<>|!=|<=|>=|<|>|\\bLIKE|\\bIN\\s*\\((?:\\s*\\?\\s*,)*)\\s*$", Pattern.CASE_INSENSITIVE);

    /** The column each ? is compared with or put into, in order (null when it can't be told). */
    static List<String> placeholderColumns(String sql) {
        String plain = sql.replaceAll("'(?:[^']|'')*'", "''"); // a ? inside a string is not a placeholder
        List<String> out = new ArrayList<>();
        Matcher ins = INSERT.matcher(plain);
        String[] insertColumns = ins.find() ? ins.group(1).split(",") : new String[0];
        int valuesAt = insertColumns.length > 0 ? ins.end() : -1;
        for (int at = plain.indexOf('?'); at >= 0 && out.size() < 1000; at = plain.indexOf('?', at + 1)) {
            String column = null;
            if (valuesAt >= 0 && at >= valuesAt && !AFTER_VALUES.matcher(plain.substring(valuesAt, at)).find()) {
                // In VALUES (?, ?), (?, ?) the n-th placeholder of each row goes to the n-th column
                String row = plain.substring(Math.max(0, plain.lastIndexOf('(', at)), at);
                int n = 0;
                for (int i = 0; i < row.length(); i++) if (row.charAt(i) == '?') n++;
                if (n < insertColumns.length) column = insertColumns[n].replaceAll("[\\s\"`\\[\\]]", "");
            } else {
                Matcher c = COMPARED.matcher(plain.substring(Math.max(0, at - 80), at));
                if (c.find()) column = c.group(1);
            }
            out.add(column);
        }
        return out;
    }

    /** Notes the values under sensitive keys, to hide them again where SQL binds them. */
    private static void collectSecrets(Object value, String key, Set<String> secrets, int depth) {
        if (depth > 6) return;
        if (value instanceof Map<?, ?>) {
            for (Map.Entry<?, ?> e : ((Map<?, ?>) value).entrySet()) collectSecrets(e.getValue(), String.valueOf(e.getKey()), secrets, depth + 1);
        } else if (value instanceof Collection<?>) {
            for (Object v : (Collection<?>) value) collectSecrets(v, key, secrets, depth + 1);
        } else if (key != null && isSensitiveKey(key) && value instanceof String && !((String) value).isEmpty()) {
            secrets.add((String) value);
        }
    }

    private static Map<String, Object> redactHeaders(Map<String, String> headers) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : headers.entrySet()) {
            String name = e.getKey().toLowerCase(Locale.ROOT);
            out.put(e.getKey(), REDACT_HEADERS.contains(name) || isSensitiveKey(name.replace('-', '_')) ? MASK : cut(e.getValue(), 1024));
        }
        return out;
    }

    /** A copy that is safe to keep and to show: sensitive keys hidden, long and deep values cut. */
    public static Object sanitize(Object value, int depth) {
        if (value == null || value instanceof Number || value instanceof Boolean) return value;
        if (value instanceof CharSequence || value instanceof Character) return cut(value.toString(), 1024);
        if (depth > 6) return "…";
        if (value instanceof Map<?, ?>) {
            Map<?, ?> m = (Map<?, ?>) value;
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (out.size() >= 100) {
                    out.put("…", "(" + (m.size() - 100) + " more)");
                    break;
                }
                String k = String.valueOf(e.getKey());
                out.put(k, isSensitiveKey(k) ? MASK : sanitize(e.getValue(), depth + 1));
            }
            return out;
        }
        if (value instanceof Collection<?>) {
            List<Object> out = new ArrayList<>();
            for (Object v : (Collection<?>) value) {
                if (out.size() >= 100) {
                    out.add("… (" + (((Collection<?>) value).size() - 100) + " more)");
                    break;
                }
                out.add(sanitize(v, depth + 1));
            }
            return out;
        }
        return value.getClass().getSimpleName();
    }

    private static String cut(String s, int max) {
        if (s == null || s.length() <= max) return s;
        int end = Character.isHighSurrogate(s.charAt(max - 1)) ? max - 1 : max;
        return s.substring(0, end) + "…";
    }

    static boolean isSensitiveKey(String key) {
        String k = key.toLowerCase(Locale.ROOT);
        for (String s : REDACT_KEYS) if (k.contains(s)) return true;
        return false;
    }
}
