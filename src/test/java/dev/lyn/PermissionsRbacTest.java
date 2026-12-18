package dev.lyn;

import dev.lyn.admin.AdminPanel;
import dev.lyn.auth.LynAuth;
import dev.lyn.compiler.FileCompiler;
import dev.lyn.compiler.FileCompiler.CompiledFile;
import dev.lyn.db.LynDb;
import dev.lyn.env.LynEnv;
import dev.lyn.http.LynApp;
import dev.lyn.testing.LynAppTester;
import dev.lyn.util.Java8;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * Exhaustive tests for Granular RBAC & Permission Objects:
 *  - Wildcard (*, tasks.*, billing:*), OR (a|b), allowedAll, grant, resolveUsing, LynAuth.can() fallback
 *  - Full CRUD & Access Inspector in BOTH thread-safe in-memory mode AND SQLite DB mode (7 tables)
 *  - Compiler SSR & Client JS for all 4 syntax forms (<div permission>, <Comp permission>, @Permission + fallback,
 *    top-body isAllowed + JSX-flow is_allowed), attribute stripping, <meta name="lyn-permissions">, and Node runtime
 *  - Static project discovery across .lynj files & /_lyn/admin/api/rbac* CRUD with live SSR reflection
 */
public final class PermissionsRbacTest {
    private static int assertions = 0;

    public static void main(String[] args) throws Exception {
        int n = runAll();
        System.out.println("PermissionsRbacTest PASSED (" + n + " assertions)!");
    }

    public static int runAll() throws Exception {
        assertions = 0;
        runIsolated(PermissionsRbacTest::testWildcardOrGrantResolverAndAuthCanFallback);
        runIsolated(PermissionsRbacTest::testCrudAndInspectorInMemoryFallback);
        runIsolated(PermissionsRbacTest::testCrudAndInspectorSqlitePersistence);
        runIsolated(PermissionsRbacTest::testCompilerSsrClientJsEndpointsAndNodeRuntime);
        runIsolated(PermissionsRbacTest::testDiscoveryAndAdminRbacApiLiveSsr);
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
        if (!cond) throw new AssertionError("PermissionsRbacTest assertion failed: " + msg);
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

    private static void testWildcardOrGrantResolverAndAuthCanFallback() {
        ok(Permissions.matches("*", "anything.at.all"), "* matches all");
        ok(Permissions.matches("tasks.*", "tasks.delete"), "tasks.* matches tasks.delete");
        ok(!Permissions.matches("tasks.*", "billing.view"), "tasks.* does not match billing.view");
        ok(Permissions.matches("billing:*", "billing:refund"), "billing:* matches billing:refund");
        ok(!Permissions.matches("billing:*", "billing.refund"), "billing:* requires colon prefix");

        Permissions.grant("tasks.*", "audit.view");
        ok(Permissions.allowed("tasks.create"), "grant wildcard allows tasks.create");
        ok(Permissions.allowed("tasks.delete|billing.view"), "OR matches when first key passes");
        ok(Permissions.allowed("billing.view|audit.view"), "OR matches when second key passes");
        ok(!Permissions.allowed("billing.view|billing.edit"), "OR denies when none match");
        ok(Permissions.allowedAll(Arrays.asList("tasks.create", "audit.view")), "allowedAll true when all pass");
        ok(!Permissions.allowedAll(Arrays.asList("tasks.create", "billing.view")), "allowedAll false when one fails");
        Permissions.grant((List<String>) null);

        Map<String, Object> u1 = Java8.linkedMap("id", 10, "role", "custom");
        Permissions.resolveUsing(u -> u != null ? Arrays.asList("billing:*", "reports.view") : Collections.<String>emptyList());
        ok(Permissions.allowed("billing:invoices", u1), "Custom resolver matches billing:invoices");
        ok(LynAuth.can("reports.view", u1), "LynAuth.can falls back to Permissions.allowed when no gate exists");
        ok(!LynAuth.can("tasks.delete", u1), "LynAuth.can returns false when permission missing");

        // Explicit gate takes priority over Permissions fallback
        LynAuth.defineGate("reports.view", u -> false);
        ok(!LynAuth.can("reports.view", u1), "Explicit LynAuth gate overrides Permissions fallback");
    }

    @SuppressWarnings("unchecked")
    private static void testCrudAndInspectorInMemoryFallback() {
        ok(!LynDb.hasConnection(), "No DB connected for in-memory fallback test");

        Map<String, Object> custom = Permissions.saveCustomPermission("exports.csv", "Export CSV", "Exports", "Download CSV");
        eq("exports.csv", custom.get("key"), "Custom permission saved in memory");

        Map<String, Object> rLead = Permissions.createRole("Lead", "lead", "Lead role", Arrays.asList("tasks.*", "exports.csv"));
        Map<String, Object> rAudit = Permissions.createRole("Auditor", "auditor", "Audit role", Arrays.asList("audit.view"));
        int leadId = ((Number) rLead.get("id")).intValue();
        int auditId = ((Number) rAudit.get("id")).intValue();

        Permissions.updateRole(leadId, "Sprint Lead", "Updated desc", Arrays.asList("tasks.create", "tasks.edit", "exports.csv"), null);
        eq(3, ((Number) Permissions.getRole(leadId).get("permissionCount")).intValue(), "Updated role permissions count");

        // Multi-group union for user 42
        Map<String, Object> gEng = Permissions.createUserGroup("Engineering", "eng", "Dev team", Arrays.asList(leadId), Arrays.asList("42"));
        Map<String, Object> gComp = Permissions.createUserGroup("Compliance", "comp", "Audit team", Arrays.asList(auditId), Arrays.asList("42"));
        int engId = ((Number) gEng.get("id")).intValue();
        int compId = ((Number) gComp.get("id")).intValue();

        Map<String, Object> user42 = Java8.linkedMap("id", 42, "name", "Sam", "email", "sam@test.io");
        LynAuth.registerUsers(Collections.singletonList(user42));

        ok(Permissions.allowed("tasks.create", user42), "User 42 gets tasks.create from Engineering");
        ok(Permissions.allowed("audit.view", user42), "User 42 gets audit.view from Compliance (multi-group union)");
        ok(!Permissions.allowed("tasks.delete", user42), "User 42 does not have tasks.delete");

        Map<String, Object> inspected = Permissions.inspectUser(42);
        eq(2, ((List<?>) inspected.get("groups")).size(), "Inspector shows both groups");
        eq(2, ((List<?>) inspected.get("roles")).size(), "Inspector shows both effective roles");

        // Deleting custom permission removes it from roles too
        ok(Permissions.deleteCustomPermission("exports.csv"), "Deleted custom permission");
        ok(!Permissions.allowed("exports.csv", user42), "Deleted custom permission revoked from user");

        // Deleting group revokes its role's permissions
        ok(Permissions.deleteUserGroup(compId), "Deleted Compliance group");
        ok(!Permissions.allowed("audit.view", user42), "audit.view revoked after deleting group");

        ok(Permissions.deleteRole(leadId), "Deleted Lead role");
        ok(!Permissions.allowed("tasks.create", user42), "tasks.create revoked after deleting role");
        ok(Permissions.deleteUserGroup(engId), "Deleted Engineering group");
    }

    @SuppressWarnings("unchecked")
    private static void testCrudAndInspectorSqlitePersistence() throws Exception {
        Path tmp = Files.createTempDirectory("lynj-rbac-sql-");
        Path dbFile = tmp.resolve("rbac.sqlite");
        LynDb.connect(dbFile.toAbsolutePath().toString());
        LynDb.connection().execute("CREATE TABLE users (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, email TEXT UNIQUE, role TEXT, password TEXT)");
        LynDb.table("users").insert(Java8.linkedMap("name", "Maya", "email", "maya@sql.test", "role", "editor", "password", "hash"));
        LynDb.table("users").insert(Java8.linkedMap("name", "Leo", "email", "leo@sql.test", "role", "guest_role", "password", "hash"));

        Permissions.ensureTables();
        for (String tbl : Arrays.asList(
            Permissions.TABLE_PERMISSIONS, Permissions.TABLE_ROLES, Permissions.TABLE_ROLE_PERMISSIONS,
            Permissions.TABLE_GROUPS, Permissions.TABLE_GROUP_MEMBERS, Permissions.TABLE_GROUP_ROLES, Permissions.TABLE_USER_ROLES
        )) {
            ok(LynDb.hasTable(tbl), "SQLite table auto-created: " + tbl);
        }

        Map<String, Object> rEditor = Permissions.createRole("Editor", "editor", "Can edit", Arrays.asList("posts.*"));
        Map<String, Object> rBilling = Permissions.createRole("Billing", "billing", "Can view billing", Arrays.asList("billing:read", "billing:export"));
        int editorId = ((Number) rEditor.get("id")).intValue();
        int billingId = ((Number) rBilling.get("id")).intValue();

        Permissions.createUserGroup("Finance", "finance", "Finance group", Arrays.asList(billingId), Arrays.asList("1"));
        Permissions.setUserRoles(2, Arrays.asList(editorId));

        Permissions.clearCache();

        Map<String, Object> maya = Java8.linkedMap("id", 1, "name", "Maya", "role", "editor");
        Map<String, Object> leo = Java8.linkedMap("id", 2, "name", "Leo", "role", "guest_role");

        // Maya gets posts.* via user.role ("editor") AND billing:* via Finance group!
        ok(Permissions.allowed("posts.publish", maya), "SQLite: Maya gets posts.publish via role slug");
        ok(Permissions.allowed("billing:read", maya), "SQLite: Maya gets billing:read via group");
        ok(LynAuth.can("billing:export", maya), "SQLite: LynAuth.can falls back to SQLite Permissions");

        // Leo gets posts.* via direct user_roles assignment
        ok(Permissions.allowed("posts.edit", leo), "SQLite: Leo gets posts.edit via direct user role");
        ok(!Permissions.allowed("billing:read", leo), "SQLite: Leo lacks billing:read");

        Map<String, Object> insMaya = Permissions.inspectUser(1);
        eq("maya@sql.test", ((Map<?, ?>) insMaya.get("user")).get("email"), "Inspector loads user from SQLite users table");
        eq(2, ((List<?>) insMaya.get("roles")).size(), "Inspector traces both role slug and group role");

        // Verify password column stripped in inspectUser
        ok(!((Map<?, ?>) insMaya.get("user")).containsKey("password"), "Inspector strips password column");
    }

    private static void testCompilerSsrClientJsEndpointsAndNodeRuntime() throws Exception {
        Path tmp = Files.createTempDirectory("lynj-rbac-app-");
        Files.createDirectories(tmp.resolve("ui/pages"));
        Files.createDirectories(tmp.resolve("ui/api"));
        Java8.writeString(tmp.resolve("lyn.json"), "{\"dev\":true,\"studio\":false}");

        Java8.writeString(tmp.resolve("ui/pages/index.lynj"), String.join("\n",
            "public LynNode LockedNotice() {",
            "    return (<p class=\"locked\">Upgrade Required</p>);",
            "}",
            "",
            "@Permission(value = \"reports.view\", label = \"View Reports\", group = \"Reports\", fallback = \"LockedNotice\")",
            "public LynNode ReportsBox() {",
            "    return (<section class=\"reports\">Quarterly Revenue</section>);",
            "}",
            "",
            "public LynNode BillingWidget() {",
            "    return (<aside class=\"billing\">Invoice #1042</aside>);",
            "}",
            "",
            "public LynNode Dashboard() {",
            "    int clicks = state(0);",
            "    boolean canEdit = isAllowed(\"tasks.edit|tasks.manage\");",
            "    return (",
            "        <main>",
            "            <h1>RBAC Demo ({clicks})</h1>",
            "            <div class=\"del-box\" permission=\"tasks.delete\">Delete Zone</div>",
            "            <BillingWidget permission=\"billing.view\" />",
            "            {clicks >= 0 ? (<div class=\"dyn-del\" permission=\"tasks.delete\">DynDelete</div>) : null}",
            "            <ReportsBox />",
            "            {canEdit ? (<button onClick={() -> { clicks = clicks + 1; }}>Edit Task</button>) : (<span class=\"ro\">Read Only</span>)}",
            "            {is_allowed(\"audit.view\") ? (<span class=\"aud\">AuditOK</span>) : (<span class=\"no-aud\">NoAudit</span>)}",
            "        </main>",
            "    );",
            "}"
        ));

        Java8.writeString(tmp.resolve("ui/api/protected.lynj"), String.join("\n",
            "@Route(value = \"/api/purge\", methods = {\"POST\"})",
            "@Permission(value = \"tasks.purge\", label = \"Purge Tasks\", group = \"Tasks\")",
            "public Map<String, Object> purgeEndpoint() {",
            "    return mapOf(\"purged\", true);",
            "}",
            "",
            "@Permission(value = \"tasks.archive\", label = \"Archive Tasks\", group = \"Tasks\")",
            "public Map<String, Object> archiveRpc() {",
            "    return mapOf(\"archived\", true);",
            "}",
            "public LynNode ArchiveButton() { return (<button onClick={() -> { archiveRpc(); }}>Archive</button>); }"
        ));

        // Check compiled JS emits __pe.jv.is_allowed and never leaks permission attribute
        CompiledFile cf = FileCompiler.compileFile(tmp.resolve("ui/pages/index.lynj"), null);
        String dashJs = cf.jsComponents().get("Dashboard");
        ok(dashJs != null && dashJs.contains("__pe.jv.is_allowed(\"tasks.delete\")"), "Client JS compiles <div permission> to __pe.jv.is_allowed");
        // (<Component permission> is checked on the server: a component in markup the browser renders is a compile
        // error, see RuntimeSyncTest)
        ok(dashJs.contains("__pe.jv.is_allowed(\"tasks.edit|tasks.manage\")"), "Client JS compiles isAllowed() to __pe.jv.is_allowed");
        ok(dashJs.contains("__pe.jv.is_allowed(\"audit.view\")"), "Client JS compiles is_allowed() to __pe.jv.is_allowed");
        ok(!dashJs.contains("\"permission\":"), "Client JS strips permission attribute from vnode props");

        // Seed roles in memory
        Permissions.createRole("Admin", "admin", "All", Collections.singletonList("*"));
        Permissions.createRole("Editor", "editor", "Edit + Reports", Arrays.asList("tasks.edit", "reports.view"));
        Permissions.createRole("Viewer", "viewer", "Audit only", Collections.singletonList("audit.view"));

        Map<String, Object> admin = Java8.linkedMap("id", 1, "role", "admin");
        Map<String, Object> editor = Java8.linkedMap("id", 2, "role", "editor");
        Map<String, Object> viewer = Java8.linkedMap("id", 3, "role", "viewer");

        LynApp app = LynApp.fromDir(tmp);

        // 1. Guest SSR
        LynAppTester.Result guestPage = new LynAppTester(app).get("/").assertOk();
        guestPage.assertDontSee("Delete Zone")
                 .assertDontSee("Invoice #1042")
                 .assertDontSee("Quarterly Revenue")
                 .assertSee("Upgrade Required")
                 .assertSee("Read Only")
                 .assertSee("NoAudit")
                 .assertDontSee("permission=\"")
                 .assertSee("<meta name=\"lyn-permissions\" content=\"[]\"");

        // 2. Viewer SSR
        LynAppTester.Result viewerPage = new LynAppTester(app).actingAs(viewer).get("/").assertOk();
        viewerPage.assertDontSee("Delete Zone")
                  .assertDontSee("Invoice #1042")
                  .assertSee("Upgrade Required")
                  .assertSee("Read Only")
                  .assertSee("AuditOK")
                  .assertDontSee("permission=\"")
                  .assertSee("audit.view");

        // 3. Editor SSR
        LynAppTester.Result editorPage = new LynAppTester(app).actingAs(editor).get("/").assertOk();
        editorPage.assertDontSee("Delete Zone")
                  .assertDontSee("Invoice #1042")
                  .assertSee("Quarterly Revenue")
                  .assertDontSee("Upgrade Required")
                  .assertSee("Edit Task")
                  .assertSee("NoAudit")
                  .assertDontSee("permission=\"");

        // 4. Admin SSR (*)
        LynAppTester.Result adminPage = new LynAppTester(app).actingAs(admin).get("/").assertOk();
        adminPage.assertSee("Delete Zone")
                 .assertSee("Invoice #1042")
                 .assertSee("Quarterly Revenue")
                 .assertSee("Edit Task")
                 .assertSee("AuditOK")
                 .assertDontSee("permission=\"")
                 .assertSee("\"*\"");

        // 5. Endpoint & RPC @Permission enforcement (401 guest, 403 viewer, 200 admin)
        new LynAppTester(app).postJson("/api/purge", Collections.emptyMap()).assertStatus(401);
        new LynAppTester(app).actingAs(viewer).postJson("/api/purge", Collections.emptyMap()).assertStatus(403);
        new LynAppTester(app).actingAs(admin).postJson("/api/purge", Collections.emptyMap()).assertOk().assertJsonPath("purged", true);

        new LynAppTester(app).rpc("archiveRpc").assertStatus(401);
        new LynAppTester(app).actingAs(viewer).rpc("archiveRpc").assertStatus(403);
        new LynAppTester(app).actingAs(admin).rpc("archiveRpc").assertOk().assertJsonPath("result.archived", true);

        // 6. Real Node.js verification of compiled runtime/dist/java.json is_allowed() & isAllowed()
        String jvBundle = dev.lyn.runtime.BrowserRuntime.emitJavaHelpers(Arrays.asList("is_allowed", "isAllowed"));
        String nodeScript = String.join("\n",
            "let metaContent = JSON.stringify(['tasks.*', 'billing:read']);",
            "globalThis.document = { querySelector: (sel) => sel.includes('lyn-permissions') ? { getAttribute: () => metaContent } : null };",
            "globalThis.window = { __pe: { php: {} }, document: globalThis.document };",
            "globalThis.__pe = globalThis.window.__pe;",
            jvBundle,
            "const jv = globalThis.__pe.jv;",
            "if (!jv.is_allowed('tasks.delete')) throw new Error('wildcard tasks.* failed');",
            "if (!jv.isAllowed('billing:read|other.perm')) throw new Error('OR match failed');",
            "if (jv.is_allowed('billing:write')) throw new Error('deny failed');",
            "metaContent = JSON.stringify(['*']);",
            "if (!jv.is_allowed('literally.anything')) throw new Error('global wildcard * failed');",
            "console.log('NODE_RBAC_RUNTIME_OK');"
        );
        ProcessBuilder pb = new ProcessBuilder("node", "-e", nodeScript);
        pb.redirectErrorStream(true);
        Process proc = pb.start();
        String out = new String(Java8.readAllBytes(proc.getInputStream()), StandardCharsets.UTF_8);
        int code = proc.waitFor();
        ok(code == 0 && out.contains("NODE_RBAC_RUNTIME_OK"), "Node.js java.json is_allowed() check failed: " + out);
    }

    @SuppressWarnings("unchecked")
    private static void testDiscoveryAndAdminRbacApiLiveSsr() throws Exception {
        Path tmp = Files.createTempDirectory("lynj-rbac-api-");
        Files.createDirectories(tmp.resolve("ui/pages"));
        Java8.writeString(tmp.resolve("lyn.json"), "{\"dev\":true,\"studio\":false}");
        Java8.writeString(tmp.resolve("ui/pages/index.lynj"), String.join("\n",
            "@Permission(value = \"billing.view\", label = \"View Billing\", group = \"Billing\", enforce = false)",
            "public LynNode Page() {",
            "    boolean canEdit = isAllowed(\"tasks.edit\");",
            "    return (",
            "        <div>",
            "            <span permission=\"tasks.delete\">DEL_BTN</span>",
            "            {canEdit ? (<span>EDIT_BTN</span>) : null}",
            "            {is_allowed(\"audit.view\") ? (<span>AUD_BTN</span>) : null}",
            "        </div>",
            "    );",
            "}"
        ));

        Path dbFile = tmp.resolve("rbac_live.sqlite");
        LynDb.connect(dbFile.toAbsolutePath().toString());
        LynDb.connection().execute("CREATE TABLE users (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, email TEXT UNIQUE, role TEXT, password TEXT)");
        LynDb.table("users").insert(Java8.linkedMap("name", "Admin One", "email", "a@t.io", "role", "admin", "password", LynAuth.hashPassword("pw", 10_000)));
        LynDb.table("users").insert(Java8.linkedMap("name", "Worker Two", "email", "w@t.io", "role", "member", "password", LynAuth.hashPassword("pw", 10_000)));
        Permissions.define("reports.export", "Export Reports", "Reports", "Download reports");

        LynApp app = LynApp.fromDir(tmp);
        LynAppTester t = new LynAppTester(app);

        // Sign in as Admin One via dev-login
        LynAppTester.Result login = t.request("POST", "/_lyn/admin/api/dev-login", adminJsonHeaders(),
            "{\"id\":\"1\"}".getBytes(StandardCharsets.UTF_8)).assertOk();
        String sc = login.header("Set-Cookie");
        String cookie = sc.substring(0, sc.indexOf(';'));
        Map<String, String> authed = Java8.mapOf("X-Lyn-Admin", "1", "Host", "localhost:8084", "Cookie", cookie);
        Map<String, String> authedJson = Java8.mapOf("X-Lyn-Admin", "1", "Content-Type", "application/json", "Host", "localhost:8084", "Cookie", cookie);

        // Missing CSRF header blocked on RBAC API
        t.get("/_lyn/admin/api/rbac", Java8.mapOf("Host", "localhost:8084", "Cookie", cookie)).assertStatus(403);

        // GET /_lyn/admin/api/rbac discovers all .lynj permission objects + Permissions.define()
        Map<String, Object> state = t.get("/_lyn/admin/api/rbac", authed).assertOk().jsonMap();
        eq(true, state.get("dbAvailable"), "dbAvailable is true");
        eq("database", state.get("storageMode"), "storageMode reports database");

        List<Map<String, Object>> perms = (List<Map<String, Object>>) state.get("permissions");
        Set<String> keys = new HashSet<>();
        for (Map<String, Object> p : perms) keys.add(String.valueOf(p.get("key")));
        ok(keys.contains("billing.view"), "Discovered @Permission billing.view");
        ok(keys.contains("tasks.delete"), "Discovered <span permission> tasks.delete");
        ok(keys.contains("tasks.edit"), "Discovered isAllowed() tasks.edit");
        ok(keys.contains("audit.view"), "Discovered is_allowed() audit.view");
        ok(keys.contains("reports.export"), "Discovered Permissions.define() reports.export");

        // Create custom permission via API
        t.request("POST", "/_lyn/admin/api/rbac/permissions", authedJson,
            "{\"key\":\"custom.flag\",\"label\":\"Custom Flag\",\"category\":\"Custom\"}".getBytes(StandardCharsets.UTF_8))
            .assertOk().assertJsonPath("permission.key", "custom.flag");

        // Create role via API with tasks.delete
        Map<String, Object> roleRes = t.request("POST", "/_lyn/admin/api/rbac/roles", authedJson,
            "{\"name\":\"Ops Role\",\"permissions\":[\"tasks.delete\"]}".getBytes(StandardCharsets.UTF_8))
            .assertOk().jsonMap();
        int roleId = ((Number) ((Map<?, ?>) roleRes.get("role")).get("id")).intValue();

        // Create user group assigning Ops Role to Worker Two (id=2)
        Map<String, Object> grpRes = t.request("POST", "/_lyn/admin/api/rbac/groups", authedJson,
            ("{\"name\":\"Ops Group\",\"roleIds\":[" + roleId + "],\"memberIds\":[\"2\"]}").getBytes(StandardCharsets.UTF_8))
            .assertOk().jsonMap();
        int grpId = ((Number) ((Map<?, ?>) grpRes.get("group")).get("id")).intValue();

        // Inspect Worker Two via API
        t.get("/_lyn/admin/api/rbac/inspect?userId=2&check=tasks.delete", authed)
            .assertOk()
            .assertJsonPath("check.allowed", true);

        // Live SSR check for Worker Two: sees DEL_BTN, NOT EDIT_BTN
        Map<String, Object> worker = Java8.linkedMap("id", 2, "name", "Worker Two", "role", "member");
        new LynAppTester(app).actingAs(worker).get("/")
            .assertOk().assertSee("DEL_BTN").assertDontSee("EDIT_BTN");

        // Update role via API: swap tasks.delete -> tasks.edit; verify IMMEDIATE SSR reflection!
        t.request("POST", "/_lyn/admin/api/rbac/roles", authedJson,
            ("{\"id\":" + roleId + ",\"name\":\"Ops Role\",\"permissions\":[\"tasks.edit\"]}").getBytes(StandardCharsets.UTF_8))
            .assertOk();

        new LynAppTester(app).actingAs(worker).get("/")
            .assertOk().assertDontSee("DEL_BTN").assertSee("EDIT_BTN");

        // Cleanup via DELETE endpoints
        t.request("DELETE", "/_lyn/admin/api/rbac/groups", authedJson, ("{\"id\":" + grpId + "}").getBytes(StandardCharsets.UTF_8))
            .assertOk().assertJsonPath("deleted", true);
        t.request("DELETE", "/_lyn/admin/api/rbac/roles", authedJson, ("{\"id\":" + roleId + "}").getBytes(StandardCharsets.UTF_8))
            .assertOk().assertJsonPath("deleted", true);
        t.request("DELETE", "/_lyn/admin/api/rbac/permissions", authedJson, "{\"key\":\"custom.flag\"}".getBytes(StandardCharsets.UTF_8))
            .assertOk().assertJsonPath("deleted", true);
    }
}
