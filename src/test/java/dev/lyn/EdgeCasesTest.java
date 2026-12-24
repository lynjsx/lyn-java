package dev.lyn;

import dev.lyn.admin.*;
import dev.lyn.auth.LynAuth;
import dev.lyn.cache.LynCache;
import dev.lyn.cli.LynCli;
import dev.lyn.db.LynDb;
import dev.lyn.env.LynEnv;
import dev.lyn.http.*;
import dev.lyn.json.LynJson;
import dev.lyn.queue.LynQueue;
import dev.lyn.testing.LynAppTester;
import dev.lyn.util.Java8;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Lyn Studio and the Admin Console with what they don't expect: hostile bodies and names, nothing at all, too much, twice at once, and production. */
@SuppressWarnings("unchecked")
public final class EdgeCasesTest {
    private static int assertions = 0;

    private EdgeCasesTest() {}

    private interface Case { void run() throws Exception; }

    public static int runAll() throws Exception {
        assertions = 0;
        for (Case c : new Case[] { EdgeCasesTest::studioBodies, EdgeCasesTest::adminBodies, EdgeCasesTest::nothingThere, EdgeCasesTest::tables, EdgeCasesTest::oddNames,
            EdgeCasesTest::twiceAtOnce, EdgeCasesTest::paths, EdgeCasesTest::readOnlyFolder, EdgeCasesTest::production, EdgeCasesTest::signInAs, EdgeCasesTest::adminSessions,
            EdgeCasesTest::invalidText, EdgeCasesTest::jobs, EdgeCasesTest::jobsOfAnotherProcess, EdgeCasesTest::cacheFolder, EdgeCasesTest::profiledSecrets, EdgeCasesTest::guardsBeforeMiddleware,
            EdgeCasesTest::tooMuchSql, EdgeCasesTest::generatedPages, EdgeCasesTest::componentsThatDoNotFit, EdgeCasesTest::sqlOnSeveralLines, EdgeCasesTest::typedFields, EdgeCasesTest::groupsWithOneName,
            EdgeCasesTest::repeatedSecrets, EdgeCasesTest::whoAnAppSignsIn }) {
            reset();
            try {
                c.run();
            } finally {
                reset();
            }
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
        LynEnv.clear();
        AdminPanel.clearRateLimits();
    }

    private static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError("Assertion failed: " + msg);
    }

    private static void eq(Object expected, Object actual, String msg) {
        assertions++;
        if (!Objects.equals(expected, actual)) throw new AssertionError(msg + " — expected <" + expected + "> but got <" + actual + ">");
    }

    private static Path project(Path dir, String... files) throws IOException {
        for (int i = 0; i < files.length; i += 2) {
            Path p = dir.resolve(files[i]);
            Files.createDirectories(p.getParent());
            Java8.writeString(p, files[i + 1]);
        }
        return dir;
    }

    private static Path project(String... files) throws IOException { return project(Files.createTempDirectory("lynj-edge-"), files); }

    private static final String LYN_JSON = "{\"name\":\"Shop\",\"database\":\"database/app.sqlite\"}";
    private static final String HOME = "public LynNode Home() { return (<h1>Shop</h1>); }";

    private static LynResponse send(LynApp app, String method, String path, byte[] body, String... headers) {
        Map<String, String> h = new LinkedHashMap<>(Java8.stringMap("Host", "localhost:8080", "Content-Type", "application/json", "X-Lyn-Studio", "1", "X-Lyn-Admin", "1"));
        for (int i = 0; i < headers.length; i += 2) h.put(headers[i], headers[i + 1]);
        int q = path.indexOf('?');
        return app.handle(new LynRequest(method, q < 0 ? path : path.substring(0, q), q < 0 ? "" : path.substring(q + 1), h, body, "127.0.0.1"));
    }

    private static LynResponse studio(LynApp app, String action, Object body, String... headers) {
        return send(app, body == null ? "GET" : "POST", "/_lyn/studio/api/" + action, body == null ? null : bytes(body), headers);
    }

    private static LynResponse admin(LynApp app, String method, String action, Object body, String... headers) {
        return send(app, method, "/_lyn/admin/api/" + action, body == null ? null : bytes(body), headers);
    }

    private static byte[] bytes(Object body) { return (body instanceof String ? (String) body : LynJson.stringify(body)).getBytes(StandardCharsets.UTF_8); }

    private static Map<String, Object> json(LynResponse res, int status, String what) {
        eq(status, res.status, what + ": " + res.body());
        return LynJson.parseObject(res.body());
    }

    private static String error(LynResponse res, int status, String what) {
        Object error = json(res, status, what).get("error");
        ok(error instanceof String && !((String) error).isEmpty(), what + " says why: " + res.body());
        return (String) error;
    }

    /** An answer that says what was wrong, not how the code tripped over it. */
    private static void sane(LynResponse res, String what) {
        Object parsed = LynJson.parse(res.body());
        ok(parsed instanceof Map<?, ?>, what + " answers with an object: " + res.body());
        if (res.status == 200) return;
        String error = String.valueOf(((Map<?, ?>) parsed).get("error"));
        ok(res.status >= 400 && !error.isEmpty() && !error.matches("(?s)null|.*(?:cannot be cast|NullPointer|OutOfBounds|java\\.lang|java\\.util|StackOverflow).*"), what + ": " + res.status + " " + error);
    }

    private static String nested(int depth) {
        char[] open = new char[depth];
        Arrays.fill(open, '[');
        return new String(open);
    }

    private static Map<String, Object> named(Object list, String name) {
        for (Object o : (List<Object>) list) if (name.equals(((Map<String, Object>) o).get("name"))) return (Map<String, Object>) o;
        throw new AssertionError("no " + name + " in " + list);
    }

    // ---------------------------------------------------------------------------------------------

    /** Each action that reads its body, with the fields it reads. */
    private static final String[][] STUDIO = { { "impersonation/start", "id", "email" }, { "env/reveal", "name", "key" }, { "db/query", "sql", "allowWrite", "connection" }, { "queue/work", "queue", "maxJobs" },
        { "queue/retry", "id", "all" }, { "queue/forget", "id", "all" }, { "cache/forget", "key" }, { "ui/remote/install", "file", "repo", "branch", "commit", "force" }, { "ui/add", "name", "force" },
        { "ui/crud", "model", "fields", "virtual", "auth", "force" }, { "ui/export", "file", "name", "version" }, { "ui/install", "bundle", "force" }, { "live/send", "channel", "payload" },
        { "schedules/run", "id" } };
    private static final String[] STUDIO_BODILESS = { "impersonation/stop", "migrations/run", "migrations/rollback", "cache/flush", "profiler/clear", "mail/clear" };
    private static final Object[] WRONG = { null, 7, -1, 1.5, 9007199254740993L, true, false, "", " ", "\0", "<b>\u2028</script>\n", Collections.emptyList(), Collections.singletonList(1),
        Collections.emptyMap(), Collections.singletonMap("a", null) };

    private static byte[][] malformed() {
        return new byte[][] { bytes("{"), bytes("{\"id\":"), bytes("[]"), bytes("\"x\""), bytes("7"), bytes("{\"id\":1}}"), bytes("{'id':1}"), bytes("<html>"), bytes(nested(200_000)),
            { (byte) 0xff, (byte) 0xfe, 0 }, { '{', '"', (byte) 0xc3, '"', ':', '1' } };
    }

    private static void studioBodies() throws Exception {
        Path dir = project("lyn.json", LYN_JSON, "ui/pages/index.lynj", HOME, ".env", "APP_KEY=0123456789abcdef0123456789abcdef\n");
        dev.lyn.ui.RemoteRegistry.setFetcher(url -> new dev.lyn.ui.RemoteRegistry.Answer(404, ""));
        LynApp app = LynApp.fromDir(dir);
        LynDb.connection().statement("CREATE TABLE kept (id INTEGER PRIMARY KEY, a TEXT)");
        LynDb.connection().statement("INSERT INTO kept (a) VALUES ('x')");
        byte[] huge = new byte[1024 * 1024 + 1];
        Arrays.fill(huge, (byte) ' ');
        for (String[] action : STUDIO) {
            int n = 0;
            for (byte[] body : malformed()) error(send(app, "POST", "/_lyn/studio/api/" + action[0], body), 400, action[0] + " with malformed body " + n++);
            error(send(app, "POST", "/_lyn/studio/api/" + action[0], huge), 413, action[0] + " with a body of more than 1 MB");
            for (String empty : new String[] { "", "null", "{}" }) sane(studio(app, action[0], empty), action[0] + " with \"" + empty + "\"");
            for (int field = 1; field < action.length; field++) {
                for (Object v : WRONG) sane(studio(app, action[0], Java8.linkedMap(action[field], v)), action[0] + " with " + action[field] + " = " + LynJson.stringify(v));
            }
            Map<String, Object> all = new LinkedHashMap<>();
            for (Object v : new Object[] { Collections.emptyList(), Collections.emptyMap(), "\ud800", 1e300 }) {
                for (int field = 1; field < action.length; field++) all.put(action[field], v);
                sane(studio(app, action[0], all), action[0] + " with every field = " + v);
            }
        }
        for (String action : STUDIO_BODILESS) {
            for (String body : new String[] { "", "{}", "[]", "{" }) sane(send(app, "POST", "/_lyn/studio/api/" + action, bytes(body)), action + " with \"" + body + "\"");
            error(send(app, "POST", "/_lyn/studio/api/" + action, huge), 413, action + " with a body of more than 1 MB");
        }
        eq(1L, LynDb.connection().rowCount("kept"), "nothing of it changed the database");
        for (String q : new String[] { "db/rows", "db/rows?table=", "db/rows?table=kept&page=-5&perPage=x", "db/rows?table=kept&page=99999999999999&perPage=0", "db/rows?table=%00", "db/rows?table=%FF",
            "ui/remote?repo=%00", "ui/remote?repo=a/b&branch=%0a", "ui/remote/preview?file=%2e%2e/x.lynj", "nope", "", "db", "../api/overview", "routes?x=%zz" }) {
            LynResponse res = studio(app, q, null);
            if (String.valueOf(res.header("Content-Type")).contains("json")) sane(res, "GET " + q);
            else ok(res.status == 404 || res.status == 400, "GET " + q + ": " + res.status);
        }
        json(studio(app, "overview", null), 200, "Studio still answers");
        dev.lyn.ui.RemoteRegistry.setFetcher(null);
        app.project().close();
    }

    private static final String[][] ADMIN = { { "POST", "invoke", "id", "args" }, { "POST", "rbac/permissions", "key", "label", "category", "description" }, { "DELETE", "rbac/permissions", "key" },
        { "POST", "rbac/roles", "id", "name", "slug", "description", "permissions" }, { "DELETE", "rbac/roles", "id" }, { "POST", "rbac/groups", "id", "name", "description", "roleIds", "memberIds" },
        { "DELETE", "rbac/groups", "id" }, { "POST", "login", "email", "username", "password" }, { "POST", "dev-login", "id" } };

    private static void adminBodies() throws Exception {
        LynApp app = LynApp.fromDir(project("lyn.json", LYN_JSON, "ui/pages/index.lynj",
            "@Admin(title = \"Greet\") private Map<String, Object> greet(String name, int age = 1) { return mapOf(\"hello\", name, \"age\", age); }\n" + HOME));
        byte[] huge = new byte[1024 * 1024 + 1];
        Arrays.fill(huge, (byte) ' ');
        for (String[] action : ADMIN) {
            String what = action[0] + " " + action[1], path = "/_lyn/admin/api/" + action[1];
            int n = 0;
            for (byte[] body : malformed()) {
                AdminPanel.clearRateLimits();
                error(send(app, action[0], path, body), 400, what + " with malformed body " + n++);
            }
            error(send(app, action[0], path, huge), 413, what + " with a body of more than 1 MB");
            for (String empty : new String[] { "", "null", "{}" }) {
                AdminPanel.clearRateLimits();
                LynResponse res = admin(app, action[0], action[1], empty);
                ok(res.status >= 400 && res.status < 500, what + " with \"" + empty + "\": " + res.status + " " + res.body());
                sane(res, what + " with \"" + empty + "\"");
            }
            for (int field = 2; field < action.length; field++) {
                for (Object v : WRONG) {
                    AdminPanel.clearRateLimits();
                    LynResponse res = admin(app, action[0], action[1], Java8.linkedMap(action[field], v));
                    ok(res.status < 500, what + " with " + action[field] + " = " + LynJson.stringify(v) + ": " + res.body());
                    sane(res, what + " with " + action[field] + " = " + LynJson.stringify(v));
                }
            }
        }
        String id = String.valueOf(((Map<String, Object>) ((List<Object>) json(admin(app, "GET", "schema", null), 200, "schema").get("items")).get(0)).get("id"));
        for (Object v : WRONG) sane(admin(app, "POST", "invoke", Java8.linkedMap("id", id, "args", Java8.linkedMap("name", v, "age", v))), "invoke with args = " + LynJson.stringify(v));
        for (String name : new String[] { "Ünï ☕ 🙂", "a\"b'c`d\\", "</script><b>", "line\r\nbreak", "nul\0", "\u2028" }) {
            Object hello = ((Map<String, Object>) json(admin(app, "POST", "invoke", Java8.linkedMap("id", id, "args", Java8.linkedMap("name", name, "age", 9007199254740993L > 0 ? 3 : 0))), 200, "invoke with " + name).get("result")).get("hello");
            eq(name, hello, "the value arrives as it was sent");
            Map<String, Object> role = json(admin(app, "POST", "rbac/roles", Java8.linkedMap("name", "R" + name, "permissions", Java8.listOf("notes.read"))), 200, "a role called " + name);
            ok(String.valueOf(((Map<String, Object>) role.get("role")).get("name")).startsWith("R"), "a role called " + name);
        }
        // An id that isn't one must neither name another role nor make a new one
        Map<String, Object> before = json(admin(app, "GET", "rbac", null), 200, "rbac");
        for (Object no : new Object[] { 4294967297L, "4294967297", -1, 1.5, "1x", 9007199254740993L, true, Collections.emptyList() }) {
            ok(error(admin(app, "POST", "rbac/roles", Java8.linkedMap("id", no, "name", "Taken over", "permissions", Java8.listOf("*"))), 422, "role id " + no).contains("whole number"), "says what an id is");
            error(admin(app, "DELETE", "rbac/roles", Java8.linkedMap("id", no)), 422, "delete role " + no);
            error(admin(app, "POST", "rbac/groups", Java8.linkedMap("id", no, "name", "G")), 422, "group id " + no);
            error(admin(app, "POST", "rbac/groups", Java8.linkedMap("name", "G", "roleIds", Collections.singletonList(no))), 422, "a group with role " + no);
        }
        error(admin(app, "POST", "rbac/groups", Java8.linkedMap("name", "G", "roleIds", Java8.listOf(0))), 422, "a group with role 0");
        Map<String, Object> state = json(admin(app, "GET", "rbac", null), 200, "the Access Control tab still answers");
        ok(state.get("roles").equals(before.get("roles")) && state.get("groups").equals(before.get("groups")), "nothing was changed or made");
        Object one = ((Map<String, Object>) ((List<Object>) state.get("roles")).get(0)).get("id");
        eq(true, json(admin(app, "DELETE", "rbac/roles?id=" + one, ""), 200, "the id may be in the address").get("deleted"), "deleted");
        app.project().close();
    }

    // ---------------------------------------------------------------------------------------------

    /** A new project with nothing in it yet: every tab still has an answer. */
    private static void nothingThere() throws Exception {
        for (String[] files : new String[][] { {}, { "lyn.json", "{}" }, { "ui/pages/index.lynj", "" } }) {
            reset();
            LynApp app = LynApp.fromDir(project(files));
            Map<String, Object> o = json(studio(app, "overview", null), 200, "overview");
            eq(false, o.get("dbConnected"), "no database");
            eq(0, ((Number) o.get("tablesCount")).intValue(), "no tables");
            eq(0, ((Number) o.get("pagesCount")).intValue(), "no pages");
            eq(Collections.emptyList(), o.get("env"), "no .env");
            for (String action : new String[] { "routes", "graph", "services", "middlewares", "impersonation", "db/tables", "migrations", "queue", "cache", "profiler", "ui/catalog", "diagnostics", "live" }) {
                json(studio(app, action, null), 200, action + " of an empty project");
            }
            Map<String, Object> queue = json(studio(app, "queue", null), 200, "queue");
            eq(Collections.emptyList(), queue.get("jobs"), "no jobs");
            eq(0, ((Number) json(studio(app, "queue/work", "{}"), 200, "queue/work").get("processed")).intValue(), "nothing to work on");
            eq(0, ((Number) json(studio(app, "queue/retry", "{\"all\":true}"), 200, "retry all").get("retried")).intValue(), "nothing to retry");
            eq(Collections.emptyList(), json(studio(app, "cache", null), 200, "cache").get("entries"), "an empty cache");
            json(studio(app, "cache/flush", "{}"), 200, "flush an empty cache");
            error(studio(app, "env/reveal", "{\"name\":\"NOPE\"}"), 404, "a variable that isn't there");
            for (String action : new String[] { "schema", "docs", "rbac" }) json(admin(app, "GET", action, null), 200, "admin " + action + " of an empty project");
            eq(200, send(app, "GET", "/_lyn/studio", null).status, "Studio's page");
            eq(200, send(app, "GET", "/_lyn/admin", null).status, "the console's page");
            app.project().close();
        }
    }

    private static void tables() throws Exception {
        LynApp app = LynApp.fromDir(project("lyn.json", LYN_JSON, "ui/pages/index.lynj", HOME));
        LynDb.Conn db = LynDb.connection();
        for (String sql : new String[] { "CREATE TABLE empty_one (id INTEGER PRIMARY KEY, a TEXT)", "CREATE TABLE no_key (a TEXT, b BLOB, c INTEGER)", "CREATE TABLE text_key (code TEXT PRIMARY KEY, n INTEGER)",
            "CREATE TABLE many (id INTEGER PRIMARY KEY)", "CREATE TABLE two_keys (a INTEGER, b INTEGER, PRIMARY KEY (a, b))",
            "INSERT INTO no_key VALUES (NULL, x'00ff10', 9007199254740993), ('', x'', -9007199254740993), ('one' || char(10) || 'two' || char(34), NULL, 9007199254740991)",
            "INSERT INTO text_key VALUES ('a</script>', 1), ('007', 2), ('🙂', 3)", "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 450) INSERT INTO many SELECT i FROM n" }) db.statement(sql);

        List<Object> tables = (List<Object>) json(studio(app, "db/tables", null), 200, "db/tables").get("tables");
        eq(0L, ((Number) named(tables, "empty_one").get("rows")).longValue(), "an empty table");
        eq(450L, ((Number) named(tables, "many").get("rows")).longValue(), "a longer one");
        for (Object c : (List<Object>) named(tables, "no_key").get("columns")) eq(false, ((Map<String, Object>) c).get("pk"), "no primary key");
        for (Object c : (List<Object>) named(tables, "two_keys").get("columns")) eq(true, ((Map<String, Object>) c).get("pk"), "both columns of the key");

        Map<String, Object> none = json(studio(app, "db/rows?table=empty_one", null), 200, "rows of an empty table");
        ok(((List<Object>) none.get("items")).isEmpty() && ((Number) none.get("total")).intValue() == 0 && ((List<Object>) none.get("columns")).size() == 2, "an empty table still has its columns: " + none);
        List<Object> odd = (List<Object>) json(studio(app, "db/rows?table=no_key", null), 200, "rows without a key").get("items");
        Map<String, Object> first = (Map<String, Object>) odd.get(0), second = (Map<String, Object>) odd.get(1), third = (Map<String, Object>) odd.get(2);
        ok(first.containsKey("a") && first.get("a") == null, "NULL stays null");
        eq("", second.get("a"), "and an empty text empty");
        eq("one\ntwo\"", third.get("a"), "newlines and quotes");
        eq("9007199254740993", first.get("c"), "past 2^53 as text");
        eq("-9007199254740993", second.get("c"), "below -2^53 too");
        eq(9007199254740991L, ((Number) third.get("c")).longValue(), "the largest exact number as a number");
        eq("binary, 3 bytes: 0x00ff10", first.get("b"), "a binary value says so");
        eq("binary, 0 bytes: 0x", second.get("b"), "an empty one too");
        ok(third.containsKey("b") && third.get("b") == null, "and NULL is NULL: " + odd);
        List<Object> keys = (List<Object>) json(studio(app, "db/rows?table=text_key", null), 200, "text keys").get("items");
        eq(new HashSet<>(Arrays.asList("a</script>", "007", "🙂")), new HashSet<Object>(Arrays.asList(((Map<?, ?>) keys.get(0)).get("code"), ((Map<?, ?>) keys.get(1)).get("code"), ((Map<?, ?>) keys.get(2)).get("code"))), "ids that are text stay text");

        Map<String, Object> last = json(studio(app, "db/rows?table=many&page=5&perPage=100", null), 200, "the last page");
        ok(((List<Object>) last.get("items")).size() == 50 && ((Number) last.get("total")).intValue() == 450, "450 rows on 5 pages");
        ok(((List<Object>) json(studio(app, "db/rows?table=many&page=9999", null), 200, "past the end").get("items")).isEmpty(), "nothing past the end");
        Map<String, Object> read = json(studio(app, "db/query", Java8.linkedMap("sql", "SELECT id, NULL AS none_here, 9007199254740993 AS big FROM many")), 200, "a long result");
        ok(((List<Object>) read.get("rows")).size() == 200 && ((Number) read.get("count")).intValue() == 450, "the first 200 rows, and how many there are");
        eq("9007199254740993", ((Map<String, Object>) ((List<Object>) read.get("rows")).get(0)).get("big"), "big numbers in a result");
        read = json(studio(app, "db/query", Java8.linkedMap("sql", "SELECT -9223372036854775808 AS least, x'0001ff' AS b, zeroblob(2000) AS long_one, 'é\u00ff' AS t, 'a' || char(9, 27) || '[1m' AS log")), 200, "odd values");
        eq(Java8.linkedMap("least", "-9223372036854775808", "b", "binary, 3 bytes: 0x0001ff", "long_one", "binary, 2,000 bytes: 0x" + String.join("", Collections.nCopies(32, "00")) + "...",
            "t", "é\u00ff", "log", "a\t\u001b[1m"), ((List<Object>) read.get("rows")).get(0), "the smallest number as text, binary values as such, text as it is");
        db.statement("CREATE TABLE \"or'd\" (\"a \"\"b\"\"\" TEXT, n INTEGER, twice INTEGER GENERATED ALWAYS AS (n * 2))");
        db.statement("INSERT INTO \"or'd\" (n) VALUES (2)");
        eq(Java8.linkedMap("a \"b\"", null, "n", 2L, "twice", 4L), ((List<Object>) json(studio(app, "db/rows?table=or%27d", null), 200, "quotes in names").get("items")).get(0), "every column, a computed one too");
        eq(0, ((Number) json(studio(app, "db/query", Java8.linkedMap("sql", "SELECT * FROM empty_one")), 200, "no rows").get("count")).intValue(), "an empty result");
        app.project().close();
    }

    private static final String[] ODD = { "with space", "quo\"te", "back`tick", "semi;colon", "drop\"; DROP TABLE plain; --", "Ünï ☕", "🙂", "</script><b>", "new\nline", "[brackets]", "per%cent_", "select", "a'b", "sqlite1", "1digit" };

    /** One table that isn't named like the others must neither hide them nor be read as SQL. */
    private static void oddNames() throws Exception {
        LynApp app = LynApp.fromDir(project("lyn.json", LYN_JSON, "ui/pages/index.lynj", HOME));
        LynDb.Conn db = LynDb.connection();
        db.statement("CREATE TABLE plain (id INTEGER PRIMARY KEY)");
        for (String name : ODD) {
            String q = "\"" + name.replace("\"", "\"\"") + "\"";
            db.statement("CREATE TABLE " + q + " (id INTEGER PRIMARY KEY, " + (name.equals("id") ? "x" : q) + " TEXT)");
            db.statement("INSERT INTO " + q + " VALUES (1, 'in it')");
        }
        List<Object> tables = (List<Object>) json(studio(app, "db/tables", null), 200, "db/tables").get("tables");
        eq(ODD.length + 1, tables.size(), "every table");
        for (String name : ODD) {
            Map<String, Object> t = named(tables, name);
            eq(1L, ((Number) t.get("rows")).longValue(), "rows of " + name);
            eq(name, named(t.get("columns"), name).get("name"), "its column of the same name");
            Map<String, Object> rows = json(studio(app, "db/rows?table=" + java.net.URLEncoder.encode(name, "UTF-8"), null), 200, "rows of " + name);
            eq("in it", ((Map<String, Object>) ((List<Object>) rows.get("items")).get(0)).get(name), "its row");
        }
        ok(db.tables().contains("plain"), "no name was run as SQL");
        json(studio(app, "overview", null), 200, "overview");
        ok(((List<Object>) json(studio(app, "ui/catalog", null), 200, "catalog").get("tables")).containsAll(Arrays.asList(ODD)), "offered as they are");
        for (String name : new String[] { "with space", "Ünï ☕" }) ok(error(studio(app, "ui/crud", Java8.linkedMap("model", name)), 500, "ui/crud for " + name).contains("needs letters, digits and _ only"), "a page can't be made for it: says why");
        app.project().close();
    }

    // ---------------------------------------------------------------------------------------------

    private static List<LynResponse> together(Callable<LynResponse> a, Callable<LynResponse> b) throws Exception {
        ExecutorService two = Executors.newFixedThreadPool(2);
        try {
            List<LynResponse> out = new ArrayList<>();
            for (Future<LynResponse> f : two.invokeAll(Arrays.asList(a, b))) out.add(f.get());
            out.sort(Comparator.comparingInt(r -> r.status));
            return out;
        } finally {
            two.shutdown();
        }
    }

    private static List<LynResponse> twice(LynApp app, String action, Object body) throws Exception {
        return together(() -> studio(app, action, body), () -> studio(app, action, body));
    }

    private static void twiceAtOnce() throws Exception {
        Path dir = project("lyn.json", LYN_JSON, "ui/pages/index.lynj", HOME);
        for (String m : new String[] { "M001Books", "M002Tags", "M003Pens" }) {
            String table = m.substring(4).toLowerCase(Locale.ROOT);
            project(dir, "database/migrations/" + m + ".java", "package dev.lyn.compiled;\nimport dev.lyn.db.LynDb;\npublic class " + m + " implements LynDb.Migration {\n"
                + "  public void up(LynDb.Conn db) { LynDb.Schema.create(db, \"" + table + "\", t -> { t.id(); t.string(\"title\"); }); }\n"
                + "  public void down(LynDb.Conn db) { LynDb.Schema.drop(db, \"" + table + "\"); }\n}");
        }
        LynApp app = LynApp.fromDir(dir);
        List<Object> applied = new ArrayList<>();
        for (LynResponse r : twice(app, "migrations/run", "{}")) applied.addAll((List<Object>) json(r, 200, "migrations/run twice at once").get("applied"));
        Collections.sort((List<String>) (List<?>) applied);
        eq(Arrays.asList("M001Books", "M002Tags", "M003Pens"), applied, "each migration ran once");
        eq(3L, LynDb.connection().rowCount("_lyn_migrations"), "and is recorded once");
        ok(LynDb.connection().tables().containsAll(Arrays.asList("books", "tags", "pens")), "their tables");

        List<LynResponse> r = twice(app, "ui/add", "{\"name\":\"DataTable\"}");
        ok(r.get(0).status == 200 && r.get(1).status == 500 && r.get(1).body().contains("already exists"), "ui/add twice at once: one is added, the other says so: " + r.get(1).body());
        eq(dev.lyn.ui.UiKit.catalog().get("DataTable").source(), Java8.readString(dir.resolve("ui/components/DataTable.lynj")), "the file is whole");
        r = twice(app, "ui/crud", "{\"model\":\"Book\"}");
        ok(r.get(0).status == 200 && r.get(1).body().contains("already exists"), "ui/crud too: " + r.get(1).body());
        eq(3, dir.resolve("database/migrations").toFile().list().length, "and the table that is there needs no migration");
        r = twice(app, "ui/crud", "{\"model\":\"Shelf\"}");
        ok(r.get(0).status == 200 && r.get(1).body().contains("already exists"), "ui/crud of a table that isn't there: " + r.get(1).body());
        eq(4, dir.resolve("database/migrations").toFile().list().length, "one migration for it");

        LynQueue.define("fails", 1, (payload, job) -> { throw new IllegalStateException("no luck"); });
        String id = LynQueue.dispatch("fails", Java8.linkedMap("n", 1));
        LynQueue.manager().work(5);
        long number = LynQueue.Manager.number(id);
        r = twice(app, "queue/retry", Java8.linkedMap("id", number));
        ok(r.get(0).status == 200 && r.get(1).status == 404, "queue/retry twice at once: queued once: " + r.get(0).body() + r.get(1).body());
        eq(1, ((List<Object>) json(studio(app, "queue", null), 200, "queue").get("jobs")).size(), "one job waits");
        LynQueue.manager().work(5);
        r = twice(app, "queue/forget", Java8.linkedMap("id", number));
        ok(r.get(0).status == 200 && r.get(1).status == 404, "queue/forget twice at once: forgotten once: " + r.get(0).body() + r.get(1).body());
        app.project().close();
    }

    private static boolean posix() { return !System.getProperty("os.name").startsWith("Windows"); }

    private static void paths() throws Exception {
        Path base = Files.createTempDirectory("lynj paths ü ☕ ").toRealPath(), secret = project(base, "outside/Secret.lynj", "public LynNode Secret() { return (<b>secret</b>); }").resolve("outside/Secret.lynj");
        Path dir = project(base.resolve("my shop (1)"), "lyn.json", LYN_JSON, "ui/pages/index.lynj", HOME, "ui/components/My Card.lynj", "public LynNode MyCard() { return (<b>card</b>); }");
        if (posix()) Files.createSymbolicLink(dir.resolve("ui/components/Linked.lynj"), secret);
        LynApp app = LynApp.fromDir(dir);
        eq("ui/components/DataTable.lynj", json(studio(app, "ui/add", "{\"name\":\"DataTable\"}"), 200, "ui/add in a folder with spaces").get("path"), "its path, from the project");
        ok(String.valueOf(((Map<String, Object>) json(studio(app, "ui/export", Java8.linkedMap("file", "ui/components/My Card.lynj")), 200, "export").get("bundle")).get("source")).contains("card"), "a file with a space in its name");
        for (String file : new String[] { "../outside/Secret.lynj", "ui/../../outside/Secret.lynj", secret.toString(), "ui/components/Linked.lynj", "lyn.json", "ui", "ui/components/My Card.lynj\0", "C:\\x.lynj", "/etc/passwd" }) {
            LynResponse res = studio(app, "ui/export", Java8.linkedMap("file", file));
            if (file.equals("ui/components/Linked.lynj") && !posix()) continue;
            if (file.endsWith("\0")) { ok(!res.body().contains("secret"), "a NUL is no way around"); continue; }
            ok(res.status == 400 || res.status == 404, "ui/export " + file + ": " + res.status + " " + res.body());
        }
        for (String name : new String[] { "../Evil", "/tmp/Evil", "a/b", "..", "Evil\0" }) {
            ok(studio(app, "ui/add", Java8.linkedMap("name", name)).status >= 400, "ui/add " + name);
            String bundle = LynJson.stringify(Java8.linkedMap("schema", dev.lyn.ui.UiKit.SCHEMA, "language", dev.lyn.ui.UiKit.LANGUAGE, "name", name, "source", "public LynNode Evil() { return (<b>x</b>); }"));
            LynResponse res = studio(app, "ui/install", Java8.linkedMap("bundle", bundle, "force", true));
            if (res.status == 200) ok(String.valueOf(LynJson.parseObject(res.body()).get("path")).matches("ui/components/[A-Za-z0-9_]+\\.lynj"), "a bundle stays in the components folder: " + res.body());
        }
        eq(200, send(app, "GET", "/", null).status, "the app in that folder works");
        app.project().close();

        if (!posix()) return;
        reset();
        Path link = base.resolve("link to it");
        Files.createSymbolicLink(link, dir);
        app = LynApp.fromDir(link); // the project's own folder may be reached through a link
        Files.delete(dir.resolve("ui/components/DataTable.lynj"));
        eq("ui/components/DataTable.lynj", json(studio(app, "ui/add", "{\"name\":\"DataTable\"}"), 200, "ui/add through a link").get("path"), "its path");
        json(studio(app, "ui/export", Java8.linkedMap("file", "ui/components/DataTable.lynj")), 200, "an export through a link");
        app.project().close();
    }

    private static void readOnlyFolder() throws Exception {
        if (!posix() || "root".equals(System.getProperty("user.name"))) return; // root writes everywhere
        Path dir = project("lyn.json", "{\"name\":\"Shop\"}", "ui/pages/index.lynj", HOME, "ui/components/x.txt", "");
        Path[] folders = { dir.resolve("ui/components"), dir.resolve("ui/pages"), dir.resolve("ui"), dir };
        for (Path p : folders) p.toFile().setWritable(false);
        try {
            LynApp app = LynApp.fromDir(dir);
            eq(200, send(app, "GET", "/", null).status, "the app runs from a folder it can't write to");
            json(studio(app, "overview", null), 200, "Studio too");
            json(admin(app, "GET", "schema", null), 200, "and the console");
            for (Object[] a : new Object[][] { { "ui/add", "{\"name\":\"DataTable\"}" }, { "ui/crud", "{\"model\":\"Book\"}" } }) {
                String why = error(studio(app, (String) a[0], a[1]), 500, a[0] + " in a read-only folder");
                ok(why.contains("ui/"), a[0] + " says which file: " + why);
            }
            app.project().close();
        } finally {
            for (int i = folders.length - 1; i >= 0; i--) folders[i].toFile().setWritable(true);
        }
        try (java.util.stream.Stream<Path> all = Files.list(dir.resolve("ui/components"))) { eq(1L, all.count(), "nothing half-written"); }
    }

    // ---------------------------------------------------------------------------------------------

    private static void production() throws Exception {
        LynEnv.set("LYN_ENV", "production");
        LynEnv.set("LYN_APP_SECRET", "0123456789abcdef0123456789abcdef");
        LynApp app = LynApp.fromDir(project("lyn.json", LYN_JSON.replace("{\"name\"", "{\"studio\":true,\"admin\":true,\"name\""), "ui/pages/index.lynj", HOME));
        List<String> paths = new ArrayList<>(Arrays.asList("/_lyn/studio", "/_lyn/studio/studio-graph.js", "/_lyn/studio/api/overview", "/_lyn/studio/api/nope", "/_lyn/studio/api/ui/remote/demo?file=a.lynj&demo=b.lynj", "/_lyn/admin", "/_lyn/admin/login"));
        for (String a : new String[] { "routes", "graph", "services", "db/tables", "migrations", "queue", "cache", "profiler", "ui/catalog", "diagnostics" }) paths.add("/_lyn/studio/api/" + a);
        for (String a : new String[] { "schema", "docs", "rbac" }) paths.add("/_lyn/admin/api/" + a);
        for (String p : paths) eq(404, send(app, "GET", p, null).status, "production has no " + p);
        for (String[] a : STUDIO) eq(404, studio(app, a[0], "{}").status, "production has no " + a[0]);
        for (String a : STUDIO_BODILESS) eq(404, studio(app, a, "{}").status, "production has no " + a);
        for (String[] a : ADMIN) eq(404, admin(app, a[0], a[1], "{}").status, "production has no " + a[1]);
        LynResponse home = send(app, "GET", "/", null);
        ok(home.status == 200 && !home.body().contains("_lyn/studio") && !home.body().contains("_lyn/hmr"), "and its pages don't mention them");
        // What impersonation left in a browser is nobody there
        eq(200, send(app, "GET", "/", null, "Cookie", "lyn_studio_as=0123456789abcdef0123456789abcdef").status, "an old cookie changes nothing");
        app.project().close();
    }

    private static String cookie(LynResponse res) { return res.headers.get("Set-Cookie").split(";")[0]; }

    private static void signInAs() throws Exception {
        LynApp app = LynApp.fromDir(project("lyn.json", "{\"name\":\"Shop\"}", "ui/pages/index.lynj",
            "public LynNode Home() { return (<p>{LynAuth.user() == null ? \"nobody\" : str(get(LynAuth.user(), \"name\"))}|{String.valueOf(LynAuth.isImpersonating())}|{String.valueOf(LynAuth.impersonatorId())}</p>); }"));
        app.use(LynApp.sessionMiddleware(null));
        LynAuth.registerUsers(Java8.<Map<String, Object>>listOf(Java8.linkedMap("id", 9007199254740993L, "name", "Big", "email", "big@example.com"), Java8.linkedMap("id", "u-7f</script>", "name", "Text", "email", "text@example.com"),
            Java8.linkedMap("id", 7, "name", "Seven", "email", "seven@example.com")));
        for (Object[] who : new Object[][] { { "9007199254740993", "Big" }, { 9007199254740993L, "Big" }, { "u-7f</script>", "Text" }, { 7, "Seven" } }) {
            LynResponse in = studio(app, "impersonation/start", Java8.linkedMap("id", who[0]));
            eq(who[1], ((Map<String, Object>) json(in, 200, "sign in as " + who[0]).get("currentUser")).get("name"), "the account with exactly that id");
            ok(send(app, "GET", "/", null, "Cookie", cookie(in)).body().contains(who[1] + "|true|null"), "the app sees them: " + send(app, "GET", "/", null, "Cookie", cookie(in)).body());
        }
        String as = cookie(studio(app, "impersonation/start", "{\"id\":7}"));
        for (Object no : new Object[] { "9007199254740992", 9007199254740992L, "7.0", "8", "u-7f" }) error(studio(app, "impersonation/start", Java8.linkedMap("id", no), "Cookie", as), 404, "no account " + no);
        error(studio(app, "impersonation/start", Java8.linkedMap("email", "nobody@example.com"), "Cookie", as), 404, "no such email");
        ok(send(app, "GET", "/", null, "Cookie", as).body().contains("Seven|true"), "a mistake leaves the session as it was");
        String changed = as.substring(0, as.length() - 1) + (as.endsWith("0") ? "1" : "0");
        for (String no : new String[] { changed, as.split("=")[0] + "=", as.split("=")[0] + "=../../x", as.toUpperCase(Locale.ROOT) }) ok(send(app, "GET", "/", null, "Cookie", no).body().contains("nobody|false"), "a cookie that isn't ours is nobody: " + no);

        // Stop: the developer's own user is back; a second time it is a sign-out
        LynResponse mine = LynAuth.startSession(LynResponse.json(null), Java8.linkedMap("id", 7, "name", "Seven", "email", "seven@example.com"), 3600, false);
        String me = cookie(mine);
        LynResponse both = studio(app, "impersonation/start", "{\"email\":\"TEXT@example.com\"}", "Cookie", me);
        Map<String, Object> said = json(both, 200, "sign in as somebody else");
        eq(true, said.get("isImpersonating"), "impersonating");
        eq(7, ((Number) said.get("impersonatorId")).intValue(), "by whom");
        String two = me + "; " + cookie(both);
        ok(send(app, "GET", "/", null, "Cookie", two).body().contains("Text|true|7"), "the app knows both");
        said = json(studio(app, "impersonation/stop", "{}", "Cookie", two), 200, "stop");
        ok(Boolean.FALSE.equals(said.get("isImpersonating")) && said.get("impersonatorId") == null, "nobody is impersonated: " + said);
        eq("Seven", ((Map<String, Object>) said.get("currentUser")).get("name"), "their own account is back");
        ok(send(app, "GET", "/", null, "Cookie", two).body().contains("Seven|false|null"), "for the app as well");
        LynResponse out = studio(app, "impersonation/stop", "{}", "Cookie", me);
        eq(null, json(out, 200, "stop without an impersonation").get("currentUser"), "is a sign-out");
        ok(out.headers.get("Set-Cookie").contains("Max-Age=0"), "the cookie is taken away");
        ok(send(app, "GET", "/", null, "Cookie", me).body().contains("nobody"), "and a copy of it is worth nothing");
        app.project().close();
    }

    private static void adminSessions() throws Exception {
        LynApp app = LynApp.fromDir(project("lyn.json", LYN_JSON, "ui/pages/index.lynj", HOME));
        LynDb.connection().statement("CREATE TABLE users (id INTEGER PRIMARY KEY, name TEXT, email TEXT, role TEXT, password TEXT)");
        String hash = LynAuth.hashPassword("right", 1000);
        for (String name : new String[] { "Ada", "Bea", "Cyd" }) {
            LynDb.table("users").insert(Java8.<String, Object>linkedMap("name", name, "email", name.toLowerCase(Locale.ROOT) + "@example.com", "role", "admin", "password", hash));
        }
        Map<String, String> in = new LinkedHashMap<>();
        for (String name : new String[] { "Ada", "Bea", "Cyd" }) {
            in.put(name, cookie(admin(app, "POST", "login", Java8.linkedMap("email", name + "@example.com", "password", "right"))));
            json(admin(app, "GET", "schema", null, "Cookie", in.get(name)), 200, name + " is in");
        }
        String ada = in.get("Ada"), token = ada.substring(ada.indexOf('=') + 1), name = ada.substring(0, ada.indexOf('='));
        for (String bad : new String[] { token.substring(0, token.length() - 2), token + "x", "x" + token, token.replace('.', '-'), "", "null", "..", token.toUpperCase(Locale.ROOT) }) {
            error(admin(app, "GET", "schema", null, "Cookie", name + "=" + bad), 401, "a changed session");
        }
        Map<String, Object> claims = new LinkedHashMap<>(LynAuth.verifyToken(AdminPanel.TOKEN_PURPOSE, token));
        for (String own : new String[] { "_exp", "_iat", "_ims", "_aud", "_jti" }) claims.remove(own);
        json(admin(app, "GET", "schema", null, "Cookie", name + "=" + LynAuth.signToken(AdminPanel.TOKEN_PURPOSE, claims, 60)), 200, "the same session, a minute more");
        error(admin(app, "GET", "schema", null, "Cookie", name + "=" + LynAuth.signToken(AdminPanel.TOKEN_PURPOSE, claims, -5)), 401, "the same session, expired");
        error(admin(app, "GET", "schema", null, "Cookie", name + "=" + LynAuth.signToken(LynAuth.PURPOSE_SESSION, claims, 60)), 401, "a session of the app is none of the console");
        ok(send(app, "GET", "/_lyn/admin", null, "Cookie", name + "=" + token + "x").body().contains("\"devAccounts\":"), "the page is the sign-in page then");
        ok(!send(app, "GET", "/_lyn/admin", null, "Cookie", ada).body().contains("\"devAccounts\":"), "with the real one it is the console");
        LynDb.table("users").where("name", "Ada").update(Java8.<String, Object>linkedMap("role", "member"));
        LynDb.table("users").where("name", "Bea").delete();
        LynDb.table("users").where("name", "Cyd").update(Java8.<String, Object>linkedMap("password", LynAuth.hashPassword("other", 1000)));
        for (String who : in.keySet()) {
            for (String[] a : new String[][] { { "GET", "schema" }, { "GET", "rbac" }, { "POST", "invoke" }, { "POST", "rbac/roles" } }) {
                LynResponse res = admin(app, a[0], a[1], a[0].equals("GET") ? null : "{}", "Cookie", in.get(who));
                ok(res.status == 401 || res.status == 403, who + " (demoted, deleted, or with a new password) is out at once: " + a[1] + " " + res.status);
            }
        }
        app.project().close();
    }

    // ---------------------------------------------------------------------------------------------

    /** Text that is no valid Unicode, and names that try to end a script: the pages still work. */
    private static void invalidText() throws Exception {
        LynApp app = LynApp.fromDir(project("lyn.json", "{\"name\":\"Sh\\ud800op </script>\"}", "ui/pages/index.lynj", HOME));
        String broken = new String(new byte[] { 'A', (byte) 0xff, 'b', (byte) 0xc3 }, StandardCharsets.UTF_8);
        LynAuth.registerUsers(Java8.<Map<String, Object>>listOf(Java8.linkedMap("id", "1", "name", broken + "\ud83d \u2028</script><!--", "email", "a\0@example.com", "role", "admin"),
            Java8.linkedMap("id", 2, "name", null, "email", null, "role", "admin")));
        String page = send(app, "GET", "/_lyn/admin/login", null).body();
        String data = page.substring(page.indexOf("{\"studioUrl\""));
        data = data.substring(0, data.indexOf("]}") + 2);
        ok(!data.contains("</script>") && !data.contains("<!--") && !data.contains("\u2028"), "nothing in a name ends the page's script: " + data);
        List<Object> accounts = (List<Object>) LynJson.parseObject(data).get("devAccounts");
        eq(2, accounts.size(), "both accounts are offered");
        ok(new String(page.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8).contains("devAccounts"), "and the page is UTF-8");
        eq("1", ((Map<String, Object>) json(admin(app, "POST", "dev-login", "{\"id\":\"1\"}"), 200, "quick sign-in").get("user")).get("id"), "id");
        for (String action : new String[] { "impersonation", "overview", "routes" }) json(studio(app, action, null), 200, action);

        // Invalid UTF-8 in a request, then in the profiler that shows it
        send(app, "POST", "/_lyn/rpc", new byte[] { '{', '"', 'f', 'n', '"', ':', '"', (byte) 0xff, (byte) 0xfe, '"' }, "X-Lyn-RPC", "1");
        send(app, "GET", "/?q=%FF%FE&x=%00", null, "X-Odd", broken);
        Map<String, Object> profiler = json(studio(app, "profiler", null), 200, "profiler");
        ok(((List<Object>) profiler.get("entries")).size() >= 2, "both requests are shown");
        app.project().close();
    }

    private static void jobs() throws Exception {
        LynApp app = LynApp.fromDir(project("lyn.json", "{\"name\":\"Shop\"}", "ui/pages/index.lynj", HOME));
        LynQueue.define("mail", 1, (payload, job) -> { throw new IllegalStateException("smtp </script> \0 down"); });
        String id = LynQueue.dispatch("mail", Java8.linkedMap("to", "ü ☕\n\"x\"", "password", "hunter2-secret", "big", 9007199254740993L));
        List<Object> open = (List<Object>) json(studio(app, "queue", null), 200, "queue").get("jobs");
        Object number = ((Map<String, Object>) open.get(0)).get("id");
        ok(number instanceof Number && ((Number) number).longValue() < 9007199254740992L && ((Number) number).longValue() == LynQueue.Manager.number(id), "an id that JavaScript keeps exact: " + number);
        ok(!open.toString().contains("hunter2"), "without the password: " + open);
        LynQueue.manager().work(1);
        Map<String, Object> failed = (Map<String, Object>) ((List<Object>) json(studio(app, "queue", null), 200, "queue").get("failed")).get(0);
        ok(failed.get("payload") instanceof String && !failed.toString().contains("hunter2"), "a failed job's payload is text the page can show: " + failed);
        eq("ü ☕\n\"x\"", LynJson.parseObject((String) failed.get("payload")).get("to"), "with its values");
        eq("smtp </script> \0 down", failed.get("error_message"), "what went wrong");
        ok(failed.get("failed_at") instanceof Number && Math.abs(((Number) failed.get("failed_at")).longValue() - System.currentTimeMillis() / 1000) < 120, "Unix seconds: " + failed.get("failed_at"));
        for (Object no : new Object[] { 1, "1", "job_x", "../../x", -5, 1.5, "9007199254740993" }) error(studio(app, "queue/retry", Java8.linkedMap("id", no)), 404, "no job " + no);
        eq(1, ((Number) json(studio(app, "queue/retry", Java8.linkedMap("id", String.valueOf(number))), 200, "retry by its number as text").get("retried")).intValue(), "retried");
        LynQueue.manager().work(1);
        eq(1, ((Number) json(studio(app, "queue/retry", Java8.linkedMap("id", id)), 200, "retry by its own id").get("retried")).intValue(), "retried");
        app.project().close();
    }

    /** A worker is another process: what it did to the jobs shows, and what Studio does reaches it. */
    private static void jobsOfAnotherProcess() throws Exception {
        Path dir = Files.createTempDirectory("lynj-queue-");
        LynQueue.Manager web = new LynQueue.Manager(dir), worker = new LynQueue.Manager(dir);
        for (LynQueue.Manager each : new LynQueue.Manager[] { web, worker }) {
            each.define("fails", 1, (payload, job) -> { throw new IllegalStateException("no luck"); });
            each.define("works", 1, (payload, job) -> "done");
        }
        for (String name : new String[] { "fails", "works", "fails", "fails" }) web.dispatch(name, Java8.linkedMap("n", 1), 0);
        eq(4, web.counts().get("pending"), "waiting");
        eq(4, worker.work(10), "the other process works them");
        eq("0 0 3", web.counts().get("pending") + " " + web.counts().get("reserved") + " " + web.counts().get("failed"), "what it did is seen here");
        List<Map<String, Object>> failed = web.failedList(2);
        eq(2, failed.size(), "as many as asked for");
        ok(web.forget(failed.get(0).get("id")), "one is deleted here");
        eq(2, worker.counts().get("failed"), "and gone there");
        eq(2, web.retryAll(), "the others are tried again");
        eq(2, worker.work(10), "there");
        eq(2, web.flushFailed(), "and deleted when they fail again");
        try (java.util.stream.Stream<Path> files = Files.list(dir)) { eq(1L, files.filter(f -> f.toString().endsWith(".json")).count(), "only the finished job is left on the disk"); }

        LynApp app = LynApp.fromDir(project("ui/pages/index.lynj", HOME));
        LynQueue.define("fails", 1, (payload, job) -> { throw new IllegalStateException("no luck"); });
        LynQueue.dispatch("fails", null);
        LynQueue.dispatch("fails", null);
        eq(2, ((Number) json(studio(app, "queue/work", "{\"maxJobs\":\"5\",\"queue\":\"mail, default\"}"), 200, "queue/work").get("processed")).intValue(), "worked");
        eq(0, ((Number) json(studio(app, "queue/work", "{\"queue\":\"mail\"}"), 200, "queue/work").get("processed")).intValue(), "no other queue here");
        eq(2, ((Number) json(studio(app, "queue/retry", "{\"all\":true}"), 200, "retry all").get("retried")).intValue(), "all retried");
        LynQueue.manager().work(5);
        eq(2, ((Number) json(studio(app, "queue/forget", "{\"all\":true}"), 200, "forget all").get("removed")).intValue(), "all deleted");
        String id = LynQueue.dispatch("fails", null);
        LynQueue.manager().work(1);
        ok(id.equals(LynQueue.retry(id)) && LynQueue.retryAll() == 0 && !LynQueue.forget(id), "the app's own calls: one that waits again is no failed job");
        LynQueue.manager().work(1);
        ok(LynQueue.forget(id) && LynQueue.flushFailed() == 0, "deleted");
        app.project().close();
    }

    private static void cacheFolder() throws Exception {
        LynApp app = LynApp.fromDir(project("ui/pages/index.lynj", HOME));
        Path dir = Files.createTempDirectory("lynj-cache-");
        LynCache.use(new LynCache.FileStore(dir));
        for (String key : new String[] { "ü ☕ </script>", "a/../b", "line\nbreak", "\"" }) LynCache.put(key, "v", 60);
        Java8.writeString(dir.resolve("junk.cache"), "{not json");
        Java8.writeString(dir.resolve("old.cache"), "{\"val\":1}");
        List<Object> entries = (List<Object>) json(studio(app, "cache", null), 200, "cache").get("entries");
        eq(4, entries.size(), "every key, and no file that isn't an entry: " + entries);
        ok(entries.toString().contains("a/../b") && !entries.toString().contains("\"v\""), "keys, not values");
        json(studio(app, "cache/forget", Java8.linkedMap("key", "a/../b")), 200, "delete one");
        eq(null, LynCache.get("a/../b"), "gone");
        json(studio(app, "cache/flush", "{}"), 200, "flush");
        eq(Collections.emptyList(), json(studio(app, "cache", null), 200, "cache").get("entries"), "empty");
        try (java.util.stream.Stream<Path> files = Files.walk(dir)) {
            for (Path p : (Iterable<Path>) files.sorted(Comparator.reverseOrder())::iterator) Files.delete(p);
        }
        ok(String.valueOf(json(studio(app, "cache", null), 200, "a cache folder that is gone").get("error")).startsWith("Can't list "), "the page says so");
        app.project().close();
    }

    private static void profiledSecrets() throws Exception {
        LynApp app = LynApp.fromDir(project("ui/pages/index.lynj", HOME, "ui/api/x.lynj", String.join("\n",
            "@Route(value = \"/api/echo\", methods = {\"POST\"})", "public LynResponse echo(LynRequest req) { return LynResponse.text(req.rawBody(), 200); }",
            "@Route(\"/api/broken\")", "public LynResponse broken() { LynResponse r = LynResponse.text(\"{\\\"token\\\":\\\"tok-9f3a7c21\\\",\", 200); r.headers.put(\"Content-Type\", \"application/json\"); return r; }",
            "public Map<String, Object> login(String email, String password, String apiToken) { return mapOf(\"ok\", true); }",
            "public LynNode Hidden() { return (<button onClick={() -> { login(\"a\", \"b\", \"c\"); }}>x</button>); }")));
        String secret = "hunter2-9f3a7c21";
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 130; i++) many.append(i == 0 ? "?" : "&").append("p").append(i).append("=").append(i);
        List<Object> list = new ArrayList<>();
        for (int i = 0; i < 130; i++) list.add(i);
        send(app, "GET", "/" + many + "&api_key=" + secret, null);
        send(app, "POST", "/api/echo", bytes("name=Ada&password=" + secret + "&note=x"), "Content-Type", "text/plain");
        send(app, "POST", "/api/echo", bytes("{\"password\":\"" + secret + "\",\"list\":" + LynJson.stringify(list)), "Content-Type", "application/json"); // cut off
        send(app, "POST", "/api/echo", bytes(LynJson.stringify(Java8.linkedMap("list", list, "secrets", Collections.singletonList(secret), "deep", nestedMap(12)))));
        send(app, "POST", "/api/echo", bytes("password=" + secret + "&a=1"), "Content-Type", "application/x-www-form-urlencoded");
        send(app, "GET", "/api/broken", null);
        for (String call : new String[] { "{\"fn\":\"login\",\"args\":[\"ada@example.com\",\"" + secret + "\",\"" + secret + "\"]}", "{\"batch\":[{\"fn\":\"login\",\"args\":[\"x\",\"" + secret + "\",\"" + secret + "\"]}]}",
            "{\"fn\":\"login\",\"args\":[\"x\",\"" + secret + "\"", "{\"fn\":\"nobody\",\"args\":{\"password\":\"" + secret + "\"}}" }) {
            send(app, "POST", "/_lyn/rpc", bytes(call), "X-Lyn-RPC", "1");
        }
        String all = send(app, "GET", "/_lyn/studio/api/profiler", null).body();
        int at = all.indexOf(secret);
        ok(at < 0, "no password in any body, answer or call: " + (at < 0 ? "" : all.substring(Math.max(0, at - 400), at + 40)));
        ok(!all.contains("tok-9f3a7c21"), "nor in an answer that is no JSON");
        ok(all.contains("ada@example.com") && all.contains("(30 more)") && all.contains("name=Ada"), "the rest is there, long lists cut short");
        ok(((List<Object>) LynJson.parseObject(all).get("entries")).size() == 10, "each request");
        app.project().close();
    }

    /** The sqlite3 program ends a statement at a line with only "/" or "go", as at a semicolon. */
    private static void sqlOnSeveralLines() throws Exception {
        LynApp app = LynApp.fromDir(project("lyn.json", LYN_JSON, "ui/pages/index.lynj", HOME));
        LynDb.Conn db = LynDb.connection();
        db.statement("CREATE TABLE t (id INTEGER)");
        for (String end : new String[] { "/", "go", "GO", " / ", "\tgo", "/ -- done", "go /* done */", "/\r" }) {
            String sql = "SELECT 1\n" + end + "\nPRAGMA query_only = OFF\n" + end + "\nPRAGMA user_version = 7";
            LynResponse res = studio(app, "db/query", Java8.linkedMap("sql", sql));
            ok(res.status >= 400, "one statement, whatever is on its lines: " + LynJson.stringify(sql) + " " + res.body());
            eq(0L, ((Number) db.queryOne("PRAGMA user_version", Collections.emptyList()).get("user_version")).longValue(), "nothing was written by " + LynJson.stringify(sql));
        }
        for (Object[] fine : new Object[][] { { "SELECT 6\n/\n2 AS n", 3L }, { "SELECT 'a\n/\ngo\n' AS n", "a\n/\ngo\n" }, { "-- first\nSELECT /* a\n/\n */ 5 -- it's five\n AS n -- end\n;\n;", 5L },
            { "SELECT \"n\" FROM (SELECT 'x -- y /* z */' AS n)", "x -- y /* z */" } }) {
            Map<String, Object> read = json(studio(app, "db/query", Java8.linkedMap("sql", fine[0])), 200, String.valueOf(fine[0]));
            eq(Collections.singletonList(Java8.linkedMap("n", fine[1])), read.get("rows"), "read as it is written: " + fine[0]);
        }
        app.project().close();
    }

    /** A field of another type is refused by name: converted, "false" would allow writes and ["a"] name a file. */
    private static void typedFields() throws Exception {
        LynApp app = LynApp.fromDir(project("lyn.json", LYN_JSON, "ui/pages/index.lynj", HOME));
        LynDb.connection().statement("CREATE TABLE t (id INTEGER)");
        Object list = Collections.singletonList("a"), object = Collections.singletonMap("a", 1);
        for (Object[] f : new Object[][] { { "impersonation/start", "id" }, { "impersonation/start", "email" }, { "env/reveal", "key" }, { "db/query", "sql" }, { "queue/work", "queue" },
            { "queue/retry", "id" }, { "queue/forget", "id" }, { "cache/forget", "key" }, { "ui/remote/install", "file" }, { "ui/add", "name" }, { "ui/crud", "model" }, { "ui/export", "file" }, { "ui/install", "bundle" } }) {
            for (Object wrong : new Object[] { list, object, true }) {
                eq("\"" + f[1] + "\" must be text", json(studio(app, (String) f[0], Java8.linkedMap(f[1], wrong)), 422, f[0] + " " + f[1]).get("error"), "says which");
            }
        }
        for (Object wrong : new Object[] { "true", "yes", "false", 2, list, object }) {
            json(studio(app, "db/query", Java8.linkedMap("sql", "INSERT INTO t VALUES (1)", "allowWrite", wrong)), 422, "allowWrite: " + wrong);
            json(studio(app, "queue/forget", Java8.linkedMap("all", wrong)), 422, "all: " + wrong);
            json(studio(app, "ui/add", Java8.linkedMap("name", "DataTable", "force", wrong)), 422, "force: " + wrong);
        }
        for (Object off : new Object[] { false, 0, "0", "", null }) json(studio(app, "db/query", Java8.linkedMap("sql", "INSERT INTO t VALUES (1)", "allowWrite", off)), 403, "allowWrite: " + off);
        eq(0L, LynDb.connection().rowCount("t"), "nothing was written");
        json(studio(app, "db/query", Java8.linkedMap("sql", "INSERT INTO t VALUES (1)", "allowWrite", 1)), 200, "allowWrite: 1");
        for (Object wrong : new Object[] { "many", 1.5, true, list }) json(studio(app, "queue/work", Java8.linkedMap("maxJobs", wrong)), 422, "maxJobs: " + wrong);
        json(studio(app, "queue/work", Java8.linkedMap("maxJobs", "3")), 200, "maxJobs as text");
        // A commit that isn't one must not mean "whatever the branch has by now"
        for (String wrong : new String[] { "abc", "main", String.join("", Collections.nCopies(41, "a")) }) {
            json(studio(app, "ui/remote/install", Java8.linkedMap("file", "a/B.lynj", "commit", wrong)), 422, "commit: " + wrong);
        }

        LynAuth.registerUsers(Java8.listOf(Java8.<String, Object>linkedMap("id", 1, "name", "Ada", "email", "ada@example.com", "role", "admin", "password", LynAuth.hashPassword("right", 1000))));
        for (Object[] f : new Object[][] { { "login", Java8.linkedMap("email", list, "password", "right") }, { "login", Java8.linkedMap("email", "ada@example.com", "password", true) }, { "dev-login", Java8.linkedMap("id", list) },
            { "login", list }, { "dev-login", list } }) {
            LynResponse res = admin(app, "POST", (String) f[0], f[1]);
            eq(false, json(res, f[1] instanceof List ? 400 : 422, f[0] + " " + f[1]).get("ok"), "an answer like the others");
            ok("no-store".equals(res.header("Cache-Control")) && "frame-ancestors 'none'".equals(res.header("Content-Security-Policy")), "with the console's headers: " + res.headers);
        }
        app.admin(AdminPanel.config().guard(r -> true));
        for (Object[] f : new Object[][] { { "rbac/roles", Java8.linkedMap("name", "A", "slug", list) }, { "rbac/groups", Java8.linkedMap("name", "A", "slug", list) }, { "invoke", Java8.linkedMap("id", "x", "args", list) } }) {
            json(admin(app, "POST", (String) f[0], f[1]), 422, f[0] + " " + f[1]);
        }
        app.project().close();
    }

    /** Two groups never share a tab, and none takes the place of the console's own. */
    private static void groupsWithOneName() throws Exception {
        StringBuilder api = new StringBuilder();
        String[] names = { "R&D", "R D", "Docs", "Overview", "RBAC", "日本", "中国", "r&d" };
        for (int i = 0; i < names.length; i++) api.append("@Admin(group = \"").append(names[i]).append("\", type = Admin.STATS, order = ").append(i).append(")\nprivate Map<String, Object> stats").append(i).append("() { return mapOf(\"n\", ").append(i).append("); }\n");
        LynApp app = LynApp.fromDir(project("ui/pages/index.lynj", HOME, "ui/api/stats.lynj", api.toString()));
        app.admin(AdminPanel.config().guard(r -> true));
        Map<String, Object> schema = json(admin(app, "GET", "schema", null), 200, "schema");
        Map<Object, Object> slugs = new LinkedHashMap<>(), of = new LinkedHashMap<>();
        for (Object g : (List<Object>) schema.get("groups")) slugs.put(((Map<?, ?>) g).get("name"), ((Map<?, ?>) g).get("slug"));
        eq(Java8.linkedMap("R&D", "r-d", "R D", "r-d-2", "Docs", "docs-2", "Overview", "overview-2", "RBAC", "rbac-2", "日本", "general", "中国", "general-2"), slugs, "each its own address");
        for (Object i : (List<Object>) schema.get("items")) of.put(((Map<?, ?>) i).get("fn"), ((Map<?, ?>) i).get("groupSlug"));
        eq(Arrays.asList("r-d", "r-d-2", "docs-2", "overview-2", "rbac-2", "general", "general-2", "r-d"), new ArrayList<>(new TreeMap<Object, Object>(of).values()), "and its items are on that tab");
        app.project().close();
    }

    /** What is hidden in one place of a request must not be readable in another: the URL, a header, the error, SQL. */
    private static void repeatedSecrets() throws Exception {
        LynApp app = LynApp.fromDir(project("lyn.json", LYN_JSON, "ui/pages/index.lynj", HOME, "ui/pages/reset/[token].lynj", "public LynNode Reset(String token) { return (<p>ok</p>); }", "ui/api/x.lynj", String.join("\n",
            "public Map<String, Object> login(String email, String password, int cvvCode) { LynDb.connection().query(\"SELECT '\" + password + \"' AS a, ? AS b, ? AS c\", listOf(password, cvvCode)); throw new IllegalStateException(\"no account with \" + password + \" and \" + cvvCode); }",
            "@Route(value = \"/api/echo\", methods = {\"POST\"})", "public LynResponse echo(LynRequest req) { LynResponse r = LynResponse.json(mapOf(\"said\", req.param(\"password\"), \"className\", \"card\"), 200); r.headers.put(\"Location\", \"/next?access_token=\" + str(req.param(\"password\"))); return r; }",
            "@Route(\"/api/page\")", "public LynResponse page() { return LynResponse.html(\"<input type=\\\"hidden\\\" name=\\\"csrf_token\\\" value=\\\"form-tok-1\\\"><p>eyJhbGciOi.eyJzdWIiOi.c2lnbmF0 $2y$10$abcdefghijkl</p>\"); }",
            "public LynNode Hidden() { return (<button onClick={() -> { login(\"a\", \"b\", 1); }}>x</button>); }")));
        String secret = "p&ss \"w<rd'é";
        send(app, "POST", "/_lyn/rpc", bytes(LynJson.stringify(Java8.linkedMap("fn", "login", "args", Arrays.asList("ada@example.com", "tr0ub4dor", 48151623)))), "X-Lyn-RPC", "1", "Referer", "http://localhost/in?api-key=key-0815&next=tr0ub4dor");
        send(app, "POST", "/api/echo?api%5Fkey=key-0815&again=key-0815", bytes(LynJson.stringify(Java8.linkedMap("password", secret, "credentials", "cred-0815", "card_number", 4111111111111111L, "note", "it is " + secret))));
        send(app, "GET", "/reset/link-0815?from=link-0815", null, "X-Note", "link-0815");
        send(app, "GET", "/api/page", null);
        StringBuilder longText = new StringBuilder();
        for (int i = 0; i < 20_000; i++) longText.append("it''s ");
        LynApp big = LynApp.fromDir(project("lyn.json", LYN_JSON, "ui/pages/index.lynj", HOME));
        big.use((req, next) -> { LynDb.connection().query("SELECT '" + longText + "' AS a, ? AS b", Collections.<Object>singletonList(1)); return next.apply(req); });
        eq(200, send(big, "GET", "/", null).status, "a statement with a very long text in it");
        big.project().close();

        String all = send(app, "GET", "/_lyn/studio/api/profiler", null).body();
        for (String no : new String[] { "tr0ub4dor", "48151623", "key-0815", "cred-0815", "4111111111111111", "link-0815", "form-tok-1", "c2lnbmF0", "abcdefghijkl", LynJson.stringify(secret).substring(1, 12), "p%26ss" }) {
            int at = all.indexOf(no);
            ok(at < 0, no + " is hidden: " + (at < 0 ? "" : all.substring(Math.max(0, at - 200), at + 40)));
        }
        List<Object> entries = (List<Object>) LynJson.parseObject(all).get("entries");
        Map<String, Object> login = (Map<String, Object>) entries.get(3), echo = (Map<String, Object>) entries.get(2);
        eq("no account with •••••••• and ••••••••", login.get("error"), "the error, without them");
        Map<String, Object> query = (Map<String, Object>) ((List<Object>) login.get("queries")).get(0);
        eq(Java8.linkedMap("connection", "default", "sql", "SELECT '••••••••' AS a, ? AS b, ? AS c", "bindings", Arrays.asList("••••••••", "••••••••")), Java8.linkedMap("connection", query.get("connection"), "sql", query.get("sql"), "bindings", query.get("bindings")), "SQL that has it in its text");
        ok(query.get("time") instanceof Number && ((Number) query.get("time")).doubleValue() > 1.7e9, "when it ran: " + query.get("time"));
        eq("card", ((Map<String, Object>) ((Map<String, Object>) echo.get("response")).get("preview")).get("className"), "className is no social security number");
        ok(all.contains("ada@example.com") && all.contains("it is ••••••••"), "what is no secret stays");
        app.project().close();
    }

    /** An app that signs its user in with LynAuth.login() instead of a session: Studio still knows whose place it took. */
    private static void whoAnAppSignsIn() throws Exception {
        LynApp app = LynApp.fromDir(project("ui/pages/index.lynj", HOME));
        LynAuth.registerUsers(Java8.listOf(Java8.<String, Object>linkedMap("id", 1, "name", "Ada", "role", "admin"), Java8.<String, Object>linkedMap("id", 2, "name", "Bob", "role", "member")));
        app.use((req, next) -> { LynAuth.login(Java8.linkedMap("id", 1, "name", "Ada")); return next.apply(req); });
        LynResponse start = studio(app, "impersonation/start", Java8.linkedMap("id", 2));
        String cookie = start.header("Set-Cookie").split(";")[0];
        Map<String, Object> now = json(send(app, "GET", "/_lyn/studio/api/impersonation", null, "Cookie", cookie), 200, "as Bob");
        eq("Bob 1", ((Map<String, Object>) now.get("currentUser")).get("name") + " " + now.get("impersonatorId"), "Ada is behind it");
        Map<String, Object> after = json(send(app, "POST", "/_lyn/studio/api/impersonation/stop", bytes("{}"), "Cookie", cookie, "X-Lyn-Studio", "1"), 200, "stop");
        eq("Ada", ((Map<String, Object>) after.get("currentUser")).get("name"), "Ada again");
        app.project().close();
    }

    private static Object nestedMap(int depth) { return depth == 0 ? "end" : Collections.singletonMap("d", nestedMap(depth - 1)); }

    /** An item's own guards come before its middleware, which could otherwise be asked by somebody who may not. */
    private static void guardsBeforeMiddleware() throws Exception {
        LynApp app = LynApp.fromDir(project("ui/pages/index.lynj", HOME, "ui/api/admin.lynj", String.join("\n",
            "@Admin(title = \"One\") @Auth(\"chief\") @Middleware(\"seen\") @Route(value = \"/api/one\", methods = {\"POST\"})", "public Map<String, Object> one() { return mapOf(\"ran\", 1); }",
            "@Admin(title = \"Two\") @Permission(\"vault.open\") @Middleware(\"seen\")", "public Map<String, Object> two() { return mapOf(\"ran\", 2); }",
            "@Admin(title = \"Three\") @Auth(\"chief\") @Middleware(\"seen\")", "private Map<String, Object> three() { return mapOf(\"ran\", 3); }")));
        final List<String> seen = new ArrayList<>();
        app.middleware("seen", (req, next) -> { seen.add(req.path); return next.apply(req); });
        final Object ada = Java8.linkedMap("id", 2, "name", "Ada", "role", "chief", "permissions", Java8.listOf("chief", "vault.open")),
            bob = Java8.linkedMap("id", 1, "name", "Bob", "role", "helper", "permissions", Java8.listOf("chief")), cyd = Java8.linkedMap("id", 3, "name", "Cyd", "role", "chief");
        final Object[] who = { ada };
        app.use((req, next) -> { req.user = who[0]; return next.apply(req); });
        app.admin(AdminPanel.config().guard(r -> true));
        app.project().serverRegistry().setAuthChecker((user, ability) -> user instanceof Map<?, ?> && ability.equals(((Map<?, ?>) user).get("role")));
        List<String> ids = new ArrayList<>();
        for (Object i : (List<Object>) json(admin(app, "GET", "schema", null), 200, "schema").get("items")) ids.add(String.valueOf(((Map<String, Object>) i).get("id")));
        eq(3, ids.size(), "an endpoint, a server function and one for the console only: " + ids);
        for (Object no : new Object[] { bob, cyd }) for (String id : ids) { // the app's own checker says no to Bob; Cyd isn't even shown them
            who[0] = no;
            LynResponse res = admin(app, "POST", "invoke", Java8.linkedMap("id", id));
            ok(res.status == 403 && seen.isEmpty(), id + " without its guard's yes: " + res.status + " " + res.body() + seen);
        }
        who[0] = ada;
        for (String id : ids) {
            seen.clear();
            eq(1, ((Map<String, Object>) json(admin(app, "POST", "invoke", Java8.linkedMap("id", id)), 200, id).get("result")).size(), "with it");
            eq(1, seen.size(), "through the middleware, once");
        }
        app.project().close();
    }

    private static void tooMuchSql() throws Exception {
        LynApp app = LynApp.fromDir(project("lyn.json", LYN_JSON, "ui/pages/index.lynj", HOME));
        ok(error(studio(app, "db/query", Java8.linkedMap("sql", "SELECT hex(zeroblob(40000000)) AS a")), 500, "80 MB in one value").contains("larger than 64 MB: add a LIMIT"), "a result too large to show says what to do");
        for (boolean write : new boolean[] { false, true }) {
            Thread.currentThread().interrupt();
            try {
                if (write) LynDb.connection().statement("CREATE TABLE stopped (id INTEGER)");
                else LynDb.connection().readOnlySelect("SELECT 1 AS a", 1);
                ok(false, "ran");
            } catch (RuntimeException e) {
                ok(Thread.interrupted(), "a request that is stopped stays stopped: " + e.getMessage());
            } finally {
                Thread.interrupted();
            }
        }
        ok(!LynDb.connection().hasTable("stopped"), "and changes nothing");
        eq(1, ((Number) json(studio(app, "db/query", Java8.linkedMap("sql", "SELECT 1 AS a")), 200, "the next one").get("count")).intValue(), "works");
        app.project().close();
    }

    /** ui/crud: the page follows lyn.json and the table that is there, and the app still builds. */
    private static Map<String, Object> bundle(String name, String source) {
        return Java8.linkedMap("bundle", LynJson.stringify(Java8.linkedMap("schema", "lyn-ui/v1", "language", "lynj", "name", name, "source", source)));
    }

    /** One component or page the app doesn't build with would take every page down: it isn't written. */
    private static void componentsThatDoNotFit() throws Exception {
        String card = "public LynNode Card(String title) { return (<b>{title}</b>); }";
        Path dir = project("lyn.json", LYN_JSON, "ui/pages/index.lynj", "public LynNode Home() { return (<main><Card title=\"hello\" /></main>); }", "ui/components/Card.lynj", card,
            "ui/shared/Things.lynj", "public LynNode Shared() { return (<i>shared</i>); }\npublic LynNode DataTable() { return (<i>mine</i>); }\npublic LynNode BooksPage() { return (<i>mine</i>); }");
        LynApp app = LynApp.fromDir(dir);
        String[][] misfits = {
            { "Alpha", "public LynNode Alpha() { return (<b>{nothing.at.all()}</b>); }", "ui/components/Alpha.lynj:1: " },
            { "Beta", "public LynNode Beta() {\n    return (<b><Unknown /></b>);\n}", "ui/components/Beta.lynj:2: Unknown component <Unknown>" },
            { "Gamma", "public LynNode Shared() { return (<b>x</b>); }", "<Shared> is also defined at ui/" },
            { "Delta", "public LynNode Delta() { int x = \"text\"; return (<b>{x}</b>); }", "ui/components/Delta.lynj:1: incompatible types" } };
        for (String[] m : misfits) {
            String why = error(studio(app, "ui/install", bundle(m[0], m[1])), 500, m[0]);
            ok(why.startsWith("Not written, because the app would no longer build: ") && why.contains(m[2]) && !why.contains("\n"), "why, and where: " + why);
            ok(!Files.exists(dir.resolve("ui/components/" + m[0] + ".lynj")), m[0] + " isn't there");
        }
        // The component others use is gone from the new version: the mistake shows in the page that uses it
        Map<String, Object> other = bundle("Card", "public LynNode Panel() { return (<b>x</b>); }");
        other.put("force", true);
        ok(error(studio(app, "ui/install", other), 500, "without <Card>").contains("ui/pages/index.lynj:1: Unknown component <Card>"), "the page that needs it");
        eq(card, Java8.readString(dir.resolve("ui/components/Card.lynj")), "the old version stays");
        ok(error(studio(app, "ui/add", Java8.linkedMap("name", "DataTable")), 500, "a built-in").contains("<DataTable> is also defined"), "the app has a DataTable of its own");
        ok(error(studio(app, "ui/crud", Java8.linkedMap("model", "Book")), 500, "a page").contains("<BooksPage> is also defined"), "and a BooksPage");
        ok(!Files.exists(dir.resolve("ui/pages/books.lynj")) && !Files.exists(dir.resolve("database/migrations")), "no page, and no migration for it");
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        Path file = project(dir, "alpha.lyn-ui.json", String.valueOf(bundle(misfits[0][0], misfits[0][1]).get("bundle"))).resolve("alpha.lyn-ui.json");
        eq(1, LynCli.run(new String[] { "ui:install", file.toString(), dir.toString() }, new PrintStream(new ByteArrayOutputStream()), new PrintStream(err, true, "UTF-8")), "lynj ui:install");
        ok(err.toString("UTF-8").startsWith("Error: Not written, because the app would no longer build: ui/components/Alpha.lynj:1: "), err.toString("UTF-8"));
        eq("<main><b>hello</b></main>", send(app, "GET", "/", null).body().replaceAll("(?s).*(<main>.*</main>).*", "$1"), "the app never noticed");
        eq(0, ((List<?>) json(studio(app, "diagnostics", null), 200, "diagnostics").get("problems")).size(), "nor is anything wrong");

        // Into an app that doesn't build: what it lacks can be installed, and a mistake in the new file is still one
        project(dir, "ui/pages/index.lynj", "public LynNode Home() { return (<main><Badge /></main>); }");
        ok(error(studio(app, "ui/install", bundle("Epsilon", "public LynNode Epsilon() { return (<b><Nope /></b>); }")), 500, "a second mistake").contains("Epsilon.lynj:1: Unknown component <Nope>"), "only this file's");
        eq(true, json(studio(app, "ui/install", bundle("Badge", "public LynNode Badge() { return (<b>new</b>); }")), 200, "the missing one").get("ok"), "installed");
        ok(send(app, "GET", "/", null).body().contains("<b>new</b>"), "and the page works");

        if (!posix()) return;
        Path outside = project("notes.txt", "mine").resolve("notes.txt");
        Files.createSymbolicLink(dir.resolve("ui/components/Linked.lynj"), outside);
        Files.createSymbolicLink(dir.resolve("ui/pages/pens.lynj"), outside);
        for (boolean force : new boolean[] { true, false }) {
            Map<String, Object> linked = bundle("Linked", "public LynNode Linked() { return (<b>x</b>); }");
            linked.put("force", force);
            ok(error(studio(app, "ui/install", linked), 500, "through a link").contains(force ? "is a symbolic link; not writing through it" : "already exists"), "a link, force " + force);
            ok(error(studio(app, "ui/crud", Java8.linkedMap("model", "Pen", "force", force)), 500, "a page through a link").contains(force ? "is a symbolic link; not writing through it" : "already exists"), "a page, force " + force);
        }
        eq("mine", Java8.readString(outside), "the file outside is as it was");
    }

    private static void generatedPages() throws Exception {
        Path dir = project("lyn.json", "{\"name\":\"Shop\",\"pages\":\"web/screens\",\"components\":\"web/parts\",\"migrations\":\"data/changes\",\"database\":\"data/shop.sqlite\"}", "web/screens/index.lynj", HOME);
        LynApp app = LynApp.fromDir(dir);
        LynDb.Conn db = LynDb.connection();
        ok(Files.exists(dir.resolve("data")), "lyn.json's database");
        for (String sql : new String[] { "CREATE TABLE projects (id INTEGER PRIMARY KEY, title TEXT NOT NULL, budget REAL)", "CREATE TABLE news_item (id INTEGER PRIMARY KEY, headline TEXT NOT NULL)", "CREATE TABLE OrderLines (id INTEGER PRIMARY KEY, qty INTEGER)",
            "CREATE TABLE tickets (id TEXT PRIMARY KEY, a TEXT)", "CREATE TABLE logs (line TEXT)", "INSERT INTO projects VALUES (1, 'First', 1.5)", "INSERT INTO news_item VALUES (1, 'Hello')" }) db.statement(sql);
        for (String[] m : new String[][] { { "projects", "projects", "/projects", "First" }, { "NewsItem", "news_item", "/news_item", "Hello" }, { "order_line", "", "", "" }, { "OrderLines", "OrderLines", "/orderlines", "" } }) {
            if (m[1].isEmpty()) continue;
            Map<String, Object> r = json(studio(app, "ui/crud", Java8.linkedMap("model", m[0])), 200, "ui/crud " + m[0]);
            eq(m[1], r.get("table"), "the table that is there");
            ok(!r.containsKey("migration") && !Files.exists(dir.resolve("data/changes")), "no second migration for it");
            eq(m[2], r.get("route"), "its page");
            ok(String.valueOf(r.get("path")).startsWith("web/screens/") && Files.exists(dir.resolve(String.valueOf(r.get("path")))), "in lyn.json's pages folder: " + r.get("path"));
            LynResponse page = send(app, "GET", m[2], null);
            ok(page.status == 200 && page.body().contains(m[3]), m[2] + " shows its rows: " + page.status);
        }
        ok(error(studio(app, "ui/crud", "{\"model\":\"Ticket\"}"), 500, "text ids").contains("are not numbers (TEXT)"), "a table with text ids: says why not");
        ok(error(studio(app, "ui/crud", "{\"model\":\"logs\"}"), 500, "no id").contains("has no column id"), "a table without an id: says why not");
        // A table that isn't there: its migration, in lyn.json's migrations folder; migrations/run and the page works
        Map<String, Object> made = json(studio(app, "ui/crud", Java8.linkedMap("model", "Story", "fields", "title:string,body:text:nullable,words:int,Words:int,price:float,live:bool:nullable,mail:email:nullable,created_at:string,ID:int")), 200, "ui/crud of a new table");
        String migration = String.valueOf(made.get("migration"));
        ok(migration.matches("data/changes/M\\d{4}_\\d\\d_\\d\\d_\\d{6}_create_stories\\.java"), "its migration: " + migration);
        eq("/stories", made.get("route"), "its page");
        eq(Collections.emptyList(), json(studio(app, "diagnostics", null), 200, "diagnostics").get("problems"), "both compile");
        Map<String, Object> again = json(studio(app, "ui/crud", Java8.linkedMap("model", "Story", "fields", "title:string", "force", true)), 200, "once more, before it ran");
        ok(!again.containsKey("migration"), "one migration makes it: " + again);
        json(studio(app, "ui/crud", Java8.linkedMap("model", "Story", "fields", "title:string,body:text:nullable,words:int,price:float,live:bool:nullable,mail:email:nullable", "force", true)), 200, "and back");
        String name = migration.substring("data/changes/".length(), migration.length() - ".java".length());
        eq(Collections.singletonList(name), json(studio(app, "migrations/run", "{}"), 200, "migrations/run").get("applied"), "Studio runs it");
        List<String> columns = new ArrayList<>();
        for (Map<String, Object> c : db.columnDetails("stories")) columns.add(c.get("name") + " " + c.get("type") + (Boolean.TRUE.equals(c.get("nullable")) ? "?" : ""));
        ok(columns.toString().contains("title VARCHAR(255), body TEXT?, words INTEGER, price REAL, live INTEGER?, mail VARCHAR(255)?, created_at VARCHAR(40)?, updated_at VARCHAR(40)?]"), "a column per field, one of each name: " + columns);
        LynAppTester shop = new LynAppTester(app);
        shop.rpc("saveStory", Java8.linkedMap("title", "Dune", "words", 9, "price", 1.5)).assertOk().assertJsonPath("result.id", 1);
        shop.get("/stories").assertOk().assertSee("Dune");
        eq(Collections.singletonList(name), json(studio(app, "migrations/rollback", "{}"), 200, "migrations/rollback").get("rolledBack"), "and takes it back");
        ok(!json(studio(app, "ui/crud", Java8.linkedMap("model", "Story", "force", true)), 200, "after the rollback").containsKey("migration"), "the migration is still the one");
        json(studio(app, "migrations/run", "{}"), 200, "migrations/run again");
        // A migration that can't be written: no page of a table nobody can make
        Files.write(dir.resolve("data/changes.txt"), new byte[0]);
        app.config().migrationsDir = dir.resolve("data/changes.txt");
        ok(error(studio(app, "ui/crud", "{\"model\":\"Poem\"}"), 500, "no folder for the migration").contains("Can't write data/changes.txt/"), "says what can't be written");
        ok(!Files.exists(dir.resolve("web/screens/poems.lynj")), "and leaves no page");
        app.config().migrationsDir = dir.resolve("data/changes");
        eq("web/parts/Pagination.lynj", json(studio(app, "ui/add", "{\"name\":\"Pagination\"}"), 200, "ui/add").get("path"), "lyn.json's components folder");
        eq(Collections.emptyList(), json(studio(app, "diagnostics", null), 200, "diagnostics").get("problems"), "the app still builds");
        eq(200, send(app, "GET", "/", null).status, "and runs");
        app.project().close();
    }
}
