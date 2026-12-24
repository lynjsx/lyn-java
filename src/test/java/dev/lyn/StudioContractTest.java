package dev.lyn;

import dev.lyn.admin.AdminPanel;
import dev.lyn.auth.LynAuth;
import dev.lyn.cache.LynCache;
import dev.lyn.db.LynDb;
import dev.lyn.env.LynEnv;
import dev.lyn.http.*;
import dev.lyn.queue.LynQueue;
import dev.lyn.service.LynService;
import dev.lyn.studio.*;
import dev.lyn.testing.LynAppTester;
import dev.lyn.ui.RemoteRegistry;
import dev.lyn.ui.UiKit;
import dev.lyn.util.Java8;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * The contract every Lyn port keeps (lyn-php's docs/studio-api.md): the shared page files byte for byte, and for each
 * Studio action its guard and the shape of its answer.
 */
@SuppressWarnings("unchecked")
public final class StudioContractTest {
    private static int assertions = 0;

    /** lyn-php's files (src/Dev/ui): a copy that differs is never edited, only copied again. */
    private static final String[][] SHARED = {
        { "studio.html", "1af507295f019ce5d2013dccbcea52c4df0565350ab44c1b7bfd67b395355c7c" },
        { "studio-graph.js", "7fa92d536a4584e9d39c6a51505d993c2cf44e47338fc7f1133c532c4e035125" },
        { "admin.html", "f9b534977f4673dbffa9e72bfd425f4fba7b3fb0e84acf7d586c30bf368269ec" },
        { "admin-login.html", "5220f7b6c6574481085bf999c6433bf12d7172de22af5c00d9eecd8f4c4ddc14" },
        { "admin-forbidden.html", "0bed1b8ecdfe8ff33415ce8d042afc007ca486075eadeed1a5bd02b8ab32e16a" },
    };

    private static final String[] READS = { "overview", "routes", "graph", "services", "middlewares", "impersonation", "db/tables", "migrations",
        "queue", "cache", "profiler", "ui/catalog", "diagnostics", "db/connections", "schedules" };
    private static final String[] STUDIO_CALLS = { "ui/remote", "ui/remote/preview", "live", "mail", "mail/message" };
    private static final String[] MUTATIONS = { "impersonation/start", "impersonation/stop", "env/reveal", "db/query", "migrations/run", "migrations/rollback",
        "queue/work", "queue/retry", "queue/forget", "cache/forget", "cache/flush", "profiler/clear", "ui/remote/install", "ui/add", "ui/crud", "ui/export",
        "ui/install", "live/send", "schedules/run", "mail/clear" };

    public static void main(String[] args) throws Exception {
        System.out.println("StudioContractTest PASSED (" + runAll() + " assertions)!");
    }

    public static int runAll() throws Exception {
        assertions = 0;
        reset();
        try {
            sharedFiles();
            onePass();
            guards();
            guardOption();
            overviewRoutesAndMiddleware();
            brokenProject();
            impersonation();
            database();
            queueAndCache();
            profiler();
            components();
            onlineComponents();
            Set<String> left = new TreeSet<>(ContractShapes.actions());
            left.removeAll(COMPARED);
            left.removeIf(a -> a.equals("schema") || a.startsWith("rbac")); // the console's: AdminContractTest
            left.removeIf(a -> a.matches("(?:live|schedules|mail)(?:/.*)?|db/connections")); // StudioActivityTest
            left.removeIf(a -> a.matches("(?:workflows|traces)(?:/.*)?")); // lyn-java has neither
            eq(Collections.emptySet(), left, "every answer of the contract was compared");
        } finally {
            reset();
        }
        return assertions;
    }

    private static void reset() {
        AdminRegistry.reset();
        AdminGroups.reset();
        Permissions.reset();
        LynAuth.reset();
        LynDb.reset();
        LynCache.reset();
        LynQueue.reset();
        LynService.reset();
        LynEnv.clear();
        RemoteRegistry.setFetcher(null);
    }

    // ---------------------------------------------------------------------------------------------

    static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError("Assertion failed: " + msg);
    }

    static void eq(Object expected, Object actual, String msg) {
        assertions++;
        if (!Objects.equals(expected, actual)) throw new AssertionError(msg + " — expected <" + expected + "> but got <" + actual + ">");
    }

    private static Map<String, Object> shape(String what, Map<String, Object> m, String... keys) {
        for (String k : keys) ok(m.containsKey(k), what + " has \"" + k + "\": " + m);
        return m;
    }

    private static Path project(String... files) throws Exception {
        Path dir = Files.createTempDirectory("lynj-contract-");
        for (int i = 0; i < files.length; i += 2) {
            Path p = dir.resolve(files[i]);
            Files.createDirectories(p.getParent());
            Java8.writeString(p, files[i + 1]);
        }
        return dir;
    }

    private static final String LYN_JSON = "{\"name\":\"Shop\",\"sources\":{\"ui\":\"\"},\"navigation\":\"mpa\"}";

    private static Path shop() throws Exception {
        return project(
            "lyn.json", LYN_JSON,
            ".env", "APP_KEY=0123456789abcdef0123456789abcdef\nREGION=eu\n",
            "app/AppSetup.java", String.join("\n",
                "package dev.lyn.compiled;",
                "import dev.lyn.http.*; import dev.lyn.auth.*; import java.util.*;",
                "public class AppSetup {",
                "  public static void configure(LynApp app) {",
                "    app.use(LynApp.sessionMiddleware(null));",
                "    app.use((req, next) -> next.apply(req));",
                "    app.middleware(\"audit\", (req, next) -> next.apply(req));",
                "  }",
                "}"),
            "ui/pages/layout.lynj", "public LynNode Frame(LynNode children) { return (<main>{children}</main>); }",
            "ui/pages/index.lynj", String.join("\n",
                "public Map<String, Object> saveNote(String title, String password = \"\") {",
                "    if (title.equals(\"boom\")) throw new IllegalStateException(\"note store is gone\");",
                "    return mapOf(\"title\", title, \"by\", LynAuth.user() == null ? null : get(LynAuth.user(), \"name\"));",
                "}",
                "public LynNode Home() {",
                "    String title = state(\"\");",
                "    LynContext.set(\"theme\", \"dark\");",
                "    return (<button onClick={() -> { saveNote(title); }}>Save</button>);",
                "}"),
            "ui/pages/account.lynj", "@Auth(\"admin\") @RateLimit(max = 60, per = 60)\npublic LynNode Account() { return (<h1>Account</h1>); }",
            "ui/pages/me.lynj", "public LynNode Me() { return (<p>{LynAuth.user() == null ? \"nobody\" : str(get(LynAuth.user(), \"name\"))}</p>); }",
            "ui/api/notes.lynj", String.join("\n",
                "@Route(value = \"/api/notes/:id\", methods = {\"POST\"})",
                "@Permission(\"notes.write\") @Middleware(\"audit\") @Admin(group = \"Notes\", type = Admin.ACTION)",
                "public Map<String, Object> writeNote(String id) { return mapOf(\"id\", id); }",
                "@Route(\"/api/ping\")",
                "public Map<String, Object> ping() { return mapOf(\"ok\", true); }"));
    }

    private static final Map<String, String> LOCAL = Java8.stringMap("Host", "localhost:8080");

    private static Map<String, String> with(Map<String, String> base, String... kv) {
        Map<String, String> out = new LinkedHashMap<>(base);
        for (int i = 0; i < kv.length; i += 2) out.put(kv[i], kv[i + 1]);
        return out;
    }

    private static LynResponse call(LynApp app, String method, String action, Map<String, String> headers, String ip) {
        String query = action.contains("?") ? action.substring(action.indexOf('?') + 1) : "";
        String path = "/_lyn/studio" + (action.isEmpty() ? "" : "/api/" + action.split("\\?")[0]);
        byte[] body = method.equals("POST") ? "{}".getBytes(StandardCharsets.UTF_8) : null;
        return app.handle(new LynRequest(method, path, query, with(headers, "Content-Type", "application/json"), body, ip));
    }

    private static Map<String, Object> get(LynAppTester t, String action) { return asAgreed(action, t.get("/_lyn/studio/api/" + action).assertOk()).jsonMap(); }

    private static LynAppTester.Result post(LynAppTester t, String action, Object... body) {
        return asAgreed(action, t.studioPost("/_lyn/studio/api/" + action, Java8.linkedMap(body)));
    }

    private static String statusAndBody(LynResponse r) { return r.status + " " + r.body(); }

    private static final Set<String> COMPARED = new TreeSet<>();

    /** An answer with the names and types the contract gives it, and no others. */
    private static LynAppTester.Result asAgreed(String action, LynAppTester.Result r) {
        if (r.status() != 200) return r;
        eq(Collections.emptyList(), ContractShapes.problems(action, r.jsonMap()), action + " answers as the contract says");
        COMPARED.add(action.split("\\?")[0]);
        return r;
    }

    // ---------------------------------------------------------------------------------------------

    private static void sharedFiles() throws Exception {
        for (String[] f : SHARED) {
            byte[] bytes = SharedUi.file(f[0]).getBytes(StandardCharsets.UTF_8);
            StringBuilder hex = new StringBuilder();
            for (byte b : java.security.MessageDigest.getInstance("SHA-256").digest(bytes)) hex.append(String.format("%02x", b));
            eq(f[1], hex.toString(), f[0] + " is lyn-php's file, unchanged");
        }
        LynAppTester t = LynAppTester.fromDir(shop());
        LynAppTester.Result page = t.get("/_lyn/studio").assertOk();
        eq(SharedUi.file("studio.html").replace("__STUDIO_GRAPH_JS__", SharedUi.file("studio-graph.js")), page.body(), "Studio's page is the file with the graph view in it");
        eq(page.body(), t.get("/_lyn/studio/").assertOk().body(), "with a slash at the end too");
        eq("text/html; charset=utf-8", page.header("Content-Type"), "Content-Type");
        eq("no-store", page.header("Cache-Control"), "Cache-Control");
        eq("nosniff", page.header("X-Content-Type-Options"), "nosniff");
        eq("DENY", page.header("X-Frame-Options"), "X-Frame-Options");
        eq("no-referrer", page.header("Referrer-Policy"), "Referrer-Policy");
        LynAppTester.Result other = t.get("/_lyn/studio/nothing").assertStatus(404);
        eq("Not Found", other.body(), "anything else under Studio");
        t.get("/_lyn/studio/api/nothing").assertStatus(404).assertJsonPath("error", "Unknown studio endpoint");
    }

    private static void onePass() {
        eq("a __TWO__ b 2 __THREE__", SharedUi.fill("a __ONE__ b __TWO__ __THREE__", Java8.stringMap("__ONE__", "__TWO__", "__TWO__", "2")),
            "a value that names another placeholder stays as it is");
        eq("\"\\u003C/script\\u003E \\u0026 \\u0027 \\u0022 / \"", SharedUi.scriptJson("</script> & ' \" / "), "JSON inside a script");
        String forbidden = SharedUi.adminForbiddenPage("A & B", "/_lyn/admin", "<b>__ADMIN_TITLE__</b>");
        ok(forbidden.contains("A &amp; B") && forbidden.contains("&lt;b&gt;__ADMIN_TITLE__&lt;/b&gt;"), "HTML-escaped, in one pass");
    }

    /** Each action's guard, as docs/studio-api.md lists it. */
    private static void guards() throws Exception {
        LynApp app = LynApp.fromDir(shop());
        String me = "127.0.0.1";
        List<String> all = new ArrayList<>(Arrays.asList(READS));
        all.addAll(Arrays.asList(STUDIO_CALLS));
        all.addAll(Arrays.asList(MUTATIONS));
        all.add("ui/remote/demo");
        all.add("db/rows");
        all.add("");
        Map<String, String> studio = with(LOCAL, "X-Lyn-Studio", "1");
        for (String a : all) {
            String m = Arrays.asList(MUTATIONS).contains(a) ? "POST" : "GET";
            eq(403, call(app, m, a, with(studio, "Host", "evil.example"), me).status, a + ": a foreign Host (DNS rebinding)");
            eq(403, call(app, m, a, with(studio, "Sec-Fetch-Site", "cross-site"), me).status, a + ": cross-site");
            eq(403, call(app, m, a, with(studio, "Origin", "http://localhost:9999"), me).status, a + ": the Origin of another port");
            eq(403, call(app, m, a, studio, "192.168.1.20").status, a + ": another computer");
            eq(403, call(app, m, a, with(studio, "X-Forwarded-For", "203.0.113.9"), me).status, a + ": behind a proxy");
            LynResponse r = call(app, m, a, with(studio, "Host", "evil.example"), me);
            ok(r.body().startsWith("{\"error\":") && r.header("Content-Type").startsWith("application/json"), a + ": refused with JSON");
        }
        for (String a : READS) {
            eq(200, call(app, "GET", a, LOCAL, me).status, a + " is a read");
            eq("no-store", call(app, "GET", a, LOCAL, me).header("Cache-Control"), a + " is never stored");
        }
        for (String a : STUDIO_CALLS) {
            eq(403, call(app, "GET", a, LOCAL, me).status, a + " without X-Lyn-Studio");
            eq(403, call(app, "GET", a, with(studio, "Sec-Fetch-Site", "same-site"), me).status, a + " from another site of the same domain");
        }
        for (String a : MUTATIONS) {
            LynResponse r = call(app, "GET", a, studio, me);
            eq(405, r.status, a + " is a POST");
            eq("POST", r.header("Allow"), a + " names the method");
            eq(403, call(app, "POST", a, LOCAL, me).status, a + " without X-Lyn-Studio");
            eq(403, call(app, "POST", a, with(LOCAL, "X-Lyn-Studio", "0"), me).status, a + " with another value");
            eq(403, call(app, "POST", a, with(studio, "Sec-Fetch-Site", "same-site"), me).status, a + " same-site");
        }
        LynResponse demo = call(app, "GET", "ui/remote/demo", studio, me);
        eq(403, demo.status, "a demo without Sec-Fetch-Site");
        ok(demo.header("Content-Type").startsWith("text/plain"), "in text");
        eq(400, call(app, "GET", "ui/remote/demo", with(LOCAL, "Sec-Fetch-Site", "same-origin"), me).status, "a demo asked for by Studio's frame");
        // Studio's page has the referrer policy no-referrer, so a browser may send "null" with its own POST
        eq(200, call(app, "POST", "profiler/clear", with(studio, "Origin", "null", "Sec-Fetch-Site", "same-origin"), me).status, "Origin: null with Studio's header");
        eq(403, call(app, "GET", "overview", with(LOCAL, "Origin", "null"), me).status, "Origin: null without it");
        for (String none : new String[] { "", "cross-origin", "same-origin, cross-site", "\u00ff" }) eq(403, call(app, "GET", "overview", with(LOCAL, "Sec-Fetch-Site", none), me).status, "a Sec-Fetch-Site no browser sends: " + none);
        for (String none : new String[] { "local\0host", "\u00ff\u00fe", "localhost\0.evil.example", "a b", ":", "[", "http://localhost" }) {
            eq(403, call(app, "GET", "overview", with(LOCAL, "Host", none), me).status, "a Host that is no name: " + none);
            eq(403, call(app, "GET", "overview", with(LOCAL, "Origin", "http://" + none), me).status, "nor as an Origin");
        }
        eq(200, call(app, "GET", "overview", with(LOCAL, "Host", "[::1]:8080", "Origin", "http://[::1]:8080"), "::1").status, "IPv6");
        eq(200, call(app, "GET", "overview", with(LOCAL, "Host", "shop.localhost", "Origin", "http://shop.localhost"), me).status, "*.localhost on port 80");

        LynEnv.set("LYN_STUDIO_HOSTS", "devbox.internal, other.internal:8080");
        try {
            eq(200, call(app, "GET", "overview", with(LOCAL, "Host", "devbox.internal:8080"), me).status, "a name of LYN_STUDIO_HOSTS");
            eq(200, call(app, "GET", "overview", with(LOCAL, "Host", "other.internal"), me).status, "another one");
        } finally {
            LynEnv.unset("LYN_STUDIO_HOSTS");
        }
        eq(403, call(app, "GET", "overview", with(LOCAL, "Host", "devbox.internal:8080"), me).status, "and not without it");
        app.project().close();
    }

    /** app.studio(guard): on in production, for the requests the guard answers true for. */
    private static void guardOption() throws Exception {
        LynConfig cfg = LynConfig.load(shop());
        cfg.dev = false;
        LynApp app = new LynApp(cfg);
        eq(404, call(app, "GET", "", LOCAL, "127.0.0.1").status, "off in production");
        app.studio(req -> "yes".equals(req.header("x-pass")));
        Map<String, String> remote = Java8.stringMap("Host", "shop.example", "X-Pass", "yes");
        eq(200, call(app, "GET", "overview", remote, "203.0.113.9").status, "a guard opens it to another computer");
        eq(403, call(app, "GET", "overview", with(remote, "X-Pass", "no"), "203.0.113.9").status, "and to nobody else");
        eq("{\"error\":\"Forbidden\"}", call(app, "GET", "overview", with(remote, "X-Pass", "no"), "127.0.0.1").body(), "this computer included");
        eq(403, call(app, "GET", "overview", with(remote, "Sec-Fetch-Site", "cross-site"), "203.0.113.9").status, "cross-site stays refused");
        eq(403, call(app, "POST", "profiler/clear", remote, "203.0.113.9").status, "and a mutation without the header");
        app.studio(req -> true, "admin.shop.example");
        eq(403, call(app, "GET", "overview", remote, "203.0.113.9").status, "with allowed hosts only those");
        eq(200, call(app, "GET", "overview", with(remote, "Host", "admin.shop.example"), "203.0.113.9").status, "at the allowed host");
        guardsAskWhoIsSignedIn(app);
        boolean refused = false;
        try { app.studio(null); } catch (IllegalArgumentException e) { refused = true; }
        ok(refused, "app.studio() needs a guard");
        app.project().close();
    }

    /** The guard the docs show, app.studio(req -> LynAuth.can("studio")): it is about the visitor, and about who is behind "sign in as". */
    private static void guardsAskWhoIsSignedIn(LynApp app) {
        LynAuth.setSecret("guard-test-secret-of-32-bytes-or-more!");
        Map<String, Object> ann = Java8.linkedMap("id", 1, "name", "Ann", "role", "admin"), bob = Java8.linkedMap("id", 2, "name", "Bob", "role", "member");
        LynAuth.registerUsers(Java8.listOf(ann, bob));
        LynAuth.defineGate("studio", u -> "admin".equals(((Map<String, Object>) u).get("role")));
        app.use(LynApp.sessionMiddleware(LynAuth.SESSION_COOKIE));
        app.studio(req -> LynAuth.can("studio") && ((Map<String, Object>) req.user).get("name").equals("Ann"), "shop.example");
        app.admin(AdminPanel.config().guard(req -> LynAuth.can("studio")).allowedHosts("shop.example"));
        Map<String, String> guest = Java8.stringMap("Host", "shop.example", "X-Lyn-Studio", "1", "X-Lyn-Admin", "1", "Content-Type", "application/json");
        Map<String, String> asAnn = with(guest, "Cookie", LynAuth.SESSION_COOKIE + "=" + LynAuth.encodeSession(ann, 600)), asBob = with(guest, "Cookie", LynAuth.SESSION_COOKIE + "=" + LynAuth.encodeSession(bob, 600));
        eq("403 200 403", call(app, "GET", "impersonation", guest, "203.0.113.9").status + " " + call(app, "GET", "impersonation", asAnn, "203.0.113.9").status + " "
            + call(app, "GET", "impersonation", asBob, "203.0.113.9").status, "Studio: a guest, an admin, a member");
        StringBuilder console = new StringBuilder();
        for (Map<String, String> h : Java8.listOf(guest, asAnn, asBob)) console.append(app.handle(new LynRequest("GET", "/_lyn/admin/api/schema", "", h, null, "203.0.113.9")).status).append(' ');
        eq("403 200 403 ", console.toString(), "the Admin Console's guard too");

        LynResponse started = app.handle(new LynRequest("POST", "/_lyn/studio/api/impersonation/start", "", asAnn, "{\"id\":2}".getBytes(StandardCharsets.UTF_8), "203.0.113.9"));
        eq(200, started.status, "Ann acts as Bob: " + started.body());
        Map<String, String> acting = with(asAnn, "Cookie", asAnn.get("Cookie") + "; " + started.headers.get("Set-Cookie").split(";")[0]);
        LynResponse now = call(app, "GET", "impersonation", acting, "203.0.113.9");
        ok(now.status == 200 && now.body().contains("\"impersonatorId\":1") && now.body().contains("Bob"), "Studio still answers Ann, about Bob: " + now.body());
        eq(403, call(app, "GET", "impersonation", with(acting, "Cookie", asBob.get("Cookie") + "; " + started.headers.get("Set-Cookie").split(";")[0]), "203.0.113.9").status, "but not somebody else with that cookie");
        LynResponse stopped = app.handle(new LynRequest("POST", "/_lyn/studio/api/impersonation/stop", "", acting, null, "203.0.113.9"));
        ok(stopped.status == 200 && stopped.body().contains("Ann"), "and she can stop: " + stopped.body());
    }

    private static void overviewRoutesAndMiddleware() throws Exception {
        LynApp app = LynApp.fromDir(shop());
        LynAppTester t = new LynAppTester(app);
        Map<String, Object> o = shape("overview", get(t, "overview"), "root", "navigation", "filesCount", "componentsCount", "interactiveComponentsCount",
            "staticComponentsCount", "pagesCount", "endpointsCount", "serverFunctionsCount", "dbConnected", "dbDriver", "tablesCount", "recentRequests",
            "recentErrors", "lastCompile", "refreshMs", "env", "framework", "features", "text");
        eq("mpa", o.get("navigation"), "navigation");
        eq(5L, ((Number) o.get("filesCount")).longValue(), "filesCount");
        eq(3L, ((Number) o.get("pagesCount")).longValue(), "pagesCount");
        eq(1L, ((Number) o.get("interactiveComponentsCount")).longValue(), "interactiveComponentsCount");
        eq(false, o.get("dbConnected"), "no database");
        shape("lastCompile", (Map<String, Object>) o.get("lastCompile"), "durationMs", "compiledFiles", "totalFiles", "time", "timestamp");
        eq(Java8.listOf(Java8.linkedMap("key", "APP_KEY", "value", "0123••••••••cdef", "masked", true), Java8.linkedMap("key", "REGION", "value", "eu", "masked", false)),
            o.get("env"), "env");
        Map<String, Object> f = shape("framework", (Map<String, Object>) o.get("framework"), "name", "id", "lang", "version", "fileExt", "runtime",
            "runtimeVersion", "componentsRepo", "keywords");
        eq("lyn-java", f.get("id"), "framework.id");
        eq("java", f.get("lang"), "framework.lang");
        eq(LynConfig.VERSION, f.get("version"), "framework.version");
        for (Object k : (List<Object>) f.get("keywords")) ok(String.valueOf(k).matches("[A-Za-z_][A-Za-z0-9_]*"), "keyword " + k);
        eq(29, ((List<Object>) o.get("features")).size(), "every Studio feature");
        for (String none : new String[] { "activity.workflows", "activity.traces" }) ok(!((List<Object>) o.get("features")).contains(none), "nothing to show there: " + none);
        for (String none : new String[] { "workflows", "workflows/run", "traces", "traces/trace", "traces/clear", "live/notify" }) {
            eq("404 {\"error\":\"Unknown studio endpoint\"}", statusAndBody(call(app, "POST", none, with(LOCAL, "X-Lyn-Studio", "1"), "127.0.0.1")), none);
        }
        shape("text", (Map<String, Object>) o.get("text"), "envEmpty", "cacheEmpty", "servicesEmpty", "rpcPlaceholder", "middlewareEmpty", "accountsEmpty",
            "dbNotConnected", "liveEmpty", "liveEventsEmpty", "schedulesEmpty", "schedulesNote", "mailEmpty", "queueEmpty", "queueProgressEmpty", "crudAuthLabel", "bundlePlaceholder");
        ok(!String.valueOf(o.get("text")).contains("<?php"), "in Java");

        eq("eu", post(t, "env/reveal", "key", "REGION").assertOk().jsonMap().get("value"), "a value of .env");
        post(t, "env/reveal", "key", "PATH").assertStatus(404);

        Map<String, Object> r = shape("routes", get(t, "routes"), "pages", "endpoints", "serverFunctions");
        Map<String, Object> page = byKey(r, "pages", "path", "/account");
        eq(Java8.linkedMap("method", "GET", "path", "/account", "component", "Account", "layouts", Java8.listOf("Frame"),
            "attributes", Java8.listOf("@Auth(\"admin\")", "@RateLimit(60/60s)")), page, "a page");
        eq(Java8.linkedMap("method", "POST", "path", "/api/notes/:id", "function", "writeNote", "params", Java8.listOf(Java8.linkedMap("name", "id", "type", "String", "optional", false)),
            "attributes", Java8.listOf("@Middleware(\"audit\")", "@Admin(Notes:action)", "@Permission(\"notes.write\")")), byKey(r, "endpoints", "function", "writeNote"), "an endpoint");
        Map<String, Object> fn = byKey(r, "serverFunctions", "function", "saveNote");
        eq(Java8.listOf("ui/pages/index.lynj"), fn.get("callers"), "callers");
        eq("ui/pages/index.lynj", fn.get("path"), "the function's file");
        eq("saveNote(String title, String password)", fn.get("signature"), "signature");
        eq(Java8.listOf(Java8.linkedMap("name", "title", "type", "String", "optional", false), Java8.linkedMap("name", "password", "type", "String", "optional", true)),
            fn.get("params"), "params");
        shape("a server function", fn, "line", "attributes");

        Map<String, Object> mw = shape("middlewares", get(t, "middlewares"), "global", "builtin", "routes");
        eq(Java8.listOf("LynApp.sessionMiddleware", "AppSetup (lambda)"), mw.get("global"), "the names of app.use()'s middlewares");
        for (Object b : (List<Object>) mw.get("builtin")) shape("builtin", (Map<String, Object>) b, "name", "usage", "description");
        eq(Java8.linkedMap("kind", "page", "method", "GET", "target", "/account", "symbol", "Account",
            "middlewares", Java8.listOf("@Auth(\"admin\")", "@RateLimit(60/60s)"), "protected", true), byKey(mw, "routes", "target", "/account"), "the page's row");
        eq(true, byKey(mw, "routes", "symbol", "writeNote").get("protected"), "@Permission protects");
        eq(false, byKey(mw, "routes", "target", "/api/ping").get("protected"), "an open endpoint");
        Map<String, Object> rpc = byKey(mw, "routes", "symbol", "saveNote");
        eq("rpc", rpc.get("kind"), "rpc row");
        eq("RPC", rpc.get("method"), "rpc method");
        eq("saveNote()", rpc.get("target"), "rpc target");

        eq(Java8.linkedMap("self", "app", "services", Collections.emptyList()), get(t, "services"), "no services");
        LynService.register("billing", "http://user:pw@127.0.0.1:9", "s3cret-of-the-mesh");
        LynEnv.set("LYN_SERVICE", "web");
        Map<String, Object> services = get(t, "services");
        eq("web", services.get("self"), "self");
        Map<String, Object> s = byKey(services, "services", "name", "billing");
        shape("a service", s, "name", "url", "urls", "replicas", "prefixes", "timeoutSeconds", "retries", "signed");
        eq(true, s.get("signed"), "signed");
        ok(!services.toString().contains("s3cret") && !services.toString().contains("user:pw"), "never its secret or a password in its URL");
        LynEnv.clear();
        LynService.reset();
        app.project().close();
    }

    private static Map<String, Object> byKey(Map<String, Object> of, String list, String key, Object value) {
        for (Object o : (List<Object>) of.get(list)) if (value.equals(((Map<String, Object>) o).get(key))) return (Map<String, Object>) o;
        throw new AssertionError("no " + key + " = " + value + " in " + of.get(list));
    }

    /** Studio opens while a file doesn't compile, and says where the mistake is. */
    private static void brokenProject() throws Exception {
        Path dir = shop();
        LynAppTester t = LynAppTester.fromDir(dir);
        Map<String, Object> d = get(t, "diagnostics");
        eq(5L, ((Number) d.get("files")).longValue(), "files");
        eq(Collections.emptyList(), d.get("problems"), "no problems");
        Java8.writeString(dir.resolve("ui/pages/me.lynj"), "public LynNode Me() {\n  return (<p>{unknownName}</p>);\n}");
        t.get("/_lyn/studio").assertOk();
        eq(3L, ((Number) get(t, "overview").get("pagesCount")).longValue(), "the overview describes the last good build");
        List<Object> problems = (List<Object>) get(t, "diagnostics").get("problems");
        eq(1, problems.size(), "one problem: " + problems);
        Map<String, Object> p = shape("a problem", (Map<String, Object>) problems.get(0), "message", "file", "line", "column");
        eq("ui/pages/me.lynj", p.get("file"), "its file");
        eq(2L, ((Number) p.get("line")).longValue(), "its line");
        ok(t.get("/_lyn/studio/api/routes").assertStatus(500).jsonMap().get("error") instanceof String, "an exception in an action is a 500 with its message");
        get(t, "graph");
        Java8.writeString(dir.resolve("ui/pages/me.lynj"), "public LynNode Me() { return (<p>ok</p>); }");
        eq(Collections.emptyList(), get(t, "diagnostics").get("problems"), "fixed");
        t.app().project().close();
    }

    private static String cookie(LynAppTester.Result r) { return r.header("Set-Cookie").split(";")[0]; }

    private static void impersonation() throws Exception {
        LynApp app = LynApp.fromDir(shop());
        LynAppTester t = new LynAppTester(app);
        LynAuth.registerUsers(Java8.listOf(
            Java8.<String, Object>linkedMap("id", 1, "name", "Ada", "email", "ada@example.com", "role", "admin", "password", "pbkdf2$secret"),
            Java8.<String, Object>linkedMap("id", 2, "name", "Bob", "email", "bob@example.com", "role", "member", "password", "pbkdf2$secret")));
        Map<String, Object> before = shape("impersonation", get(t, "impersonation"), "currentUser", "isImpersonating", "impersonatorId", "accounts");
        eq(null, before.get("currentUser"), "nobody is signed in");
        eq(2, ((List<Object>) before.get("accounts")).size(), "the accounts");
        ok(!before.toString().contains("pbkdf2"), "without their password hashes");
        post(t, "impersonation/start").assertStatus(400);
        post(t, "impersonation/start", "id", 99).assertStatus(404);

        LynAppTester.Result start = post(t, "impersonation/start", "id", 2).assertOk().assertJsonPath("ok", true).assertJsonPath("isImpersonating", true).assertJsonPath("currentUser.name", "Bob");
        ok(start.header("Set-Cookie").contains("HttpOnly") && start.header("Set-Cookie").contains("SameSite=Lax"), "the cookie: " + start.header("Set-Cookie"));
        t.get("/me").assertSee("nobody");
        LynAppTester bob = new LynAppTester(app).withHeader("Cookie", cookie(start));
        bob.get("/me").assertSee("Bob");
        bob.rpc("saveNote", "x").assertJsonPath("result.by", "Bob");
        eq(null, get(bob, "impersonation").get("impersonatorId"), "a visitor who wasn't signed in");
        LynAppTester.Result stopped = post(new LynAppTester(app).withHeader("Cookie", cookie(post(t, "impersonation/start", "id", 1))), "impersonation/stop").assertOk().assertJsonPath("isImpersonating", false);
        eq(null, stopped.jsonMap().get("currentUser"), "is nobody again afterwards, and the answer says so");

        // Signed in as Ada, acting as Bob: Ada is the one behind it
        String session = LynAuth.SESSION_COOKIE + "=" + LynAuth.encodeSession(Java8.<String, Object>linkedMap("id", 1, "name", "Ada"), 600);
        LynAppTester ada = new LynAppTester(app).withHeader("Cookie", session);
        ada.get("/me").assertSee("Ada");
        String both = session + "; " + cookie(post(ada, "impersonation/start", "email", "BOB@example.com").assertOk().assertJsonPath("impersonatorId", 1));
        LynAppTester adaAsBob = new LynAppTester(app).withHeader("Cookie", both);
        adaAsBob.get("/me").assertSee("Bob");
        eq(1L, ((Number) get(adaAsBob, "impersonation").get("impersonatorId")).longValue(), "impersonatorId");
        post(adaAsBob, "impersonation/stop").assertOk().assertJsonPath("isImpersonating", false).assertJsonPath("currentUser.name", "Ada");
        adaAsBob.get("/me").assertSee("Ada");
        bob.get("/me").assertSee("Bob");

        new LynAppTester(app).withHeader("Cookie", Impersonation.COOKIE + "=" + String.format("%032x", 7)).get("/me").assertSee("nobody");
        app.project().close();

        // Without Studio the cookie means nothing
        LynConfig prod = LynConfig.load(shop());
        prod.dev = false;
        LynApp live = new LynApp(prod);
        new LynAppTester(live).withHeader("Cookie", cookie(start)).get("/me").assertSee("nobody");
        live.project().close();
        LynAuth.reset();
    }

    private static void database() throws Exception {
        Path dir = shop();
        Files.createDirectories(dir.resolve("database/migrations"));
        for (String[] m : new String[][] { { "M001Books", "books" }, { "M002Tags", "tags" } }) {
            Java8.writeString(dir.resolve("database/migrations/" + m[0] + ".java"), String.join("\n",
                "package dev.lyn.compiled;",
                "import dev.lyn.db.LynDb;",
                "public class " + m[0] + " implements LynDb.Migration {",
                "  public void up(LynDb.Conn db) { LynDb.Schema.create(db, \"" + m[1] + "\", t -> { t.id(); t.string(\"title\"); t.integer(\"stock\").nullable(); }); }",
                "  public void down(LynDb.Conn db) { LynDb.Schema.drop(db, \"" + m[1] + "\"); }",
                "}"));
        }
        LynAppTester none = LynAppTester.fromDir(shop());
        eq(Java8.linkedMap("connected", false, "tables", Collections.emptyList()), get(none, "db/tables"), "no database");
        eq(Java8.linkedMap("connected", false, "migrations", Collections.emptyList()), get(none, "migrations"), "no database, no migrations");
        none.get("/_lyn/studio/api/db/rows?table=books").assertStatus(400);
        for (String a : new String[] { "db/query", "migrations/run", "migrations/rollback" }) post(none, a, "sql", "SELECT 1").assertStatus(400).assertJsonPath("error", "Database is not connected");
        none.app().project().close();

        Java8.writeString(dir.resolve("lyn.json"), LYN_JSON.replace("}\"}", "}").replaceFirst("\\{", "{\"database\":\"database/app.sqlite\","));
        LynAppTester t = LynAppTester.fromDir(dir);
        Map<String, Object> m = shape("migrations", get(t, "migrations"), "connected", "directory", "migrations");
        eq(2, ((List<Object>) m.get("migrations")).size(), "two migrations: " + m);
        eq("pending", byKey(m, "migrations", "migration", "M001Books").get("status"), "not run yet");
        shape("a migration", (Map<String, Object>) ((List<Object>) m.get("migrations")).get(0), "migration", "status", "batch", "ran_at");
        Map<String, Object> run = shape("migrations/run", post(t, "migrations/run").assertOk().jsonMap(), "ok", "applied", "migrations");
        eq(Java8.listOf("M001Books", "M002Tags"), run.get("applied"), "applied");
        eq("ran", byKey(run, "migrations", "migration", "M002Tags").get("status"), "ran");
        eq(1L, ((Number) byKey(run, "migrations", "migration", "M002Tags").get("batch")).longValue(), "in the first batch");
        eq(Collections.emptyList(), post(t, "migrations/run").jsonMap().get("applied"), "nothing left");

        for (int i = 1; i <= 30; i++) LynDb.table("books").insert(Java8.<String, Object>linkedMap("title", "Book " + i, "stock", i));
        Map<String, Object> tables = shape("db/tables", get(t, "db/tables"), "connected", "driver", "tables");
        eq("sqlite", tables.get("driver"), "driver");
        Map<String, Object> books = byKey(tables, "tables", "name", "books");
        eq(30L, ((Number) books.get("rows")).longValue(), "rows");
        eq("title", ((Map<String, Object>) ((List<Object>) books.get("columns")).get(1)).get("name"), "columns");
        Map<String, Object> rows = shape("db/rows", get(t, "db/rows?table=books&page=2&perPage=20"), "items", "total", "page", "perPage", "columns");
        eq(10, ((List<Object>) rows.get("items")).size(), "the second page");
        eq(30L, ((Number) rows.get("total")).longValue(), "total");
        eq(100L, ((Number) get(t, "db/rows?table=books&perPage=5000").get("perPage")).longValue(), "at most 100 a page");
        eq(25L, ((Number) get(t, "db/rows?table=books").get("perPage")).longValue(), "25 by default");
        t.get("/_lyn/studio/api/db/rows?table=nope").assertStatus(404).assertJsonPath("error", "Unknown table");
        t.get("/_lyn/studio/api/db/rows?table=books%22%3BDROP%20TABLE%20books").assertStatus(404);

        Map<String, Object> q = shape("a read", post(t, "db/query", "sql", "SELECT title FROM books ORDER BY id;").assertOk().jsonMap(), "type", "rows", "count", "durationMs");
        eq("select", q.get("type"), "select");
        eq(30L, ((Number) q.get("count")).longValue(), "count");
        eq(Java8.linkedMap("title", "Book 1"), ((List<Object>) q.get("rows")).get(0), "a row");
        q = post(t, "db/query", "sql", "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 500) SELECT i FROM n").assertOk().jsonMap();
        eq(200, ((List<Object>) q.get("rows")).size(), "the first 200 rows");
        eq(500L, ((Number) q.get("count")).longValue(), "and the count of all");
        ok(((List<Object>) post(t, "db/query", "sql", "EXPLAIN QUERY PLAN SELECT * FROM books").assertOk().jsonMap().get("rows")).size() > 0, "EXPLAIN QUERY PLAN");
        ok(((List<Object>) post(t, "db/query", "sql", "EXPLAIN SELECT * FROM books").assertOk().jsonMap().get("rows")).size() > 0, "EXPLAIN");
        post(t, "db/query", "sql", "").assertStatus(400);
        post(t, "db/query", "sql", "SELECT nope FROM books").assertStatus(500);
        for (String sql : new String[] { "DELETE FROM books", "SELECT 1; DELETE FROM books", "WITH x AS (SELECT 1) DELETE FROM books", "PRAGMA user_version = 4",
            "SELECT writefile('/tmp/lyn-x', 'x')", "ATTACH 'x.db' AS x", ".shell ls", "/* SELECT */ DROP TABLE books", "SELECT load_extension('x')", "SELECT 'a\n.shell ls\n'; DROP TABLE books" }) {
            String error = String.valueOf(post(t, "db/query", "sql", sql).assertStatus(403).jsonMap().get("error"));
            ok(error.startsWith("Not run, because ") && error.endsWith(". To run it anyway, enable \"Allow write queries\""), error);
        }
        eq(30L, LynDb.connection().rowCount("books"), "nothing was deleted");
        Map<String, Object> w = shape("a write", post(t, "db/query", "sql", "UPDATE books SET stock = 0 WHERE id <= 3", "allowWrite", true).assertOk().jsonMap(), "type", "affected", "durationMs");
        eq("statement", w.get("type"), "statement");
        eq(3L, ((Number) w.get("affected")).longValue(), "affected");
        eq(true, get(t, "overview").get("dbConnected"), "the overview knows");
        ok(((List<Object>) get(t, "ui/catalog").get("tables")).contains("books"), "the CRUD generator offers the table");

        Map<String, Object> back = shape("migrations/rollback", post(t, "migrations/rollback").assertOk().jsonMap(), "ok", "rolledBack", "migrations");
        eq(2, ((List<Object>) back.get("rolledBack")).size(), "the last batch");
        ok(!LynDb.connection().tables().contains("books"), "undone");
        t.app().project().close();
        LynDb.reset();
    }

    private static void queueAndCache() throws Exception {
        LynAppTester t = LynAppTester.fromDir(shop());
        LynQueue.reset();
        LynQueue.define("mail", 1, (payload, job) -> {
            job.progress(50, "half");
            if (payload.containsKey("fail")) throw new IllegalStateException("smtp is down");
            return null;
        });
        Map<String, Object> q = shape("queue", get(t, "queue"), "connected", "initialized", "stats", "jobs", "failed", "progress");
        shape("stats", (Map<String, Object>) q.get("stats"), "pending", "delayed", "reserved", "failed", "queues");
        LynQueue.dispatch("mail", Java8.<String, Object>linkedMap("to", "ada", "api_token", "tok-very-secret"));
        LynQueue.dispatch("mail", Java8.<String, Object>linkedMap("fail", true));
        LynQueue.dispatch("mail", Java8.<String, Object>linkedMap("to", "later"), 3600);
        q = get(t, "queue");
        eq(3, ((List<Object>) q.get("jobs")).size(), "three jobs");
        Map<String, Object> job = shape("a job", (Map<String, Object>) ((List<Object>) q.get("jobs")).get(0), "id", "queue", "name", "payload", "attempts", "maxAttempts",
            "priority", "availableAt", "reservedAt", "reservedBy", "uniqueKey", "lastError", "createdAt");
        ok(job.get("id") instanceof Number && ((Number) job.get("id")).doubleValue() < 9007199254740991d, "a number JavaScript keeps");
        ok(((Number) job.get("createdAt")).longValue() < 100_000_000_000L, "times are Unix seconds");
        ok(!q.toString().contains("tok-very-secret"), "secrets in a payload are hidden");
        Map<String, Object> worked = shape("queue/work", post(t, "queue/work").assertOk().jsonMap(), "ok", "processed", "stats");
        eq(2L, ((Number) worked.get("processed")).longValue(), "processed");
        eq(Java8.linkedMap("default", 1L), ((Map<String, Object>) worked.get("stats")).get("queues"), "the delayed one waits");
        q = get(t, "queue");
        Map<String, Object> failed = shape("a failed job", (Map<String, Object>) ((List<Object>) q.get("failed")).get(0), "id", "queue", "name", "payload", "exception_class", "error_message");
        eq("smtp is down", failed.get("error_message"), "its error");
        ok(String.valueOf(failed.get("exception_class")).endsWith("IllegalStateException"), "its class");
        ok(String.valueOf(failed.get("trace")).startsWith("java.lang.IllegalStateException: smtp is down\n\tat "), "and where it was thrown: " + failed.get("trace"));
        shape("progress", (Map<String, Object>) ((List<Object>) q.get("progress")).get(0), "jobId", "queue", "name", "status", "progress", "message", "result", "error", "updatedAt");
        post(t, "queue/retry").assertStatus(400);
        post(t, "queue/forget").assertStatus(400);
        post(t, "queue/retry", "id", 12345).assertStatus(404);
        Map<String, Object> retried = shape("queue/retry", post(t, "queue/retry", "id", failed.get("id")).assertOk().jsonMap(), "ok", "retried", "jobId", "stats");
        eq(1L, ((Number) retried.get("retried")).longValue(), "retried");
        post(t, "queue/work", "maxJobs", 1).assertJsonPath("processed", 1);
        post(t, "queue/retry", "all", true).assertJsonPath("retried", 1);
        post(t, "queue/work");
        post(t, "queue/forget", "id", failed.get("id")).assertOk().assertJsonPath("ok", true).assertJsonPath("removed", 1);
        post(t, "queue/forget", "id", failed.get("id")).assertStatus(404);
        post(t, "queue/forget", "all", true).assertOk().assertJsonPath("removed", 0);

        LynCache.reset();
        LynCache.put("greeting", "hello from the cache", 60);
        LynCache.put("forever", 1, null);
        Map<String, Object> c = shape("cache", get(t, "cache"), "store", "listed", "entries", "now", "error");
        eq("MemoryStore", c.get("store"), "store");
        eq(true, c.get("listed"), "listed");
        Map<String, Object> entry = shape("an entry", byKey(c, "entries", "key", "greeting"), "key", "bytes", "expiresAt");
        ok(((Number) entry.get("expiresAt")).longValue() >= ((Number) c.get("now")).longValue(), "expires later");
        eq(null, byKey(c, "entries", "key", "forever").get("expiresAt"), "never expires");
        ok(!c.toString().contains("hello from the cache"), "keys only");
        post(t, "cache/forget").assertStatus(422);
        post(t, "cache/forget", "key", "greeting").assertOk().assertJsonPath("ok", true);
        eq(null, LynCache.get("greeting"), "forgotten");
        post(t, "cache/flush").assertOk().assertJsonPath("ok", true);
        eq(null, LynCache.get("forever"), "flushed");
        LynCache.use(new LynCache.FileStore(Files.createTempDirectory("lynj-cache-")));
        LynCache.put("on disk", "x", 60);
        eq("on disk", byKey(get(t, "cache"), "entries", "key", "on disk").get("key"), "FileStore lists its keys");
        LynCache.reset();
        t.app().project().close();
    }

    private static void profiler() throws Exception {
        LynApp app = LynApp.fromDir(shop());
        LynAppTester t = new LynAppTester(app);
        t.get("/?token=tok-in-the-url&page=2");
        t.rpc("saveNote", "hello", "hunter2-password");
        t.rpc("saveNote", "boom");
        t.withHeader("Authorization", "Bearer secret-bearer").get("/api/ping");
        t.get("/_lyn/studio");
        List<Object> entries = (List<Object>) get(new LynAppTester(app), "profiler").get("entries");
        eq(4, entries.size(), "Studio's own requests aren't recorded");
        for (Object e : entries) {
            shape("a request", (Map<String, Object>) e, "id", "time", "timestamp", "method", "uri", "path", "ip", "status", "durationMs", "memoryMb", "route", "params",
                "headers", "context", "response", "queryCount", "totalSqlMs", "queries", "error");
        }
        Map<String, Object> ping = (Map<String, Object>) entries.get(0), boom = (Map<String, Object>) entries.get(1), save = (Map<String, Object>) entries.get(2), home = (Map<String, Object>) entries.get(3);
        eq(Java8.linkedMap("kind", "endpoint", "pattern", "/api/ping", "handler", "ping", "params", Collections.emptyMap()), ping.get("route"), "newest first; an endpoint");
        eq("note store is gone", boom.get("error"), "an error");
        eq(500L, ((Number) boom.get("status")).longValue(), "its status");
        eq("saveNote", ((Map<String, Object>) save.get("route")).get("handler"), "a server function");
        eq("page", ((Map<String, Object>) home.get("route")).get("kind"), "a page");
        shape("params", (Map<String, Object>) home.get("params"), "query", "route", "body", "rpc");
        shape("context", (Map<String, Object>) home.get("context"), "user", "isImpersonating", "values");
        shape("response", (Map<String, Object>) home.get("response"), "status", "size", "headers", "preview");
        String text = entries.toString();
        ok(!text.contains("tok-in-the-url") && !text.contains("hunter2-password") && !text.contains("secret-bearer"), "secrets are hidden: " + text);
        eq(1L, ((Number) get(new LynAppTester(app), "overview").get("recentErrors")).longValue(), "recentErrors");
        post(new LynAppTester(app), "profiler/clear").assertOk().assertJsonPath("ok", true);
        eq(Collections.emptyList(), get(new LynAppTester(app), "profiler").get("entries"), "cleared");
        app.project().close();
    }

    private static void components() throws Exception {
        Path dir = shop();
        LynAppTester t = LynAppTester.fromDir(dir);
        Map<String, Object> c = shape("ui/catalog", get(t, "ui/catalog"), "catalog", "componentsDir", "componentsNamespace", "tables", "files");
        eq("ui/components", c.get("componentsDir"), "componentsDir");
        ok(((List<Object>) c.get("files")).contains("ui/pages/index.lynj"), "files");
        shape("a component", byKey(c, "catalog", "name", "DataTable"), "name", "version", "category", "description", "tags", "installed");
        eq(false, byKey(c, "catalog", "name", "DataTable").get("installed"), "not installed");

        post(t, "ui/add").assertStatus(400);
        shape("ui/add", post(t, "ui/add", "name", "DataTable").assertOk().assertJsonPath("path", "ui/components/DataTable.lynj").jsonMap(), "ok", "path", "namespace");
        eq(true, byKey(get(t, "ui/catalog"), "catalog", "name", "DataTable").get("installed"), "installed");
        post(t, "ui/add", "name", "DataTable").assertStatus(500);
        post(t, "ui/add", "name", "DataTable", "force", true).assertOk();

        Map<String, Object> crud = shape("ui/crud", post(t, "ui/crud", "model", "Book", "fields", "title:string,price:float:nullable,sold:bool:nullable").assertOk().jsonMap(),
            "ok", "path", "component", "table", "route", "mode", "migration");
        ok(String.valueOf(crud.get("migration")).matches("database/migrations/M\\d{4}_\\d\\d_\\d\\d_\\d{6}_create_books\\.java"), "the migration of the table that isn't there yet: " + crud.get("migration"));
        eq("ui/pages/books.lynj", crud.get("path"), "its file");
        eq("/books", crud.get("route"), "its page");
        eq("Paginated DataTable", crud.get("mode"), "mode");
        post(t, "ui/crud").assertStatus(400);
        post(t, "ui/crud", "model", "Book").assertStatus(500);
        eq("VirtualList", post(t, "ui/crud", "model", "UserNote", "virtual", true, "auth", true).assertOk().assertJsonPath("route", "/user_notes").jsonMap().get("mode"), "virtual");
        LynDb.connect(dir.resolve("crud.sqlite").toString());
        LynDb.Schema.create("books", b -> { b.id(); b.string("title"); b.number("price").nullable(); b.bool("sold").nullable(); });
        eq(Collections.emptyList(), get(t, "diagnostics").get("problems"), "the pages it wrote compile");
        t.rpc("saveBook", Java8.linkedMap("title", "Dune", "price", "9.5", "sold", "true")).assertOk().assertJsonPath("result.id", 1).assertJsonPath("result.sold", 1);
        t.rpc("saveBook", Java8.linkedMap("title", "", "price", "x")).assertStatus(422);
        t.get("/books").assertOk().assertSee("Dune");
        t.rpc("listBooks", "dun", "title", "asc", 1, 15).assertOk().assertJsonPath("result.total", 1);
        t.rpc("listBooks", "", "id; DROP TABLE books", "x", 0, 99999).assertOk().assertJsonPath("result.perPage", 500);
        t.rpc("saveBook", Java8.linkedMap("id", 1, "title", "Dune Messiah")).assertOk().assertJsonPath("result.title", "Dune Messiah");
        t.rpc("deleteBook", 1).assertOk().assertJsonPath("result", true);
        t.get("/user_notes").assertStatus(401);
        t.rpc("listUserNotes").assertStatus(401);
        LynDb.reset();

        post(t, "ui/export").assertStatus(400);
        for (String file : new String[] { "../secret.lynj", "ui/../../x.lynj" }) post(t, "ui/export", "file", file).assertStatus(400);
        for (String file : new String[] { ".env", "lyn.json", "app/AppSetup.java", "ui/pages/nope.lynj", "/etc/hosts" }) post(t, "ui/export", "file", file).assertStatus(404);
        Map<String, Object> bundle = (Map<String, Object>) post(t, "ui/export", "file", "ui/components/DataTable.lynj", "name", "MyTable", "author", "Ada").assertOk().jsonMap().get("bundle");
        eq("lyn-ui/v1", bundle.get("schema"), "a bundle");
        eq("MyTable", bundle.get("name"), "its name");
        post(t, "ui/install").assertStatus(400);
        post(t, "ui/install", "bundle", ".env").assertStatus(500).assertDontSee("APP_KEY");
        post(t, "ui/install", "bundle", dir.resolve(".env").toString()).assertStatus(500).assertDontSee("0123456789");
        String json = dev.lyn.json.LynJson.stringify(Java8.linkedMap("schema", UiKit.SCHEMA, "name", "Hello", "language", "lynj", "source", "public LynNode Hello() { return (<b>hi</b>); }"));
        shape("ui/install", post(t, "ui/install", "bundle", json).assertOk().assertJsonPath("path", "ui/components/Hello.lynj").jsonMap(), "ok", "path", "namespace");
        t.app().project().close();
    }

    private static final String DEMO_CSP = "sandbox allow-scripts; frame-ancestors 'self'; form-action 'none'; base-uri 'none'";
    private static final String COMMIT = "0123456789012345678901234567890123456789";

    private static void onlineComponents() throws Exception {
        Path dir = shop();
        LynAppTester t = LynAppTester.fromDir(dir);
        final String card = "public LynNode Card(String title) { int n = state(0); return (<button onClick={() -> { n++; }}>{title} {n}</button>); }";
        final String demo = "public LynNode Demo() { return (<Card title=\"From the demo\" />); }";
        final List<String> asked = Collections.synchronizedList(new ArrayList<String>());
        RemoteRegistry.setFetcher(url -> {
            asked.add(url);
            if (url.contains("api.github.com/repos/acme/ui/commits/")) return new RemoteRegistry.Answer(200, "{\"sha\":\"" + COMMIT + "\"}");
            if (url.endsWith("/registry.json")) return new RemoteRegistry.Answer(200, "{\"schema\":\"lyn-registry/v1\",\"components\":[{\"name\":\"Card\",\"version\":\"1.2.0\","
                + "\"description\":\"A card\",\"category\":\"Layout\",\"tags\":[\"card\"],\"file\":\"components/Layout/Card/component/Card.lynj\",\"demo\":\"components/Layout/Card/demo/Demo.lynj\"}]}");
            if (url.endsWith("/Card.lynj")) return new RemoteRegistry.Answer(200, card);
            if (url.endsWith("/Demo.lynj")) return new RemoteRegistry.Answer(200, demo);
            return new RemoteRegistry.Answer(404, "");
        });
        LynAppTester page = new LynAppTester(t.app()).withHeader("X-Lyn-Studio", "1");
        Map<String, Object> list = shape("ui/remote", get(page, "ui/remote?repo=acme/ui"), "repo", "branch", "commit", "source", "empty", "cached", "categories", "tags", "items",
            "componentsDir", "componentsNamespace");
        eq(COMMIT, list.get("commit"), "the commit");
        Map<String, Object> item = shape("an item", byKey(list, "items", "name", "Card"), "name", "version", "description", "category", "author", "website", "contributedAt", "tags", "file",
            "demo", "docs", "faq", "image", "imageUrl", "kind", "installed");
        eq(false, item.get("installed"), "installed");
        page.get("/_lyn/studio/api/ui/remote?repo=../x").assertStatus(500);
        page.get("/_lyn/studio/api/ui/remote/preview").assertStatus(400);
        Map<String, Object> preview = shape("ui/remote/preview", get(page, "ui/remote/preview?repo=acme/ui&file=" + item.get("file")), "file", "kind", "source", "bundle");
        eq(card, preview.get("source"), "its source");
        LynAppTester frame = new LynAppTester(t.app()).withHeader("Sec-Fetch-Site", "same-origin");
        LynAppTester.Result shown = frame.get("/_lyn/studio/api/ui/remote/demo?repo=acme/ui&file=" + item.get("file") + "&demo=" + item.get("demo"));
        boolean noSandbox = shown.status() == 500 && shown.body().contains("aren't run on this system"); // CI has one: RemoteDemoTest sees to that
        if (!noSandbox) shown.assertOk().assertSee("From the demo").assertSee("padding:16px").assertHeader("X-Frame-Options", "SAMEORIGIN").assertHeader("Cache-Control", "no-store")
            .assertHeader("Content-Security-Policy", DEMO_CSP);
        frame.get("/_lyn/studio/api/ui/remote/demo?repo=acme/ui&file=" + item.get("file") + "&demo=components/Layout/Card/demo/None.lynj").assertStatus(500).assertHeader("Content-Security-Policy", DEMO_CSP)
            .assertHeader("Content-Type", "text/plain").assertSee("None.lynj");
        ok(!t.app().project().components().containsKey("Card"), "the demo isn't part of the app");

        post(t, "ui/remote/install").assertStatus(400);
        asked.clear();
        Map<String, Object> done = shape("ui/remote/install", post(t, "ui/remote/install", "repo", "acme/ui", "file", item.get("file"), "commit", COMMIT).assertOk().jsonMap(),
            "ok", "path", "namespace", "commit", "sha256");
        eq("ui/components/Card.lynj", done.get("path"), "its path");
        eq(COMMIT, done.get("commit"), "the commit that was looked at");
        ok(asked.size() == 1 && asked.get(0).contains(COMMIT), "read at that commit: " + asked);
        eq(card, Java8.readString(dir.resolve("ui/components/Card.lynj")), "the file");
        ok(Java8.readString(dir.resolve("lyn-ui.lock.json")).contains(COMMIT), "in the lock file");
        eq(true, byKey(get(page, "ui/remote?repo=acme/ui"), "items", "name", "Card").get("installed"), "installed now");
        RemoteRegistry.setFetcher(null);
        t.app().project().close();
    }
}
