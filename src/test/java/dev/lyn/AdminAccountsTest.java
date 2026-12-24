package dev.lyn;

import dev.lyn.admin.AdminPanel;
import dev.lyn.auth.LynAuth;
import dev.lyn.db.LynDb;
import dev.lyn.env.LynEnv;
import dev.lyn.http.LynApp;
import dev.lyn.http.LynRequest;
import dev.lyn.http.LynResponse;
import dev.lyn.json.LynJson;
import dev.lyn.util.Java8;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

import static dev.lyn.TestKit.*;

/** Whose account a sign-in, a permission and "sign in as" are about, and the console while its accounts can't be read. */
public final class AdminAccountsTest {
    private AdminAccountsTest() {}

    public static int runAll() throws Exception {
        return run(AdminAccountsTest::closedWhileTheDatabaseIsDown, AdminAccountsTest::theConfiguredIdDecides, AdminAccountsTest::anAdministratorBehindManyCustomers, AdminAccountsTest::aSignInEndsSignInAs,
            AdminAccountsTest::beyondTheFirstThousand, AdminAccountsTest::withoutADatabase, AdminAccountsTest::whatACallSends, AdminAccountsTest::guardsComeFirst);
    }

    private static final String HOME = "public LynNode Home() { return (<h1>Home</h1>); }";

    private static LynResponse admin(LynApp app, String method, String path, Object body, String... headers) {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Host", "localhost:8080");
        h.put("X-Lyn-Admin", "1");
        if (body != null) h.put("Content-Type", "application/json");
        for (int i = 0; i < headers.length; i += 2) h.put(headers[i], headers[i + 1]);
        int q = path.indexOf('?');
        return app.handle(new LynRequest(method, "/_lyn/admin" + (q < 0 ? path : path.substring(0, q)), q < 0 ? "" : path.substring(q + 1), h,
            body == null ? null : LynJson.stringify(body).getBytes(java.nio.charset.StandardCharsets.UTF_8), "127.0.0.1"));
    }

    private static String cookie(LynResponse res) {
        String c = res.header("Set-Cookie");
        ok(c != null, "a cookie: " + res.status + " " + res.body());
        return c.substring(0, c.indexOf(';'));
    }

    private static final String REASON = "The database can't be reached, so Lyn can't check whether this console asks for a sign-in";

    /** "No users table" lets the developer in without a sign-in. "The database doesn't answer" isn't that. */
    private static void closedWhileTheDatabaseIsDown() throws Exception {
        LynApp app = app("ui/pages/index.lynj", HOME, "ui/api/ops.lynj", "@Admin(group = \"Ops\")\npublic String sweep() { return \"swept\"; }\n"
            + "@Admin(group = \"Ops\", ability = \"ops.run\")\npublic String run() { return \"ran\"; }\n");
        FakeJdbc db = new FakeJdbc("SQLite", folder().resolve("app.sqlite"));
        LynDb.connectJdbc(db.connection, "default");
        eq(200, admin(app, "GET", "/api/schema", null).status, "no accounts yet: open to the developer");
        LynDb.connection().execute("CREATE TABLE users (id INTEGER PRIMARY KEY, email TEXT, password TEXT, role TEXT)");
        LynDb.connection().execute("INSERT INTO users VALUES (1, 'maya@x.example', '" + LynAuth.hashPassword("long-enough") + "', 'admin')");
        eq(401, admin(app, "GET", "/api/schema", null).status, "with accounts it asks");
        String maya = cookie(admin(app, "POST", "/api/login", map("email", "maya@x.example", "password", "long-enough")));
        eq(200, admin(app, "GET", "/api/schema", null, "Cookie", maya).status, "she gets in");

        db.down = "no answer from postgres://app:S3cr/et@1@db.internal/x";
        for (String signedIn : new String[] { "", maya }) {
            for (Object[] call : new Object[][] { { "GET", "/api/schema", null }, { "GET", "/api/rbac", null }, { "POST", "/api/rbac/roles", map("name", "x") },
                { "POST", "/api/invoke", map("id", "admin_rpc:sweep") }, { "POST", "/api/login", map("email", "maya@x.example", "password", "long-enough") } }) {
                LynResponse[] res = { null };
                String log = stderr(() -> res[0] = admin(app, (String) call[0], (String) call[1], call[2], "Cookie", signedIn));
                eq(503, res[0].status, call[1] + ": " + res[0].body());
                has(String.valueOf(LynJson.parseObject(res[0].body()).get("error")), REASON, (String) call[1]);
                hasNot(res[0].body(), "no answer", (String) call[1]);
                has(log, "no answer from", "the terminal has it");
                eq("no-store", res[0].header("Cache-Control"), "with the console's headers");
            }
            LynResponse page = admin(app, "GET", "", null, "Cookie", signedIn);
            eq(403, page.status, "the page: " + page.body());
            has(page.body(), "so Lyn can&#39;t check whether this console asks", "says why");
            hasNot(page.body(), "no answer from", "but not what the driver said");
        }
        eq(200, admin(app, "GET", "/login", null).status, "the sign-in page itself");
        eq(403, admin(app, "POST", "/api/dev-login", map("id", "1")).status, "nobody can be picked");

        // What doesn't need the accounts goes on
        AdminPanel open = new AdminPanel(app.project(), new AdminPanel.Config().allowLoopbackDev(true).requireLogin(false));
        LynResponse schema = open.handle(ErrorDetailsTest.request("127.0.0.1", "/_lyn/admin/api/schema", null));
        eq(200, schema.status, "asks for no sign-in: " + schema.body());
        eq("{\"permissions\":0,\"roles\":0,\"groups\":0}", LynJson.stringify(LynJson.parseObject(schema.body()).get("rbacSummary")), "nothing it could count");
        LynRequest withCookie = ErrorDetailsTest.request("127.0.0.1", "/_lyn/admin/api/schema", null);
        withCookie.headers.put("cookie", maya);
        eq(200, new AdminPanel(app.project(), new AdminPanel.Config().guard(req -> true)).handle(withCookie).status, "a rule of the app");
        eq(503, new AdminPanel(app.project(), new AdminPanel.Config().ability("ops")).handle(copy(withCookie)).status, "an ability is somebody's: whose can't be told");
        LynEnv.set("LYN_ADMIN_PASSWORD", "a-password-of-its-own");
        eq(401, admin(app, "GET", "/api/schema", null, "Cookie", maya).status, "a password of its own asks for that one");
        String own = cookie(admin(app, "POST", "/api/login", map("email", "admin", "password", "a-password-of-its-own")));
        LynResponse mine = admin(app, "GET", "/api/schema", null, "Cookie", own);
        eq(200, mine.status, "and lets in: " + mine.body());
        has(mine.body(), "admin_rpc:sweep", "with what it offers");
        LynEnv.clear();
        db.down = null;
        eq(200, admin(app, "GET", "/api/schema", null, "Cookie", maya).status, "the database is back");
    }

    private static LynRequest copy(LynRequest of) { return new LynRequest(of.method, of.path, "", new LinkedHashMap<>(of.headers), null, "127.0.0.1"); }

    /** A users table with "uid" as its id and a column "id" too, where one account's id is the other's uid. */
    private static void theConfiguredIdDecides() throws Exception {
        LynApp app = app("ui/pages/index.lynj", HOME);
        LynDb.connect(folder().resolve("app.sqlite").toString());
        LynAuth.setTableConfig("users", "uid", "password");
        LynDb.connection().execute("CREATE TABLE users (id INTEGER, uid INTEGER, name TEXT, email TEXT, password TEXT, role TEXT)");
        String hash = LynAuth.hashPassword("long-enough");
        LynDb.connection().execute("INSERT INTO users VALUES (2, 1, 'Ann', 'ann@x.example', '" + hash + "', 'admin'), (1, 2, 'Bob', 'bob@x.example', '" + hash + "', 'admin'), (1, NULL, 'Cy', 'cy@x.example', '" + hash + "', 'admin')");
        Map<String, Object> role = Permissions.createRole("Shop", "shop", "", Collections.singletonList("orders.edit"));
        Permissions.setUserRoles(1, Collections.singletonList((Integer) role.get("id")));

        String ann = cookie(admin(app, "POST", "/api/login", map("email", "ann@x.example", "password", "long-enough")));
        Map<String, Object> me = in(LynJson.parseObject(admin(app, "GET", "/api/schema", null, "Cookie", ann).body()), "user");
        eq("1 1 Ann", me.get("id") + " " + me.get("uid") + " " + me.get("name"), "the console knows who signed in");
        Map<String, Object> all = LynJson.parseObject(admin(app, "GET", "/api/rbac", null, "Cookie", ann).body());
        List<Object> ids = new ArrayList<>();
        for (Map<String, Object> u : list(all, "users")) ids.add(u.get("name") + "=" + u.get("id"));
        eq("[Ann=1, Bob=2, Cy=]", ids.toString(), "the accounts roles go to");
        Map<String, Object> inspected = LynJson.parseObject(admin(app, "GET", "/api/rbac/inspect?userId=1", null, "Cookie", ann).body());
        eq("Ann 1 1", in(inspected, "user").get("name") + " " + in(inspected, "user").get("id") + " " + list(inspected, "roles").size(), "what Ann may do");
        inspected = LynJson.parseObject(admin(app, "GET", "/api/rbac/inspect?userId=2", null, "Cookie", ann).body());
        eq("Bob 2 0", in(inspected, "user").get("name") + " " + in(inspected, "user").get("id") + " " + list(inspected, "roles").size(), "and Bob");
        for (Map<String, Object> row : LynDb.table("users").get()) {
            eq(row.get("name").equals("Ann"), Permissions.allowed("orders.edit", row), row.get("name") + " has the role by the configured id only");
        }
        ok(Permissions.allowed("orders.edit", map("id", 1)), "a user that has no such column is known by its id");

        List<String> picked = new ArrayList<>();
        for (Map<String, Object> a : list(studioOk(app, "impersonation", null), "accounts")) picked.add(a.get("name") + "=" + a.get("id"));
        eq("[Ann=1, Bob=2]", picked.toString(), "those that can be picked: one without an id can't");
        Map<String, Object> as = studioOk(app, "impersonation/start", map("id", "2"));
        eq("Bob 2", in(as, "currentUser").get("name") + " " + in(as, "currentUser").get("id"), "sign in as");
        String quick = cookie(admin(app, "POST", "/api/dev-login", map("id", "2")));
        eq("Bob", in(LynJson.parseObject(admin(app, "GET", "/api/schema", null, "Cookie", quick).body()), "user").get("name"), "the quick sign-in");
        eq("Ann", LynAuth.attempt("ann@x.example", "long-enough").get("name"), "an app's own sign-in");
        LynAuth.logout();
    }

    /** With 1200 customers in front, the administrators are offered all the same, and found by their address. */
    private static void anAdministratorBehindManyCustomers() throws Exception {
        LynApp app = app();
        LynDb.connect(folder().resolve("app.sqlite").toString());
        LynDb.connection().execute("CREATE TABLE users (id INTEGER PRIMARY KEY, name TEXT, email TEXT, password TEXT, role TEXT);");
        LynDb.connection().execute("WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 1200) INSERT INTO users SELECT i, 'C' || i, 'c' || i || '@x.example', 'x', 'member' FROM n;");
        LynDb.connection().execute("INSERT INTO users VALUES (5000, 'Zoe', 'zoe@x.example', 'x', 'owner'), (5001, 'Yan', 'yan@x.example', 'x', 'Admin');");
        String login = get(app, "/_lyn/admin/login", "Host", "localhost").body();
        has(login, "\"name\":\"Zoe\"", "offered for the quick sign-in");
        has(login, "\"name\":\"Yan\"", "however the role is written");
        for (String id : new String[] { "5000", "5001" }) eq(200, admin(app, "POST", "/api/dev-login", map("id", id)).status, id);
        eq(403, admin(app, "POST", "/api/dev-login", map("id", "1100")).status, "a customer");
        for (String email : new String[] { "zoe@x.example", "ZOE@x.example" }) eq("Zoe", in(studioOk(app, "impersonation/start", map("email", email)), "currentUser").get("name"), email);
        List<Map<String, Object>> many = new ArrayList<>();
        for (int i = 1; i <= 300; i++) many.add(map("id", i, "name", "C" + i, "role", i == 300 ? "admin" : "member"));
        LynAuth.setAccountsResolver(() -> many);
        eq(200, admin(app, "POST", "/api/dev-login", map("id", "300")).status, "of the app's own accounts too");
        LynAuth.logout();
    }

    /** "Sign in as" is for looking around. Somebody who signs in after it is themselves. */
    private static void aSignInEndsSignInAs() throws Exception {
        LynApp app = app("ui/api/me.lynj", "@Route(\"/me\")\npublic String me() { Map<?, ?> u = (Map<?, ?>) LynAuth.user(); return u == null ? \"nobody\" : String.valueOf(u.get(\"name\")); }\n"
            + "@Route(\"/in\")\npublic LynResponse in(LynRequest req) { return LynAuth.startSession(LynResponse.text(\"in\", 200), mapOf(\"id\", 2, \"name\", \"Bob\"), req); }\n");
        app.use(LynApp.sessionMiddleware(null));
        LynAuth.registerUsers(Java8.listOf(map("id", 1, "name", "Ann", "email", "ann@x.example")));
        LynResponse started = studio(app, "impersonation/start", map("id", "1"));
        String as = cookie(started);
        eq("Ann", get(app, "/me", "Cookie", as).body().replace("\"", ""), "looking around as Ann");
        String mine = cookie(get(app, "/in", "Cookie", as));
        eq("Bob", get(app, "/me", "Cookie", as + "; " + mine).body().replace("\"", ""), "Bob signed in");
    }

    private static void beyondTheFirstThousand() throws Exception {
        LynApp app = app("ui/pages/index.lynj", HOME);
        LynDb.connect(folder().resolve("app.sqlite").toString());
        LynDb.connection().execute("CREATE TABLE users (id INTEGER PRIMARY KEY, email TEXT, password TEXT)");
        LynDb.connection().execute("WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 1500) INSERT INTO users SELECT i, 'u' || i || '@x.example', 'x' FROM n");
        for (Object[] who : new Object[][] { { "id", "1500" }, { "id", 1500 }, { "email", "u1500@x.example" }, { "email", "U1500@X.example" } }) {
            Map<String, Object> user = in(studioOk(app, "impersonation/start", map(who)), "currentUser");
            eq("1500 u1500@x.example false", user.get("id") + " " + user.get("email") + " " + user.containsKey("password"), who[0] + " " + who[1]);
        }
        refused(app, "impersonation/start", map("id", "1501"), 404, "No account has this id");
        refused(app, "impersonation/start", map("email", "nobody@x.example"), 404, "No account has this email");
        refused(app, "impersonation/start", map("id", "null"), 404, "No account has this id");
        List<Map<String, Object>> own = new ArrayList<>();
        for (int i = 1; i <= 1200; i++) own.add(map("id", "k" + i, "email", "k" + i + "@x.example"));
        own.add(map("email", "without@x.example"));
        LynAuth.setAccountsResolver(() -> own);
        eq("k1200", in(studioOk(app, "impersonation/start", map("id", "k1200")), "currentUser").get("id"), "the app's own list");
        refused(app, "impersonation/start", map("id", "null"), 404, "No account has this id");
        LynAuth.setAccountsResolver(() -> null);
        refused(app, "impersonation/start", map("id", "1"), 404, "No account has this id");

        // The browsers that act as somebody: the 51st start ends the oldest one
        LynAuth.setAccountsResolver(null);
        List<String> cookies = new ArrayList<>();
        for (int i = 0; i < 51; i++) cookies.add(cookie(studio(app, "impersonation/start", map("id", String.valueOf(i + 1)))));
        eq(false, whoIs(app, cookies.get(0)).get("isImpersonating"), "the oldest is over");
        eq("2", String.valueOf(in(whoIs(app, cookies.get(1)), "currentUser").get("id")), "the next one isn't");
        eq("51", String.valueOf(in(whoIs(app, cookies.get(50)), "currentUser").get("id")), "nor the newest");
    }

    private static Map<String, Object> whoIs(LynApp app, String cookie) {
        return LynJson.parseObject(send(app, "127.0.0.1", "/_lyn/studio/api/impersonation", null, "X-Lyn-Studio", "1", "Cookie", cookie).body());
    }

    private static void withoutADatabase() throws Exception {
        LynApp app = app("ui/pages/index.lynj", HOME);
        Map<String, Object> rbac = LynJson.parseObject(admin(app, "GET", "/api/rbac", null).body());
        eq("false memory", rbac.get("dbAvailable") + " " + rbac.get("storageMode"), "roles are kept in memory");
        LynDb.connect(folder().resolve("app.sqlite").toString());
        rbac = LynJson.parseObject(admin(app, "GET", "/api/rbac", null).body());
        eq("true database", rbac.get("dbAvailable") + " " + rbac.get("storageMode"), "and then in the database");
    }

    private static void whatACallSends() throws Exception {
        LynApp app = app("ui/pages/index.lynj", HOME);
        Object[][] calls = {
            { "/api/invoke", map("id", Java8.listOf("x")), "\"id\" must be text" },
            { "/api/rbac/permissions", map(), null },
            { "/api/rbac/roles", map(), null },
            { "/api/rbac/groups", map(), null },
            { "/api/rbac/roles", map("name", "A", "permissions", Java8.listOf(Java8.listOf("a"))), "\"permissions\" must be a list of texts" },
            { "/api/rbac/roles", map("name", "A", "permissions", Java8.listOf(true)), "\"permissions\" must be a list of texts" },
            { "/api/rbac/roles", map("name", "A", "permissions", "a"), "\"permissions\" must be a list" },
            { "/api/rbac/groups", map("name", "A", "memberIds", Java8.listOf(Java8.listOf(1))), "\"memberIds\" must be a list of texts" },
        };
        for (Object[] c : calls) {
            LynResponse res = admin(app, "POST", (String) c[0], c[1]);
            eq(422, res.status, c[0] + " " + c[1] + ": " + res.body());
            if (c[2] != null) eq(c[2], LynJson.parseObject(res.body()).get("error"), c[0] + " " + c[1]);
        }
        eq(0, Permissions.listRoles().size() + Permissions.listUserGroups().size(), "none was made");
        LynResponse res = admin(app, "POST", "/api/rbac/groups", map("name", "A", "memberIds", Java8.listOf(1, "u-2")));
        eq("[1, u-2]", String.valueOf(in(LynJson.parseObject(res.body()), "group").get("memberIds")), "numbers and texts are ids");
    }

    static final AtomicInteger COUNTED = new AtomicInteger();

    /** A middleware does its work for those who may call the function, in the console as at its public address. */
    private static void guardsComeFirst() throws Exception {
        LynApp app = app("ui/pages/index.lynj", "public LynNode Home() { return (<button onClick={() -> { mine(); theirs(); }}>x</button>); }\n"
            + "@Auth @Admin(group = \"Ops\") @Middleware(\"counting\")\npublic String mine() { return \"ok\"; }\n"
            + "@Permission(\"orders.edit\") @Admin(group = \"Ops\") @Middleware(\"counting\")\npublic String theirs() { return \"ok\"; }\n");
        app.middleware("counting", (req, next) -> { COUNTED.incrementAndGet(); return next.apply(req); });
        COUNTED.set(0);
        eq(401, admin(app, "POST", "/api/invoke", map("id", "rpc:mine")).status, "nobody is signed in");
        eq(401, admin(app, "POST", "/api/invoke", map("id", "rpc:theirs")).status, "here neither");
        eq(0, COUNTED.get(), "the middleware didn't run");
        app.use((req, next) -> { LynAuth.login(map("id", 7, "name", "Ann")); return next.apply(req); });
        eq(403, admin(app, "POST", "/api/invoke", map("id", "rpc:theirs")).status, "signed in, without the permission");
        eq(0, COUNTED.get(), "it still didn't run");
        eq(200, admin(app, "POST", "/api/invoke", map("id", "rpc:mine")).status, "who may call it");
        eq(1, COUNTED.get(), "runs it");
    }
}
