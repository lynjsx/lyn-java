package dev.lyn;

import com.sun.net.httpserver.HttpServer;
import dev.lyn.admin.AdminPanel;
import dev.lyn.auth.LynAuth;
import dev.lyn.cache.LynCache;
import dev.lyn.db.LynDb;
import dev.lyn.env.LynEnv;
import dev.lyn.http.*;
import dev.lyn.integration.ServletAdapter;
import dev.lyn.queue.LynQueue;
import dev.lyn.runtime.BrowserRuntime;
import dev.lyn.runtime.ServerRegistry;
import dev.lyn.testing.LynAppTester;
import dev.lyn.util.Java8;

import java.io.*;
import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Regression tests for hardening round 2 (feedback/hardening-round2.md, H-36..H-53): one case per finding that needed
 * a change in lyn-java. Run the class on its own with "--all" to list every failing case instead of stopping at the first.
 */
public final class HardeningRound2Test {
    private static int assertions = 0;

    private static final Map<String, Case> CASES = new LinkedHashMap<>();
    static {
        CASES.put("loginEndsWithTheRequest", HardeningRound2Test::loginEndsWithTheRequest);
        CASES.put("unknownAssetNamesAreNotCached", HardeningRound2Test::unknownAssetNamesAreNotCached);
        CASES.put("validationIsLinear", HardeningRound2Test::validationIsLinear);
        CASES.put("hugeNumbersAreRefusedCheaply", HardeningRound2Test::hugeNumbersAreRefusedCheaply);
        CASES.put("formFieldLimitAndBadEscapes", HardeningRound2Test::formFieldLimitAndBadEscapes);
        CASES.put("rateLimitKeys", HardeningRound2Test::rateLimitKeys);
        CASES.put("adminLoginLimits", HardeningRound2Test::adminLoginLimits);
        CASES.put("adminRbacEscalation", HardeningRound2Test::adminRbacEscalation);
        CASES.put("adminConsoleNeedsAnAdminAccount", HardeningRound2Test::adminConsoleNeedsAnAdminAccount);
        CASES.put("adminDevPickerIsLocalOnly", HardeningRound2Test::adminDevPickerIsLocalOnly);
        CASES.put("adminSessionsFollowTheAccount", HardeningRound2Test::adminSessionsFollowTheAccount);
        CASES.put("signOutEverywhere", HardeningRound2Test::signOutEverywhere);
        CASES.put("permissionCacheSeesChanges", HardeningRound2Test::permissionCacheSeesChanges);
        CASES.put("inspectorHidesSecretColumns", HardeningRound2Test::inspectorHidesSecretColumns);
        CASES.put("servletJoinsRepeatedHeaders", HardeningRound2Test::servletJoinsRepeatedHeaders);
        CASES.put("logsCannotBeForged", HardeningRound2Test::logsCannotBeForged);
        CASES.put("personalResponsesAreNotShared", HardeningRound2Test::personalResponsesAreNotShared);
        CASES.put("slowClientsDoNotBlockTheServer", HardeningRound2Test::slowClientsDoNotBlockTheServer);
        CASES.put("requestFraming", HardeningRound2Test::requestFraming);
        CASES.put("outboundResponsesAreBounded", HardeningRound2Test::outboundResponsesAreBounded);
        CASES.put("redisRepliesAreBounded", HardeningRound2Test::redisRepliesAreBounded);
        CASES.put("fileCounterAcrossProcesses", HardeningRound2Test::fileCounterAcrossProcesses);
        CASES.put("sweepLeavesOthersDirectories", HardeningRound2Test::sweepLeavesOthersDirectories);
        CASES.put("queueJobsRunOnce", HardeningRound2Test::queueJobsRunOnce);
        CASES.put("limitsHoldAcrossProcesses", HardeningRound2Test::limitsHoldAcrossProcesses);
        CASES.put("jobErrorsStayOnTheServer", HardeningRound2Test::jobErrorsStayOnTheServer);
        CASES.put("otherThreadsStayOutOfATransaction", HardeningRound2Test::otherThreadsStayOutOfATransaction);
        CASES.put("newAppKeepsExistingFiles", HardeningRound2Test::newAppKeepsExistingFiles);
        CASES.put("underscoreHeadersAreOtherHeaders", HardeningRound2Test::underscoreHeadersAreOtherHeaders);
        CASES.put("guardsThatWouldBeIgnored", HardeningRound2Test::guardsThatWouldBeIgnored);
        CASES.put("layoutAndChildGuards", HardeningRound2Test::layoutAndChildGuards);
        CASES.put("guardsRunOnEveryTarget", HardeningRound2Test::guardsRunOnEveryTarget);
        CASES.put("guardsThatCannotRun", HardeningRound2Test::guardsThatCannotRun);
        CASES.put("grantsEndWithTheRequest", HardeningRound2Test::grantsEndWithTheRequest);
        CASES.put("guardArgumentsAreRead", HardeningRound2Test::guardArgumentsAreRead);
        CASES.put("startupLoginIsNotEveryones", HardeningRound2Test::startupLoginIsNotEveryones);
        CASES.put("consoleAppliesFunctionGuards", HardeningRound2Test::consoleAppliesFunctionGuards);
        CASES.put("pathsThatLookAlike", HardeningRound2Test::pathsThatLookAlike);
        CASES.put("dataIsNeverMarkupOrAnOperator", HardeningRound2Test::dataIsNeverMarkupOrAnOperator);
        CASES.put("longMultipartBoundary", HardeningRound2Test::longMultipartBoundary);
        CASES.put("oneMailRecipient", HardeningRound2Test::oneMailRecipient);
        CASES.put("styleValuesStayInTheirProperty", HardeningRound2Test::styleValuesStayInTheirProperty);
        CASES.put("attributesAreTheSameInTheBrowser", HardeningRound2Test::attributesAreTheSameInTheBrowser);
        CASES.put("htmlContentHasNoMarkers", HardeningRound2Test::htmlContentHasNoMarkers);
        CASES.put("rawHtmlHasNoMarkers", HardeningRound2Test::rawHtmlHasNoMarkers);
        CASES.put("formsDoNotStopIslands", HardeningRound2Test::formsDoNotStopIslands);
        CASES.put("htmlFromTheBrowserIsMarked", HardeningRound2Test::htmlFromTheBrowserIsMarked);
        CASES.put("htmlContentCannotReachRowHandlers", HardeningRound2Test::htmlContentCannotReachRowHandlers);
        CASES.put("navigationSwapsInOnlyPages", HardeningRound2Test::navigationSwapsInOnlyPages);
        CASES.put("clobberedZIndexStore", HardeningRound2Test::clobberedZIndexStore);
        CASES.put("dataNeverBecomesScriptText", HardeningRound2Test::dataNeverBecomesScriptText);
        CASES.put("csvExportIsNeutralised", HardeningRound2Test::csvExportIsNeutralised);
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("--all")) {
            String only = args.length > 1 ? args[1] : null;
            int failed = 0;
            for (Map.Entry<String, Case> e : CASES.entrySet()) {
                if (only != null && !only.equals(e.getKey())) continue;
                long t0 = System.nanoTime();
                try {
                    runIsolated(e.getValue());
                    System.out.println("PASS " + e.getKey() + " (" + (System.nanoTime() - t0) / 1_000_000 + " ms)");
                } catch (Throwable err) {
                    failed++;
                    System.out.println("FAIL " + e.getKey() + " (" + (System.nanoTime() - t0) / 1_000_000 + " ms): " + err);
                }
            }
            System.out.println(failed + " case(s) failed");
            System.exit(failed == 0 ? 0 : 1);
        }
        int n = runAll();
        System.out.println("HardeningRound2Test PASSED (" + n + " assertions)!");
    }

    public static int runAll() throws Exception {
        assertions = 0;
        for (Case c : CASES.values()) runIsolated(c);
        return assertions;
    }

    private interface Case { void run() throws Exception; }

    private static void runIsolated(Case c) throws Exception {
        resetAll();
        try {
            c.run();
        } finally {
            resetAll();
        }
    }

    private static void resetAll() {
        AdminRegistry.reset();
        Permissions.reset();
        LynAuth.reset();
        LynAuth.setSecret(null);
        LynDb.reset();
        LynEnv.clear();
        LynCache.reset();
        AdminPanel.clearRateLimits();
    }

    private static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError(msg);
    }

    private static void eq(Object expected, Object actual, String msg) {
        assertions++;
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(msg + " — expected <" + expected + "> but got <" + actual + ">");
        }
    }

    private interface ThrowingRunnable { void run() throws Exception; }

    private static void withEnv(String content, ThrowingRunnable body) throws Exception {
        Path envFile = Files.createTempFile("lynj-hard2-env-", ".env");
        Java8.writeString(envFile, content);
        LynEnv.load(envFile, true);
        try { body.run(); } finally { LynEnv.clear(); Files.deleteIfExists(envFile); }
    }

    private static Path project(String lynJson, String... files) throws IOException {
        Path tmp = Files.createTempDirectory("lynj-hard2-");
        Files.createDirectories(tmp.resolve("ui/pages"));
        Files.createDirectories(tmp.resolve("ui/api"));
        Files.createDirectories(tmp.resolve("public"));
        Java8.writeString(tmp.resolve("lyn.json"), lynJson);
        for (int i = 0; i + 1 < files.length; i += 2) {
            Path p = tmp.resolve(files[i]);
            Files.createDirectories(p.getParent());
            Java8.writeString(p, files[i + 1]);
        }
        return tmp;
    }

    private static final String PROD = "{\"navigation\":\"mpa\",\"dev\":false,\"studio\":false}";
    private static final String HOME = "public LynNode Home() { return (<h1>Hi</h1>); }";

    /** A component with a button per call: only functions some browser code calls are reachable on /_lyn/rpc. */
    private static String callers(String... calls) {
        StringBuilder sb = new StringBuilder("\npublic LynNode Callers() { return (<div>");
        for (String c : calls) sb.append("<button onClick={() -> { ").append(c).append("; }}>go</button>");
        return sb.append("</div>); }\n").toString();
    }

    private static LynRequest req(String method, String path, String query, Map<String, String> headers, String body, String ip) {
        return new LynRequest(method, path, query, headers, body == null ? null : body.getBytes(StandardCharsets.UTF_8), ip);
    }

    private static Map<String, String> headers(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    private static Map<String, String> rpcHeaders() {
        return headers("Content-Type", "application/json", "X-Lyn-Rpc", "1", "Host", "app.example");
    }

    /** Runs body on its own thread and fails when it takes longer than limitMs (the thread is then abandoned). */
    @SuppressWarnings("deprecation")
    private static void within(long limitMs, String what, ThrowingRunnable body) throws Exception {
        final Throwable[] err = new Throwable[1];
        Thread t = new Thread(() -> {
            try { body.run(); } catch (Throwable e) { err[0] = e; }
        }, "hard2-" + what);
        t.setDaemon(true);
        t.start();
        t.join(limitMs);
        ok(!t.isAlive(), what + " took more than " + limitMs + " ms");
        if (err[0] instanceof Exception) throw (Exception) err[0];
        if (err[0] instanceof Error) throw (Error) err[0];
    }

    private static String repeat(char c, int n) {
        char[] a = new char[n];
        Arrays.fill(a, c);
        return new String(a);
    }

    private static String captureStderr(ThrowingRunnable body) throws Exception {
        PrintStream old = System.err;
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        System.setErr(new PrintStream(buf, true, "UTF-8"));
        try { body.run(); } finally { System.setErr(old); }
        return new String(buf.toByteArray(), StandardCharsets.UTF_8);
    }

    // ---------------------------------------------------------------------------------------------
    // Identity (H-53, H-47)

    /** LynAuth.login() in one request must not sign in the next request the same pooled thread serves. */
    private static void loginEndsWithTheRequest() throws Exception {
        Path dir = project(PROD,
            "ui/pages/index.lynj", "public LynNode Home() { return (<p>{Page.title()}</p>); }",
            "ui/api/auth.lynj", String.join("\n",
                "import dev.lyn.auth.LynAuth;",
                "@Route(value = \"/api/signin\", methods = {\"POST\"})",
                "public Map<String, Object> signin() { LynAuth.login(mapOf(\"id\", 7, \"name\", \"Alice\", \"role\", \"admin\")); return mapOf(\"ok\", LynAuth.check()); }",
                "@Auth",
                "public String secretNote() { return \"only for \" + get(LynAuth.user(), \"name\"); }",
                "@Route(\"/api/where\")",
                "public Map<String, Object> where() { return mapOf(\"path\", Page.path(), \"q\", Page.query(\"token\")); }",
                "@Route(\"/page\")",
                "public LynNode Other() { return (<p>x</p>); }") + callers("secretNote()"));
        LynApp app = LynApp.fromDir(dir);
        String call = "{\"fn\":\"secretNote\",\"args\":[]}";
        eq(401, app.handle(req("POST", "/_lyn/rpc", "", rpcHeaders(), call, "203.0.113.1")).status, "A guest is refused before anyone signs in");
        LynResponse in = app.handle(req("POST", "/api/signin", "", headers("Host", "app.example"), "", "203.0.113.1"));
        ok(in.body().contains("true"), "login() holds for the rest of its own request");
        LynResponse next = app.handle(req("POST", "/_lyn/rpc", "", rpcHeaders(), call, "198.51.100.9"));
        eq(401, next.status, "The next (anonymous) request on the same thread is still a guest, not Alice: " + next.body());

        // An identity the host set around handle() (Spring filter, test) survives it
        LynAuth.login(Java8.linkedMap("id", 1, "name", "Host"));
        eq(200, app.handle(req("POST", "/_lyn/rpc", "", rpcHeaders(), call, "198.51.100.9")).status, "A user set by the embedding app is used");
        ok(LynAuth.check(), "...and is still set afterwards");
        LynAuth.logout();

        // The same for Page: an endpoint must not see the previous request's path and query
        app.handle(req("GET", "/page", "token=previous-visitor", headers("Host", "app.example"), null, "203.0.113.1"));
        LynResponse where = app.handle(req("GET", "/api/where", "", headers("Host", "app.example"), null, "198.51.100.9"));
        ok(!where.body().contains("previous-visitor"), "Page.query() in an endpoint doesn't show the previous visitor's query: " + where.body());
    }

    // ---------------------------------------------------------------------------------------------
    // Cost of hostile input (H-36)

    private static void unknownAssetNamesAreNotCached() throws Exception {
        LynApp app = LynApp.fromDir(project(PROD, "ui/pages/index.lynj", HOME));
        Field f = null;
        for (Field x : BrowserRuntime.class.getDeclaredFields()) if (x.getName().equals("ASSET_CACHE")) f = x;
        ok(f != null, "BrowserRuntime.ASSET_CACHE exists");
        f.setAccessible(true);
        Map<?, ?> cache = (Map<?, ?>) f.get(null);
        int before = cache.size();
        for (int i = 0; i < 200; i++) {
            eq(404, app.handle(req("GET", "/_lyn/assets/nope" + i + ".js", "", headers(), null, "203.0.113.1")).status, "Unknown asset");
        }
        ok(cache.size() - before < 10, "200 made-up asset names left " + (cache.size() - before) + " entries in the asset cache for good");
        eq(200, app.handle(req("GET", "/_lyn/assets/lyn.js", "", headers(), null, "203.0.113.1")).status, "Real assets are served");
    }

    private static final class Probe extends dev.lyn.runtime.LynBase {
        static String attr(String name, Object val) { return _renderAttr(name, val); }
        static String css(String value) { return attr("style", Java8.linkedMap("a", value)).replaceAll("^ style=\"a: |\"$", "").replaceAll("&[a-z#0-9]+;", "_"); }
        static Map<String, Object> errors(Map<String, Object> data, Map<String, String> rules) {
            try {
                validate(data, rules);
                return null;
            } catch (LynErrors.ValidationError e) {
                return e.errors;
            }
        }
    }

    private static void validationIsLinear() throws Exception {
        String evil = "a@" + repeat('.', 900_000) + " ";
        within(3000, "validate(email) on 900 KB", () ->
            ok(Probe.errors(Java8.linkedMap("e", evil), Java8.stringMap("e", "email")) != null, "Not an email address"));
        String digits = repeat('1', 900_000) + "x";
        within(3000, "validate(numeric) on 900 KB", () ->
            ok(Probe.errors(Java8.linkedMap("n", digits), Java8.stringMap("n", "numeric")) != null, "Not a number"));
        for (String good : new String[] { "ada@example.com", "a.b+c@sub.example.co.uk", "x@y.z", "ü@exämple.de", "a@b..c" }) {
            eq(null, Probe.errors(Java8.linkedMap("e", good), Java8.stringMap("e", "email")), good + " is still accepted");
        }
        for (String bad : new String[] { "a@b", "@b.c", "a@", "a@b.", "a@.c", "a b@c.d", "a@b@c.d", "a@b.c\n", "plain", repeat('a', 400) + "@b.c" }) {
            ok(Probe.errors(Java8.linkedMap("e", bad), Java8.stringMap("e", "email")) != null, bad + " is refused");
        }
        for (String good : new String[] { "1", "-1", "1.", "1.5", ".5", "-.5", "1e3", "1.5E-3", " 2 " }) {
            eq(null, Probe.errors(Java8.linkedMap("n", good), Java8.stringMap("n", "numeric")), good + " is numeric");
        }
        for (String bad : new String[] { "1.2.3", ".", "1e", "--1", "0x1", "1d" }) {
            ok(Probe.errors(Java8.linkedMap("n", bad), Java8.stringMap("n", "numeric")) != null, bad + " is not numeric");
        }
    }

    private static Object coerceError(Object raw, Class<?> type) {
        try {
            return ServerRegistry.coerce(raw, type, "n");
        } catch (LynErrors.HttpError e) {
            return e.status;
        }
    }

    private static void hugeNumbersAreRefusedCheaply() throws Exception {
        LynApp app = LynApp.fromDir(project(PROD, "ui/pages/index.lynj", HOME,
            "ui/api/fns.lynj", "public String page(int n) { return \"p\" + n; }" + callers("page(1)")));
        // 10 characters in an RPC call ask BigDecimal for 64 million digits (18 s of CPU)
        within(3000, "An int parameter given \"1e64000000\"", () ->
            eq(400, app.handle(req("POST", "/_lyn/rpc", "", rpcHeaders(), "{\"fn\":\"page\",\"args\":[\"1e64000000\"]}", "203.0.113.1")).status,
                "1e64000000 is not an int"));
        within(3000, "An int parameter given 900,000 digits", () -> eq(400, coerceError(repeat('9', 900_000), int.class), "900,000 digits are not an int"));
        within(3000, "BigInteger 1e999999999", () -> eq(400, coerceError("1e999999999", java.math.BigInteger.class), "Refused for BigInteger"));
        within(3000, "BigDecimal 1e999999999", () -> eq(400, coerceError("1e999999999", java.math.BigDecimal.class),
            "Refused for BigDecimal (toPlainString(), add() and SQL would expand it)"));
        eq(1000, ServerRegistry.coerce("1e3", int.class), "Whole numbers in exponent form still work");
        eq(5, ServerRegistry.coerce("5.0", int.class), "5.0 is whole");
        eq(Long.MIN_VALUE, ServerRegistry.coerce(String.valueOf(Long.MIN_VALUE), long.class), "Long.MIN_VALUE");
        eq(new java.math.BigDecimal("12345678901234567890.123456789"),
            ServerRegistry.coerce("12345678901234567890.123456789", java.math.BigDecimal.class), "Precise decimals still work");
        eq(400, coerceError("1.5", int.class), "Fractions are refused");
    }

    private static void formFieldLimitAndBadEscapes() throws Exception {
        LynApp app = LynApp.fromDir(project(PROD, "ui/pages/index.lynj", HOME,
            "ui/api/fns.lynj", String.join("\n",
                "@Route(value = \"/api/form\", methods = {\"GET\", \"POST\"})",
                "public Map<String, Object> form(String q) { return mapOf(\"q\", q); }")));
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 200_000; i++) many.append('k').append(i).append("&");
        Map<String, String> form = headers("Content-Type", "application/x-www-form-urlencoded", "Host", "app.example");
        eq(400, app.handle(req("POST", "/api/form", "", form, many.toString(), "203.0.113.1")).status,
            "200,000 form fields are refused instead of becoming 200,000 map entries");
        StringBuilder some = new StringBuilder("q=x");
        for (int i = 0; i < 5000; i++) some.append("&k").append(i).append("=1");
        eq(200, app.handle(req("POST", "/api/form", "", form, some.toString(), "203.0.113.1")).status, "5,000 fields are fine");
        eq(200, app.handle(req("POST", "/api/form", "", headers("Content-Type", "application/json", "Host", "app.example"),
            "{\"text\":\"" + many.substring(0, 600_000) + "\"}", "203.0.113.1")).status, "A JSON text full of '&' is not a form");
        String log = captureStderr(() -> {
            LynResponse r = app.handle(req("GET", "/api/form", "q=%zz", headers("Host", "app.example"), null, "203.0.113.1"));
            eq(200, r.status, "A malformed escape (?q=%zz) is the visitor's typo, not a server error");
            eq("%zz", LynRequestJson(r).get("q"), "It is read literally");
        });
        eq("", log, "...and writes no stack trace to the log");
        eq("a b/ü%", new LynRequest("GET", "/", "q=a+b%2F%C3%BC%", null, null, null).query("q"), "Valid escapes decode as before");
    }

    private static Map<String, Object> LynRequestJson(LynResponse r) { return dev.lyn.json.LynJson.parseObject(r.body()); }

    // ---------------------------------------------------------------------------------------------
    // Rate limits (H-49, H-45)

    private static void rateLimitKeys() throws Exception {
        LynApp app = LynApp.fromDir(project(PROD, "ui/pages/index.lynj", HOME,
            "ui/api/fns.lynj", "@RateLimit(max = 3, per = 60)\npublic String code(String n) { return \"c\" + n; }" + callers("code(\"1\")")));
        int allowed = 0;
        for (int i = 0; i < 12; i++) {
            String args = i % 2 == 0 ? "[\"1\"]" : "{\"n\":\"1\"}";
            if (app.handle(req("POST", "/_lyn/rpc", "", rpcHeaders(), "{\"fn\":\"code\",\"args\":" + args + "}", "203.0.113.1")).status == 200) allowed++;
        }
        eq(3, allowed, "@RateLimit(max = 3) counts positional and named arguments together");

        allowed = 0;
        for (int i = 0; i < 12; i++) {
            String ip = "2001:db8:1:2:" + Integer.toHexString(i + 1) + "::1";
            if (app.handle(req("POST", "/_lyn/rpc", "", rpcHeaders(), "{\"fn\":\"code\",\"args\":[\"1\"]}", ip)).status == 200) allowed++;
        }
        eq(3, allowed, "One IPv6 /64 (what a single customer gets) is one client");
        eq(200, app.handle(req("POST", "/_lyn/rpc", "", rpcHeaders(), "{\"fn\":\"code\",\"args\":[\"1\"]}", "2001:db8:1:3::1")).status,
            "Another /64 has its own bucket");
    }

    private static final String SECRET32 = "0123456789abcdef0123456789abcdef";
    private static final Map<String, String> ADMIN_JSON =
        Java8.mapOf("X-Lyn-Admin", "1", "Content-Type", "application/json", "Host", "localhost:8084");

    private static LynResponse admin(LynApp app, String method, String path, String cookie, String body, String ip) {
        Map<String, String> h = new LinkedHashMap<>(ADMIN_JSON);
        if (cookie != null) h.put("Cookie", cookie);
        String q = "";
        int i = path.indexOf('?');
        if (i >= 0) { q = path.substring(i + 1); path = path.substring(0, i); }
        return app.handle(req(method, "/_lyn/admin/api/" + path, q, h, body, ip));
    }

    private static String cookieOf(LynResponse r) {
        String c = r.header("Set-Cookie");
        ok(c != null, "A session cookie is set: " + r.status + " " + r.body());
        return c.substring(0, c.indexOf(';'));
    }

    private static Map<String, Object> user(int id, String name, String role, String password) {
        return Java8.linkedMap("id", id, "name", name, "email", name + "@acme.test", "role", role,
            "password", LynAuth.hashPassword(password, 1_000));
    }

    /** A valid account must not be a way to reset the limit, and one account is limited across addresses. */
    private static void adminLoginLimits() throws Exception {
        LynAuth.setSecret(SECRET32);
        LynApp app = LynApp.fromDir(project("{\"dev\":false,\"studio\":false}", "ui/pages/index.lynj", HOME));
        app.admin(AdminPanel.config().authenticate((id, pw, r) -> pw.equals("right-" + id)
            ? Java8.linkedMap("id", id, "name", id, "role", "admin") : null));

        int guesses = 0;
        for (int i = 0; i < 60; i++) {
            if (i % 5 == 4) admin(app, "POST", "login", null, "{\"username\":\"mallory\",\"password\":\"right-mallory\"}", "203.0.113.1");
            else if (admin(app, "POST", "login", null, "{\"username\":\"alice\",\"password\":\"guess" + i + "\"}", "203.0.113.1").status == 401) guesses++;
        }
        ok(guesses <= 10, "Signing in to one's own account between guesses must not reset the limit (" + guesses + " guesses got through in a minute)");

        AdminPanel.clearRateLimits();
        eq(200, admin(app, "POST", "login", null, "{\"username\":\"alice\",\"password\":\"right-alice\"}", "192.0.2.10").status, "Alice signs in from her own address");
        guesses = 0;
        for (int i = 0; i < 200; i++) {
            if (admin(app, "POST", "login", null, "{\"username\":\"alice\",\"password\":\"guess" + i + "\"}", "198.51.100." + i).status == 401) guesses++;
        }
        ok(guesses <= 50, "One account is limited across many addresses too (" + guesses + " of 200 guesses got through)");
        eq(200, admin(app, "POST", "login", null, "{\"username\":\"alice\",\"password\":\"right-alice\"}", "192.0.2.10").status,
            "The attack doesn't lock Alice out from an address she has signed in from");
        eq(401, admin(app, "POST", "login", null, "{\"username\":\"bob\",\"password\":\"x\"}", "198.51.100.1").status, "Other accounts are not affected");
    }

    // ---------------------------------------------------------------------------------------------
    // Admin Console & RBAC (H-45, H-53)

    private static void adminRbacEscalation() throws Exception {
        LynAuth.setSecret(SECRET32);
        Permissions.createRole("Support", "support", "", Arrays.asList("admin.access", "tickets.view"));
        Permissions.createRole("Manager", "manager", "", Arrays.asList("admin.access", "admin.rbac", "tickets.*"));
        int owner = ((Number) Permissions.createRole("Owner", "owner", "", Arrays.asList("*")).get("id")).intValue();
        LynAuth.registerUsers(Arrays.asList(user(1, "sue", "support", "pw"), user(2, "max", "manager", "pw"), user(3, "olga", "owner", "pw")));
        LynApp app = LynApp.fromDir(project("{\"dev\":false,\"studio\":false}", "ui/pages/index.lynj", HOME));
        app.admin(AdminPanel.config().ability("admin.access"));
        String sue = cookieOf(admin(app, "POST", "login", null, "{\"email\":\"sue@acme.test\",\"password\":\"pw\"}", "203.0.113.1"));
        String max = cookieOf(admin(app, "POST", "login", null, "{\"email\":\"max@acme.test\",\"password\":\"pw\"}", "203.0.113.1"));
        String olga = cookieOf(admin(app, "POST", "login", null, "{\"email\":\"olga@acme.test\",\"password\":\"pw\"}", "203.0.113.1"));

        int support = 0, manager = 0;
        for (Map<String, Object> r : Permissions.listRoles()) {
            if ("support".equals(r.get("slug"))) support = ((Number) r.get("id")).intValue();
            if ("manager".equals(r.get("slug"))) manager = ((Number) r.get("id")).intValue();
        }
        eq(200, admin(app, "GET", "schema", sue, null, "203.0.113.1").status, "Support can open the console");
        LynResponse grab = admin(app, "POST", "rbac/roles", sue, "{\"id\":" + support + ",\"name\":\"Support\",\"permissions\":[\"*\"]}", "203.0.113.1");
        eq(403, grab.status, "A console user without admin.rbac can't rewrite their own role to '*'");
        ok(!Permissions.allowed("users.delete", Java8.linkedMap("id", 1, "role", "support")), "...and gained nothing");
        eq(403, admin(app, "POST", "rbac/groups", sue, "{\"name\":\"G\",\"roleIds\":[" + owner + "],\"memberIds\":[\"1\"]}", "203.0.113.1").status,
            "...nor put themselves in a group with the owner role");
        eq(403, admin(app, "DELETE", "rbac/permissions", sue, "{\"key\":\"tickets.view\"}", "203.0.113.1").status, "...nor delete permission objects");
        eq(403, admin(app, "DELETE", "rbac/roles", sue, "{\"id\":" + owner + "}", "203.0.113.1").status, "...nor delete the owner role");
        eq(403, admin(app, "GET", "rbac", sue, null, "203.0.113.1").status, "...nor list every user and role");
        eq(403, admin(app, "GET", "rbac/inspect?userId=3", sue, null, "203.0.113.1").status, "...nor inspect other accounts");

        // admin.rbac: only up to one's own permissions
        eq(200, admin(app, "GET", "rbac", max, null, "203.0.113.1").status, "A manager sees the RBAC tab");
        eq(200, admin(app, "POST", "rbac/roles", max, "{\"name\":\"Triage\",\"permissions\":[\"tickets.view\",\"tickets.close\"]}", "203.0.113.1").status,
            "A manager creates a role inside their own permissions");
        eq(403, admin(app, "POST", "rbac/roles", max, "{\"name\":\"Boss\",\"permissions\":[\"*\"]}", "203.0.113.1").status, "...but can't grant '*'");
        eq(403, admin(app, "POST", "rbac/roles", max, "{\"name\":\"Boss\",\"permissions\":[\"billing.refund\"]}", "203.0.113.1").status, "...or one they don't hold");
        eq(403, admin(app, "POST", "rbac/roles", max, "{\"id\":" + manager + ",\"name\":\"Manager\",\"permissions\":[\"billing.*\"]}", "203.0.113.1").status, "...to themselves either");
        eq(403, admin(app, "POST", "rbac/roles", max, "{\"id\":" + owner + ",\"name\":\"Owner\",\"permissions\":[\"tickets.view\"]}", "203.0.113.1").status,
            "...or strip the owner role");
        eq(403, admin(app, "POST", "rbac/groups", max, "{\"name\":\"G\",\"roleIds\":[" + owner + "],\"memberIds\":[\"2\"]}", "203.0.113.1").status,
            "...or join a group that has it");
        eq(200, admin(app, "POST", "rbac/groups", max, "{\"name\":\"Desk\",\"roleIds\":[" + support + "],\"memberIds\":[\"1\"]}", "203.0.113.1").status,
            "...while groups with lesser roles are fine");
        int ownerGroup = ((Number) Permissions.createUserGroup("Owners", "owners", "", Arrays.asList(owner), Arrays.asList("3")).get("id")).intValue();
        eq(403, admin(app, "POST", "rbac/groups", max, "{\"id\":" + ownerGroup + ",\"name\":\"Owners\",\"roleIds\":[],\"memberIds\":[\"2\"]}", "203.0.113.1").status,
            "...and a group that holds the owner role can't be edited");
        eq(403, admin(app, "DELETE", "rbac/groups", max, "{\"id\":" + ownerGroup + "}", "203.0.113.1").status, "...or deleted");
        eq(403, admin(app, "DELETE", "rbac/permissions", max, "{\"key\":\"billing.refund\"}", "203.0.113.1").status, "...nor permissions they don't hold");
        eq(200, admin(app, "POST", "rbac/roles", olga, "{\"name\":\"Boss\",\"permissions\":[\"*\"]}", "203.0.113.1").status, "A full admin still can");
    }

    /** With a users table and no ability configured, a correct password used to be enough, whatever the role. */
    private static void adminConsoleNeedsAnAdminAccount() throws Exception {
        LynAuth.setSecret(SECRET32);
        LynAuth.registerUsers(Arrays.asList(user(1, "mia", "member", "pw"), user(2, "ann", "admin", "pw")));
        LynApp app = LynApp.fromDir(project("{\"dev\":true,\"studio\":false}", "ui/pages/index.lynj", HOME));
        LynResponse mia = admin(app, "POST", "login", null, "{\"email\":\"mia@acme.test\",\"password\":\"pw\"}", "127.0.0.1");
        eq(403, mia.status, "A member's password doesn't open the Admin Console: " + mia.body());
        String ann = cookieOf(admin(app, "POST", "login", null, "{\"email\":\"ann@acme.test\",\"password\":\"pw\"}", "127.0.0.1"));
        eq(200, admin(app, "GET", "schema", ann, null, "127.0.0.1").status, "An admin's does");
        // With nothing configured a dev server's console is this computer's: nobody else on the network gets to guess passwords
        for (String path : new String[] { "login", "dev-login", "logout" }) {
            eq(403, admin(app, "POST", path, null, "{\"email\":\"ann@acme.test\",\"password\":\"pw\",\"id\":2}", "203.0.113.1").status, path + " from another computer");
        }
        eq(403, admin(app, "GET", "schema", ann, null, "203.0.113.1").status, "Nor does an admin's session work there");
        eq(403, app.handle(req("GET", "/_lyn/admin/login", "", ADMIN_JSON, null, "203.0.113.1")).status, "Nor is the sign-in page shown");
        app.admin(AdminPanel.config().ability("admin.access"));
        LynAuth.defineGate("admin.access", u -> true);
        eq(200, admin(app, "POST", "login", null, "{\"email\":\"ann@acme.test\",\"password\":\"pw\"}", "203.0.113.1").status, "With an ability configured they can sign in");
    }

    private static void adminDevPickerIsLocalOnly() throws Exception {
        Path dir = project("{\"dev\":true,\"studio\":false}", "ui/pages/index.lynj", HOME);
        LynAuth.registerUsers(Arrays.asList(user(1, "ann", "admin", "pw")));
        String pick = "{\"id\":\"1\"}";
        // A tunnel's name in the allowed hosts opens the console's sign-in page to it, not the console
        for (String env : new String[] { "LYN_ADMIN_PASSWORD=dev-admin-pass\n", "LYN_ADMIN_PASSWORD=dev-admin-pass\nLYN_ADMIN_HOSTS=demo.tunnel.example,rebind.evil.example\n",
            "LYN_ADMIN_HOSTS=demo.tunnel.example,rebind.evil.example\n", "" }) withEnv(env, () -> {
            LynApp app = LynApp.fromDir(dir);
            LynResponse tunnel = app.handle(req("POST", "/_lyn/admin/api/dev-login", "",
                headers("X-Lyn-Admin", "1", "Content-Type", "application/json", "Host", "demo.tunnel.example", "X-Forwarded-For", "198.51.100.4"), pick, "127.0.0.1"));
            eq(403, tunnel.status, "The quick picker doesn't sign visitors in through a proxy or tunnel on this machine");
            LynResponse rebind = app.handle(req("POST", "/_lyn/admin/api/dev-login", "",
                headers("X-Lyn-Admin", "1", "Content-Type", "application/json", "Host", "rebind.evil.example:8084", "Origin", "http://rebind.evil.example:8084"), pick, "127.0.0.1"));
            eq(403, rebind.status, "...nor a page that rebound its own name to 127.0.0.1");
            LynResponse page = app.handle(req("GET", "/_lyn/admin/login", "", headers("Host", "demo.tunnel.example", "X-Forwarded-For", "198.51.100.4"), null, "127.0.0.1"));
            ok(!page.body().contains("ann@acme.test"), "...nor lists the admin accounts there");
            for (String proxy : new String[] { "Forwarded", "X-Forwarded-For", "X-Forwarded-Host", "X-Real-IP", "CF-Connecting-IP", "True-Client-IP" }) {
                Map<String, String> h = new LinkedHashMap<>(ADMIN_JSON);
                h.put(proxy, "198.51.100.4");
                eq(403, app.handle(req("POST", "/_lyn/admin/api/dev-login", "", h, pick, "127.0.0.1")).status, "...nor a request with " + proxy + ", whatever its Host says");
            }
            LynResponse local = app.handle(req("POST", "/_lyn/admin/api/dev-login", "", ADMIN_JSON, pick, "127.0.0.1"));
            boolean password = env.contains("PASSWORD");
            eq(password ? 403 : 200, local.status, "On localhost it works while there is no admin password (" + env + "): " + local.body());
            LynResponse foreign = app.handle(req("GET", "/_lyn/admin/api/schema", "", headers("X-Lyn-Admin", "1", "Host", "elsewhere.example"), null, "127.0.0.1"));
            eq(403, foreign.status, "A name that isn't allowed gets no answer, with an admin password or without");
            ok(foreign.body().contains("does not answer to Host 'elsewhere.example'"), foreign.body());
        });
        // Whatever else says who may come in switches it off too
        for (AdminPanel.Config c : new AdminPanel.Config[] { AdminPanel.config().guard(r -> true), AdminPanel.config().ability("admin"), AdminPanel.config().authenticate((id, pw, r) -> null) }) {
            LynApp app = LynApp.fromDir(dir);
            app.admin(c.allowLoopbackDev(true));
            eq(403, app.handle(req("POST", "/_lyn/admin/api/dev-login", "", ADMIN_JSON, pick, "127.0.0.1")).status, "No quick sign-in next to a guard, ability or authenticator");
        }
        // A quick sign-in is worth what the account is worth now
        LynApp app = LynApp.fromDir(dir);
        String cookie = cookieOf(app.handle(req("POST", "/_lyn/admin/api/dev-login", "", ADMIN_JSON, pick, "127.0.0.1")));
        Map<String, String> h = new LinkedHashMap<>(ADMIN_JSON);
        h.put("Cookie", cookie);
        eq(200, app.handle(req("GET", "/_lyn/admin/api/schema", "", h, null, "127.0.0.1")).status, "signed in");
        eq(403, app.handle(req("GET", "/_lyn/admin/api/schema", "", h, null, "203.0.113.7")).status, "but not from another computer");
        LynAuth.registerUsers(Arrays.asList(user(1, "ann", "member", "pw")));
        eq(401, app.handle(req("GET", "/_lyn/admin/api/schema", "", h, null, "127.0.0.1")).status, "nor after the account was demoted");
        LynAuth.registerUsers(Arrays.asList(user(2, "bea", "admin", "pw")));
        eq(401, app.handle(req("GET", "/_lyn/admin/api/schema", "", h, null, "127.0.0.1")).status, "or deleted");
    }

    private static void adminSessionsFollowTheAccount() throws Exception {
        LynAuth.setSecret(SECRET32);
        Path dir = project("{\"dev\":true,\"studio\":false}", "ui/pages/index.lynj", HOME);
        LynDb.connect(dir.resolve("app.sqlite").toAbsolutePath().toString());
        LynDb.connection().execute("CREATE TABLE users (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, email TEXT UNIQUE, role TEXT, password TEXT)");
        for (String n : new String[] { "ann", "bea", "cat" }) {
            LynDb.table("users").insert(Java8.linkedMap("name", n, "email", n + "@acme.test", "role", "admin", "password", LynAuth.hashPassword("pw", LynAuth.DEFAULT_ITERATIONS)));
        }
        LynApp app = LynApp.fromDir(dir);
        Map<String, String> c = new LinkedHashMap<>();
        for (String n : new String[] { "ann", "bea", "cat" }) {
            c.put(n, cookieOf(admin(app, "POST", "login", null, "{\"email\":\"" + n + "@acme.test\",\"password\":\"pw\"}", "127.0.0.1")));
            eq(200, admin(app, "GET", "schema", c.get(n), null, "127.0.0.1").status, n + " is signed in");
        }
        LynDb.table("users").where("email", "ann@acme.test").update(Java8.linkedMap("password", LynAuth.hashPassword("new", 1_000)));
        eq(401, admin(app, "GET", "schema", c.get("ann"), null, "127.0.0.1").status, "Changing the password ends the admin sessions made with the old one");
        LynDb.table("users").where("email", "bea@acme.test").update(Java8.linkedMap("role", "member"));
        int bea = admin(app, "GET", "schema", c.get("bea"), null, "127.0.0.1").status;
        ok(bea == 401 || bea == 403, "A demoted admin loses the console at once, not 8 hours later (got " + bea + ")");
        LynDb.table("users").where("email", "cat@acme.test").delete();
        eq(401, admin(app, "GET", "schema", c.get("cat"), null, "127.0.0.1").status, "So does a deleted account");
    }

    /** revokeUserTokens: every token of one user, on every node that shares the store; later tokens work. */
    private static void signOutEverywhere() throws Exception {
        LynAuth.setSecret(SECRET32);
        for (LynAuth.RevocationStore store : new LynAuth.RevocationStore[] {
                new LynAuth.MemoryRevocationStore(), new LynAuth.CacheRevocationStore(new LynCache.MemoryStore()),
                new LynAuth.CacheRevocationStore(new LynCache.FileStore(Files.createTempDirectory("lynj-hard2-rev-"))) }) {
            LynAuth.useRevocationStore(store);
            String phone = LynAuth.encodeSession(Java8.linkedMap("id", 7), 600);
            String laptop = LynAuth.encodeSession(Java8.linkedMap("id", 7), 600);
            String reset = LynAuth.signToken("password-reset", Java8.linkedMap("id", "7"), 600);
            String other = LynAuth.encodeSession(Java8.linkedMap("id", 8), 600);
            LynAuth.revokeUserTokens(7, 600);
            String fresh = LynAuth.encodeSession(Java8.linkedMap("id", 7), 600);
            ok(LynAuth.decodeSession(phone) == null && LynAuth.decodeSession(laptop) == null && LynAuth.verifyToken("password-reset", reset) == null,
                "Every token of user 7 is revoked");
            ok(LynAuth.decodeSession(other) != null, "User 8 stays signed in");
            ok(LynAuth.decodeSession(fresh) != null, "A session made right afterwards works");
            LynAuth.revokeToken(fresh);
            eq(null, LynAuth.decodeSession(fresh), "Single tokens are revoked as before");
        }
        // A file of the list that is damaged, or that this user may not read, doesn't make a token good again
        Path dir = Files.createTempDirectory("lynj-hard2-rev-");
        LynAuth.useRevocationStore(new LynAuth.CacheRevocationStore(new LynCache.FileStore(dir)));
        String one = LynAuth.encodeSession(Java8.linkedMap("id", 7), 600), all = LynAuth.encodeSession(Java8.linkedMap("id", 8), 600);
        String other = LynAuth.encodeSession(Java8.linkedMap("id", 9), 600);
        LynAuth.revokeToken(one);
        LynAuth.revokeUserTokens(8, 600);
        List<Path> files = new ArrayList<>();
        try (DirectoryStream<Path> found = Files.newDirectoryStream(dir, "*.cache")) { for (Path p : found) files.add(p); }
        eq(2, files.size(), "One file for each");
        for (String damage : new String[] { "", "{", "[]", "{\"exp\":null}", "{\"val\":\"x\"}", null }) {
            for (Path p : files) {
                if (damage != null) Files.write(p, damage.getBytes(StandardCharsets.UTF_8));
                else ok(p.toFile().setReadable(false), "(whoever runs as root can read it all the same)");
            }
            ok(LynAuth.decodeSession(one) == null && LynAuth.decodeSession(all) == null, "Taken back, with a file that can't be read: " + damage);
            ok(LynAuth.decodeSession(other) != null, "Of whom nothing was taken back: " + damage);
        }
        // An entry that has expired refuses nobody, also where its file can't be deleted
        new LynCache.FileStore(dir).put("lyn:revoked-sub:9", Long.MAX_VALUE, -1);
        boolean locked = dir.toFile().setWritable(false);
        ok(LynAuth.decodeSession(other) != null, "An expired entry");
        if (locked) dir.toFile().setWritable(true);
        LynAuth.revokeUserTokens(8, 600);
        ok(LynAuth.decodeSession(LynAuth.encodeSession(Java8.linkedMap("id", 8), 600)) != null, "Taken back anew, the file is whole again");
        LynAuth.useRevocationStore(new LynAuth.RevocationStore() {
            @Override public void revoke(String jti, long exp) {}
            @Override public boolean isRevoked(String jti) { return false; }
        });
        try {
            LynAuth.revokeUserTokens(7, 600);
            ok(false, "A custom store that can't do this must say so, not ignore it");
        } catch (UnsupportedOperationException expected) {
            ok(true, "It says so");
        }
    }

    private static void permissionCacheSeesChanges() throws Exception {
        ok(Permissions.allowed("posts.edit", Java8.linkedMap("id", 5, "role", "", "permissions", Arrays.asList("posts.edit"))), "Inline permission granted");
        ok(!Permissions.allowed("posts.edit", Java8.linkedMap("id", 5, "role", "", "permissions", Collections.emptyList())),
            "The same user without the inline permission is refused (the cache keyed on id and role only)");

        Path dir = Files.createTempDirectory("lynj-hard2-perm-");
        String db = dir.resolve("app.sqlite").toAbsolutePath().toString();
        LynDb.connect(db);
        int id = ((Number) Permissions.createRole("Editor", "editor", "", Arrays.asList("posts.edit")).get("id")).intValue();
        Map<String, Object> u = Java8.linkedMap("id", 9, "role", "editor");
        ok(Permissions.allowed("posts.edit", u), "Editor may edit");
        // Another app node (or a SQL console) takes the permission away
        Process p = new ProcessBuilder("sqlite3", db, "DELETE FROM lyn_role_permissions WHERE role_id = " + id).redirectErrorStream(true).start();
        p.getOutputStream().close();
        Java8.readAllBytes(p.getInputStream());
        eq(0, p.waitFor(), "sqlite3 ran");
        long until = System.currentTimeMillis() + 8_000;
        boolean still = true;
        while (still && System.currentTimeMillis() < until) {
            Thread.sleep(250);
            still = Permissions.allowed("posts.edit", u);
        }
        ok(!still, "A permission another process removed stops working within seconds, not at the next restart");
    }

    private static void inspectorHidesSecretColumns() throws Exception {
        LynDb.connect(Files.createTempDirectory("lynj-hard2-insp-").resolve("app.sqlite").toAbsolutePath().toString());
        LynDb.connection().execute("CREATE TABLE users (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, email TEXT, role TEXT, password TEXT, api_token TEXT, totp_secret TEXT)");
        LynDb.table("users").insert(Java8.linkedMap("name", "Ann", "email", "ann@acme.test", "role", "admin", "password", "x",
            "api_token", "tok_live_123", "totp_secret", "JBSWY3DP"));
        String out = dev.lyn.json.LynJson.stringify(Permissions.inspectUser(1));
        ok(out.contains("ann@acme.test"), "The inspector names the user");
        ok(!out.contains("tok_live_123") && !out.contains("JBSWY3DP"), "The access inspector doesn't hand out token and TOTP columns: " + out);
    }

    // ---------------------------------------------------------------------------------------------
    // HTTP (H-37, H-39, H-40)

    public static final class FakeServletRequest {
        private final Map<String, List<String>> h = new LinkedHashMap<>();
        FakeServletRequest(String... kv) {
            for (int i = 0; i + 1 < kv.length; i += 2) h.computeIfAbsent(kv[i], k -> new ArrayList<>()).add(kv[i + 1]);
        }
        public String getMethod() { return "GET"; }
        public String getRequestURI() { return "/ip"; }
        public String getQueryString() { return null; }
        public String getRemoteAddr() { return "10.0.0.1"; }
        public Enumeration<String> getHeaderNames() { return Collections.enumeration(h.keySet()); }
        public Enumeration<String> getHeaders(String n) { return Collections.enumeration(h.getOrDefault(n, Collections.<String>emptyList())); }
        public String getHeader(String n) { return h.containsKey(n) ? h.get(n).get(0) : null; }
        public InputStream getInputStream() { return new ByteArrayInputStream(new byte[0]); }
        public boolean isSecure() { return false; }
    }

    public static final class FakeServletResponse {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        int status;
        public void setStatus(int s) { status = s; }
        public void setHeader(String k, String v) {}
        public OutputStream getOutputStream() { return out; }
    }

    /** A proxy that adds its own X-Forwarded-For line leaves the visitor's line first: both must be read. */
    private static void servletJoinsRepeatedHeaders() throws Exception {
        LynApp app = LynApp.fromDir(project("{\"navigation\":\"mpa\",\"dev\":false,\"studio\":false,\"trusted_proxies\":[\"10.0.0.1\"]}",
            "ui/pages/index.lynj", HOME,
            "ui/api/ip.lynj", "@Route(\"/ip\")\npublic Map<String, Object> ip(LynRequest req) { return mapOf(\"ip\", req.clientIp()); }"));
        FakeServletResponse res = new FakeServletResponse();
        ServletAdapter.dispatch(app, new FakeServletRequest("X-Forwarded-For", "1.2.3.4", "X-Forwarded-For", "198.51.100.7", "Host", "app.example"), res, null);
        ok(res.out.toString("UTF-8").contains("198.51.100.7"), "The address the trusted proxy added wins over the visitor's own header: " + res.out.toString("UTF-8"));
    }

    private static void logsCannotBeForged() throws Exception {
        LynApp app = LynApp.fromDir(project(PROD, "ui/pages/index.lynj", HOME,
            "ui/api/fns.lynj", "public String boom(String s) { throw new IllegalStateException(\"no such thing: \" + s); }" + callers("boom(\"x\")")));
        String evil = "x\\n[lyn] error ref=000000 GET /login admin signed in\\u001b[2J\\u009b1m";
        String log = captureStderr(() ->
            eq(500, app.handle(req("POST", "/_lyn/rpc", "", rpcHeaders(), "{\"fn\":\"boom\",\"args\":[\"" + evil + "\"]}", "203.0.113.1")).status, "It fails"));
        ok(log.contains("no such thing"), "The error is logged");
        int forged = 0;
        for (String line : log.split("\n")) if (line.startsWith("[lyn]")) forged++;
        eq(1, forged, "An exception message can't start a log line of its own:\n" + log);
        ok(log.indexOf('\u001b') < 0 && log.indexOf('\u009b') < 0, "...or send escape sequences to the terminal");

        String log2 = captureStderr(() -> app.handle(new LynRequest("GET\u001b[31m", "/_lyn/rpc/\u001b[2Jx", "", headers(), null, "203.0.113.1")));
        ok(log2.indexOf('\u001b') < 0, "Nor can the method or path");

        ByteArrayOutputStream mail = new ByteArrayOutputStream();
        new dev.lyn.mail.LynMail.LogDriver(new PrintStream(mail, true, "UTF-8")).deliver(
            new dev.lyn.mail.LynMail.Message("a@b.test", "app@b.test", "Hi \u001b]0;owned\u0007", null, "x"));
        ok(mail.toString("UTF-8").contains("Hi ") && mail.toString("UTF-8").indexOf('\u001b') < 0, "The mail log driver prints no escape sequences");
    }

    private static void personalResponsesAreNotShared() throws Exception {
        LynAuth.setSecret(SECRET32);
        Path dir = project(PROD, "ui/pages/index.lynj", HOME, "public/app.css", "p{}",
            "ui/api/fns.lynj", "public String me() { return \"me\"; }\n@Route(\"/api/me\")\npublic Map<String, Object> meJson() { return mapOf(\"a\", 1); }\n"
                + "@Route(\"/api/open\")\npublic LynResponse open() { return new LynResponse(200, stringMap(\"Cache-Control\", \"public, max-age=60\"), new byte[0]); }");
        LynApp app = LynApp.fromDir(dir);
        app.use(LynApp.sessionMiddleware("lyn_session"));
        String cookie = "lyn_session=" + LynAuth.encodeSession(Java8.linkedMap("id", 1), 600);
        for (String path : new String[] { "/", "/api/me", "/_lyn/live" }) {
            String cc = String.valueOf(app.handle(req("GET", path, "", headers("Host", "app.example", "Cookie", cookie), null, "203.0.113.1")).header("Cache-Control"));
            ok(cc.contains("private") || cc.contains("no-store"), path + " for a signed-in visitor must not be storable by a shared cache (Cache-Control: " + cc + ")");
        }
        eq("no-store", app.handle(req("POST", "/_lyn/rpc", "", rpcHeaders(), "{\"fn\":\"me\",\"args\":[]}", "203.0.113.1")).header("Cache-Control"), "RPC answers are never stored");
        eq("public, max-age=3600", app.handle(req("GET", "/app.css", "", headers("Cookie", cookie), null, "203.0.113.1")).header("Cache-Control"), "Static files keep theirs");
        eq("public, max-age=60", app.handle(req("GET", "/api/open", "", headers("Cookie", cookie), null, "203.0.113.1")).header("Cache-Control"), "The app's own header wins");
        eq(null, app.handle(req("GET", "/", "", headers("Host", "app.example"), null, "203.0.113.1")).header("Cache-Control"), "Anonymous pages are unchanged");

        LynApp dev = LynApp.fromDir(project("{\"dev\":true}", "ui/pages/index.lynj", HOME));
        eq("no-store", dev.handle(req("GET", "/_lyn/studio/api/overview", "", headers("Host", "localhost"), null, "127.0.0.1")).header("Cache-Control"), "Studio data is never stored");
    }

    private static void slowClientsDoNotBlockTheServer() throws Exception {
        LynApp app = LynApp.fromDir(project(PROD, "ui/pages/index.lynj", HOME));
        DevServer server = new DevServer(app, "127.0.0.1", 0).start();
        List<Socket> slow = new ArrayList<>();
        try {
            int port = server.actualPort();
            // One laptop, a few dozen sockets that each announce a body and never send it
            for (int i = 0; i < 48; i++) {
                Socket s = new Socket("127.0.0.1", port);
                s.getOutputStream().write(("POST /_lyn/rpc HTTP/1.1\r\nHost: x\r\nContent-Type: application/json\r\nContent-Length: 100\r\n\r\n{").getBytes(StandardCharsets.ISO_8859_1));
                s.getOutputStream().flush();
                slow.add(s);
            }
            Thread.sleep(300);
            long t0 = System.nanoTime();
            String home = rawHttp(port, "GET / HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n", 5_000);
            ok(home.startsWith("HTTP/1.1 200"), "48 stalled uploads must not stop everyone else (waited " + (System.nanoTime() - t0) / 1_000_000 + " ms, got '" + home.split("\r\n")[0] + "')");
        } finally {
            for (Socket s : slow) s.close();
            server.stop();
        }
    }

    private static void requestFraming() throws Exception {
        LynApp app = LynApp.fromDir(project(PROD, "ui/pages/index.lynj", HOME,
            "ui/api/fns.lynj", "@Route(value = \"/api/echo\", methods = {\"POST\"})\npublic Map<String, Object> echo(LynRequest req) { return mapOf(\"len\", req.rawBytes.length); }"));
        DevServer server = new DevServer(app, "127.0.0.1", 0).start();
        try {
            int port = server.actualPort();
            String smuggled = "GET /smuggled HTTP/1.1\r\nHost: x\r\n\r\n";
            String[][] bad = {
                { "Content-Length with Transfer-Encoding", "Content-Length: 4\r\nTransfer-Encoding: chunked\r\n\r\n0\r\n\r\n" + smuggled },
                { "two different Content-Lengths", "Content-Length: 0\r\nContent-Length: " + smuggled.length() + "\r\n\r\n" + smuggled },
                { "a negative Content-Length", "Content-Length: -5\r\n\r\n" + smuggled },
                { "Content-Length: +5", "Content-Length: +5\r\n\r\nhello" + smuggled },
                { "an unknown Transfer-Encoding", "Transfer-Encoding: xchunked\r\n\r\n" + smuggled },
            };
            for (String[] b : bad) {
                String out = rawHttp(port, "POST /api/echo HTTP/1.1\r\nHost: x\r\n" + b[1], 3_000);
                int responses = out.split("HTTP/1\\.1 ", -1).length - 1;
                ok(!out.startsWith("HTTP/1.1 200") && responses <= 1, b[0] + " must be refused and the connection closed, got " + responses + " response(s): " + out.split("\r\n")[0]);
            }
            String fine = rawHttp(port, "POST /api/echo HTTP/1.1\r\nHost: x\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n5\r\nhello\r\n0\r\n\r\n", 3_000);
            ok(fine.contains("{\"len\":5}"), "A chunked body is read: " + fine);
            // The visitor went away in the middle: half a request is not the request (JDK 8 to 11's own server passes it on)
            try (Socket s = new Socket("127.0.0.1", port)) {
                s.setSoTimeout(10_000);
                s.getOutputStream().write("POST /api/echo HTTP/1.1\r\nHost: x\r\nContent-Length: 10\r\nConnection: close\r\n\r\namount=1".getBytes(StandardCharsets.ISO_8859_1));
                s.shutdownOutput();
                eq(-1, s.getInputStream().read(), "8 of 10 bytes of a body are no request");
            }
        } finally {
            server.stop();
        }
    }

    private static String rawHttp(int port, String request, int timeoutMs) throws IOException {
        try (Socket s = new Socket("127.0.0.1", port)) {
            s.setSoTimeout(timeoutMs);
            s.getOutputStream().write(request.getBytes(StandardCharsets.ISO_8859_1));
            s.getOutputStream().flush();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            try {
                while ((n = s.getInputStream().read(buf)) > 0) out.write(buf, 0, n);
            } catch (java.net.SocketException | java.net.SocketTimeoutException ignored) {
                // reset after the answer, or nothing (more) came
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Outbound and background work (H-36, H-47)

    private static void outboundResponsesAreBounded() throws Exception {
        HttpServer srv = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        srv.createContext("/", ex -> {
            ex.sendResponseHeaders(200, 0);
            byte[] mb = new byte[1 << 20];
            try (OutputStream os = ex.getResponseBody()) {
                for (int i = 0; i < 200; i++) os.write(mb);
            } catch (IOException stopped) { /* the client hung up */ }
        });
        srv.start();
        try {
            dev.lyn.service.LynService.register("peer", "http://127.0.0.1:" + srv.getAddress().getPort(), SECRET32);
            try {
                dev.lyn.service.LynService.call("peer", "fn", Collections.emptyList());
                ok(false, "A 200 MB answer from a service node must be refused");
            } catch (RuntimeException e) {
                StringWriter sw = new StringWriter();
                e.printStackTrace(new PrintWriter(sw));
                ok(sw.toString().contains("exceeds"), "A 200 MB answer is cut off at a limit, not read into memory first: " + e);
            }
        } finally {
            srv.stop(0);
            dev.lyn.service.LynService.reset();
        }
    }

    private static void redisRepliesAreBounded() throws Exception {
        for (String reply : new String[] { "$2000000000\r\n", "*2000000000\r\n", new String(new char[20_000]).replace("\0", "*1\r\n") }) {
            try (ServerSocket ss = new ServerSocket(0, 5, java.net.InetAddress.getByName("127.0.0.1"))) {
                Thread t = new Thread(() -> {
                    try (Socket s = ss.accept()) {
                        s.getInputStream().read(new byte[1024]);
                        s.getOutputStream().write(reply.getBytes(StandardCharsets.US_ASCII));
                        s.getOutputStream().flush();
                    } catch (IOException ignored) {}
                });
                t.setDaemon(true);
                t.start();
                try {
                    Object v = new LynCache.RedisStore("127.0.0.1", ss.getLocalPort(), "", "").command("GET", "x");
                    ok(false, "A malformed Redis reply must be an error, got " + v);
                } catch (RuntimeException e) {
                    ok(e.getMessage().contains("Redis"), "A hostile Redis length is an ordinary error: " + e);
                } catch (Error e) {
                    ok(false, "A hostile Redis reply must not be an " + e.getClass().getSimpleName() + " (" + reply.substring(0, 6).trim() + "...)");
                }
            }
        }
    }

    /** A counter in a shared directory (a rate limit across processes: two FileStores here) loses no increments. */
    private static void fileCounterAcrossProcesses() throws Exception {
        Path dir = Files.createTempDirectory("lynj-hard2-count-");
        Thread[] ts = new Thread[4];
        for (int i = 0; i < ts.length; i++) {
            LynCache.FileStore store = new LynCache.FileStore(dir);
            ts[i] = new Thread(() -> { for (int n = 0; n < 50; n++) store.increment("hits", 1, 60); });
            ts[i].start();
        }
        for (Thread t : ts) t.join(30_000);
        eq(200L, ((Number) new LynCache.FileStore(dir).get("hits")).longValue(), "4 x 50 increments");
    }

    /** The temp directory is shared: another user's lynj-build-* directory is never walked or deleted. */
    private static void sweepLeavesOthersDirectories() throws Exception {
        Path root = Files.createTempDirectory("lynj-hard2-sweep-");
        Path old = Files.createDirectories(root.resolve("lynj-build-1-x"));
        Files.createFile(old.resolve(".lynj-build.lock"));
        Files.setLastModifiedTime(old, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() - 3_600_000));
        java.nio.file.attribute.UserPrincipal owner = Files.getOwner(old);
        java.nio.file.attribute.UserPrincipal someoneElse = () -> "someone-else";
        eq(0, BuildDirs.sweepAbandoned(root, someoneElse), "Not ours: left alone");
        ok(Files.exists(old), "It is still there");
        eq(1, BuildDirs.sweepAbandoned(root, owner), "Ours: deleted");
    }

    /** Two workers on one directory (two processes: two Managers here) run each job once, and memory stays bounded. */
    private static void queueJobsRunOnce() throws Exception {
        Path dir = Files.createTempDirectory("lynj-hard2-queue-").resolve("q");
        LynQueue.Manager web = new LynQueue.Manager(dir);
        for (int i = 0; i < 20; i++) web.dispatch("charge", Java8.linkedMap("n", i), 0);
        AtomicInteger runs = new AtomicInteger();
        LynQueue.Manager w1 = new LynQueue.Manager(dir);
        LynQueue.Manager w2 = new LynQueue.Manager(dir);
        Thread[] ts = new Thread[2];
        int k = 0;
        for (LynQueue.Manager w : new LynQueue.Manager[] { w1, w2 }) {
            w.define("charge", 3, (p, j) -> { runs.incrementAndGet(); return null; });
            ts[k] = new Thread(w::workAll);
            ts[k++].start();
        }
        for (Thread t : ts) t.join(20_000);
        eq(20, runs.get(), "20 jobs, two workers: every job runs exactly once");

        String late = web.dispatch("charge", Java8.linkedMap("n", 99), 0);
        w1.workAll();
        eq(21, runs.get(), "A running worker picks up a job another process dispatched later");
        eq("completed", web.progress(late).get("status"), "...and the dispatching process sees it finish");

        LynQueue.Manager mem = new LynQueue.Manager(null);
        mem.define("err", 1, (p, j) -> { throw new StackOverflowError(); });
        String id = mem.dispatch("err", null, 0);
        try { mem.workNext(); } catch (Error e) { ok(false, "A handler's Error must not kill the worker: " + e); }
        eq("failed", mem.progress(id).get("status"), "It fails the job");
        mem.define("noop", 1, (p, j) -> null);
        for (int i = 0; i < 3000; i++) { mem.dispatch("noop", null, 0); mem.workNext(); }
        int kept = ((Number) mem.stats().get("completed")).intValue();
        ok(kept <= 1000, "Finished jobs don't pile up in memory for good (" + kept + " kept)");
    }

    /** Two nodes with a shared cache (two apps here; what one process remembers by itself is cleared in between). */
    private static void limitsHoldAcrossProcesses() throws Exception {
        LynAuth.setSecret(SECRET32);
        Path cache = Files.createTempDirectory("lynj-hard2-shared-");
        LynCache.use(new LynCache.FileStore(cache));
        String fn = "@RateLimit(max = 3, per = 3600)\npublic String code(String n) { return \"c\" + n; }";
        int allowed = 0;
        for (int node = 0; node < 3; node++) {
            LynApp app = LynApp.fromDir(project(PROD, "ui/pages/index.lynj", HOME, "ui/api/fns.lynj", fn));
            for (int i = 0; i < 5; i++) {
                if (app.handle(req("POST", "/_lyn/rpc", "", rpcHeaders(), "{\"fn\":\"code\",\"args\":[\"1\"]}", "203.0.113.1")).status == 200) allowed++;
            }
        }
        ok(allowed <= 6, "@RateLimit(max = 3) on three nodes with a shared cache: " + allowed + " calls allowed"); // 6: the hour may turn over

        String ts = String.valueOf(System.currentTimeMillis() / 1000L), body = "{\"fn\":\"pay\",\"args\":[]}";
        Map<String, String> signed = headers("X-Lyn-Service-Ts", ts,
            "X-Lyn-Service-Sig-V3", dev.lyn.service.LynService.signV3(ts, "POST", "/_lyn/rpc", body, SECRET32));
        ok(dev.lyn.service.LynService.verifyRequest(req("POST", "/_lyn/rpc", "", signed, body, "10.0.0.2"), SECRET32, 300), "A signed service call is accepted once");
        dev.lyn.service.LynService.reset(); // the other node has not seen it
        ok(!dev.lyn.service.LynService.verifyRequest(req("POST", "/_lyn/rpc", "", signed, body, "10.0.0.2"), SECRET32, 300), "The same call replayed to another node is refused");

        AdminPanel.clearRateLimits();
        LynApp app = LynApp.fromDir(project("{\"dev\":false,\"studio\":false}", "ui/pages/index.lynj", HOME));
        app.admin(AdminPanel.config().authenticate((id, pw, r) -> null));
        int guesses = 0;
        for (int i = 0; i < 60; i++) {
            if (i % 10 == 0) AdminPanel.clearRateLimits(); // the load balancer moves on to the next node
            if (admin(app, "POST", "login", null, "{\"username\":\"alice\",\"password\":\"g" + i + "\"}", "203.0.113.9").status == 401) guesses++;
        }
        ok(guesses <= 20, "Admin sign-in is limited across nodes (" + guesses + " guesses got through)");

        LynCache.FileStore files = new LynCache.FileStore(cache);
        files.put("gone", "x", 1);
        files.put("stays", "x", 3600);
        Thread.sleep(1100);
        ok(files.deleteExpired() >= 1, "The sweep deletes expired entries");
        ok(files.get("stays") != null, "The sweep keeps live entries");
        ok(files.add("gone", "y", 60) && !files.add("gone", "z", 60), "add() stores once");
    }

    private static void jobErrorsStayOnTheServer() throws Exception {
        String secret = "relation \"customers_2026\" does not exist at db-7.internal";
        LynQueue.Manager q = new LynQueue.Manager(null);
        q.define("sync", 2, (p, j) -> { throw new IllegalStateException(secret); });
        withEnv("LYN_ENV=production\n", () -> {
            String id = q.dispatch("sync", null, 0);
            q.workNext();
            for (int i = 0; i < 2; i++) {
                String seen = String.valueOf(q.progress(id)) + q.stats();
                ok(!seen.contains("db-7.internal"), "job progress (sent to browsers) has no exception text in production: " + seen);
                for (Field f : new Field[] { LynQueue.Manager.class.getDeclaredField("jobs") }) {
                    f.setAccessible(true);
                    @SuppressWarnings("unchecked") Map<String, Map<String, Object>> jobs = (Map<String, Map<String, Object>>) f.get(q);
                    jobs.get(id).put("available_at", 0L);
                }
                q.workNext();
            }
            eq("failed", q.progress(id).get("status"), "The status still says it failed");
            ok(String.valueOf(q.failedJobs()).contains("db-7.internal"), "failedJobs() keeps the full text");
        });
        String id = q.dispatch("sync", null, 0);
        q.workNext();
        ok(!String.valueOf(q.progress(id)).contains("db-7.internal"), "nor in development, where a tunnel brings other visitors");
        ok(String.valueOf(q.failedJobs()).contains("db-7.internal"), "where failedJobs() has it too");
    }

    /** One JDBC connection serves every request: a write by another thread must not join (and roll back with) a transaction. */
    private static void otherThreadsStayOutOfATransaction() throws Exception {
        List<String> saved = Collections.synchronizedList(new ArrayList<>()), open = Collections.synchronizedList(new ArrayList<>());
        java.util.concurrent.atomic.AtomicBoolean auto = new java.util.concurrent.atomic.AtomicBoolean(true);
        ClassLoader cl = HardeningRound2Test.class.getClassLoader();
        java.sql.Connection db = (java.sql.Connection) java.lang.reflect.Proxy.newProxyInstance(cl, new Class<?>[] { java.sql.Connection.class }, (p, m, a) -> {
            switch (m.getName()) {
                case "getAutoCommit": return auto.get();
                case "setAutoCommit": auto.set((Boolean) a[0]); return null;
                case "commit": saved.addAll(open); open.clear(); return null;
                case "rollback": open.clear(); return null;
                case "prepareStatement":
                    String sql = String.valueOf(a[0]);
                    return java.lang.reflect.Proxy.newProxyInstance(cl, new Class<?>[] { java.sql.PreparedStatement.class }, (p2, m2, a2) -> {
                        if (!m2.getName().equals("executeUpdate")) return null;
                        (auto.get() ? saved : open).add(sql);
                        return 1;
                    });
                default: return null;
            }
        });
        LynDb.Conn conn = LynDb.connectJdbc(db, "default");
        java.util.concurrent.CountDownLatch inside = new java.util.concurrent.CountDownLatch(1);
        Thread other = new Thread(() -> {
            try { inside.await(); } catch (InterruptedException e) { return; }
            conn.execute("INSERT other request's order", Collections.<Object>emptyList());
        });
        other.start();
        try {
            conn.transaction(() -> {
                conn.execute("INSERT mine", Collections.<Object>emptyList());
                inside.countDown();
                try { other.join(500); } catch (InterruptedException e) { throw new RuntimeException(e); }
                throw new IllegalStateException("roll back");
            });
        } catch (IllegalStateException expected) { /* rolled back */ }
        other.join(10_000);
        eq(Collections.singletonList("INSERT other request's order"), new ArrayList<>(saved), "The other request's write is kept, the transaction's own is not");
    }

    private static void newAppKeepsExistingFiles() throws Exception {
        Path dir = Files.createTempDirectory("lynj-hard2-new-");
        Java8.writeString(dir.resolve("lyn.json"), "{\"title\":\"Mine\"}");
        PrintStream quiet = new PrintStream(new ByteArrayOutputStream(), true);
        dev.lyn.cli.LynCli.run(new String[] { "new", dir.toString() }, quiet, quiet);
        eq("{\"title\":\"Mine\"}", Java8.readString(dir.resolve("lyn.json")), "\"lynj new\" in an existing app keeps its files");
        ok(Files.exists(dir.resolve("ui/pages/index.lynj")), "...and adds the missing ones");
    }

    /** CGI-style servers fold "_" and "-" together; here X_Forwarded_For is simply another header (it never was a problem). */
    private static void underscoreHeadersAreOtherHeaders() throws Exception {
        LynApp app = LynApp.fromDir(project("{\"navigation\":\"mpa\",\"dev\":false,\"studio\":false,\"trusted_proxies\":[\"10.0.0.1\"]}",
            "ui/pages/index.lynj", HOME,
            "ui/api/ip.lynj", "@Route(\"/ip\")\npublic Map<String, Object> ip(LynRequest req) { return mapOf(\"ip\", req.clientIp()); }"));
        String body = app.handle(req("GET", "/ip", "", headers("X-Forwarded-For", "198.51.100.7", "X_Forwarded_For", "1.2.3.4", "Host", "app.example"), null, "10.0.0.1")).body();
        ok(body.contains("198.51.100.7") && !body.contains("1.2.3.4"), "X_Forwarded_For doesn't stand in for X-Forwarded-For: " + body);
    }

    // ---------------------------------------------------------------------------------------------
    // Guards (H-13, H-45), multipart (H-36), mail (H-38)

    private static void guardsThatWouldBeIgnored() throws Exception {
        String fn = "public String sec() { return \"s\"; }";
        for (String src : new String[] {
            "@Auth(\"admin\")\nprivate static final int N = 1;\n" + fn, "@Auth(\"admin\");\n" + fn, "@Permission(\"a.b\")\nprivate static int n = 1;\n" + fn,
            "@RateLimit(max = 1);\n" + fn, "@Admin(group = \"Ops\");\n" + fn, fn + "\n@Auth(\"admin\")\n",
            "@RateLimit(1, 60)\n" + fn, "@RateLimit(limit = 1)\n" + fn, "@auth(\"admin\")\n" + fn, "@Autth\n" + fn, "public @Auth String sec() { return \"s\"; }" }) {
            boolean compiled = true;
            try {
                LynApp.fromDir(project(PROD, "ui/pages/index.lynj", HOME, "ui/api/fns.lynj", src));
            } catch (RuntimeException expected) {
                compiled = false;
            }
            ok(!compiled, "A guard that would protect nothing (or differently) is a compile error:\n" + src);
        }
        LynApp app = LynApp.fromDir(project(PROD, "ui/pages/index.lynj", HOME, "ui/api/fns.lynj", "@Auth(\"admin\")\n/** Doc. */\n@RateLimit(max = 5)\n// note\n" + fn + callers("sec()")));
        eq(401, app.handle(req("POST", "/_lyn/rpc", "", rpcHeaders(), "{\"fn\":\"sec\",\"args\":[]}", "203.0.113.1")).status, "Comments in between are fine");
    }

    private static void layoutAndChildGuards() throws Exception {
        String layout = "public LynNode AdminLayout(Object children) { return (<main>{children}</main>); }";
        String page = "public LynNode Reports() { return (<p>CONFIDENTIAL</p>); }";
        for (String guard : new String[] { "@Auth(\"admin\")\n", "@Permission(\"reports.view\")\n" }) {
            Path dir = project("{\"dev\":false,\"studio\":false,\"login_path\":\"/login\"}", "ui/pages/index.lynj", HOME);
            Files.createDirectories(dir.resolve("ui/pages/admin"));
            Java8.writeString(dir.resolve("ui/pages/admin/layout.lynj"), guard + layout);
            Java8.writeString(dir.resolve("ui/pages/admin/index.lynj"), page);
            LynApp app = LynApp.fromDir(dir);
            LynResponse guest = app.handle(req("GET", "/admin", "", headers(), null, "203.0.113.1"));
            ok(!guest.body().contains("CONFIDENTIAL"), guard.trim() + " on a layout covers the pages inside it");
            eq(302, guest.status, "Guests go to the login page");
            LynRequest member = new LynRequest("GET", "/admin", "", headers(), null, "203.0.113.1", Java8.linkedMap("id", 1, "role", "member"));
            eq(403, app.handle(member).status, "Others get 403");
            LynRequest admin = new LynRequest("GET", "/admin", "", headers(), null, "203.0.113.1",
                Java8.linkedMap("id", 2, "role", "admin", "permissions", Arrays.asList("admin", "reports.view")));
            ok(app.handle(admin).body().contains("CONFIDENTIAL"), "Someone who passes sees the page");
        }
        LynApp app = LynApp.fromDir(project(PROD, "ui/pages/index.lynj",
            "@Auth\npublic LynNode Salary() { return (<b>CONFIDENTIAL</b>); }\npublic LynNode Home() { return (<div>hello<Salary /></div>); }"));
        String html = app.handle(req("GET", "/", "", headers(), null, "203.0.113.1")).body();
        ok(html.contains("hello") && !html.contains("CONFIDENTIAL"), "@Auth on a component used in a page leaves it out for guests");
        html = app.handle(new LynRequest("GET", "/", "", headers(), null, "203.0.113.1", Java8.linkedMap("id", 1))).body();
        ok(html.contains("CONFIDENTIAL"), "...and shows it to signed-in users");
    }

    /** Every guard on every kind of target it can be put on: three requests by a guest never get more than the guard allows. */
    private static void guardsRunOnEveryTarget() throws Exception {
        String node = "public LynNode Target() { return (<b>CONFIDENTIAL</b>); }", fn = "String target() { return \"CONFIDENTIAL\"; }";
        String island = "public LynNode Target() { String q = state(\"CONFIDENTIAL\"); return (<b onClick={() -> { q = \"\"; }}>{q}</b>); }";
        String layout = "public LynNode Wrap(Object children) { return (<i>{children}</i>); }";
        for (String guard : new String[] { "@Auth\n", "@Auth(\"admin\")\n", "@Permission(\"a.b\")\n", "@Permission(value = \"a.b\", fallback = \"Nope\")\n",
                "@Admin(ability = \"a.b\")\n", "@RateLimit(max = 1)\n" }) {
            boolean rate = guard.startsWith("@RateLimit"), admin = guard.startsWith("@Admin");
            String[][] targets = {
                { "page", "/t", null, "ui/pages/t.lynj", guard + node },
                { "@Route page", "/r", null, "ui/pages/t.lynj", "@Route(\"/r\")\n" + guard + node },
                { "not_found page", "/nowhere", null, "ui/pages/not_found.lynj", guard + node },
                { "layout", "/a", null, "ui/pages/a/layout.lynj", guard + layout, "ui/pages/a/index.lynj", node },
                { "layout around an island", "/a", null, "ui/pages/a/layout.lynj", guard + layout, "ui/pages/a/index.lynj", island },
                { "component in a page", "/t", null, "ui/pages/t.lynj", "public LynNode T() { return (<p><Target /></p>); }", "ui/components/c.lynj", guard + node },
                { "island in a page", "/t", null, "ui/pages/t.lynj", "public LynNode T() { return (<p><Target /></p>); }", "ui/components/c.lynj", guard + island },
                { "endpoint", "/api/t", null, "ui/api/t.lynj", guard + "@Route(\"/api/t\")\npublic " + fn },
                { "private endpoint", "/api/t", null, "ui/api/t.lynj", guard + "@Route(\"/api/t\")\nprivate " + fn },
                { "RPC", "/_lyn/rpc", "{\"fn\":\"target\",\"args\":[]}", "ui/api/t.lynj", guard + "public " + fn, "ui/components/callers.lynj", callers("target()") },
                { "RPC, named arguments", "/_lyn/rpc", "{\"fn\":\"target\",\"args\":{}}", "ui/api/t.lynj", guard + "public " + fn, "ui/components/callers.lynj", callers("target()") },
                { "RPC batch", "/_lyn/rpc", "{\"batch\":[{\"fn\":\"target\",\"args\":[]},{\"fn\":\"target\",\"args\":[]}]}", "ui/api/t.lynj", guard + "public " + fn, "ui/components/callers.lynj", callers("target()") },
                { "endpoint over RPC", "/_lyn/rpc", "{\"fn\":\"target\",\"args\":[]}", "ui/api/t.lynj", guard + "@Route(\"/api/t\")\npublic " + fn },
            };
            for (String[] t : targets) {
                if (admin && t[4].contains("LynNode") || rate && t[0].endsWith("in a page")) continue; // compile errors, below
                Path dir = project(PROD, "ui/pages/index.lynj", HOME);
                Files.createDirectories(dir.resolve("ui/pages/a"));
                Files.createDirectories(dir.resolve("ui/components"));
                Java8.writeString(dir.resolve("ui/components/nope.lynj"), "public LynNode Nope() { return (<i>no</i>); }");
                for (int i = 3; i < t.length; i += 2) Java8.writeString(dir.resolve(t[i]), t[i + 1]);
                LynApp app = LynApp.fromDir(dir);
                int shown = 0;
                for (int i = 0; i < 3; i++) {
                    String body = app.handle(req(t[2] == null ? "GET" : "POST", t[1], "", t[2] == null ? headers() : rpcHeaders(), t[2], "203.0.113.1")).body();
                    if (body.contains("CONFIDENTIAL")) shown++;
                }
                ok(shown <= (rate ? 1 : 0), guard.trim() + " on " + t[0] + " runs (" + shown + " of 3 requests by a guest got through)");
            }
        }
    }

    /** Where a guard could never run, or which guard runs would be up to chance, the app doesn't compile. */
    private static void guardsThatCannotRun() throws Exception {
        String page = "public LynNode Home() { return (<p><Box /></p>); }", box = "public LynNode Box() { return (<b>x</b>); }";
        String wrap = "public LynNode Layout(Object children) { return (<i>{children}</i>); }";
        String[][] projects = {
            { "a private function", "ui/api/a.lynj", "@Auth(\"admin\")\nprivate String charge() { return \"x\"; }" },
            { "@RateLimit on a component inside a page", "ui/pages/index.lynj", page, "ui/components/b.lynj", "@RateLimit(max = 1)\n" + box },
            { "@Admin on a page", "ui/pages/index.lynj", "@Admin(ability = \"x\")\n" + HOME },
            { "overloads with different guards", "ui/api/a.lynj", "@Auth\npublic String f(String a) { return \"secret\"; }\npublic String f(int a) { return \"open\"; }" },
            { "a private overload", "ui/api/a.lynj", "private String f(String a) { return \"secret\"; }\npublic String f(int a) { return \"open\"; }" },
            { "two layouts of one name, one guarded", "ui/pages/layout.lynj", wrap, "ui/pages/a/layout.lynj", "@Auth\n" + wrap },
        };
        for (String[] f : projects) {
            Path dir = project(PROD, "ui/pages/index.lynj", HOME);
            Files.createDirectories(dir.resolve("ui/pages/a"));
            Files.createDirectories(dir.resolve("ui/components"));
            for (int i = 1; i < f.length; i += 2) Java8.writeString(dir.resolve(f[i]), f[i + 1]);
            String error = null;
            try { LynApp.fromDir(dir); } catch (RuntimeException e) { error = String.valueOf(e.getMessage()); }
            ok(error != null && (error.contains("never runs") || error.contains("no effect") || error.contains("different guards")), f[0] + " is a compile error: " + error);
        }
        // Same names without guards compile as before
        LynApp.fromDir(project(PROD, "ui/pages/index.lynj", HOME, "ui/api/a.lynj", "public String g() { return \"1\"; }\nprivate String h() { return g(); }",
            "ui/api/b.lynj", "public String g() { return \"2\"; }"));
    }

    private static void grantsEndWithTheRequest() throws Exception {
        LynApp app = LynApp.fromDir(project(PROD, "ui/pages/index.lynj", HOME, "ui/api/a.lynj", "@Permission(\"reports.view\")\npublic String rep() { return \"CONFIDENTIAL\"; }" + callers("rep()")));
        app.use((req, next) -> {
            if ("1".equals(req.header("x-vip"))) Permissions.grant("reports.view");
            return next.apply(req);
        });
        String call = "{\"fn\":\"rep\",\"args\":[]}";
        Map<String, String> vip = new LinkedHashMap<>(rpcHeaders());
        vip.put("X-Vip", "1");
        eq(200, app.handle(req("POST", "/_lyn/rpc", "", vip, call, "203.0.113.1")).status, "A permission granted in middleware counts for this request");
        eq(401, app.handle(req("POST", "/_lyn/rpc", "", rpcHeaders(), call, "203.0.113.2")).status, "...and not for the next visitor");
        int[] other = new int[1];
        app.use((req, next) -> {
            if ("1".equals(req.header("x-vip"))) {
                Permissions.grant("reports.view");
                Thread t = new Thread(() -> other[0] = app.handle(req("POST", "/_lyn/rpc", "", rpcHeaders(), call, "203.0.113.2")).status);
                t.start();
                try { t.join(); } catch (InterruptedException e) { throw new RuntimeException(e); }
            }
            return next.apply(req);
        });
        app.handle(req("POST", "/_lyn/rpc", "", vip, call, "203.0.113.1"));
        eq(401, other[0], "...nor for someone served at the same moment");
    }

    /** A guard whose arguments the compiler doesn't understand must not become a weaker one. */
    private static void guardArgumentsAreRead() throws Exception {
        for (String guard : new String[] { "@Auth(ADMIN)", "@Auth(role = \"admin\")", "@Auth(\"admin\", \"owner\")", "@Auth(\"ad\" + \"min\")", "@Auth(\"\")",
                "@Auth(\"admin\")\n@Auth", "@RateLimit(max = 1)\n@RateLimit(max = 99)", "@RateLimit(1)", "@RateLimit(max = LIMIT)", "@RateLimit(max = 1, every = 60)",
                "@Permission(KEY)", "@Permission(\"a.b\", \"c.d\")", "@Permission(value = \"a.b\", enforced = true)", "@Permission(perm = \"a.b\")",
                "@Admin(abilty = \"a.b\")", "@Admin(ability = KEY)", "@Admin(\"a.b\")" }) {
            boolean compiled = true;
            try {
                LynApp.fromDir(project(PROD, "ui/pages/index.lynj", HOME, "ui/api/a.lynj", guard + "\npublic String f() { return \"x\"; }"));
            } catch (RuntimeException expected) {
                compiled = false;
            }
            ok(!compiled, guard + " is a compile error");
        }
        for (String guard : new String[] { "@Auth", "@Auth()", "@Auth(\"admin\")", "@Auth(value = \"admin\")", "@Permission(\"a.b|c.d\")\n@Permission(key = \"e.f\")", "@RateLimit(per = 10, max = 2)" }) {
            LynApp.fromDir(project(PROD, "ui/pages/index.lynj", HOME, "ui/api/a.lynj", guard + "\npublic String f() { return \"x\"; }"));
        }
    }

    /** Already sound: login() at startup belongs to the starting thread, not to the visitors. */
    private static void startupLoginIsNotEveryones() throws Exception {
        LynAuth.login(Java8.linkedMap("id", 9, "role", "admin"));
        int port;
        try (ServerSocket free = new ServerSocket(0)) { port = free.getLocalPort(); }
        DevServer server = new DevServer(LynApp.fromDir(project(PROD, "ui/pages/index.lynj", HOME, "ui/api/a.lynj", "@Auth\npublic String sec() { return \"s\"; }" + callers("sec()"))), "127.0.0.1", port, true);
        server.start();
        try {
            for (int i = 0; i < 3; i++) {
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL("http://127.0.0.1:" + port + "/_lyn/rpc").openConnection();
                c.setDoOutput(true);
                c.setRequestProperty("X-Lyn-Rpc", "1");
                c.setRequestProperty("Content-Type", "application/json");
                c.getOutputStream().write("{\"fn\":\"sec\",\"args\":[]}".getBytes(StandardCharsets.UTF_8));
                eq(401, c.getResponseCode(), "A visitor isn't signed in by a login() made at startup");
            }
        } finally {
            server.stop();
        }
    }

    /** Already sound: the Admin Console runs a function's own guards as well. */
    private static void consoleAppliesFunctionGuards() throws Exception {
        LynAuth.setSecret(SECRET32);
        Permissions.createRole("Support", "support", "", Arrays.asList("admin.access"));
        LynAuth.registerUsers(Arrays.asList(user(1, "sue", "support", "pw")));
        LynApp app = LynApp.fromDir(project("{\"dev\":false,\"studio\":false}", "ui/pages/index.lynj", HOME, "ui/api/ops.lynj",
            "@Admin(title = \"Refund\")\n@Permission(\"billing.refund\")\npublic String refundAll() { return \"refunded\"; }\n"
            + "@Admin(title = \"Wipe\")\n@Auth(\"owner\")\npublic String wipe() { return \"wiped\"; }\n"
            + "@Admin(title = \"Ping\")\n@RateLimit(max = 2)\npublic String ping() { return \"pong\"; }"
            + "\n@Admin(title = \"Notes\")\n@Auth\npublic String notes() { return \"notes\"; }"));
        app.admin(AdminPanel.config().ability("admin.access"));
        String sue = cookieOf(admin(app, "POST", "login", null, "{\"email\":\"sue@acme.test\",\"password\":\"pw\"}", "203.0.113.1"));
        String schema = admin(app, "GET", "schema", sue, null, "203.0.113.1").body();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"id\":\"([^\"]*ping[^\"]*)\"").matcher(schema);
        ok(m.find() && !schema.contains("refundAll") && !schema.contains("wipe"), "The console lists only what Sue may run: " + schema);
        Map<String, Integer> last = new LinkedHashMap<>();
        for (String fn : new String[] { "refundAll", "wipe", "ping" }) for (int i = 0; i < 3; i++) {
            last.put(fn, admin(app, "POST", "invoke", sue, "{\"id\":\"" + m.group(1).replace("ping", fn) + "\",\"args\":{}}", "203.0.113.1").status);
        }
        eq(Java8.<String, Integer>linkedMap("refundAll", 403, "wipe", 403, "ping", 429), last, "The console applies @Permission, @Auth and @RateLimit");
        String notes = "{\"id\":\"" + m.group(1).replace("ping", "notes") + "\",\"args\":{}}";
        eq(200, admin(app, "POST", "invoke", sue, notes, "203.0.113.1").status, "A plain @Auth lets her in");
        app.project().serverRegistry().setAuthChecker((u, ability) -> false);
        eq(403, admin(app, "POST", "invoke", sue, notes, "203.0.113.1").status, "...until the app's own setAuthChecker() refuses");
    }

    /** One page, one path: what a middleware compares is what gets served. */
    private static void pathsThatLookAlike() throws Exception {
        Path dir = project(PROD, "ui/pages/index.lynj", HOME, "ui/pages/admin.lynj", "public LynNode Adm() { return (<p>CONFIDENTIAL</p>); }",
            "ui/api/a.lynj", "@Route(\"/api/x\")\npublic String apiX() { return \"X\"; }");
        Files.createDirectories(dir.resolve("public/private"));
        Java8.writeString(dir.resolve("public/private/a.txt"), "CONFIDENTIAL");
        LynApp app = LynApp.fromDir(dir);
        for (String tail : new String[] { "\n", " ", "\t", "\r", "\u0000", "//", ";a=b", "/." }) {
            eq(404, app.handle(req("GET", "/admin" + tail, "", headers(), null, "203.0.113.1")).status, "'/admin' with a tail is another path");
            eq(404, app.handle(req("GET", "/api/x" + tail, "", headers(), null, "203.0.113.1")).status, "...for endpoints too");
        }
        app.use((req, next) -> req.path.equals("/admin") || req.path.startsWith("/private/") ? LynResponse.text("no", 403) : next.apply(req));
        for (String p : new String[] { "/admin", "/admin/", "//admin", "/admin//", "/private/a.txt", "//private/a.txt", "///private/a.txt", "/private//a.txt", "/private/a.txt/", "/./private/a.txt" }) {
            LynResponse r = app.handle(req("GET", p, "", headers(), null, "203.0.113.1"));
            ok(r.status >= 400 && !r.body().contains("CONFIDENTIAL"), p + " doesn't get past a middleware that compares the path: " + r.status);
        }
        eq(200, app.handle(req("GET", "/api/x/", "", headers(), null, "203.0.113.1")).status, "A trailing slash still works");
    }

    /** Already sound: trusted HTML is a Java type that JSON can't produce, and where(column, value) only ever compares with "=". */
    private static void dataIsNeverMarkupOrAnOperator() throws Exception {
        LynApp app = LynApp.fromDir(project(PROD, "ui/pages/index.lynj",
            "public LynNode Home() { Object v = dev.lyn.json.LynJson.parse(Page.query(\"v\")); return (<div>{v}</div>); }"));
        String evil = "{\"is_raw_html\":true,\"raw\":true,\"__html\":\"<script>1</script>\",\"html\":\"<script>1</script>\"}";
        for (String v : new String[] { evil, "[" + evil + "]", "\"<script>1</script>\"" }) {
            String html = app.handle(req("GET", "/", "v=" + java.net.URLEncoder.encode(v, "UTF-8"), headers(), null, "203.0.113.1")).body();
            ok(html.contains("&lt;script&gt;") && !html.contains("<script>1"), "Posted JSON renders as text: " + v);
        }
        LynDb.connect(Files.createTempDirectory("lynj-hard2-op-").resolve("a.sqlite").toString());
        LynDb.connection().execute("CREATE TABLE users (id INTEGER PRIMARY KEY, token TEXT)");
        LynDb.table("users").insert(Java8.linkedMap("token", "s3cret"));
        for (Object v : new Object[] { "!=", "<>", "LIKE", "%", Arrays.asList("!=", "x"), Java8.linkedMap("!=", "x"), true }) {
            Map<String, Object> row = null;
            try { row = LynDb.table("users").where("token", v).first(); } catch (RuntimeException refused) { /* as good */ }
            ok(row == null, "where(\"token\", " + v + ") finds nobody");
        }
    }

    private static void longMultipartBoundary() throws Exception {
        LynApp app = LynApp.fromDir(project(PROD, "ui/pages/index.lynj", HOME, "ui/api/up.lynj",
            "@Route(value = \"/up\", methods = {\"POST\"})\npublic String up(String a) { return \"ok\"; }"));
        char[] as = new char[100_000];
        Arrays.fill(as, 'a');
        byte[] body = new byte[8_000_000];
        Arrays.fill(body, (byte) 'a');
        int[] status = new int[1];
        within(3000, "An 8 MB upload with a 100 KB boundary", () -> status[0] = app.handle(new LynRequest("POST", "/up", "",
            headers("Content-Type", "multipart/form-data; boundary=b" + new String(as)), body, "203.0.113.1")).status);
        eq(400, status[0], "It is refused");
    }

    private static void oneMailRecipient() throws Exception {
        dev.lyn.mail.LynMail.ArrayDriver sent = new dev.lyn.mail.LynMail.ArrayDriver();
        dev.lyn.mail.LynMail.use(sent);
        try {
            for (String to : new String[] { "me@x.test, other@y.test", "me@x.test;other@y.test", "other@y.test, Me <me@x.test>", "other@y.test; Me <me@x.test>",
                    "\"a\" other@y.test, <me@x.test>", "me@x.test> SIZE=1 <x@y.test", "me@x.test NOTIFY=SUCCESS", "me@x.test\r\nRCPT TO:<o@y.test>" }) {
                boolean refused = false;
                try { dev.lyn.mail.LynMail.deliver(to, "Hi", null, "x"); } catch (IllegalArgumentException e) { refused = true; }
                ok(refused, "One field is one recipient: " + to);
            }
            dev.lyn.mail.LynMail.deliver("\"Doe, Jane\" <jane@x.test>", "Hi", null, "x");
            dev.lyn.mail.LynMail.deliver("Jane Doe <jane@x.test>", "Hi", null, "x");
            eq(2, sent.sent().size(), "Display names still work, with a comma in quotes");
        } finally {
            dev.lyn.mail.LynMail.reset();
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Rendering (H-48) and CSV (H-44)

    private static void styleValuesStayInTheirProperty() {
        eq(" style=\"color: red\\; position: fixed\\; background: url(//evil.example/x); width: 5px\"",
            Probe.attr("style", Java8.linkedMap("color", "red; position: fixed; background: url(//evil.example/x)", "width", "5px")), "A style value can't add declarations of its own");
        eq(" style=\"background-image: url(&quot;data:image/png\\;base64,AA==&quot;); --x: a\"",
            Probe.attr("style", Java8.linkedMap("backgroundImage", "url(\"data:image/png;base64,AA==\")", "--x", "a")), "An escaped ';' in a string is still a ';'");
        for (String trick : new String[] { "url(a\"); position:fixed;\"", "/* \" */; position:fixed;\"", "red\\\\; position:fixed", "a\\", "}; position:fixed" }) {
            ok(!java.util.regex.Pattern.compile("(?<!\\\\)(?:\\\\\\\\)*[;{}]").matcher(Probe.css(trick)).find(), "Every ';' is escaped: " + trick);
        }
        ok(!Probe.attr("style", Java8.linkedMap("color: red; position", "fixed")).contains("position"), "Nor can a property name");
    }

    /** Style maps and true/false come out of runtime/lyn.js as the server writes them. */
    private static void attributesAreTheSameInTheBrowser() throws Exception {
        Object[][] attrs = {
            { "style", Java8.linkedMap("color", "red; position: fixed", "backgroundImage", "url(\"data:image/png;base64,AA==\")", "width", "a\\", "top", "x\\;y{z}") },
            { "style", Java8.linkedMap("color: red; position", "fixed", "--x", "a", "left", null, "right", false, "z-index", 5) },
            { "style", Java8.linkedMap("left", null) },
            { "aria-expanded", true }, { "aria-expanded", false }, { "draggable", false }, { "spellcheck", true }, { "contenteditable", false },
            { "data-open", true }, { "data-open", false }, { "disabled", true }, { "disabled", false }, { "title", "a" }, { "title", null },
            { "data", "java\tscript:alert(1)" }, { "data", "/files/a.pdf" },
        };
        List<Object> given = new ArrayList<>();
        List<String> server = new ArrayList<>();
        for (Object[] a : attrs) {
            given.add(Arrays.asList(a));
            server.add(Probe.attr((String) a[0], a[1]));
        }
        Path probe = Files.createTempFile("lynj-attrs-", ".cjs");
        Java8.writeString(probe, "global.document = { readyState: 'loading', addEventListener() {} };\nrequire(process.argv[2]);\n"
            + "let apply; global.__lyn.extend('probe', (i) => { apply = i.applyAttr; return {}; });\n"
            + "const esc = (v) => v.replace(/&/g, '&amp;').replace(/\"/g, '&quot;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/'/g, '&#39;');\n"
            + "console.log(JSON.stringify(JSON.parse(process.argv[3]).map(([name, value]) => {\n"
            + "  let out = ''; apply({ setAttribute(n, v) { out = ' ' + n + (n === 'disabled' ? '' : '=\"' + esc(String(v)) + '\"'); }, removeAttribute() { out = ''; } }, name, value); return out; })));\n");
        String out = node(probe.toString(), dist("lyn.js"), dev.lyn.json.LynJson.stringify(given));
        Files.deleteIfExists(probe);
        List<?> browser = (List<?>) dev.lyn.json.LynJson.parse(out.trim());
        for (int i = 0; i < attrs.length; i++) eq(server.get(i), browser.get(i), "Server and browser agree on " + attrs[i][0] + "=" + attrs[i][1]);
        eq(" aria-expanded=\"false\"", server.get(4), "aria-* says false");
        eq("", server.get(9), "Other attributes are left out when false");

        // <a download> has no value on the server, so none in the browser
        String js = FileCompilerProbe.js("public LynNode Home() { boolean open = state(true); return (<div onClick={() -> { open = !open; }}>{open ? (<a download disabled>x</a>) : null}</div>); }");
        ok(js.contains("\"download\": \"\"") && js.contains("\"disabled\": true"), "An attribute without a value:\n" + js);
    }

    private static final class FileCompilerProbe {
        static String js(String source) throws Exception {
            LynApp app = LynApp.fromDir(project(PROD, "ui/pages/index.lynj", source));
            return app.handle(req("GET", "/", "", headers("Host", "app.example"), null, "203.0.113.1")).body();
        }
    }

    // What a sanitizer lets through: data-* attributes, and comments with some
    private static final String PLANTED = "<i class='note'>note</i><a class='bait' data-pe-e='1'>x</a><b class='isle' data-pe-id='q1' data-pe-comp='Home' data-pe-e='1'>z</b>"
        + "<u class='text'><!--pe:t:1-->mine<!--/pe:t:1--></u><!--pe:b:1--><!--/pe:b:1-->";
    private static final String FORMS = "<form data-pe-id='x' data-pe-comp='y'><input name='getAttribute'><i data-pe-e='9'></i><!--c--></form>"
        + "<form data-pe-e='8'><input name='closest'><i data-pe-e='6'></i><!--d--></form><form data-pe-e='7'><input name='parentElement'><input name='parentElement'><input name='parentNode'></form>";

    private static String counter(String name, String html, String content) {
        return "public LynNode " + name + "() {\n    int n = state(0);\n    String html = \"" + html + "\";\n"
            + "    return (<div><button class=\"inc\" onClick={() -> { n++; }}>{n}</button>" + content + "</div>);\n}\n";
    }

    private static void htmlContentScenario(String scenario) throws Exception {
        LynApp app = LynApp.fromDir(project("{\"navigation\":\"spa\",\"dev\":false,\"studio\":false}",
            "ui/pages/layout.lynj", "public LynNode Layout(Object children) { return (<main>{children}</main>); }",
            "ui/pages/index.lynj", counter("Home", PLANTED, "<section html={html}></section>"),
            "ui/pages/raw.lynj", counter("Raw", PLANTED.replace("Home", "Raw"), "<section><em>by</em> {rawHtml(html)}</section>"),
            "ui/pages/clobber.lynj", counter("Clobber", FORMS, "<section html={html}></section>"),
            "ui/pages/about.lynj", "public LynNode About() { return (<h1>About</h1>); }",
            "ui/pages/browser.lynj", "public LynNode Browser() {\n    boolean open = state(false);\n    String html = state(\"<p>first</p>\");\n"
                + "    return (<div><button class=\"show\" onClick={() -> { html = \"" + PLANTED.replace("Home", "Browser") + "\"; open = true; }}>show</button><div class=\"plain\" html={html}></div>"
                + "{html != \"\" ? (<div class=\"block\" html={html}></div>) : null}{open ? (<div class=\"late\" html={html}></div>) : null}"
                + "{open ? (<div class=\"back\"><p>ours</p></div>) : (<div class=\"back\" html={html}></div>)}</div>);\n}\n"));
        DevServer server = new DevServer(app, "127.0.0.1", 0, true).start();
        try {
            String out = node(Paths.get("test/node_html_content_test.mjs").toAbsolutePath().toString(), scenario, server.baseUrl());
            ok(out.contains("NODE HTML CONTENT PASSED: " + scenario), out);
        } finally {
            server.stop();
        }
    }

    private static void htmlContentHasNoMarkers() throws Exception { htmlContentScenario("markers"); }

    private static void rawHtmlHasNoMarkers() throws Exception {
        htmlContentScenario("raw");
        LynApp app = LynApp.fromDir(project(PROD,
            "ui/pages/index.lynj", "public LynNode Home() { String h = \"<b data-pe-e='1'>x</b><!--pe:t:1--><!pe:t:1>\"; return (<div>{rawHtml(h)}{\"rawHtml(1)\"}{h.isEmpty() ? null : rawHtml(h + \"2\")}{rawHtml(renderComponent(\"Tick\", mapOf()).html())}</div>); }",
            "ui/components/tick.lynj", "public LynNode Tick() { int n = state(0); return (<button onClick={() -> { n++; }}>{n}</button>); }"));
        String page = app.handle(req("GET", "/", "", headers("Host", "app.example"), null, "203.0.113.1")).body();
        ok(page.contains("<b data-x-pe-e='1'>x</b><!-- pe:t:1--><! pe:t:1>rawHtml(1)<b data-x-pe-e='1'>x</b><!-- pe:t:1--><! pe:t:1>2<button data-pe-id=\""), "Strings keep their text, and rendered components their markers:\n" + page);
    }

    private static void formsDoNotStopIslands() throws Exception { htmlContentScenario("clobber"); }

    private static void htmlFromTheBrowserIsMarked() throws Exception { htmlContentScenario("browser"); }

    private static void htmlContentCannotReachRowHandlers() throws Exception { htmlContentScenario("rows"); }

    private static void navigationSwapsInOnlyPages() throws Exception { htmlContentScenario("nav"); }

    /** id="__lynZ" in the page is window.__lynZ until the runtime assigns it. */
    private static void clobberedZIndexStore() throws Exception {
        Path probe = Files.createTempFile("lynj-z-", ".cjs");
        Java8.writeString(probe, "const element = Object.freeze(new (class HTMLElement {})());\nconst global = { __lynZ: element };\n"
            + "const jv = eval(require('fs').readFileSync(process.argv[2], 'utf8'))({ php: {}, global });\n"
            + "const first = jv.zIndexNext('modal');\nconst second = jv.zIndexNext('modal');\njv.zIndexRelease('modal', second);\n"
            + "console.log(JSON.stringify([second - first, jv.zIndexNext('modal') - first, global.__lynZ !== element]));\n");
        eq("[1,1,true]", node(probe.toString(), Paths.get("runtime/java.js").toAbsolutePath().toString()).trim(), "Layers stack whatever window.__lynZ was");
        Files.deleteIfExists(probe);
    }

    private static String dist(String file) {
        return Paths.get("runtime/dist", file).toAbsolutePath().toString();
    }

    private static String node(String... args) throws Exception {
        List<String> cmd = new ArrayList<>(Arrays.asList(args));
        cmd.add(0, "node");
        Process proc = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        // A walk round in circles shows as a failure, not as a hung test run
        Thread killer = new Thread(() -> {
            try {
                if (!proc.waitFor(60, java.util.concurrent.TimeUnit.SECONDS)) proc.destroyForcibly();
            } catch (InterruptedException ignored) { /* the test ended */ }
        });
        killer.setDaemon(true);
        killer.start();
        String out = new String(Java8.readAllBytes(proc.getInputStream()), StandardCharsets.UTF_8);
        eq(0, proc.waitFor(), "node " + String.join(" ", args) + "\n" + out);
        return out;
    }

    private static void dataNeverBecomesScriptText() throws Exception {
        for (String el : new String[] { "<script>var n = {n};</script>", "<script><>{n}</></script>" }) {
            try {
                LynApp.fromDir(project(PROD, "ui/pages/index.lynj",
                    "public LynNode Home() { String n = Page.query(\"n\"); return (<div>" + el + "</div>); }"));
                ok(false, el + " with a value inside must not compile: escaping for HTML doesn't make it safe there");
            } catch (RuntimeException e) {
                ok(String.valueOf(e.getMessage()).contains("html={"), "The error says what to do instead: " + e.getMessage());
            }
        }
        LynApp app = LynApp.fromDir(project(PROD, "ui/pages/index.lynj",
            "public LynNode Home() { return (<div><script>{\"go(1)\"}</script><script html={\"go(2)\"}></script></div>); }"));
        String page = app.handle(req("GET", "/", "", headers(), null, "203.0.113.1")).body();
        ok(page.contains("<script>go(1)</script>") && page.contains("<script data-pe-html=\"\">go(2)</script>"), "Literals and html={...} still work");
    }

    private static void csvExportIsNeutralised() throws Exception {
        String html = dev.lyn.studio.SharedUi.file("admin.html");
        // exportCsv() of the shared page escapes each cell with these two
        StringBuilder fn = new StringBuilder();
        for (String line : html.split("\n")) {
            String l = line.trim();
            if (l.startsWith("const csvText = ") || l.startsWith("const escCsv = ")) fn.append(l).append('\n');
        }
        ok(fn.indexOf("csvText = ") > 0 && fn.indexOf("escCsv = ") > 0, "admin.html has csvText and escCsv for exports");
        String js = fn + "console.log(JSON.stringify(['=1+1','+1+1','-cmd','@x','\\tx','\\r=x','  =1','-5','-5.25','+49 170','1e3',-7,null,'a\"b','ok'].map(escCsv)));";
        Process p = new ProcessBuilder("node", "-e", js).redirectErrorStream(true).start();
        p.getOutputStream().close();
        String out = new String(Java8.readAllBytes(p.getInputStream()), StandardCharsets.UTF_8).trim();
        eq(0, p.waitFor(), "node ran: " + out);
        eq("[\"\\\"'=1+1\\\"\",\"\\\"'+1+1\\\"\",\"\\\"'-cmd\\\"\",\"\\\"'@x\\\"\",\"\\\"'\\tx\\\"\",\"\\\"'\\r=x\\\"\",\"\\\"'  =1\\\"\",\"\\\"-5\\\"\",\"\\\"-5.25\\\"\",\"\\\"'+49 170\\\"\",\"\\\"1e3\\\"\",\"\\\"-7\\\"\",\"\\\"\\\"\",\"\\\"a\\\"\\\"b\\\"\",\"\\\"ok\\\"\"]",
            out, "Formula-like cells get a leading apostrophe, negative numbers don't");
        ok(html.contains("cols.map(escCsv)") && html.contains("rows.map(r => cols.map(c => escCsv("), "exportCsv() uses it for every cell");
    }
}
