package dev.lyn;

import dev.lyn.admin.AdminPanel;
import dev.lyn.auth.LynAuth;
import dev.lyn.db.LynDb;
import dev.lyn.env.LynEnv;
import dev.lyn.http.LynApp;
import dev.lyn.http.LynRequest;
import dev.lyn.http.LynResponse;
import dev.lyn.testing.LynAppTester;
import dev.lyn.util.Java8;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Exhaustive tests for /_lyn/admin Application Admin Console: discovery, 9 renderers, CSV import,
 * built-in login, localhost dev quick admin sign-in, rate limiting, CSRF/Host/production fail-closed
 * security, programmatic handlers, Studio link, zero emojis/Unicode UI glyphs, and TaskBoard integration.
 */
public final class AdminPanelTest {
    private static int assertions = 0;

    private static final Pattern EMOJI_RE = Pattern.compile("[\\x{1F300}-\\x{1FAFF}\\x{2600}-\\x{27BF}]");
    private static final String[] FORBIDDEN_UI_GLYPHS = { "\u2630", "\u2600", "\u263E", "\u26A0", "\u21BB", "\u2197", "\u2713" };

    public static void main(String[] args) throws Exception {
        int n = runAll();
        System.out.println("AdminPanelTest PASSED (" + n + " assertions)!");
    }

    public static int runAll() throws Exception {
        assertions = 0;
        runIsolated(AdminPanelTest::testInvalidAdminTypeRejected);
        runIsolated(AdminPanelTest::testDevAutoMountHtmlDocsZeroEmojisAndStudioLink);
        runIsolated(AdminPanelTest::testCsrfHostAndLoopbackSecurity);
        runIsolated(AdminPanelTest::testDiscoveryInvokeValidationNamedRpcAndCsvImport);
        runIsolated(AdminPanelTest::testBuiltInLoginDbUsersQuickPickerLogoutAndRateLimit);
        runIsolated(AdminPanelTest::testProductionFailClosedEnvCredsAbilityRedirectAndGuard);
        runIsolated(AdminPanelTest::testTaskBoardExampleAdminConsole);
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
        LynDb.reset();
        LynEnv.clear();
        AdminPanel.clearRateLimits();
    }

    private static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError("AdminPanelTest assertion failed: " + msg);
    }

    private static void eq(Object expected, Object actual, String msg) {
        assertions++;
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(msg + " — expected <" + expected + "> but got <" + actual + ">");
        }
    }

    private static Map<String, String> adminHeaders() {
        return Java8.mapOf("X-Lyn-Admin", "1", "Host", "localhost:8084");
    }

    private static Map<String, String> adminJsonHeaders() {
        return Java8.mapOf("X-Lyn-Admin", "1", "Content-Type", "application/json", "Host", "localhost:8084");
    }

    private static String extractCookie(LynAppTester.Result res, String name) {
        String sc = res.header("Set-Cookie");
        if (sc == null) return null;
        int semi = sc.indexOf(';');
        String pair = semi > 0 ? sc.substring(0, semi).trim() : sc.trim();
        return pair.startsWith(name + "=") ? pair : null;
    }

    private static void assertNoEmojisOrUiGlyphs(String html, String label) {
        ok(!EMOJI_RE.matcher(html).find(), label + " must contain zero emojis");
        for (String glyph : FORBIDDEN_UI_GLYPHS) {
            ok(!html.contains(glyph), label + " must not contain Unicode UI glyph " + glyph);
        }
    }

    private static void testInvalidAdminTypeRejected() {
        boolean threw = false;
        try {
            AdminRegistry.AdminMeta.validateType("bogus_widget");
        } catch (IllegalArgumentException e) {
            threw = true;
            ok(e.getMessage().contains("Invalid @Admin type"), "Error message explains invalid type");
        }
        ok(threw, "Invalid @Admin type must throw IllegalArgumentException");
        for (String valid : AdminRegistry.TYPES) {
            eq(valid, AdminRegistry.AdminMeta.validateType(valid), "Valid type accepted: " + valid);
        }
    }

    private static void testDevAutoMountHtmlDocsZeroEmojisAndStudioLink() throws IOException {
        Path tmp = Files.createTempDirectory("lynj-admin-ui-");
        Files.createDirectories(tmp.resolve("ui/pages"));
        Files.createDirectories(tmp.resolve("ui/api"));
        Java8.writeString(tmp.resolve("lyn.json"), "{\"dev\":true,\"studio\":true}");
        Java8.writeString(tmp.resolve("ui/pages/index.lynj"), "public LynNode Home() { return (<h1>Hi</h1>); }");

        LynApp app = LynApp.fromDir(tmp);
        ok(app.adminPanel() != null, "Dev mode auto-mounts AdminPanel");
        LynAppTester t = new LynAppTester(app);

        LynAppTester.Result htmlRes = t.get("/_lyn/admin").assertOk();
        htmlRes.assertHeader("X-Frame-Options", "DENY")
               .assertHeader("X-Content-Type-Options", "nosniff")
               .assertHeader("Cache-Control", "no-store")
               .assertHeader("Content-Security-Policy", "frame-ancestors 'none'")
               .assertHeader("Cross-Origin-Resource-Policy", "same-origin")
               .assertHeader("Referrer-Policy", "no-referrer");

        String body = htmlRes.body();
        ok(body.contains("class=\"side-docs\""), "Fixed bottom Documentation sidebar dock exists");
        ok(body.contains("class=\"side-docs-head\""), "Documentation sidebar dock header exists");
        ok(body.contains("Access Control"), "Access Control tab present");
        ok(body.contains("Tab Docs"), "Contextual Tab Docs toggle present");
        ok(body.contains("id=\"btn-docs\""), "Topbar Docs button present");
        String docs = t.get("/_lyn/admin/api/docs", Java8.mapOf("X-Lyn-Admin", "1")).assertOk().body();
        ok(docs.contains(".lynj"), "Admin Docs reference .lynj extension");
        ok(!docs.contains(".lynjava"), "Admin Docs must never reference .lynjava");
        for (String docKey : Arrays.asList("quickstart", "discovery", "attributes", "groups", "types", "fields", "csv", "rbac", "security")) {
            ok(docs.contains("\"id\":\"" + docKey + "\""), "Doc section present: " + docKey);
        }
        assertNoEmojisOrUiGlyphs(docs, "/_lyn/admin Docs");
        ok(body.contains("rbacSelectedRoleId = newId;"), "rbacCreateRole auto-select fix present");
        assertNoEmojisOrUiGlyphs(body, "/_lyn/admin HTML");

        LynAppTester.Result loginRes = t.get("/_lyn/admin/login", Java8.mapOf("Host", "localhost:8084")).assertOk();
        ok(loginRes.body().contains("Admin Authentication"), "Login page renders");
        assertNoEmojisOrUiGlyphs(loginRes.body(), "/_lyn/admin/login HTML");

        LynAppTester.Result studioRes = t.get("/_lyn/studio").assertOk();
        ok(studioRes.body().contains("href=\"/_lyn/admin\""), "Lyn Studio links to /_lyn/admin");
    }

    private static void testCsrfHostAndLoopbackSecurity() throws IOException {
        Path tmp = Files.createTempDirectory("lynj-admin-sec-");
        Files.createDirectories(tmp.resolve("ui/pages"));
        Java8.writeString(tmp.resolve("lyn.json"), "{\"dev\":true,\"studio\":false}");
        Java8.writeString(tmp.resolve("ui/pages/index.lynj"), "public LynNode Home() { return (<h1>Hi</h1>); }");

        LynApp app = LynApp.fromDir(tmp);
        LynAppTester t = new LynAppTester(app);

        // Missing X-Lyn-Admin header -> 403
        t.get("/_lyn/admin/api/schema").assertStatus(403);
        // Cross-site Sec-Fetch-Site -> 403
        t.get("/_lyn/admin/api/schema", Java8.mapOf("X-Lyn-Admin", "1", "Sec-Fetch-Site", "cross-site")).assertStatus(403);
        // Mismatched Origin vs Host -> 403
        t.get("/_lyn/admin/api/schema", Java8.mapOf("X-Lyn-Admin", "1", "Host", "localhost:8084", "Origin", "https://evil.test")).assertStatus(403);
        // Same-origin Origin vs Host -> 200
        t.get("/_lyn/admin/api/schema", Java8.mapOf("X-Lyn-Admin", "1", "Host", "localhost:8084", "Origin", "http://localhost:8084")).assertOk();

        // Untrusted Host in unguarded dev mode -> 403
        t.get("/_lyn/admin", Java8.mapOf("Host", "attacker.example.com")).assertStatus(403);
        // Non-loopback peer IP -> 403
        new LynAppTester(app).fromIp("203.0.113.42").get("/_lyn/admin").assertStatus(403);
        // Proxy header in unguarded dev mode -> 403
        t.get("/_lyn/admin", Java8.mapOf("X-Forwarded-For", "198.51.100.1")).assertStatus(403);

        // Allowed host via Config
        app.admin(AdminPanel.config().allowedHosts("admin.internal"));
        new LynAppTester(app).get("/_lyn/admin", Java8.mapOf("Host", "admin.internal")).assertOk();
        new LynAppTester(app).get("/_lyn/admin", Java8.mapOf("Host", "other.internal")).assertStatus(403);
    }

    @SuppressWarnings("unchecked")
    private static void testDiscoveryInvokeValidationNamedRpcAndCsvImport() throws IOException {
        Path tmp = Files.createTempDirectory("lynj-admin-disc-");
        Files.createDirectories(tmp.resolve("ui/pages"));
        Files.createDirectories(tmp.resolve("ui/api"));
        Java8.writeString(tmp.resolve("lyn.json"), "{\"dev\":true,\"studio\":false}");

        Java8.writeString(tmp.resolve("ui/pages/index.lynj"), String.join("\n",
            "public Map<String, Object> admin_ping(String msg = \"pong\") {",
            "    return mapOf(\"reply\", msg);",
            "}",
            "public LynNode Home() {",
            "    String out = state(\"\");",
            "    return (<button onClick={() -> { out = str(get(admin_ping(\"ok\"), \"reply\")); }}>{out}</button>);",
            "}"
        ));

        Java8.writeString(tmp.resolve("ui/api/ops.lynj"), String.join("\n",
            "private static final List<Map<String, Object>> ROWS = new ArrayList<>();",
            "",
            "/** Live dashboard KPIs. */",
            "@Route(\"/api/admin/kpis\")",
            "@Admin(group = \"Dashboard\", type = Admin.STATS, title = \"KPIs\", order = 1)",
            "public Map<String, Object> kpis() { return mapOf(\"users\", 12, \"active\", 9); }",
            "",
            "@Route(\"/api/admin/users\")",
            "@Admin(group = \"Users\", type = Admin.TABLE, title = \"All Users\", order = 1, columns = {\"name\", \"email\"})",
            "public Map<String, Object> listUsers() { return mapOf(\"items\", ROWS); }",
            "",
            "@Route(value = \"/api/admin/users/import\", methods = {\"POST\"})",
            "@Admin(group = \"Users\", type = Admin.IMPORT, title = \"Import Users CSV\", order = 2, columns = {\"name\", \"email\"})",
            "public Map<String, Object> importUsers(UploadedFile file, boolean dryRun = false) {",
            "    if (file == null) return mapOf(\"ok\", false, \"error\", \"Missing file\");",
            "    String[] lines = file.text().trim().split(\"\\\\r?\\\\n\");",
            "    int count = 0;",
            "    for (int i = 1; i < lines.length; i++) {",
            "        String[] parts = lines[i].split(\",\");",
            "        if (parts.length >= 2) {",
            "            if (!dryRun) ROWS.add(mapOf(\"name\", parts[0].trim(), \"email\", parts[1].trim()));",
            "            count++;",
            "        }",
            "    }",
            "    return mapOf(\"ok\", true, \"dryRun\", dryRun, \"imported\", count, \"stored\", size(ROWS));",
            "}",
            "",
            "@Route(value = \"/api/admin/users/create\", methods = {\"POST\"})",
            "@Admin(group = \"Users\", type = Admin.FORM, title = \"Create User\", order = 3,",
            "    fields = { @Admin.Field(name = \"role\", options = {\"admin:Admin\", \"member:Member\"}) })",
            "public Map<String, Object> createUser(String name, String role = \"member\") {",
            "    validate(mapOf(\"name\", name), stringMap(\"name\", \"required|min:3\"));",
            "    return mapOf(\"ok\", true, \"name\", name, \"role\", role);",
            "}",
            "",
            "@Route(\"/api/admin/audit-logs\")",
            "public Map<String, Object> auditLogs() { return mapOf(\"entries\", listOf(mapOf(\"event\", \"boot\"))); }",
            "",
            "@Route(\"/api/admin/secret-hidden\")",
            "@Admin(hidden = true)",
            "public Map<String, Object> hiddenAdmin() { return mapOf(\"secret\", true); }",
            "",
            "@Admin(group = \"Ops\", type = Admin.ACTION, title = \"Flush Cache\", order = 1, danger = true, confirm = \"Flush now?\")",
            "public Map<String, Object> flushCache(String prefix = \"all\", LynRequest req) {",
            "    validate(mapOf(\"prefix\", prefix), stringMap(\"prefix\", \"required|min:2\"));",
            "    return mapOf(\"flushed\", prefix, \"method\", req != null ? req.method : \"none\");",
            "}"
        ));

        AdminGroups.group("Dashboard", "dashboard", 1, "Live KPIs");
        AdminGroups.group("Users", "users", 2, "Accounts & CSV import");
        AdminGroups.group("Ops", "settings", 3, "Operations");
        AdminRegistry.register(
            AdminRegistry.item("rebuild_index", (args, req) -> Java8.linkedMap("rebuilt", true, "scope", args.getOrDefault("scope", "full")))
                .group("Ops").type(Admin.ACTION).title("Rebuild Index").order(2)
                .param("scope", "String", "full", false)
        );

        LynApp app = LynApp.fromDir(tmp);
        LynAppTester t = new LynAppTester(app);

        Map<String, Object> schema = t.get("/_lyn/admin/api/schema", adminHeaders()).assertOk().jsonMap();
        eq("lyn-java", ((Map<String, Object>) schema.get("framework")).get("id"), "Schema reports lyn-java framework");
        List<Map<String, Object>> groups = (List<Map<String, Object>>) schema.get("groups");
        List<Map<String, Object>> items = (List<Map<String, Object>>) schema.get("items");

        ok(groups.size() >= 3, "At least 3 groups discovered");
        eq("Dashboard", groups.get(0).get("name"), "Group 1 ordered first");
        eq("dashboard", groups.get(0).get("icon"), "Group 1 icon preserved");
        eq("Users", groups.get(1).get("name"), "Group 2 ordered second");
        eq("Ops", groups.get(2).get("name"), "Group 3 ordered third");

        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
        for (Map<String, Object> it : items) byId.put(String.valueOf(it.get("id")), it);

        ok(!byId.containsKey("endpoint:GET:/api/admin/secret-hidden"), "@Admin(hidden = true) excluded");
        ok(byId.containsKey("endpoint:GET:/api/admin/kpis"), "KPIs endpoint discovered");
        eq("Live dashboard KPIs.", byId.get("endpoint:GET:/api/admin/kpis").get("description"), "Javadoc summary extracted");
        ok(byId.containsKey("endpoint:GET:/api/admin/audit-logs"), "Convention endpoint discovered");
        eq("log", byId.get("endpoint:GET:/api/admin/audit-logs").get("type"), "Convention endpoint inferred as log");
        ok(byId.containsKey("rpc:admin_ping"), "Convention RPC discovered");
        eq("rpc", byId.get("rpc:admin_ping").get("kind"), "Browser-called function has kind rpc");
        ok(byId.containsKey("admin_rpc:flushCache"), "Admin-only function discovered");
        eq("admin_rpc", byId.get("admin_rpc:flushCache").get("kind"), "Admin-only function has kind admin_rpc");
        ok(byId.containsKey("registered:rebuild_index"), "Programmatically registered handler discovered");

        // Verify @Admin.Field options parsed into select input
        List<Map<String, Object>> createParams = (List<Map<String, Object>>) byId.get("endpoint:POST:/api/admin/users/create").get("params");
        Map<String, Object> roleParam = createParams.get(1);
        eq("select", roleParam.get("input"), "@Admin.Field options promote input to select");
        eq(2, ((List<?>) roleParam.get("options")).size(), "2 select options parsed");

        // Admin-only function MUST NOT be exposed on public /_lyn/rpc
        t.rpc("flushCache", "all").assertStatus(404);

        // Public RPC supports named JSON args (used by Admin UI)
        t.request("POST", "/_lyn/rpc", Java8.mapOf("Content-Type", "application/json", "X-Lyn-Rpc", "1"),
            "{\"fn\":\"admin_ping\",\"args\":{\"msg\":\"named-hi\"}}".getBytes(StandardCharsets.UTF_8))
            .assertOk().assertJsonPath("result.reply", "named-hi");

        // /_lyn/admin/api/invoke works for admin-only function with LynRequest injection + validation 422
        t.request("POST", "/_lyn/admin/api/invoke", adminJsonHeaders(),
            "{\"id\":\"admin_rpc:flushCache\",\"args\":{\"prefix\":\"users\"}}".getBytes(StandardCharsets.UTF_8))
            .assertOk()
            .assertJsonPath("ok", true)
            .assertJsonPath("result.flushed", "users")
            .assertJsonPath("result.method", "POST");

        t.request("POST", "/_lyn/admin/api/invoke", adminJsonHeaders(),
            "{\"id\":\"admin_rpc:flushCache\",\"args\":{\"prefix\":\"x\"}}".getBytes(StandardCharsets.UTF_8))
            .assertStatus(422)
            .assertJsonPath("ok", false);

        // /_lyn/admin/api/invoke works for programmatically registered Java handler
        t.request("POST", "/_lyn/admin/api/invoke", adminJsonHeaders(),
            "{\"id\":\"registered:rebuild_index\",\"args\":{\"scope\":\"tasks\"}}".getBytes(StandardCharsets.UTF_8))
            .assertOk()
            .assertJsonPath("result.rebuilt", true)
            .assertJsonPath("result.scope", "tasks");

        // Multipart CSV upload with dryRun="true" then dryRun="false" (verifying "false" -> false!)
        byte[] csv = "name,email\nAlice,alice@acme.test\nBob,bob@acme.test\n".getBytes(StandardCharsets.UTF_8);
        t.postMultipart("/api/admin/users/import", Java8.stringMap("dryRun", "true"), "file", "users.csv", "text/csv", csv)
            .assertOk()
            .assertJsonPath("dryRun", true)
            .assertJsonPath("imported", 2)
            .assertJsonPath("stored", 0);

        t.postMultipart("/api/admin/users/import", Java8.stringMap("dryRun", "false"), "file", "users.csv", "text/csv", csv)
            .assertOk()
            .assertJsonPath("dryRun", false)
            .assertJsonPath("imported", 2)
            .assertJsonPath("stored", 2);
    }

    private static void testBuiltInLoginDbUsersQuickPickerLogoutAndRateLimit() throws IOException {
        Path tmp = Files.createTempDirectory("lynj-admin-login-");
        Files.createDirectories(tmp.resolve("ui/pages"));
        Java8.writeString(tmp.resolve("lyn.json"), "{\"dev\":true,\"studio\":false}");
        Java8.writeString(tmp.resolve("ui/pages/index.lynj"), "public LynNode Home() { return (<h1>Hi</h1>); }");

        Path dbFile = tmp.resolve("app.sqlite");
        LynDb.connect(dbFile.toAbsolutePath().toString());
        LynDb.connection().execute("CREATE TABLE users (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, email TEXT UNIQUE, role TEXT, password TEXT)");
        String pwHash = LynAuth.hashPassword("s3cret-pass", 10_000);
        LynDb.table("users").insert(Java8.linkedMap("name", "Alice Admin", "email", "alice@acme.test", "role", "admin", "password", pwHash));
        LynDb.table("users").insert(Java8.linkedMap("name", "Bob Viewer", "email", "bob@acme.test", "role", "viewer", "password", pwHash));

        LynApp app = LynApp.fromDir(tmp);
        LynAppTester t = new LynAppTester(app);

        // Logged out: /_lyn/admin renders built-in login page with ONLY admin account in dev quick picker
        LynAppTester.Result loginPage = t.get("/_lyn/admin", Java8.mapOf("Host", "localhost:8084")).assertOk();
        loginPage.assertSee("Sign in to Lyn Admin")
                 .assertSee("\"devAccounts\":[{\"id\":")
                 .assertSee("Alice Admin")
                 .assertDontSee("Bob Viewer");

        t.get("/_lyn/admin").assertOk().assertSee("\"devAccounts\":[]"); // a request that doesn't say which host it means

        // API returns 401 when unauthenticated
        t.get("/_lyn/admin/api/schema", adminHeaders()).assertStatus(401);

        // Quick dev login REJECTS non-admin user (Bob id=2) with 403
        t.request("POST", "/_lyn/admin/api/dev-login", adminJsonHeaders(),
            "{\"id\":\"2\"}".getBytes(StandardCharsets.UTF_8)).assertStatus(403);

        // Quick dev login ACCEPTS admin user (Alice id=1) and sets HttpOnly session cookie
        LynAppTester.Result devOk = t.request("POST", "/_lyn/admin/api/dev-login", adminJsonHeaders(),
            "{\"id\":\"1\"}".getBytes(StandardCharsets.UTF_8)).assertOk();
        devOk.assertJsonPath("ok", true).assertJsonPath("user.email", "alice@acme.test");
        String cookie = extractCookie(devOk, AdminPanel.SESSION_COOKIE);
        ok(cookie != null, "Dev login sets lyn_admin_session cookie");

        // Schema accessible with cookie
        Map<String, String> authed = new LinkedHashMap<>(adminHeaders());
        authed.put("Cookie", cookie);
        t.get("/_lyn/admin/api/schema", authed)
            .assertOk()
            .assertJsonPath("loggedIn", true)
            .assertJsonPath("user.email", "alice@acme.test");

        // Logout clears cookie
        LynAppTester.Result lo = t.request("POST", "/_lyn/admin/api/logout", authed, new byte[0]).assertOk();
        lo.assertHeader("Set-Cookie", "Max-Age=0");

        // Password login with DB users table
        LynAppTester.Result pwOk = t.request("POST", "/_lyn/admin/api/login", adminJsonHeaders(),
            "{\"email\":\"alice@acme.test\",\"password\":\"s3cret-pass\"}".getBytes(StandardCharsets.UTF_8)).assertOk();
        pwOk.assertJsonPath("ok", true).assertJsonPath("user.name", "Alice Admin");
        ok(extractCookie(pwOk, AdminPanel.SESSION_COOKIE) != null, "Password login sets session cookie");

        // Rate limiting: 10 failed attempts -> 401, 11th -> 429 with Retry-After
        LynAppTester rlTester = new LynAppTester(app).fromIp("127.0.0.99");
        byte[] badCreds = "{\"email\":\"alice@acme.test\",\"password\":\"wrong\"}".getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < 10; i++) {
            rlTester.request("POST", "/_lyn/admin/api/login", adminJsonHeaders(), badCreds).assertStatus(401);
        }
        rlTester.request("POST", "/_lyn/admin/api/login", adminJsonHeaders(), badCreds)
            .assertStatus(429)
            .assertHeader("Retry-After", "");
    }

    @SuppressWarnings("unchecked")
    private static void testProductionFailClosedEnvCredsAbilityRedirectAndGuard() throws IOException {
        Path tmp = Files.createTempDirectory("lynj-admin-prod-");
        Files.createDirectories(tmp.resolve("ui/pages"));
        Files.createDirectories(tmp.resolve("ui/api"));
        Java8.writeString(tmp.resolve("lyn.json"), "{\"dev\":false,\"studio\":false}");
        Java8.writeString(tmp.resolve("ui/pages/index.lynj"), "public LynNode Home() { return (<h1>Prod</h1>); }");
        Java8.writeString(tmp.resolve("ui/api/ops.lynj"), String.join("\n",
            "@Admin(group = \"Ops\", type = Admin.DETAIL, title = \"Basic Info\")",
            "public Map<String, Object> basicInfo() { return mapOf(\"ok\", true); }",
            "@Admin(group = \"Ops\", type = Admin.ACTION, title = \"Super Action\", ability = \"super_only\")",
            "public Map<String, Object> superAction() { return mapOf(\"super\", true); }"
        ));

        LynEnv.set("LYN_ENV", "production");
        LynEnv.set("LYN_APP_SECRET", "0123456789abcdef0123456789abcdef-prod");

        LynApp app = LynApp.fromDir(tmp);
        ok(app.adminPanel() == null, "Production does not auto-mount unguarded AdminPanel");

        // Fail-closed: calling app.admin() in production without auth throws IllegalStateException
        boolean threw = false;
        try {
            app.admin();
        } catch (IllegalStateException e) {
            threw = true;
            ok(e.getMessage().contains("production"), "Fail-closed error mentions production");
        }
        ok(threw, "Unguarded app.admin() must fail-closed in production");

        // Env credentials in production
        LynEnv.set("LYN_ADMIN_EMAIL", "ops@prod.test");
        LynEnv.set("LYN_ADMIN_PASSWORD_HASH", LynAuth.hashPassword("ProdPass!123", 10_000));
        app.admin(AdminPanel.config().title("Prod Admin"));
        LynAppTester t = new LynAppTester(app);

        // Quick dev login strictly disabled in production
        t.request("POST", "/_lyn/admin/api/dev-login", adminJsonHeaders(),
            "{\"id\":\"1\"}".getBytes(StandardCharsets.UTF_8)).assertStatus(403);
        t.get("/_lyn/admin/login").assertOk().assertSee("\"devAccounts\":[]");

        // Env password login works
        LynAppTester.Result envLogin = t.request("POST", "/_lyn/admin/api/login", adminJsonHeaders(),
            "{\"email\":\"ops@prod.test\",\"password\":\"ProdPass!123\"}".getBytes(StandardCharsets.UTF_8)).assertOk();
        String envCookie = extractCookie(envLogin, AdminPanel.SESSION_COOKIE);
        ok(envCookie != null, "Env login sets cookie in production");
        t.get("/_lyn/admin/api/schema", Java8.mapOf("X-Lyn-Admin", "1", "Host", "localhost:8084", "Cookie", envCookie))
            .assertOk().assertJsonPath("mode", "guarded");

        // Ability gate + builtInLogin(false) -> 302 redirect + per-item ability filtering & 403 block
        LynEnv.unset("LYN_ADMIN_EMAIL");
        LynEnv.unset("LYN_ADMIN_PASSWORD_HASH");
        LynAuth.setLoginRedirect("/signin");
        LynAuth.defineGate("admin", u -> u instanceof Map && "admin".equals(((Map<?, ?>) u).get("role")));
        LynAuth.defineGate("super_only", u -> u instanceof Map && "super".equals(((Map<?, ?>) u).get("tier")));
        app.admin(AdminPanel.config().ability("admin").builtInLogin(false));

        new LynAppTester(app).get("/_lyn/admin").assertStatus(302).assertHeader("Location", "/signin");
        Map<String, Object> viewer = Java8.linkedMap("id", 2, "name", "V", "role", "viewer");
        new LynAppTester(app).actingAs(viewer).get("/_lyn/admin").assertStatus(403).assertSee("Access Denied");

        Map<String, Object> regularAdmin = Java8.linkedMap("id", 1, "name", "A", "role", "admin", "tier", "normal");
        Map<String, Object> schema = new LynAppTester(app).actingAs(regularAdmin)
            .get("/_lyn/admin/api/schema", adminHeaders()).assertOk().jsonMap();
        List<Map<String, Object>> items = (List<Map<String, Object>>) schema.get("items");
        eq(1, items.size(), "Item requiring super_only is filtered out of schema");
        eq("admin_rpc:basicInfo", items.get(0).get("id"), "Allowed item remains visible");

        new LynAppTester(app).actingAs(regularAdmin)
            .request("POST", "/_lyn/admin/api/invoke", adminJsonHeaders(),
                "{\"id\":\"admin_rpc:superAction\",\"args\":{}}".getBytes(StandardCharsets.UTF_8))
            .assertStatus(403);

        // Custom authenticate callback
        app.admin(AdminPanel.config().authenticate((id, pw, req) ->
            "custom@acme.test".equals(id) && "magic".equals(pw)
                ? Java8.linkedMap("id", 77, "name", "Custom", "email", id, "role", "admin") : null));
        new LynAppTester(app).request("POST", "/_lyn/admin/api/login", adminJsonHeaders(),
            "{\"email\":\"custom@acme.test\",\"password\":\"magic\"}".getBytes(StandardCharsets.UTF_8))
            .assertOk().assertJsonPath("user.name", "Custom");

        // Custom guard predicate
        app.admin(AdminPanel.config().guard(req -> "secret-hdr".equals(req.header("x-ops-key"))));
        new LynAppTester(app).get("/_lyn/admin/api/schema", adminHeaders()).assertStatus(403);
        new LynAppTester(app).get("/_lyn/admin/api/schema",
            Java8.mapOf("X-Lyn-Admin", "1", "Host", "localhost:8084", "X-Ops-Key", "secret-hdr")).assertOk();
    }

    @SuppressWarnings("unchecked")
    private static void testTaskBoardExampleAdminConsole() {
        Path tbDir = Paths.get("examples/taskboard").toAbsolutePath().normalize();
        LynApp app = LynApp.fromDir(tbDir);
        LynAppTester t = new LynAppTester(app);

        // Booting TaskBoard registers demo users, so login page shows Maya Lin (admin) in quick picker
        t.get("/").assertOk();
        LynAppTester.Result loginRes = t.get("/_lyn/admin/login", Java8.mapOf("Host", "localhost:8084")).assertOk();
        loginRes.assertSee("Maya Lin").assertDontSee("Carol Viewer");

        LynAppTester.Result devRes = t.request("POST", "/_lyn/admin/api/dev-login", adminJsonHeaders(),
            "{\"id\":\"1\"}".getBytes(StandardCharsets.UTF_8)).assertOk();
        String cookie = extractCookie(devRes, AdminPanel.SESSION_COOKIE);
        ok(cookie != null, "TaskBoard admin quick sign-in succeeded");

        Map<String, String> authed = Java8.mapOf("X-Lyn-Admin", "1", "Host", "localhost:8084", "Cookie", cookie);
        Map<String, String> authedJson = Java8.mapOf("X-Lyn-Admin", "1", "Content-Type", "application/json", "Host", "localhost:8084", "Cookie", cookie);

        Map<String, Object> schema = t.get("/_lyn/admin/api/schema", authed).assertOk().jsonMap();
        List<Map<String, Object>> groups = (List<Map<String, Object>>) schema.get("groups");
        eq(4, groups.size(), "TaskBoard has 4 Admin groups");
        eq("Dashboard", groups.get(0).get("name"), "TaskBoard group 1 is Dashboard");
        eq("Tasks & Audit", groups.get(1).get("name"), "TaskBoard group 2 is Tasks & Audit");
        eq("Team & Access", groups.get(2).get("name"), "TaskBoard group 3 is Team & Access");
        eq("Operations", groups.get(3).get("name"), "TaskBoard group 4 is Operations");

        // Invoke server-only diagnostics via /api/invoke
        t.request("POST", "/_lyn/admin/api/invoke", authedJson,
            "{\"id\":\"admin_rpc:adminRuntimeDiagnostics\",\"args\":{}}".getBytes(StandardCharsets.UTF_8))
            .assertOk().assertJsonPath("result.framework", "lyn-java");

        // Verify RBAC API lists TaskBoard seeded roles, groups, and discovered .lynj permissions
        Map<String, Object> rbac = t.get("/_lyn/admin/api/rbac", authed).assertOk().jsonMap();
        ok(((List<?>) rbac.get("roles")).size() >= 3, "TaskBoard seeded 3+ roles");
        ok(((List<?>) rbac.get("groups")).size() >= 3, "TaskBoard seeded 3+ user groups");
        ok(((List<?>) rbac.get("permissions")).size() >= 8, "TaskBoard discovered 8+ permission objects");

        // CSV import dry run on TaskBoard
        byte[] csv = "title,priority,col\nAdd Admin Tests,high,todo\n".getBytes(StandardCharsets.UTF_8);
        t.postMultipart("/api/admin/tasks/import", Java8.stringMap("dryRun", "true"), "file", "tasks.csv", "text/csv", csv)
            .assertOk().assertJsonPath("dryRun", true).assertJsonPath("imported", 1);
    }
}
