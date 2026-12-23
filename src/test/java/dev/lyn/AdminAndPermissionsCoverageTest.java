package dev.lyn;

import dev.lyn.LynErrors.HttpError;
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

/**
 * Deep coverage tests for AdminPanel, AdminPanel.Config, AdminRegistry, AdminGroups,
 * and Permissions (in-memory + SQLite RBAC CRUD, discovery, POJO extraction, and error paths).
 */
public final class AdminAndPermissionsCoverageTest {
    private static int assertions = 0;

    private AdminAndPermissionsCoverageTest() {}

    public static int runAll() throws Exception {
        assertions = 0;
        try {
            testAdminGroupsAndRegistry();
            testPermissionsMemoryAndDbAndPojos();
            testAdminPanelDiscoveryInvokeRbacAndAuth();
        } finally {
            resetAll();
        }
        return assertions;
    }

    private static void resetAll() {
        AdminRegistry.reset();
        AdminGroups.reset();
        Permissions.reset();
        LynAuth.reset();
        LynDb.reset();
        LynEnv.clear();
        AdminPanel.clearRateLimits();
    }

    private static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError("AdminAndPermissionsCoverageTest failed: " + msg);
    }

    private static void eq(Object expected, Object actual, String msg) {
        assertions++;
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(msg + " — expected <" + expected + "> but got <" + actual + ">");
        }
    }

    private static void expectThrows(Class<? extends Throwable> exType, RunnableWithEx fn, String msg) {
        assertions++;
        try {
            fn.run();
        } catch (Throwable t) {
            if (exType.isInstance(t)) return;
            throw new AssertionError(msg + " — expected " + exType.getSimpleName() + " but got " + t.getClass().getName() + ": " + t.getMessage(), t);
        }
        throw new AssertionError(msg + " — expected " + exType.getSimpleName() + " but nothing was thrown");
    }

    private interface RunnableWithEx { void run() throws Exception; }

    private static void deleteTree(Path dir) {
        if (dir == null || !Files.exists(dir)) return;
        try {
            Files.walk(dir).sorted(Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (IOException ignored) {}
            });
        } catch (IOException ignored) {}
    }

    private static Map<String, String> adminHdrs() {
        return Java8.stringMap("X-Lyn-Admin", "1", "Host", "localhost:8084");
    }

    private static Map<String, String> adminJsonHdrs() {
        return Java8.stringMap("X-Lyn-Admin", "1", "Content-Type", "application/json", "Host", "localhost:8084");
    }

    private static void testAdminGroupsAndRegistry() throws Exception {
        resetAll();
        // AdminGroups overloads & empty guard
        AdminGroups.group("Simple");
        AdminGroups.group("WithIcon", "shield", 5);
        AdminRegistry.group("ViaReg", "cog", 10, "Registered via AdminRegistry");
        eq(3, AdminGroups.groups().size(), "3 groups registered");
        expectThrows(IllegalArgumentException.class, () -> AdminGroups.group("  "), "empty group throws");

        // AdminRegistry fluent ItemBuilder & shorthand register overloads
        AdminRegistry.register("simple_act", args -> Java8.mapOf("ok", true), "Simple", Admin.ACTION, "Simple Act");
        AdminRegistry.register("full_act", (args, req) -> Java8.mapOf("x", args.get("x")),
            "WithIcon", Admin.FORM, "Full Act", "Desc", true, "Confirm?");
        AdminRegistry.register(
            AdminRegistry.item("builder_item", args -> "done")
                .group("WithIcon").type(Admin.CUSTOM).title("Builder Item").description("Built")
                .icon("wrench").order(2).groupOrder(1).ability("ops.run")
                .confirm("Sure?").danger(true).autoLoad(false).submitLabel("Go Now")
                .columns("a", "b")
                .field("mode", Java8.linkedMap("options", Java8.listOf("fast:Fast Mode", "slow")))
                .field("choice", Java8.linkedMap("type", "select", "options", Java8.stringMap("k1", "Label 1")))
                .param("mode", "String", null, true)
                .param("choice", "String", "k1", false)
                .source("AdminAndPermissionsCoverageTest.java")
        );
        eq(3, AdminRegistry.registered().size(), "3 items registered");
        AdminRegistry.RegisteredItem bi = AdminRegistry.registered().get("builder_item");
        eq("done", bi.handler().invoke(Collections.<String, Object>emptyMap(), null), "SimpleHandler wrapped");

        // AdminPanel.Config unused methods
        AdminPanel.Config cfg = AdminPanel.config()
            .requireLogin(Boolean.FALSE)
            .autoDiscover(true)
            .includeAll(true)
            .allowedHosts(Java8.listOf("admin.local"))
            .prefix("custom-admin/")
            .studioUrl("/_lyn/studio");
        ok(!cfg.allowLoopbackDev(), "allowLoopbackDev default false");
        AdminPanel panel = new AdminPanel(null, cfg);
        eq("/custom-admin", panel.prefix(), "prefix normalized");
        eq("Lyn Admin", panel.title(), "title getter");
    }

    public static final class MethodPojoUser {
        public int id() { return 101; }
        public String role() { return "mgr"; }
    }

    public static final class GetterPojoUser {
        public int getId() { return 102; }
        public String getRole() { return "mgr"; }
        public List<String> getPermissions() { return Java8.listOf("inline.read"); }
    }

    public static final class FieldPojoUser {
        public int id = 103;
        public String role = "mgr";
    }

    public static final class NoIdPojoUser {
        public String role = "mgr";
    }

    private static void testPermissionsMemoryAndDbAndPojos() throws Exception {
        resetAll();
        // define 1-arg, define empty throws, defined()
        Permissions.define("reports.run");
        ok(Permissions.defined().containsKey("reports.run"), "defined() has key");
        expectThrows(IllegalArgumentException.class, () -> Permissions.define("  "), "define empty throws");
        eq("General", Permissions.categoryOf("plainkey"), "categoryOf without separator");

        // grant(List) & grant((String[]) null) + effectivePermissions(user) override + allowedAll 2-arg
        Permissions.grant(Java8.listOf("a.read", "b.write"));
        ok(Permissions.allowedAll(Java8.listOf("a.read", "b.write"), Java8.mapOf("id", 1)), "allowedAll 2-arg");
        eq(2, Permissions.effectivePermissions(Java8.mapOf("id", 1)).size(), "effectivePermissions(user) honors grant override");
        Permissions.grant((String[]) null);

        // ensureTables no-op without DB
        Permissions.ensureTables();

        // Memory mode CRUD edge cases: custom perm discovery + upgrade to isCustom, dup slug, updateRole slug+clash, setRolePermissions,
        // createUserGroup dup slug, updateUserGroup + slug clash + missing, setGroupRoles, setGroupMembers, setUserRoles, inspectUser direct + unknown
        expectThrows(IllegalArgumentException.class, () -> Permissions.saveCustomPermission("BAD KEY!!", "", "", ""), "invalid perm key throws");
        Permissions.saveCustomPermission("reports.run", "Run Reports", "Reports", "Custom override");
        Permissions.saveCustomPermission("custom.mem", "Custom Mem", "Custom", "In memory");
        List<Map<String, Object>> memDisc = Permissions.discoverInProject(null);
        boolean sawCustomUpgrade = false;
        for (Map<String, Object> p : memDisc) {
            if ("reports.run".equals(p.get("key")) && Boolean.TRUE.equals(p.get("isCustom"))) sawCustomUpgrade = true;
        }
        ok(sawCustomUpgrade, "memory custom permission upgrades defined permission to isCustom=true");

        eq(null, Permissions.getRole(9999), "getRole missing -> null");
        eq(null, Permissions.getUserGroup(9999), "getUserGroup missing -> null");

        Map<String, Object> r1 = Permissions.createRole("Manager", "mgr", "Desc", Java8.listOf("tasks.read"));
        Map<String, Object> r2 = Permissions.createRole("Auditor", "aud", "Desc", Java8.listOf("audit.read"));
        int r1Id = ((Number) r1.get("id")).intValue();
        int r2Id = ((Number) r2.get("id")).intValue();
        expectThrows(IllegalArgumentException.class, () -> Permissions.createRole("Dup", "mgr", "", null), "mem dup role slug throws");
        Permissions.updateRole(r2Id, "Auditor 2", "Updated", Java8.listOf("audit.read"), "aud2");
        expectThrows(IllegalArgumentException.class, () -> Permissions.updateRole(r2Id, "Clash", "", null, "mgr"), "mem role slug clash throws");
        Permissions.setRolePermissions(r1Id, Java8.listOf("tasks.read", "tasks.edit"));

        Map<String, Object> g1 = Permissions.createUserGroup("Team A", "team_a", "A", Java8.listOf(r1Id), Java8.<Object>listOf("101"));
        Map<String, Object> g2 = Permissions.createUserGroup("Team B", "team_b", "B", Collections.<Integer>emptyList(), Collections.emptyList());
        int g1Id = ((Number) g1.get("id")).intValue();
        int g2Id = ((Number) g2.get("id")).intValue();
        expectThrows(IllegalArgumentException.class, () -> Permissions.createUserGroup("Dup", "team_a", "", null, null), "mem dup group slug throws");
        Permissions.updateUserGroup(g2Id, "Team B2", "New B", Java8.listOf(r2Id), Java8.<Object>listOf("202"), "team_b2");
        expectThrows(IllegalArgumentException.class, () -> Permissions.updateUserGroup(g2Id, "Clash", "", null, null, "team_a"), "mem group slug clash throws");
        expectThrows(IllegalArgumentException.class, () -> Permissions.updateUserGroup(9999, "Missing", "", null, null, null), "mem missing group throws");
        Permissions.setGroupRoles(g1Id, Java8.listOf(r1Id, r2Id));
        Permissions.setGroupMembers(g1Id, Java8.<Object>listOf("101", "105"));
        Permissions.setUserRoles("101", Java8.listOf(r2Id));

        Map<String, Object> memInsp = Permissions.inspectUser("101");
        ok(String.valueOf(memInsp.get("roles")).contains("direct assignment"), "mem inspectUser includes direct assignment");

        // POJO reflection paths in extractField & userCacheKey & inline permissions
        ok(Permissions.allowed("tasks.edit", new MethodPojoUser()), "MethodPojoUser id()/role()");
        ok(Permissions.allowed("inline.read", new GetterPojoUser()), "GetterPojoUser getId()/getPermissions()");
        ok(Permissions.allowed("tasks.edit", new FieldPojoUser()), "FieldPojoUser public fields");
        ok(Permissions.allowed("tasks.edit", new NoIdPojoUser()), "NoIdPojoUser null cacheKey");

        // SQLite DB mode uncovered paths
        Path tmp = Files.createTempDirectory("lyn-perm-db-");
        try {
            resetAll();
            Path dbPath = tmp.resolve("rbac.db");
            LynDb.connect(dbPath.toString());
            LynDb.connection().execute("CREATE TABLE users (id INTEGER PRIMARY KEY, email TEXT, username TEXT, password TEXT, role TEXT);");
            LynDb.table("users").insert(Java8.linkedMap("id", 7, "email", "u7@x.com", "username", "u7", "password", "h", "role", "mgr"));

            Permissions.ensureTables();
            Permissions.saveCustomPermission("db.custom", "First", "DB", "d1");
            Permissions.saveCustomPermission("db.custom", "Second", "DB", "d2"); // update branch (line 596)
            List<Map<String, Object>> dbDisc = Permissions.discoverInProject(null);
            ok(dbDisc.stream().anyMatch(m -> "db.custom".equals(m.get("key"))), "DB custom perm discovered");

            Map<String, Object> dr1 = Permissions.createRole("Mgr", "mgr", "", Java8.listOf("db.custom"));
            Map<String, Object> dr2 = Permissions.createRole("Ops", "ops", "", Java8.listOf("ops.view"));
            int dr1Id = ((Number) dr1.get("id")).intValue();
            int dr2Id = ((Number) dr2.get("id")).intValue();
            expectThrows(IllegalArgumentException.class, () -> Permissions.createRole("Dup", "mgr", "", null), "db dup role slug throws");
            Permissions.updateRole(dr2Id, "Ops 2", "D", Java8.listOf("ops.view"), "ops2");
            expectThrows(IllegalArgumentException.class, () -> Permissions.updateRole(dr2Id, "Clash", "", null, "mgr"), "db role slug clash throws");

            Map<String, Object> dg1 = Permissions.createUserGroup("G1", "g1", "", Java8.listOf(dr1Id), Java8.<Object>listOf("7"));
            Map<String, Object> dg2 = Permissions.createUserGroup("G2", "g2", "", Collections.<Integer>emptyList(), Collections.emptyList());
            int dg2Id = ((Number) dg2.get("id")).intValue();
            expectThrows(IllegalArgumentException.class, () -> Permissions.createUserGroup("Dup", "g1", "", null, null), "db dup group slug throws");
            Permissions.updateUserGroup(dg2Id, "G2 New", "Updated", Java8.listOf(dr2Id), Java8.<Object>listOf("7"), "g2_new");
            expectThrows(IllegalArgumentException.class, () -> Permissions.updateUserGroup(dg2Id, "Clash", "", null, null, "g1"), "db group slug clash throws");
            expectThrows(IllegalArgumentException.class, () -> Permissions.updateUserGroup(9999, "Missing", "", null, null, null), "db missing group throws");

            Permissions.setUserRoles("7", Java8.listOf(dr2Id));
            Map<String, Object> dbInsp = Permissions.inspectUser("7"); // string numeric id fallback + direct assignment
            ok(String.valueOf(dbInsp.get("roles")).contains("direct assignment"), "db inspectUser direct assignment");
            Map<String, Object> dbUnknown = Permissions.inspectUser("ghost_999");
            ok("ghost_999".equals(((Map<?, ?>) dbUnknown.get("user")).get("id")), "inspectUser fallback map for unknown user");
            eq(dg1.get("slug"), "g1", "dg1 created");
        } finally {
            resetAll();
            deleteTree(tmp);
        }
    }

    private static void testAdminPanelDiscoveryInvokeRbacAndAuth() throws Exception {
        Path tmp = Files.createTempDirectory("lyn-admin-cov-");
        try {
            resetAll();
            Path uiPages = tmp.resolve("ui/pages");
            Path uiApi = tmp.resolve("ui/api");
            Files.createDirectories(uiPages);
            Files.createDirectories(uiApi);

            // Component calling pubAdminRpc so pubAdminRpc stays in serverRegistry (not adminOnlyFunctions)
            Java8.writeString(uiPages.resolve("index.lynj"), String.join("\n",
                "@Admin(group = \"Ops\", type = Admin.ACTION, title = \"Pub RPC\", autoLoad = false)",
                "public Map<String, Object> pubAdminRpc(String note = \"hi\") { return mapOf(\"note\", note); }",
                "public LynNode Home() { return (<button onClick={() -> pubAdminRpc(\"x\")}>Go</button>); }"
            ));

            // Endpoints & RPCs exercising all convention inferMeta branches, @Auth, @Permission, @Admin overrides, LynRequest skip, short param, LynResponse return
            Java8.writeString(uiApi.resolve("admin_ops.lynj"), String.join("\n",
                "@Route(path = \"/api/admin/import-csv\", methods = {\"POST\"})",
                "public Map<String, Object> import_csv(UploadedFile file, LynRequest req) { return mapOf(\"ok\", true); }",
                "@Route(path = \"/api/admin/stats\", methods = {\"GET\"})",
                "public Map<String, Object> adminStats() { return mapOf(\"cnt\", 1); }",
                "@Route(path = \"/api/admin/chart\", methods = {\"GET\"})",
                "public Map<String, Object> adminChart() { return mapOf(\"pts\", listOf(1, 2)); }",
                "@Route(path = \"/api/admin/health\", methods = {\"GET\"})",
                "public Map<String, Object> adminHealth() { return mapOf(\"up\", true); }",
                "@Route(path = \"/api/admin/list\", methods = {\"GET\"})",
                "public List<Object> list_rows(short lim = 5) { return listOf(lim); }",
                "@Route(path = \"/api/admin/purge/:id\", methods = {\"DELETE\"})",
                "public LynResponse delete_row(String id) { return LynResponse.json(mapOf(\"deleted\", id)); }",
                "@Route(path = \"/api/admin/err-res\", methods = {\"POST\"})",
                "public LynResponse admin_err_res() { return LynResponse.text(\"teapot\", 418); }",
                "@Auth(\"admin.special\")",
                "@Route(path = \"/api/special\", methods = {\"POST\"})",
                "public Map<String, Object> specialOp(String x) { return mapOf(\"x\", x); }",
                "@Permission(\"ops.perm\")",
                "@Admin(group = \"Ops\", groupOrder = 2, type = Admin.FORM, title = \"Perm Fn\", fields = { @Field(name = \"v\", type = \"text\", required = true) })",
                "public Map<String, Object> permOnlyFn(String v) { return mapOf(\"v\", v); }",
                "@Admin(group = \"Ops\", groupOrder = 1, type = Admin.CUSTOM, title = \"Tie\")",
                "public Map<String, Object> tieA() { return mapOf(\"a\", 1); }",
                "@Admin(group = \"Ops\", groupOrder = 5, type = Admin.CUSTOM, title = \"Tie\")",
                "public Map<String, Object> tieB() { return mapOf(\"b\", 2); }"
            ));

            AdminRegistry.register(
                AdminRegistry.item("reg_http_err", (args, req) -> { throw new HttpError("custom-409", 409); })
                    .group("Ops").type(Admin.CUSTOM).title("HttpErr")
                    .field("sel", Java8.linkedMap("options", Java8.listOf("a:Alpha", "b")))
                    .field("mapSel", Java8.linkedMap("type", "select", "options", Java8.stringMap("k", "Val")))
                    .param("sel", "String", null, true)
                    .param("mapSel", "String", "k", false)
                    .autoLoad(false)
            );
            AdminRegistry.register(
                AdminRegistry.item("reg_checked_err", (args, req) -> { throw new IOException("io-fail"); })
                    .group("Ops").type(Admin.ACTION).title("CheckedErr")
            );

            LynConfig cfg = LynConfig.load(tmp);
            cfg.dev = true;
            LynApp app = new LynApp(cfg);
            try {
                app.admin(AdminPanel.config().allowLoopbackDev(true).includeAll(true));
                LynAppTester t = new LynAppTester(app);

                // Method not allowed & unknown paths
                t.request("POST", "/_lyn/admin/login", adminHdrs(), new byte[0]).assertStatus(405);
                t.request("POST", "/_lyn/admin/", adminHdrs(), new byte[0]).assertStatus(405);
                t.get("/_lyn/admin/does-not-exist", adminHdrs()).assertStatus(404);
                t.get("/_lyn/admin/api/unknown-action", adminHdrs()).assertStatus(404);
                t.request("POST", "/_lyn/admin/api/schema", adminHdrs(), new byte[0]).assertStatus(405);

                // Schema & IPv6 Host header + Origin default port normalization (:80 & :443) + invalid Origin URI + LYN_ADMIN_HOSTS
                LynEnv.set("LYN_ADMIN_HOSTS", "extra.local,localhost");
                t.get("/_lyn/admin/api/schema", Java8.stringMap("X-Lyn-Admin", "1", "Host", "[::1]:8084")).assertOk();
                t.get("/_lyn/admin/api/schema", Java8.stringMap("X-Lyn-Admin", "1", "Host", "localhost:80", "Origin", "http://localhost")).assertOk();
                t.get("/_lyn/admin/api/schema", Java8.stringMap("X-Lyn-Admin", "1", "Host", "localhost:443", "Origin", "https://localhost")).assertOk();
                t.get("/_lyn/admin/api/schema", Java8.stringMap("X-Lyn-Admin", "1", "Host", "localhost:8084", "Origin", "http://[bad")).assertStatus(403);
                LynEnv.unset("LYN_ADMIN_HOSTS");

                // Invoke errors & targets: GET 405, missing id 400, unknown id 404, RPC target, Endpoint target (JSON LynResponse & 418 text LynResponse), HttpError 409, checked Exception 500
                t.get("/_lyn/admin/api/invoke", adminHdrs()).assertStatus(405);
                t.request("POST", "/_lyn/admin/api/invoke", adminJsonHdrs(), "{}".getBytes(StandardCharsets.UTF_8)).assertStatus(400);
                t.request("POST", "/_lyn/admin/api/invoke", adminJsonHdrs(), "{\"id\":\"nope\"}".getBytes(StandardCharsets.UTF_8)).assertStatus(404);
                t.request("POST", "/_lyn/admin/api/invoke", adminJsonHdrs(),
                    "{\"id\":\"rpc:pubAdminRpc\",\"args\":{\"note\":\"yo\"}}".getBytes(StandardCharsets.UTF_8))
                 .assertOk().assertJsonPath("result.note", "yo");
                t.request("POST", "/_lyn/admin/api/invoke", adminJsonHdrs(),
                    "{\"id\":\"endpoint:DELETE:/api/admin/purge/:id\",\"args\":{\"id\":\"77\"}}".getBytes(StandardCharsets.UTF_8))
                 .assertOk().assertJsonPath("result.deleted", "77");
                t.request("POST", "/_lyn/admin/api/invoke", adminJsonHdrs(),
                    "{\"id\":\"endpoint:POST:/api/admin/err-res\",\"args\":{}}".getBytes(StandardCharsets.UTF_8))
                 .assertStatus(418).assertJsonPath("result", "teapot");
                t.request("POST", "/_lyn/admin/api/invoke", adminJsonHdrs(),
                    "{\"id\":\"registered:reg_http_err\",\"args\":{}}".getBytes(StandardCharsets.UTF_8))
                 .assertStatus(409);
                t.request("POST", "/_lyn/admin/api/invoke", adminJsonHdrs(),
                    "{\"id\":\"registered:reg_checked_err\",\"args\":{}}".getBytes(StandardCharsets.UTF_8))
                 .assertStatus(500);

                // RBAC API method/validation errors & group update
                t.request("POST", "/_lyn/admin/api/rbac", adminHdrs(), new byte[0]).assertStatus(405);
                t.request("POST", "/_lyn/admin/api/rbac/permissions", adminJsonHdrs(), "{}".getBytes(StandardCharsets.UTF_8)).assertStatus(422);
                t.request("POST", "/_lyn/admin/api/rbac/permissions", adminJsonHdrs(), "{\"key\":\"BAD KEY!\"}".getBytes(StandardCharsets.UTF_8)).assertStatus(422);
                t.get("/_lyn/admin/api/rbac/permissions", adminHdrs()).assertStatus(405);
                t.request("POST", "/_lyn/admin/api/rbac/roles", adminJsonHdrs(), "{}".getBytes(StandardCharsets.UTF_8)).assertStatus(422);
                t.request("DELETE", "/_lyn/admin/api/rbac/roles?id=notnum", adminHdrs(), new byte[0]).assertStatus(422);
                t.request("DELETE", "/_lyn/admin/api/rbac/roles", adminHdrs(), new byte[0]).assertStatus(400);
                t.get("/_lyn/admin/api/rbac/roles", adminHdrs()).assertStatus(405);
                t.request("POST", "/_lyn/admin/api/rbac/groups", adminJsonHdrs(), "{}".getBytes(StandardCharsets.UTF_8)).assertStatus(422);
                LynAppTester.Result grpCreated = t.request("POST", "/_lyn/admin/api/rbac/groups", adminJsonHdrs(),
                    "{\"name\":\"OpsG\",\"roleIds\":[],\"memberIds\":[\"1\"]}".getBytes(StandardCharsets.UTF_8)).assertOk();
                int gid = ((Number) ((Map<?, ?>) grpCreated.jsonMap().get("group")).get("id")).intValue();
                t.request("POST", "/_lyn/admin/api/rbac/groups", adminJsonHdrs(),
                    ("{\"id\":" + gid + ",\"name\":\"OpsG2\",\"roleIds\":[],\"memberIds\":[\"1\",\"2\"]}").getBytes(StandardCharsets.UTF_8)).assertOk();
                t.request("DELETE", "/_lyn/admin/api/rbac/groups", adminHdrs(), new byte[0]).assertStatus(400);
                t.get("/_lyn/admin/api/rbac/groups", adminHdrs()).assertStatus(405);
                t.request("POST", "/_lyn/admin/api/rbac/inspect", adminHdrs(), new byte[0]).assertStatus(405);
                t.get("/_lyn/admin/api/rbac/inspect", adminHdrs()).assertStatus(400);

                // Auth/login edge cases: GET 405 on login/dev-login/logout, empty creds 422, no backend 400, missing dev-login id 422
                t.get("/_lyn/admin/api/login", adminHdrs()).assertStatus(405);
                t.get("/_lyn/admin/api/dev-login", adminHdrs()).assertStatus(405);
                t.get("/_lyn/admin/api/logout", adminHdrs()).assertStatus(405);
                t.request("POST", "/_lyn/admin/api/login", adminJsonHdrs(), "{\"email\":\"\"}".getBytes(StandardCharsets.UTF_8)).assertStatus(422);
                t.request("POST", "/_lyn/admin/api/login", adminJsonHdrs(), "{\"email\":\"a@b.com\",\"password\":\"pw\"}".getBytes(StandardCharsets.UTF_8)).assertStatus(400);
                t.request("POST", "/_lyn/admin/api/dev-login", adminJsonHdrs(), "{}".getBytes(StandardCharsets.UTF_8)).assertStatus(422);

                // devAdminAccounts catching accountsResolver exception
                LynAuth.setAccountsResolver(() -> { throw new RuntimeException("resolver fail"); });
                t.get("/_lyn/admin/login", adminHdrs()).assertOk();
                LynAuth.setAccountsResolver(null);

                // builtInLogin=false -> /login 404, /api/login 404, unauthenticated HTML -> 302 redirect
                app.admin(AdminPanel.config().builtInLogin(false).requireLogin(Boolean.TRUE));
                t.get("/_lyn/admin/login", adminHdrs()).assertStatus(404);
                t.request("POST", "/_lyn/admin/api/login", adminJsonHdrs(), "{}".getBytes(StandardCharsets.UTF_8)).assertStatus(404);
                t.get("/_lyn/admin/", Java8.stringMap("Host", "localhost:8084")).assertStatus(302);

                // guard rejecting HTML -> 403 forbidden HTML
                app.admin(AdminPanel.config().guard(r -> false));
                t.get("/_lyn/admin/", Java8.stringMap("Host", "localhost:8084")).assertStatus(403).assertSee("403");

                // ability checks: guest HTML -> login HTML, guest API -> 401, signed-in without ability API -> 403, login without ability -> 403
                LynAuth.defineGate("super.admin", u -> u instanceof Map && "super".equals(((Map<?, ?>) u).get("role")));
                app.admin(AdminPanel.config().ability("super.admin").authenticate((id, pw, r) ->
                    "ok".equals(pw) ? ("bool".equals(id) ? Boolean.TRUE : Java8.linkedMap("id", 5, "email", id, "role", "guest")) : null
                ));
                t.get("/_lyn/admin/", Java8.stringMap("Host", "localhost:8084")).assertOk().assertSee("Sign In");
                t.get("/_lyn/admin/api/schema", adminHdrs()).assertStatus(401);
                t.actingAs(Java8.mapOf("id", 5, "role", "guest")).get("/_lyn/admin/api/schema", adminHdrs()).assertStatus(403);
                // non-Map user -> normalizeUser returns null
                t.actingAs("plain-string-user").get("/_lyn/admin/api/schema", adminHdrs()).assertStatus(403);
                t.guest();
                // Login succeeds auth but lacks ability -> 403
                t.request("POST", "/_lyn/admin/api/login", adminJsonHdrs(),
                    "{\"email\":\"g@x.com\",\"password\":\"ok\"}".getBytes(StandardCharsets.UTF_8)).assertStatus(403);
                // Authenticator returning Boolean.TRUE (role="admin") -> passes with no ability
                app.admin(AdminPanel.config().authenticate((id, pw, r) -> Boolean.TRUE));
                t.request("POST", "/_lyn/admin/api/login", adminJsonHdrs(),
                    "{\"email\":\"a@x.com\",\"password\":\"ok\"}".getBytes(StandardCharsets.UTF_8)).assertOk();

                // LYN_ADMIN_PASSWORD plaintext env login
                AdminPanel.clearRateLimits();
                LynEnv.set("LYN_ADMIN_PASSWORD", "env-secret-pw");
                app.admin(AdminPanel.config());
                t.request("POST", "/_lyn/admin/api/login", adminJsonHdrs(),
                    "{\"email\":\"admin\",\"password\":\"env-secret-pw\"}".getBytes(StandardCharsets.UTF_8)).assertOk();
                LynEnv.unset("LYN_ADMIN_PASSWORD");

                // Registered in-memory users login (valid + wrong/missing -> dummyHash)
                AdminPanel.clearRateLimits();
                String pwHash = LynAuth.hashPassword("mem-pass", 2_000);
                LynAuth.registerUsers(Java8.listOf(
                    Java8.<String, Object>linkedMap("id", 1, "email", "mem@x.com", "username", "memu", "password", pwHash, "role", "admin")
                ));
                app.admin(AdminPanel.config());
                t.request("POST", "/_lyn/admin/api/login", adminJsonHdrs(),
                    "{\"username\":\"memu\",\"password\":\"mem-pass\"}".getBytes(StandardCharsets.UTF_8)).assertOk();
                t.request("POST", "/_lyn/admin/api/login", adminJsonHdrs(),
                    "{\"email\":\"nobody@x.com\",\"password\":\"wrong\"}".getBytes(StandardCharsets.UTF_8)).assertStatus(401);
                LynAuth.registerUsers(Collections.<Map<String, Object>>emptyList());

                // DB users login: mixed-case email, username lookup, missing user -> dummyHash
                AdminPanel.clearRateLimits();
                Path dbFile = tmp.resolve("login.db");
                LynDb.connect(dbFile.toString());
                LynDb.connection().execute("CREATE TABLE users (id INTEGER PRIMARY KEY, email TEXT, username TEXT, password TEXT, role TEXT);");
                LynDb.table("users").insert(Java8.linkedMap("id", 1, "email", "Mixed@Example.com", "username", "uone", "password", pwHash, "role", "admin"));
                t.request("POST", "/_lyn/admin/api/login", adminJsonHdrs(),
                    "{\"email\":\"Mixed@Example.com\",\"password\":\"mem-pass\"}".getBytes(StandardCharsets.UTF_8)).assertOk();
                t.request("POST", "/_lyn/admin/api/login", adminJsonHdrs(),
                    "{\"username\":\"uone\",\"password\":\"mem-pass\"}".getBytes(StandardCharsets.UTF_8)).assertOk();
                t.request("POST", "/_lyn/admin/api/login", adminJsonHdrs(),
                    "{\"email\":\"missing@x.com\",\"password\":\"mem-pass\"}".getBytes(StandardCharsets.UTF_8)).assertStatus(401);
                LynDb.reset();

                // allowLoopbackDev=false & no auth -> direct AdminPanel returns 403 Forbidden (line 1250)
                AdminPanel locked = new AdminPanel(app.project(), AdminPanel.config().allowLoopbackDev(false).requireLogin(Boolean.FALSE));
                LynResponse lockedRes = locked.handle(new LynRequest("GET", "/_lyn/admin/", "", Java8.stringMap("Host", "localhost:8084"), new byte[0], "127.0.0.1"));
                eq(403, lockedRes.status, "locked AdminPanel without loopback dev -> 403");
            } finally {
                app.project().close();
            }
        } finally {
            resetAll();
            deleteTree(tmp);
        }
    }
}
