package dev.lyn;

import dev.lyn.admin.AdminPanel;
import dev.lyn.auth.LynAuth;
import dev.lyn.db.LynDb;
import dev.lyn.env.LynEnv;
import dev.lyn.http.*;
import dev.lyn.json.LynJson;
import dev.lyn.studio.PortInfo;
import dev.lyn.studio.SharedUi;
import dev.lyn.testing.LynAppTester;
import dev.lyn.util.Java8;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The Admin Console's half of the contract every Lyn port keeps (lyn-php's docs/studio-api.md, section 3). */
@SuppressWarnings("unchecked")
public final class AdminContractTest {
    private static int assertions = 0;

    public static void main(String[] args) throws Exception {
        System.out.println("AdminContractTest PASSED (" + runAll() + " assertions)!");
    }

    private interface Case { void run() throws Exception; }

    public static int runAll() throws Exception {
        assertions = 0;
        for (Case c : new Case[] { AdminContractTest::pages, AdminContractTest::guards, AdminContractTest::schema, AdminContractTest::invoke,
            AdminContractTest::docs, AdminContractTest::docsSamplesCompile, AdminContractTest::textSamplesCompile, AdminContractTest::signIn, AdminContractTest::accessControl }) {
            reset();
            try {
                c.run();
            } finally {
                reset();
            }
        }
        ok(COMPARED.containsAll(Arrays.asList("schema", "rbac", "rbac/permissions", "rbac/roles", "rbac/groups", "rbac/inspect")), "every answer of the contract was compared: " + COMPARED);
        return assertions;
    }

    private static void reset() {
        AdminRegistry.reset();
        AdminGroups.reset();
        Permissions.reset();
        LynAuth.reset();
        LynDb.reset();
        LynEnv.clear();
        AdminPanel.clearRateLimits();
    }

    // ---------------------------------------------------------------------------------------------

    private static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError("Assertion failed: " + msg);
    }

    /** Whole numbers as long, whatever read them, so that parsed JSON compares with Java literals. */
    private static Object plain(Object v) {
        if (v instanceof Number) return ((Number) v).doubleValue() == ((Number) v).longValue() ? (Object) ((Number) v).longValue() : (Object) ((Number) v).doubleValue();
        if (v instanceof Map<?, ?>) {
            Map<Object, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet()) out.put(e.getKey(), plain(e.getValue()));
            return out;
        }
        if (v instanceof List<?>) {
            List<Object> out = new ArrayList<>();
            for (Object x : (List<?>) v) out.add(plain(x));
            return out;
        }
        return v;
    }

    private static void eq(Object expected, Object actual, String msg) {
        assertions++;
        if (!Objects.equals(plain(expected), plain(actual))) throw new AssertionError(msg + " — expected <" + expected + "> but got <" + actual + ">");
    }

    /** Exactly these keys, whatever their order. */
    private static Map<String, Object> keys(String what, Object value, String... keys) {
        Map<String, Object> m = (Map<String, Object>) value;
        eq(new TreeSet<>(Arrays.asList(keys)), new TreeSet<>(m.keySet()), what + " has the contract's keys");
        return m;
    }

    private static Path project(String... files) throws Exception {
        Path dir = Files.createTempDirectory("lynj-admin-contract-");
        for (int i = 0; i < files.length; i += 2) {
            Path p = dir.resolve(files[i]);
            Files.createDirectories(p.getParent());
            Java8.writeString(p, files[i + 1]);
        }
        return dir;
    }

    private static final String LYN_JSON = "{\"name\":\"Shop\",\"sources\":{\"ui\":\"\"}}";
    private static final String HOME = "public LynNode Home() { return (<h1>Shop</h1>); }";
    private static final Map<String, String> ADMIN = Java8.stringMap("X-Lyn-Admin", "1");

    private static LynResponse call(LynApp app, String method, String path, Map<String, String> headers, Object body, String ip) {
        int q = path.indexOf('?');
        byte[] bytes = body == null ? null : LynJson.stringify(body).getBytes(StandardCharsets.UTF_8);
        Map<String, String> h = new LinkedHashMap<>(Java8.stringMap("Host", "localhost:8080", "Content-Type", "application/json"));
        h.putAll(headers);
        return app.handle(new LynRequest(method, q < 0 ? path : path.substring(0, q), q < 0 ? "" : path.substring(q + 1), h, bytes, ip));
    }

    private static LynResponse api(LynApp app, String method, String action, Object body, String... extra) {
        Map<String, String> h = new LinkedHashMap<>(ADMIN);
        for (int i = 0; i < extra.length; i += 2) h.put(extra[i], extra[i + 1]);
        LynResponse res = call(app, method, "/_lyn/admin/api/" + action, h, body, "127.0.0.1");
        ACTION.put(res, action);
        return res;
    }

    private static final Set<String> COMPARED = new TreeSet<>();

    /** Which action gave an answer. */
    private static final Map<LynResponse, String> ACTION = new IdentityHashMap<LynResponse, String>() {
        @Override public String get(Object res) { return containsKey(res) ? super.get(res) : ""; }
    };

    private static Map<String, Object> json(LynResponse res) { return LynJson.parseObject(res.body()); }

    private static Map<String, Object> answer(LynResponse res, String what) {
        eq(200, res.status, what + ": " + res.body());
        Map<String, Object> m = json(res);
        eq(true, m.get("ok"), what + " is ok");
        eq(Collections.emptyList(), ContractShapes.problems(ACTION.get(res), m), what + " answers as the contract says");
        COMPARED.add(ACTION.get(res).split("\\?")[0]);
        return m;
    }

    private static Map<String, Object> refused(int status, LynResponse res, String what) {
        eq(status, res.status, what + ": " + res.body());
        Map<String, Object> m = json(res);
        eq(false, m.get("ok"), what + " isn't ok");
        ok(m.get("error") instanceof String, what + " says why: " + m);
        return m;
    }

    // ---------------------------------------------------------------------------------------------

    private static void pages() throws Exception {
        LynApp app = LynApp.fromDir(project("lyn.json", "{\"name\":\"Ada & Co\",\"sources\":{\"ui\":\"\"}}", "ui/pages/index.lynj", HOME));
        String base = "\"/_lyn/admin\"", title = "Ada &amp; Co Admin";
        LynResponse page = call(app, "GET", "/_lyn/admin", Collections.<String, String>emptyMap(), null, "127.0.0.1");
        eq(200, page.status, "the console");
        eq(SharedUi.file("admin.html").replace("__BASE_JSON__", base).replace("__ADMIN_TITLE__", title).replace("__ADMIN_PREFIX__", "/_lyn/admin"),
            page.body(), "the page is lyn-php's file, placeholders apart");
        eq("text/html; charset=utf-8", page.headers.get("Content-Type"), "Content-Type");
        for (String[] h : new String[][] { { "Cache-Control", "no-store" }, { "X-Content-Type-Options", "nosniff" }, { "X-Frame-Options", "DENY" },
            { "Content-Security-Policy", "frame-ancestors 'none'" }, { "Cross-Origin-Resource-Policy", "same-origin" }, { "Referrer-Policy", "no-referrer" } }) {
            eq(h[1], page.headers.get(h[0]), h[0]);
        }

        // On a developer's localhost the sign-in page lists the administrators
        LynAuth.registerUsers(Java8.<Map<String, Object>>listOf(
            Java8.linkedMap("id", 1, "name", "Ada </script>", "email", "ada@example.com", "role", "admin", "password", LynAuth.hashPassword("right", 1000)),
            Java8.linkedMap("id", 2, "name", "Bob", "email", "bob@example.com", "role", "member", "password", LynAuth.hashPassword("right", 1000))));
        String login = "{\"studioUrl\":\"/_lyn/studio\",\"devAccounts\":[{\"id\":\"1\",\"name\":\"Ada \\u003C/script\\u003E\",\"email\":\"ada@example.com\",\"role\":\"admin\"}]}";
        eq(SharedUi.file("admin-login.html").replace("__BASE_JSON__", base).replace("__ADMIN_TITLE__", title).replace("__ADMIN_PREFIX__", "/_lyn/admin")
                .replace("__LOGIN_JSON__", login),
            call(app, "GET", "/_lyn/admin/login", Collections.<String, String>emptyMap(), null, "127.0.0.1").body(), "the sign-in page, placeholders apart");
        LynResponse remote = call(app, "GET", "/_lyn/admin/login", Java8.stringMap("X-Forwarded-For", "203.0.113.9"), null, "127.0.0.1");
        ok(remote.status == 403 && !remote.body().contains("ada@example.com") && !remote.body().contains("<form"), "through a proxy there is no page, and it names no account: " + remote.body());
        LynEnv.set("LYN_ADMIN_HOSTS", "myapp.test");
        eq(SharedUi.file("admin-login.html").replace("__BASE_JSON__", base).replace("__ADMIN_TITLE__", title).replace("__ADMIN_PREFIX__", "/_lyn/admin")
                .replace("__LOGIN_JSON__", "{\"studioUrl\":\"/_lyn/studio\",\"devAccounts\":[],\"openAtLocalhost\":true}"),
            call(app, "GET", "/_lyn/admin/login", Java8.stringMap("Host", "myapp.test"), null, "127.0.0.1").body(), "the developer at another name reads where the list is");
        LynEnv.unset("LYN_ADMIN_HOSTS");

        app.admin(AdminPanel.config().guard(r -> false).title("Ops <b>").prefix("/ops"));
        LynResponse forbidden = call(app, "GET", "/ops", Collections.<String, String>emptyMap(), null, "127.0.0.1");
        eq(403, forbidden.status, "a guard that says no");
        eq(SharedUi.file("admin-forbidden.html").replace("__BASE_JSON__", "\"/ops\"").replace("__ADMIN_TITLE__", "Ops &lt;b&gt;")
                .replace("__REASON__", "Your request was rejected by the configured admin guard."),
            forbidden.body(), "the refusal page, placeholders apart");
        for (String file : new String[] { "admin.html", "admin-login.html", "admin-forbidden.html" }) {
            ok(AdminPanel.class.getResource("/dev/lyn/admin/" + file) == null, "no second copy of " + file);
        }
    }

    private static void guards() throws Exception {
        LynApp app = LynApp.fromDir(project("lyn.json", LYN_JSON, "ui/pages/index.lynj", HOME));
        String[][] actions = { { "GET", "schema" }, { "POST", "invoke" }, { "GET", "docs" }, { "GET", "rbac" }, { "GET", "rbac/inspect?userId=1" },
            { "POST", "rbac/permissions" }, { "POST", "rbac/roles" }, { "POST", "rbac/groups" }, { "POST", "login" }, { "POST", "logout" }, { "POST", "dev-login" } };
        for (String[] a : actions) {
            String path = "/_lyn/admin/api/" + a[1], what = a[0] + " " + a[1];
            Object body = "POST".equals(a[0]) ? Collections.emptyMap() : null;
            Map<String, String> none = Collections.emptyMap();
            refused(403, call(app, a[0], path, none, body, "127.0.0.1"), what + " without X-Lyn-Admin");
            refused(403, api(app, a[0], a[1], body, "Sec-Fetch-Site", "cross-site"), what + " from another site");
            refused(403, api(app, a[0], a[1], body, "Sec-Fetch-Site", "same-site"), what + " from a sibling subdomain");
            refused(403, api(app, a[0], a[1], body, "Origin", "https://evil.example"), what + " with another Origin");
            refused(403, api(app, a[0], a[1], body, "Host", "evil.example"), what + " under another Host");
            eq("no-store", api(app, a[0], a[1], body).headers.get("Cache-Control"), what + " is never stored");
            boolean signIn = a[1].endsWith("login") || a[1].equals("logout");
            if (!signIn) refused(403, call(app, a[0], path, ADMIN, body, "203.0.113.7"), what + " from another machine");
        }
        refused(403, call(app, "POST", "/_lyn/admin/api/dev-login", ADMIN, Java8.linkedMap("id", "1"), "203.0.113.7"), "quick sign-in from another machine");
        for (String[] a : new String[][] { { "POST", "schema", "GET" }, { "GET", "invoke", "POST" }, { "POST", "docs", "GET" }, { "POST", "rbac", "GET" },
            { "POST", "rbac/inspect", "GET" }, { "GET", "rbac/roles", "POST, DELETE" }, { "GET", "rbac/groups", "POST, DELETE" },
            { "GET", "rbac/permissions", "POST, DELETE" }, { "GET", "login", "POST" }, { "GET", "logout", "POST" }, { "GET", "dev-login", "POST" } }) {
            LynResponse res = api(app, a[0], a[1], "POST".equals(a[0]) ? Collections.emptyMap() : null);
            refused(405, res, a[0] + " " + a[1]);
            eq(a[2], res.headers.get("Allow"), a[1] + " says which method it takes");
        }
        for (String page : new String[] { "/_lyn/admin", "/_lyn/admin/login" }) {
            LynResponse res = call(app, "POST", page, Collections.<String, String>emptyMap(), Collections.emptyMap(), "127.0.0.1");
            eq(405, res.status, "POST " + page);
            eq("GET, HEAD", res.headers.get("Allow"), page + " says which methods it takes");
        }
        refused(404, api(app, "GET", "nothing", null), "an unknown action");
        eq(404, call(app, "GET", "/_lyn/admin/nothing", Collections.<String, String>emptyMap(), null, "127.0.0.1").status, "an unknown page");

        // Not only the peer: the console of an app that asks for a permission answers with 401, then 403
        LynAuth.registerUsers(Java8.<Map<String, Object>>listOf(Java8.linkedMap("id", 2, "name", "Bob", "email", "bob@example.com", "role", "member")));
        app.admin(AdminPanel.config().ability("console"));
        app.use((req, next) -> {
            if (req.header("x-user") != null) req.user = Java8.linkedMap("id", 2, "name", "Bob", "role", "member");
            return next.apply(req);
        });
        for (String action : new String[] { "schema", "docs", "rbac" }) {
            refused(401, api(app, "GET", action, null), action + " when nobody is signed in");
            refused(403, api(app, "GET", action, null, "X-User", "bob"), action + " without the ability");
        }
    }

    private static Path shop() throws Exception {
        return project("lyn.json", LYN_JSON,
            "app/AppSetup.java", String.join("\n",
                "package dev.lyn.compiled;",
                "import dev.lyn.*; import dev.lyn.http.*; import dev.lyn.util.*;",
                "public class AppSetup {",
                "  public static void configure(LynApp app) {",
                "    AdminGroups.group(\"Users\", \"users\", 2, \"Accounts\");",
                "    app.middleware(\"office\", (req, next) -> req.header(\"x-office\") == null",
                "      ? LynResponse.json(Java8.linkedMap(\"ok\", false, \"error\", \"Office hours only\"), 403) : next.apply(req));",
                "    AdminRegistry.register(AdminRegistry.item(\"flush\", args -> Java8.linkedMap(\"tag\", args.get(\"tag\")))",
                "      .param(\"tag\", \"String\", \"all\", false).param(\"rows\", \"List\", null, true).param(\"any\", \"Object\", null, false)",
                "      .group(\"Operations\").order(5).title(\"Flush\"));",
                "  }",
                "}"),
            "ui/pages/index.lynj", String.join("\n",
                "@Admin(group = \"Users\", type = Admin.FORM, title = \"Greet\")",
                "public Map<String, Object> greet(String name) { return mapOf(\"hello\", name); }",
                "public LynNode Home() { return (<button onClick={() -> { greet(\"Ada\"); }}>Greet</button>); }"),
            "ui/api/users.lynj", String.join("\n",
                "/** Everyone with an account. */",
                "@Admin(group = \"Users\", type = Admin.TABLE, title = \"All Users\", order = 1, columns = {\"id\", \"name\"},",
                "  fields = { @Admin.Field(name = \"role\", options = {\"admin=Administrator\", \"member\"}, help = \"Filter\") })",
                "@Auth(\"admin\") @RateLimit(max = 60, per = 60)",
                "@Route(\"/api/admin/users\")",
                "public Map<String, Object> listUsers(String role = \"\", int page = 1, boolean active = false, double rating = 0.0) { return mapOf(\"items\", listOf(mapOf(\"id\", 1, \"name\", \"Ada\"))); }",
                "@Admin(group = \"Users\", type = Admin.IMPORT, title = \"Import\")",
                "@Route(value = \"/api/admin/teams/{teamId}/import\", methods = {\"POST\"})",
                "public Map<String, Object> importTeam(int teamId, UploadedFile file, boolean dryRun = false, Date dueDate = null) { return mapOf(\"ok\", true); }",
                "@Route(\"/api/admin/reports/summary\")",
                "public Map<String, Object> reportSummary() { return mapOf(\"open\", 3); }",
                "@Admin(group = \"Operations\", title = \"Rename\") @Middleware(\"office\")",
                "private Map<String, Object> renameUser(String name) {",
                "  validate(mapOf(\"name\", name), stringMap(\"name\", \"required|min:3\"));",
                "  if (name.equals(\"taken\")) throw new LynErrors.HttpError(\"That name is taken\", 409);",
                "  if (name.equals(\"boom\")) throw new IllegalStateException(\"store is gone\");",
                "  return mapOf(\"name\", name);",
                "}"));
    }

    private static final String[] ITEM = { "id", "kind", "group", "groupSlug", "groupOrder", "type", "title", "description", "icon", "order", "ability",
        "method", "path", "fn", "placeholders", "hasUpload", "columns", "attributes", "source", "confirm", "danger", "autoLoad", "submitLabel", "discovery", "params" };
    private static final String[] PARAM = { "name", "label", "valueType", "input", "source", "required", "nullable", "default", "placeholder", "help",
        "options", "min", "max", "step", "rows", "javaType" };

    private static void schema() throws Exception {
        LynApp app = LynApp.fromDir(shop());
        Map<String, Object> s = answer(api(app, "GET", "schema", null), "schema");
        keys("schema", s, "ok", "title", "prefix", "rpcPath", "studioUrl", "mode", "loggedIn", "loginAvailable", "user", "framework", "features", "text",
            "rbacSummary", "counts", "groups", "items");
        eq("Shop Admin", s.get("title"), "titled after lyn.json's name");
        eq("/_lyn/admin", s.get("prefix"), "prefix");
        eq("/_lyn/rpc", s.get("rpcPath"), "rpcPath");
        eq("/_lyn/studio", s.get("studioUrl"), "studioUrl");
        eq("dev-loopback", s.get("mode"), "mode");
        eq(false, s.get("loggedIn"), "nobody signed in");
        ok(s.get("user") == null, "no user");
        Map<String, Object> fw = keys("framework", s.get("framework"), "name", "id", "lang", "version", "fileExt", "runtime", "runtimeVersion", "componentsRepo", "keywords");
        eq("Lyn Java", fw.get("name"), "framework.name");
        eq("lyn-java", fw.get("id"), "framework.id");
        eq("java", fw.get("lang"), "framework.lang");
        eq(".lynj", fw.get("fileExt"), "framework.fileExt");
        eq(LynConfig.VERSION, fw.get("version"), "framework.version");
        eq(Arrays.asList("groups", "login", "devLogin", "rbac", "rbac.inspect", "docs", "csv.import", "csv.export"), s.get("features"), "every feature");
        Map<String, Object> text = keys("text", s.get("text"), "emptyTitle", "emptyIntro", "emptyCode", "discoveryAttribute", "discoveryRegistered", "groupSnippet",
            "permissionAttr", "rbacDbWarn", "rbacNoPermissions");
        for (Object v : text.values()) ok(v instanceof String && !((String) v).isEmpty(), "each text has words");
        for (String ph : new String[] { "{name}", "{nameJson}", "{iconJson}", "{descriptionJson}", "{order}", "{nextOrder}", "{slug}", "{slugIdent}" }) {
            ok(((String) text.get("groupSnippet")).contains(ph), "groupSnippet uses " + ph);
        }
        keys("rbacSummary", s.get("rbacSummary"), "permissions", "roles", "groups");
        Map<String, Object> counts = keys("counts", s.get("counts"), "total", "groups", "endpoints", "rpcs", "adminRpcs", "byType");
        eq(Java8.linkedMap("total", 6, "endpoints", 3, "rpcs", 1, "adminRpcs", 2),
            Java8.linkedMap("total", counts.get("total"), "endpoints", counts.get("endpoints"), "rpcs", counts.get("rpcs"), "adminRpcs", counts.get("adminRpcs")), "counts");

        Map<String, Map<String, Object>> groups = new LinkedHashMap<>();
        for (Map<String, Object> g : (List<Map<String, Object>>) s.get("groups")) {
            keys("group " + g.get("name"), g, "name", "slug", "icon", "order", "description", "count", "types");
            groups.put((String) g.get("name"), g);
        }
        eq(Java8.linkedMap("name", "Users", "slug", "users", "icon", "users", "order", 2, "description", "Accounts", "count", 3, "types", Java8.linkedMap("table", 1, "form", 1, "import", 1)),
            groups.get("Users"), "a configured group");
        ok(groups.containsKey("Reports") && groups.containsKey("Operations"), "groups of routes and registered items: " + groups.keySet());

        Map<String, Map<String, Object>> items = new LinkedHashMap<>();
        for (Map<String, Object> it : (List<Map<String, Object>>) s.get("items")) {
            keys("item " + it.get("id"), it, ITEM);
            items.put((String) it.get("id"), it);
            for (Map<String, Object> p : (List<Map<String, Object>>) it.get("params")) {
                keys("param " + p.get("name"), p, PARAM);
                ok(Java8.listOf("int", "float", "bool", "string", "array", "mixed").contains(p.get("valueType")), "valueType " + p.get("valueType"));
                ok((it.get("kind").equals("endpoint") ? Java8.listOf("query", "path", "body", "file") : Java8.listOf("arg")).contains(p.get("source")), "source " + p.get("source"));
                ok(p.get("placeholder") instanceof String && p.get("help") instanceof String, "text, empty when it isn't set");
                ok(Java8.listOf("text", "number", "checkbox", "select", "textarea", "json", "email", "password", "date", "datetime-local", "url", "tel", "color", "file")
                    .contains(p.get("input")), "input " + p.get("input"));
            }
        }
        Map<String, Object> list = items.get("endpoint:GET:/api/admin/users");
        eq(Java8.linkedMap("kind", "endpoint", "group", "Users", "groupSlug", "users", "type", "table", "title", "All Users", "description", "Everyone with an account.",
                "order", 1, "ability", "admin", "method", "GET", "path", "/api/admin/users", "fn", "listUsers", "hasUpload", false, "columns", Arrays.asList("id", "name"),
                "danger", false, "autoLoad", true, "submitLabel", "Load", "discovery", "attribute",
                "attributes", Arrays.asList("@Auth(\"admin\")", "@RateLimit(60/60s)", "@Admin(Users:table)")),
            ordered(list, "kind", "group", "groupSlug", "type", "title", "description", "order", "ability", "method", "path", "fn", "hasUpload", "columns",
                "danger", "autoLoad", "submitLabel", "discovery", "attributes"), "an endpoint item");
        ok("".equals(list.get("icon")) && list.get("confirm") == null && list.get("groupOrder") == null, "what isn't set");
        eq("ui/api/users.lynj:6", list.get("source"), "source");
        Map<String, Map<String, Object>> p = params(list);
        eq(Java8.linkedMap("input", "select", "valueType", "string", "source", "query", "required", false, "default", "", "help", "Filter", "placeholder", "", "rows", 3,
                "options", Arrays.asList(Java8.linkedMap("value", "admin", "label", "Administrator"), Java8.linkedMap("value", "member", "label", "member"))),
            ordered(p.get("role"), "input", "valueType", "source", "required", "default", "help", "placeholder", "rows", "options"), "a parameter with options");
        eq("int number", p.get("page").get("valueType") + " " + p.get("page").get("input"), "int");
        eq("bool checkbox", p.get("active").get("valueType") + " " + p.get("active").get("input"), "boolean");
        eq("float number any", p.get("rating").get("valueType") + " " + p.get("rating").get("input") + " " + p.get("rating").get("step"), "double");

        Map<String, Object> imp = items.get("endpoint:POST:/api/admin/teams/{teamId}/import");
        eq(Arrays.asList("teamId"), imp.get("placeholders"), "placeholders");
        eq(true, imp.get("hasUpload"), "takes an upload");
        p = params(imp);
        eq("path file body", p.get("teamId").get("source") + " " + p.get("file").get("source") + " " + p.get("dryRun").get("source"), "where each value goes");
        eq("date", p.get("dueDate").get("input"), "dueDate is a date");

        eq("convention stats", items.get("endpoint:GET:/api/admin/reports/summary").get("discovery") + " "
            + items.get("endpoint:GET:/api/admin/reports/summary").get("type"), "found by its path");
        eq("rpc arg", items.get("rpc:greet").get("kind") + " " + params(items.get("rpc:greet")).get("name").get("source"), "a public server function");
        eq("admin_rpc", items.get("admin_rpc:renameUser").get("kind"), "an admin-only function");
        eq(Arrays.asList("@Middleware(\"office\")", "@Admin(Operations:action)"), items.get("admin_rpc:renameUser").get("attributes"), "its annotations");
        Map<String, Object> reg = items.get("registered:flush");
        eq("admin_rpc registered", reg.get("kind") + " " + reg.get("discovery"), "registered in code");
        eq("string array mixed", params(reg).get("tag").get("valueType") + " " + params(reg).get("rows").get("valueType") + " " + params(reg).get("any").get("valueType"),
            "value types of a registered item");
    }

    private static Map<String, Object> ordered(Map<String, Object> m, String... keys) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (String k : keys) out.put(k, m.get(k));
        return out;
    }

    private static Map<String, Map<String, Object>> params(Map<String, Object> item) {
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        for (Map<String, Object> p : (List<Map<String, Object>>) item.get("params")) out.put((String) p.get("name"), p);
        return out;
    }

    private static LynResponse invoke(LynApp app, String id, Map<String, Object> args, String... headers) {
        return api(app, "POST", "invoke", Java8.linkedMap("id", id, "args", args), headers);
    }

    private static void invoke() throws Exception {
        LynApp app = LynApp.fromDir(shop());
        Map<String, Object> r = keys("invoke", answer(invoke(app, "rpc:greet", Java8.linkedMap("name", "Ada")), "a server function"), "ok", "status", "result", "durationMs");
        eq(Java8.linkedMap("hello", "Ada"), r.get("result"), "its result");
        eq(200, r.get("status"), "its status");
        ok(r.get("durationMs") instanceof Number, "durationMs");
        eq(Java8.linkedMap("tag", "routes"), answer(invoke(app, "registered:flush", Java8.linkedMap("tag", "routes")), "a registered handler").get("result"), "its result");

        // The target's own rules: @Auth of the endpoint though the item is listed for a local developer
        refused(401, invoke(app, "endpoint:GET:/api/admin/users", Collections.<String, Object>emptyMap()), "an endpoint for administrators, signed out");
        r = refused(403, invoke(app, "admin_rpc:renameUser", Java8.linkedMap("name", "Grace")), "a function whose middleware says no");
        eq(Java8.linkedMap("ok", false, "status", 403, "error", "Office hours only"), ordered(r, "ok", "status", "error"), "with the middleware's words");
        eq(Java8.linkedMap("name", "Grace"), answer(invoke(app, "admin_rpc:renameUser", Java8.linkedMap("name", "Grace"), "X-Office", "1"), "and when it lets us in").get("result"), "result");
        r = keys("a validation error", refused(422, invoke(app, "admin_rpc:renameUser", Java8.linkedMap("name", "Al"), "X-Office", "1"), "a validation error"),
            "ok", "status", "error", "errors", "durationMs");
        eq(Java8.linkedMap("name", Arrays.asList("name must be at least 3 characters")), r.get("errors"), "problems per field, as lists");
        r = keys("an error of the function", refused(409, invoke(app, "admin_rpc:renameUser", Java8.linkedMap("name", "taken"), "X-Office", "1"), "an HttpError"),
            "ok", "status", "error", "durationMs");
        eq("That name is taken", r.get("error"), "its message");
        eq("store is gone", refused(500, invoke(app, "admin_rpc:renameUser", Java8.linkedMap("name", "boom"), "X-Office", "1"), "anything else").get("error"), "said in development");
        refused(404, invoke(app, "rpc:nothing", Collections.<String, Object>emptyMap()), "an unknown item");
        refused(400, api(app, "POST", "invoke", Collections.emptyMap()), "no item");
        // Only the console reaches an admin-only function
        LynAppTester t = new LynAppTester(app);
        t.rpc("renameUser", "Grace").assertStatus(404);
        t.rpc("flush", "all").assertStatus(404);
    }

    private static void docs() throws Exception {
        LynApp app = LynApp.fromDir(project("lyn.json", LYN_JSON, "ui/pages/index.lynj", HOME));
        List<Map<String, Object>> sections = (List<Map<String, Object>>) keys("docs", answer(api(app, "GET", "docs", null), "docs"), "ok", "sections").get("sections");
        List<String> ids = new ArrayList<>();
        String page = SharedUi.file("admin.html");
        int from = page.indexOf("const ICONS = {");
        String icons = page.substring(from, page.indexOf("\n};", from));
        Set<String> tokens = new TreeSet<>();
        for (Map<String, Object> sec : sections) {
            keys("section", sec, "id", "label", "icon", "keywords", "html");
            ids.add((String) sec.get("id"));
            ok(hasIcon(icons, (String) sec.get("icon")), "a known icon: " + sec.get("icon"));
            String html = (String) sec.get("html");
            Matcher m = Pattern.compile("\\{\\{([^}]*)}}").matcher(html);
            while (m.find()) {
                tokens.add(m.group(1).startsWith("icon:") ? "icon" : m.group(1));
                if (m.group(1).startsWith("icon:")) ok(hasIcon(icons, m.group(1).split(":")[1]), "a known icon: " + m.group(1));
            }
            eq(count(html, "<div"), count(html, "</div>"), sec.get("id") + " closes its boxes");
            eq(count(html, "<pre>"), count(html, "<div class=\"code-wrap\">{{copy}}<pre>"), sec.get("id") + ": every sample can be copied");
            ok(!html.contains("#[") && !html.contains("bootstrap.") && !html.contains("$app") && !html.contains("ui/Api") && !html.contains("ntrusted Host"), sec.get("id") + " is about this version, in Java");
        }
        eq(Arrays.asList("quickstart", "discovery", "attributes", "groups", "types", "fields", "csv", "rbac", "security"), ids, "the nine sections, in order");
        eq(new TreeSet<>(Arrays.asList("icon", "copy", "prefix", "rpcPath", "mode", "count:total", "count:endpoints", "count:groups", "count:rpcsAll", "widget:discoveryRows")),
            tokens, "the page's tokens, all of them");
        eq(sections, PortInfo.adminDocs(), "what the page gets is the file");
        ok(page.contains("slice(0, 5)") && sections.toString().contains("previews the first 5 rows"), "the CSV preview's size is the page's");
        // The error the troubleshooting table explains is the one that is sent, and the hash it advises is one that works
        ok(sections.toString().contains("Lyn Admin does not answer to Host"), "the Host error");
        ok(call(app, "GET", "/_lyn/admin/api/schema", Java8.mapOf("X-Lyn-Admin", "1", "Host", "staging.example.com"), null, "127.0.0.1").body().contains("Lyn Admin does not answer to Host"), "is sent");
        ok(LynAuth.hashPassword("secret", 1000).startsWith("pbkdf2$") && LynAuth.verifyPassword("secret", LynAuth.hashPassword("secret", 1000)), "the advised hash format");
    }

    private static boolean hasIcon(String icons, String name) {
        return Pattern.compile("(?m)^\\s*'?" + Pattern.quote(name) + "'?\\s*:").matcher(icons).find();
    }

    private static int count(String s, String what) { return s.split(Pattern.quote(what), -1).length - 1; }

    /** The samples of the Docs tab are code that compiles against this version. */
    private static void docsSamplesCompile() throws Exception {
        Map<String, List<String>> samples = new LinkedHashMap<>();
        for (Object o : PortInfo.adminDocs()) {
            Map<String, Object> sec = (Map<String, Object>) o;
            List<String> code = new ArrayList<>();
            Matcher m = Pattern.compile("<pre>(.*?)</pre>", Pattern.DOTALL).matcher((String) sec.get("html"));
            while (m.find()) code.add(m.group(1).replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&"));
            samples.put((String) sec.get("id"), code);
        }
        List<String> types = samples.get("types"), rbac = samples.get("rbac");
        String[] discovery = samples.get("discovery").get(0).split("// 2\\. In app/AppSetup.java");
        String[] flow = rbac.get(0).split("\n\n");
        Path dir = project("lyn.json", LYN_JSON, "ui/pages/index.lynj", HOME,
            // app/AppSetup.java as the quickstart has it, with the other sections' lines in classes of their own
            "app/AppSetup.java", samples.get("quickstart").get(0),
            "app/Samples.java", javaFile("Samples", samples.get("attributes").get(0), samples.get("groups").get(0), samples.get("security").get(0),
                discovery[1].substring(discovery[1].indexOf('\n'))),
            "app/AuthService.java", "package dev.lyn.compiled;\npublic class AuthService { static Object verifyAdmin(String email, String pw) { return null; } }",
            "ui/api/quickstart.lynj", samples.get("quickstart").get(1),
            "ui/api/discovery.lynj", discovery[0],
            "ui/api/types.lynj", "private Map<String, Object> stats() {\n" + types.get(0) + "\n}\nprivate Map<String, Object> table() {\n" + types.get(1)
                + "\n}\nprivate Object chart() {\n" + types.get(2) + "\n}\n" + types.get(3),
            "ui/api/fields.lynj", samples.get("fields").get(0),
            "ui/api/csv.lynj", samples.get("csv").get(0),
            "ui/components/rbac.lynj", rbac.get(1).replace("...", "") + "\n" + rbac.get(2)
                + "\npublic void deleteTask(int id) {}\npublic LynNode Flow(int id, int projectId) { return (<main>\n"
                + withoutComment(flow[0]) + "\n" + withoutComment(flow[1]) + "\n" + withoutComment(flow[2]) + "\n</main>); }");
        LynDb.connect(dir.resolve("samples.sqlite").toString());
        LynDb.connection().execute("CREATE TABLE users (id INTEGER PRIMARY KEY, name TEXT, email TEXT UNIQUE, role TEXT, title TEXT, password TEXT)");
        LynDb.connection().execute("CREATE TABLE orders (id INTEGER PRIMARY KEY, status TEXT)");
        LynApp app = LynApp.fromDir(dir);
        eq("Acme Admin", app.adminPanel().title(), "the quickstart's AppSetup ran");
        ok(new LynProject(LynConfig.load(dir)).load().components().containsKey("SprintAnalyticsCard"), "the components are there");
        ok(Java8.readString(dir.resolve("app/Samples.java")).contains("flush_app_cache"), "the Java samples were part of it");

        // And they work: add someone, change them, import a file
        app.admin(AdminPanel.config().guard(r -> true));
        app.use((req, next) -> { req.user = Java8.linkedMap("id", 1, "name", "Ada", "role", "admin"); return next.apply(req); });
        LynAuth.defineGate("admin", user -> true);
        Map<String, Object> made = (Map<String, Object>) answer(invoke(app, "admin_rpc:createAdminUser", Java8.linkedMap("name", " Ada ", "email", "ADA@example.com")), "createAdminUser").get("result");
        eq("Ada ada@example.com member", made.get("name") + " " + made.get("email") + " " + made.get("role"), "the new account");
        LynAppTester t = new LynAppTester(app);
        eq(1, t.get("/api/admin/kpis").assertOk().jsonMap().get("users"), "adminKpis");
        Object id = made.get("id");
        answer(invoke(app, "endpoint:PATCH:/api/admin/users/{userId}/role", Java8.linkedMap("userId", id, "role", "lead")), "updateUserRole");
        eq("lead", LynDb.table("users").where("id", id).first().get("role"), "the role is stored");
        String csv = "\uFEFFName,Email,Role,Title\r\n\"Lin, Maya\",maya@example.com,,\r\nBad,nope,member,\r\nAda,ada@example.com,admin,\r\n";
        for (boolean dryRun : new boolean[] { true, false }) {
            Map<String, Object> done = t.postMultipart("/api/admin/users/import", Java8.stringMap("dryRun", String.valueOf(dryRun)),
                "file", "people.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)).assertOk().jsonMap();
            eq("1 imported, 2 skipped of 3", done.get("imported") + " imported, " + done.get("skipped") + " skipped of " + done.get("totalRows"), "the import");
            eq(dryRun ? 1 : 2, LynDb.table("users").count(), dryRun ? "a dry run writes nothing" : "a real one does");
        }
        eq("Lin, Maya", LynDb.table("users").where("email", "maya@example.com").first().get("name"), "a quoted cell");
    }

    /** What Studio and the console show as code to copy: the empty tabs' hints, the group snippet, the built-in middlewares. */
    private static void textSamplesCompile() throws Exception {
        Map<String, String> admin = PortInfo.adminText(), studio = PortInfo.studioText();
        String snippet = admin.get("groupSnippet").replace("{nameJson}", "\"Night \\\"Ops\\\"\"").replace("{iconJson}", "\"users\"").replace("{descriptionJson}", "\"Who's on\"")
            .replace("{order}", "20").replace("{nextOrder}", "30").replace("{slugIdent}", "night_ops").replace("{slug}", "night-ops").replace("{name}", "Night \"Ops\"");
        ok(!snippet.contains("{name") && !snippet.contains("{slug"), "every token of the snippet is known: " + snippet);
        int second = snippet.indexOf("// Add another endpoint");
        // Every <code>Class.method(...)</code> of the texts, with what they leave to the reader
        StringBuilder calls = new StringBuilder("  static void hints(LynApp app, java.sql.Connection connection, String secret, java.util.Map<String, Object> payload, LynQueue.JobContext job, int percent, String message,"
            + " String to, String subject, String html, String text) {\n");
        StringBuilder inLynj = new StringBuilder();
        int found = 0;
        for (String text : studio.values()) {
            Matcher m = Pattern.compile("<code>((?:Lyn[A-Za-z]+|job|LiveHub)\\.[a-zA-Z]+\\(.*?\\))</code>").matcher(text);
            while (m.find()) {
                String call = m.group(1).replace("&gt;", ">").replace("-> ...)", "-> null)") + ";\n";
                // mapOf() is .lynj's
                if (call.contains("mapOf(")) inLynj.append("public void sample").append(found).append("() { ").append(call).append("}\n");
                else calls.append("    ").append(call);
                found++;
            }
        }
        for (String empty : new String[] { "liveEmpty", "liveEventsEmpty", "schedulesEmpty", "mailEmpty" }) ok(studio.get(empty).matches("(?s).*<code>L.*\\).*</code>.*"), empty + " has a sample");
        ok(found >= 10 && inLynj.length() > 0, "calls found in the texts: " + calls);
        StringBuilder annotated = new StringBuilder("public LynNode Built() { Page.header(\"X-Test\", \"1\"); return (<b>x</b>); }\n");
        for (Map<String, Object> b : PortInfo.builtinMiddlewares()) {
            String usage = (String) b.get("usage");
            if (usage.startsWith("app.")) calls.append("    ").append(usage).append(";\n");
            else if (usage.startsWith("Page.")) annotated.append("public LynNode ").append("Headers() { ").append(usage).append("; return (<b>x</b>); }\n");
            else for (String one : usage.split(" or ")) annotated.append(one).append("\npublic String built").append(annotated.length()).append("() { return \"\"; }\n");
        }
        Path dir = project("lyn.json", LYN_JSON, "ui/pages/index.lynj", HOME,
            "app/Texts.java", javaFile("Texts", snippet.substring(0, second)).replace("import dev.lyn.http.LynApp;",
                "import dev.lyn.http.LynApp;\nimport dev.lyn.AdminGroups;\nimport dev.lyn.auth.LynAuth;\nimport dev.lyn.cache.LynCache;\nimport dev.lyn.db.LynDb;\nimport dev.lyn.queue.LynQueue;\nimport dev.lyn.service.LynService;"
                    + "\nimport dev.lyn.mail.LynMail;\nimport dev.lyn.runtime.LiveHub;\nimport dev.lyn.schedule.LynSchedule;")
                .replaceFirst("\\}\\s*$", Matcher.quoteReplacement(calls + "  }\n  static void cleanUp() {}\n}\n")),
            "ui/api/texts.lynj", inLynj.toString(),
            "ui/api/snippet.lynj", snippet.substring(second),
            "ui/api/empty.lynj", admin.get("emptyCode").replace("{ ... }", "{ return mapOf(\"items\", listOf()); }"),
            "ui/api/annotated.lynj", annotated.toString());
        LynApp app = LynApp.fromDir(dir);
        Set<Object> ids = new HashSet<>();
        for (Map<String, Object> it : (List<Map<String, Object>>) answer(api(app, "GET", "schema", null), "schema").get("items")) ids.add(it.get("id"));
        ok(ids.containsAll(Arrays.asList("endpoint:GET:/api/admin/night-ops/example", "endpoint:GET:/api/admin/users", "endpoint:POST:/api/admin/users/import")), "the console finds them: " + ids);
        // The bundle a new one is modelled on
        Map<String, Object> bundle = dev.lyn.json.LynJson.parseObject(studio.get("bundlePlaceholder"));
        bundle.put("source", String.valueOf(bundle.get("source")).replace("{ ... }", "{ return (<b>card</b>); }"));
        eq(dir.resolve("ui/components/MyCard.lynj"), dev.lyn.ui.UiKit.installText(dev.lyn.json.LynJson.stringify(bundle), dir.resolve("ui/components"), false), "the bundle installs");
        app.project().close();
    }

    private static String withoutComment(String jsx) { return jsx.replaceAll("(?m)^//.*$", "").trim(); }

    /** A class whose methods hold the samples; their imports go to the top. */
    private static String javaFile(String name, String... bodies) {
        Set<String> imports = new LinkedHashSet<>(Arrays.asList("import dev.lyn.http.LynApp;", "import dev.lyn.admin.AdminPanel;"));
        StringBuilder methods = new StringBuilder();
        int n = 0;
        for (String body : bodies) {
            StringBuilder code = new StringBuilder();
            for (String line : body.split("\n")) {
                if (line.startsWith("import ")) imports.add(line.trim());
                else code.append(line).append('\n');
            }
            methods.append("  static void s").append(n++).append("(LynApp app) {\n").append(code).append("  }\n");
        }
        return "package dev.lyn.compiled;\n" + String.join("\n", imports) + "\npublic class " + name + " {\n" + methods + "}\n";
    }

    private static void signIn() throws Exception {
        LynApp app = LynApp.fromDir(project("lyn.json", LYN_JSON, "ui/pages/index.lynj", HOME));
        refused(400, api(app, "POST", "login", Java8.linkedMap("email", "ada@example.com", "password", "right")), "no accounts to sign in to");
        LynAuth.registerUsers(Java8.<Map<String, Object>>listOf(
            Java8.linkedMap("id", 1, "name", "Ada", "email", "ada@example.com", "username", "ada", "role", "admin", "password", LynAuth.hashPassword("right", 1000)),
            Java8.linkedMap("id", 2, "name", "Bob", "email", "bob@example.com", "role", "member", "password", LynAuth.hashPassword("right", 1000))));
        Map<String, Object> ada = Java8.linkedMap("id", 1, "name", "Ada", "email", "ada@example.com", "role", "admin");

        refused(401, api(app, "GET", "schema", null), "with accounts the console asks who it is");
        for (String who : new String[] { "email", "username" }) {
            LynResponse in = api(app, "POST", "login", Java8.linkedMap(who, who.equals("email") ? "ADA@example.com" : "ada", "password", "right"));
            eq(ada, keys("login", answer(in, "sign in by " + who), "ok", "user").get("user"), "who it is");
            String cookie = in.headers.get("Set-Cookie");
            ok(cookie.contains("HttpOnly") && cookie.contains("SameSite="), "the cookie: " + cookie);
            String pair = cookie.substring(0, cookie.indexOf(';'));
            Map<String, Object> s = answer(api(app, "GET", "schema", null, "Cookie", pair), "schema, signed in");
            eq(Java8.linkedMap("loggedIn", true, "loginAvailable", true, "user", ada), ordered(s, "loggedIn", "loginAvailable", "user"), "who is signed in");
            eq(Java8.linkedMap("ok", true), answer(api(app, "POST", "logout", Collections.emptyMap(), "Cookie", pair), "sign out"), "the answer of a sign out");
            refused(401, api(app, "GET", "schema", null, "Cookie", pair), "the session after it");
        }
        refused(422, api(app, "POST", "login", Java8.linkedMap("email", "ada@example.com")), "no password");
        refused(422, api(app, "POST", "login", Java8.linkedMap("password", "right")), "no name");
        refused(401, api(app, "POST", "login", Java8.linkedMap("email", "ada@example.com", "password", "wrong")), "a wrong password");
        refused(401, api(app, "POST", "login", Java8.linkedMap("email", "nobody@example.com", "password", "right")), "no such account");
        refused(403, api(app, "POST", "login", Java8.linkedMap("email", "bob@example.com", "password", "right")), "not an administrator");

        eq(ada, answer(api(app, "POST", "dev-login", Java8.linkedMap("id", "1")), "quick sign-in").get("user"), "who it is");
        refused(422, api(app, "POST", "dev-login", Collections.emptyMap()), "quick sign-in without an id");
        refused(403, api(app, "POST", "dev-login", Java8.linkedMap("id", "2")), "quick sign-in as a member");
        refused(403, api(app, "POST", "dev-login", Java8.linkedMap("id", "99")), "quick sign-in as nobody");
        refused(403, api(app, "POST", "dev-login", Java8.linkedMap("id", "1"), "X-Forwarded-For", "203.0.113.9"), "quick sign-in through a proxy");

        // 10 attempts a minute from one address
        AdminPanel.clearRateLimits();
        for (int i = 0; i < 10; i++) refused(401, api(app, "POST", "login", Java8.linkedMap("email", "x" + i + "@example.com", "password", "no")), "attempt " + i);
        LynResponse limited = api(app, "POST", "login", Java8.linkedMap("email", "ada@example.com", "password", "right"));
        refused(429, limited, "the eleventh");
        ok(Integer.parseInt(limited.headers.get("Retry-After")) <= 60, "Retry-After: " + limited.headers.get("Retry-After"));

        // 20 in five minutes at one account, except from where its owner has signed in. A console that other computers
        // reach says who may come in: here an ability
        AdminPanel.clearRateLimits();
        LynAuth.defineGate("console", u -> true);
        app.admin(AdminPanel.config().ability("console"));
        Object right = Java8.linkedMap("email", "ada@example.com", "password", "right"), wrong = Java8.linkedMap("email", "ada@example.com", "password", "wrong");
        eq(200, call(app, "POST", "/_lyn/admin/api/login", ADMIN, right, "198.51.100.1").status, "the owner signs in at home");
        for (int i = 0; i < 20; i++) eq(401, call(app, "POST", "/_lyn/admin/api/login", ADMIN, wrong, "203.0.113." + (i + 1)).status, "guess " + i);
        limited = call(app, "POST", "/_lyn/admin/api/login", ADMIN, right, "203.0.113.99");
        refused(429, limited, "one guess too many, from anywhere new");
        int wait = Integer.parseInt(limited.headers.get("Retry-After"));
        ok(wait > 60 && wait <= 300, "Retry-After: " + wait);
        eq(200, call(app, "POST", "/_lyn/admin/api/login", ADMIN, right, "198.51.100.1").status, "the owner still gets in from home");
        LynAuth.defineGate("console", null);
    }

    private static void accessControl() throws Exception {
        LynApp app = LynApp.fromDir(project("lyn.json", LYN_JSON,
            "ui/pages/index.lynj", String.join("\n",
                "public LynNode Home() { return (<main><div permission=\"notes.read\">x</div>{isAllowed(\"notes.write\") ? <b>w</b> : null}</main>); }"),
            "ui/api/notes.lynj", "@Permission(\"notes.delete\") @Route(\"/api/notes/clear\")\npublic Map<String, Object> clearNotes() { return mapOf(); }"));
        LynAuth.registerUsers(Java8.<Map<String, Object>>listOf(
            Java8.linkedMap("id", 7, "name", "Eve", "email", "eve@example.com", "role", "editor", "totp_secret", "S3CRET", "password", "x")));
        app.admin(AdminPanel.config().guard(r -> true));

        Map<String, Object> perm = (Map<String, Object>) answer(api(app, "POST", "rbac/permissions",
            Java8.linkedMap("key", "notes.export", "label", "Export", "category", "Notes", "description", "As CSV")), "a permission").get("permission");
        eq("notes.export", perm.get("key"), "its key");
        Map<String, Object> role = (Map<String, Object>) answer(api(app, "POST", "rbac/roles",
            Java8.linkedMap("name", "Editor", "description", "Writes", "permissions", Arrays.asList("notes.*"))), "a role").get("role");
        eq("editor", role.get("slug"), "its slug");
        Map<String, Object> group = (Map<String, Object>) answer(api(app, "POST", "rbac/groups",
            Java8.linkedMap("name", "Desk", "description", "", "roleIds", Arrays.asList(role.get("id")), "memberIds", Arrays.asList("7"))), "a group").get("group");
        role = (Map<String, Object>) answer(api(app, "POST", "rbac/roles",
            Java8.linkedMap("id", role.get("id"), "name", "Editors", "description", "Write", "permissions", Arrays.asList("notes.*"))), "the role, renamed").get("role");
        eq("Editors editor", role.get("name") + " " + role.get("slug"), "the slug stays");

        Map<String, Object> s = answer(api(app, "GET", "rbac", null), "rbac");
        for (String k : new String[] { "dbAvailable", "permissions", "roles", "groups", "users" }) ok(s.containsKey(k), "rbac has " + k);
        Map<String, Map<String, Object>> perms = new LinkedHashMap<>();
        for (Map<String, Object> p : (List<Map<String, Object>>) s.get("permissions")) {
            for (String k : new String[] { "key", "label", "category", "description", "sources", "isCustom" }) ok(p.containsKey(k), "permission has " + k);
            perms.put((String) p.get("key"), p);
            for (Map<String, Object> src : (List<Map<String, Object>>) p.get("sources")) {
                ok(Java8.listOf("jsx_tag", "jsx_component", "jsx_flow", "component_body", "component_attr", "function_attr", "defined", "custom").contains(src.get("kind")), "source kind " + src.get("kind"));
            }
        }
        ok(perms.keySet().containsAll(Arrays.asList("notes.read", "notes.write", "notes.delete", "notes.export")), "found in tags, code and annotations: " + perms.keySet());
        eq(true, perms.get("notes.export").get("isCustom"), "one made here");
        eq(false, perms.get("notes.read").get("isCustom"), "one from the code");
        Map<String, Object> r = ((List<Map<String, Object>>) s.get("roles")).get(0);
        for (String k : new String[] { "id", "name", "slug", "description", "permissions" }) ok(r.containsKey(k), "role has " + k);
        eq(Java8.linkedMap("permissionCount", 1, "groupCount", 1), ordered(r, "permissionCount", "groupCount"), "the role's counts");
        Map<String, Object> g = ((List<Map<String, Object>>) s.get("groups")).get(0);
        for (String k : new String[] { "id", "name", "slug", "description", "roleIds", "memberIds", "effectivePermissions" }) ok(g.containsKey(k), "group has " + k);
        eq(Arrays.asList("7"), g.get("memberIds"), "its members");
        eq(1, g.get("memberCount"), "how many");
        Map<String, Object> held = ((List<Map<String, Object>>) g.get("roles")).get(0);
        eq(Java8.linkedMap("id", role.get("id"), "name", "Editors", "permissionCount", 1), ordered(held, "id", "name", "permissionCount"), "the roles of a group");
        eq(Arrays.asList(Java8.linkedMap("id", "7", "name", "Eve", "email", "eve@example.com", "role", "editor")), s.get("users"), "the accounts, and nothing else of them");

        Map<String, Object> who = keys("inspect", answer(api(app, "GET", "rbac/inspect?userId=7&check=notes.write", null), "inspect"),
            "ok", "user", "roles", "groups", "effectivePermissions", "permissions", "check");
        eq(Java8.linkedMap("key", "notes.write", "allowed", true), who.get("check"), "the question asked");
        keys("the inspected user", who.get("user"), "id", "name", "email", "role");
        eq(Arrays.asList("notes.*"), who.get("permissions"), "what they hold");
        eq(who.get("permissions"), who.get("effectivePermissions"), "under its older name too");
        Map<String, Object> through = ((List<Map<String, Object>>) who.get("roles")).get(0);
        eq(Java8.linkedMap("name", "Editors", "sources", Arrays.asList("group: Desk", "user.role (editor)")), ordered(through, "name", "sources"), "a role, and where it comes from");
        keys("inspect", answer(api(app, "GET", "rbac/inspect?userId=7", null), "inspect"), "ok", "user", "roles", "groups", "effectivePermissions", "permissions");
        refused(400, api(app, "GET", "rbac/inspect", null), "inspect nobody");
        for (String nobody : new String[] { "8", "7.0", "-7", "9007199254740993", "99999999999999999999", "eve", "%F0%9F%99%82" }) {
            String no = (String) refused(404, api(app, "GET", "rbac/inspect?check=notes.write&userId=" + nobody, null), "inspect " + nobody).get("error");
            ok(no.startsWith("No account has the id "), no);
        }

        // Only a permission made here can be removed here
        eq(Java8.linkedMap("ok", true, "deleted", false), answer(api(app, "DELETE", "rbac/permissions", Java8.linkedMap("key", "notes.nothing")), "one that isn't there"), "its answer");
        for (Object[] d : new Object[][] { { "rbac/groups", Java8.linkedMap("id", group.get("id")) }, { "rbac/roles", Java8.linkedMap("id", role.get("id")) },
            { "rbac/permissions", Java8.linkedMap("key", "notes.export") } }) {
            eq(Java8.linkedMap("ok", true, "deleted", true), answer(api(app, "DELETE", (String) d[0], d[1]), "delete from " + d[0]), "its answer");
        }

        // A signed-in member may open the console here, but not decide who may do what
        app.use((req, next) -> { req.user = Java8.linkedMap("id", 7, "name", "Eve", "role", "editor"); return next.apply(req); });
        for (String[] a : new String[][] { { "GET", "rbac" }, { "GET", "rbac/inspect?userId=7" }, { "POST", "rbac/roles" }, { "DELETE", "rbac/groups" }, { "POST", "rbac/permissions" } }) {
            refused(403, api(app, a[0], a[1], a[0].equals("GET") ? null : Collections.emptyMap()), a[0] + " " + a[1] + " by a member");
        }
        Permissions.createRole("Editor", "editor", "", Arrays.asList("admin.rbac", "notes.read"));
        answer(api(app, "GET", "rbac", null), "with admin.rbac");
        String said = (String) refused(403, api(app, "POST", "rbac/roles", Java8.linkedMap("name", "More", "permissions", Arrays.asList("billing.refund"))), "granting what they don't hold").get("error");
        ok(said.contains("billing.refund"), "names the permission: " + said);
        answer(api(app, "POST", "rbac/roles", Java8.linkedMap("name", "Readers", "permissions", Arrays.asList("notes.read"))), "granting what they do hold");
    }
}
