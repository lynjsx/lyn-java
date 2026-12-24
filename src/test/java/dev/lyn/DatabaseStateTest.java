package dev.lyn;

import dev.lyn.auth.LynAuth;
import dev.lyn.db.LynDb;
import dev.lyn.http.LynApp;
import dev.lyn.http.LynResponse;
import dev.lyn.json.LynJson;
import dev.lyn.util.Java8;

import java.nio.file.*;
import java.util.*;

import static dev.lyn.TestKit.*;

/** A database that can't be read isn't an empty one, one that isn't there yet stays so, and a migration's error names the migration. */
public final class DatabaseStateTest {
    private DatabaseStateTest() {}

    public static int runAll() throws Exception {
        return run(DatabaseStateTest::unreadable, DatabaseStateTest::unreadableByCommand, DatabaseStateTest::pagesGoOn, DatabaseStateTest::sqliteAddress, DatabaseStateTest::stoppedEarly,
            DatabaseStateTest::notThereYet, DatabaseStateTest::kinds,
            DatabaseStateTest::failingMigrations, DatabaseStateTest::tableFromBefore, DatabaseStateTest::rolesAreLocked, DatabaseStateTest::dotCommands,
            DatabaseStateTest::tablesOfAnUndoneTransaction);
    }

    private static final String HOME = "public LynNode Home() { return (<h1>Home</h1>); }";
    private static final String ASKS = "public LynNode Asks() { int n = state(1); return (<button onClick={() -> { n = n + 1; }}>{n > 5 && is_allowed(\"ops.run\") ? n : 0}</button>); }";
    private static final String SAID = "no answer from postgres://app:S3cr/et@1@db.internal/x", SHOWN = "no answer from postgres://" + dev.lyn.studio.Mask.TEXT + "@db.internal/x";

    /** Each action of Studio says why it can't answer: "nothing is migrated" and "there are no accounts" would be wrong. */
    private static void unreadable() throws Exception {
        LynApp app = app("ui/pages/index.lynj", HOME);
        FakeJdbc gone = new FakeJdbc("PostgreSQL", folder().resolve("app.sqlite"));
        LynDb.connectJdbc(gone.connection, "default");
        studioOk(app, "overview", null);
        gone.down = SAID;
        for (Object[] call : new Object[][] { { "migrations", null }, { "migrations/run", map() }, { "migrations/rollback", map() }, { "impersonation", null },
            { "impersonation/start", map("id", "7") }, { "impersonation/start", map("email", "ann@x.example") } }) {
            LynResponse res = studio(app, (String) call[0], call[1]);
            eq(500, res.status, call[0] + ": " + res.body());
            has(res.body(), SHOWN, (String) call[0]);
            hasNot(res.body(), "S3cr", (String) call[0]);
        }
        Map<String, Object> overview = studioOk(app, "overview", null);
        eq("postgres false", overview.get("dbDriver") + " " + overview.get("dbConnected"), "the page can start");
        for (String peer : new String[] { "127.0.0.1", "192.0.2.7" }) {
            dev.lyn.admin.AdminPanel open = new dev.lyn.admin.AdminPanel(app.project(), new dev.lyn.admin.AdminPanel.Config().guard(req -> true));
            LynResponse[] res = { null };
            String log = stderr(() -> res[0] = open.handle(ErrorDetailsTest.request(peer, "/_lyn/admin/api/rbac", null)));
            eq(500, res[0].status, "roles: " + res[0].body());
            has(log, "no answer from", "the terminal has it");
            hasNot(res[0].body(), "S3cr", "roles");
            ok(res[0].body().contains(SHOWN) == peer.equals("127.0.0.1"), "for " + peer + ": " + res[0].body());
        }
    }

    private static final String NOTES = "package dev.lyn.compiled;\nimport dev.lyn.db.LynDb;\npublic class M20260101000000_notes implements LynDb.Migration {\n"
        + "  public void up(LynDb.Conn db) { db.execute(\"CREATE TABLE notes (id INTEGER)\"); }\n  public void down(LynDb.Conn db) { db.execute(\"DROP TABLE notes\"); }\n}\n";

    private static void unreadableByCommand() throws Exception {
        Path dir = project("lyn.json", "{\"database\":\"data/app.sqlite\"}", "ui/pages/index.lynj", HOME, "database/migrations/M20260101000000_notes.java", NOTES);
        Files.createDirectories(dir.resolve("data/app.sqlite")); // (a folder: no database can be read there)
        for (String command : new String[] { "migrate:status", "migrate:rollback", "migrate" }) {
            LynDb.reset();
            String said = lynj(command, dir.toString());
            ok(said.startsWith("1:"), command + ": " + said);
            has(said, "unable to open database", command);
            hasNot(said, "pending", command);
            hasNot(said, "Nothing to", command);
        }
        LynDb.reset();
        Files.delete(dir.resolve("data/app.sqlite"));
        has(lynj("migrate:status", dir.toString()), "0:pending  M20260101000000_notes", "one that isn't there yet has nothing");
        ok(!Files.exists(dir.resolve("data/app.sqlite")), "and isn't made by asking");
    }

    /** A page that needs no database is served while it is down. What asks for a permission isn't allowed. */
    private static void pagesGoOn() throws Exception {
        LynApp app = app("ui/pages/index.lynj", HOME, "ui/pages/asks.lynj", ASKS, "ui/pages/notes.lynj", "public LynNode Notes() { return (<p>{str(dev.lyn.db.LynDb.table(\"notes\").get())}</p>); }",
            "ui/api/ops.lynj", "@Route(\"/api/ops\")\n@Permission(\"ops.run\")\npublic String ops() { return \"ran\"; }\n");
        FakeJdbc gone = new FakeJdbc("PostgreSQL", folder().resolve("app.sqlite"));
        LynDb.connectJdbc(gone.connection, "default");
        gone.down = SAID;
        for (Object user : new Object[] { null, map("id", 7, "name", "Ann") }) {
            dev.lyn.auth.LynAuth.setCurrentUserResolver(() -> user);
            LynResponse[] res = new LynResponse[4];
            stderr(() -> {
                res[0] = get(app, "/");
                res[1] = get(app, "/notes");
                res[2] = get(app, "/api/ops");
                res[3] = get(app, "/asks");
            });
            eq(200, res[0].status, "for " + user + ": " + res[0].body());
            hasNot(res[0].body(), "lyn-permissions", "its code in the browser asks for none");
            eq(200, res[3].status, "for " + user + ": " + res[3].body());
            has(res[3].body(), "<meta name=\"lyn-permissions\" content=\"[]\">", "with nothing allowed in the browser");
            eq(500, res[1].status, "one that reads it");
            eq(user == null ? 401 : 500, res[2].status, "and what asks for a permission: " + res[2].body());
        }
    }

    /** SQLite's own form of a path, with its options. */
    private static void sqliteAddress() throws Exception {
        String file = "file:" + folder().resolve("app.sqlite");
        LynDb.Conn db = LynDb.openSqlite(file);
        db.execute("CREATE TABLE users (id INTEGER)");
        eq("true [users] [id]", db.hasTable("users") + " " + db.tables() + " " + db.columns("users"), "found");
        eq(true, LynDb.openSqlite(file + "?mode=ro").hasTable("users"), "with options too");
        ok(!Files.exists(Paths.get("file:")), "no folder named like the address");
    }

    /** sqlite3 stops at its first error, often before it has read all it was sent: the error counts, not the broken pipe. */
    private static void stoppedEarly() throws Exception {
        StringBuilder rest = new StringBuilder("SELECT * FROM nowhere;\n");
        for (int i = 0; i < 40000; i++) rest.append("SELECT 1 AS n;\n");
        LynDb.Conn db = LynDb.openSqlite(folder().resolve("app.sqlite").toString());
        try {
            db.execute(rest.toString());
            ok(false, "ran without its table");
        } catch (RuntimeException e) {
            has(e.getMessage(), "no such table: nowhere", "a long script");
        }
        // A transaction's program that ends between two statements, as sqlite3 does when it is stopped or can't go on
        String answersOnce = "while read -r l; do case \"$l\" in SELECT*) id=${l#*\\'}; id=${id%%\\'*}; "
            + "printf '[{\"__lyn_end\":\"%s\"}]\\nError: disk I/O error\\n' \"$id\"; exit 10;; esac; done";
        Class<?> type = Class.forName("dev.lyn.db.LynDb$CliSession");
        java.lang.reflect.Constructor<?> make = type.getDeclaredConstructor(List.class, int.class);
        java.lang.reflect.Method run = type.getDeclaredMethod("run", String.class, String.class);
        java.lang.reflect.Field process = type.getDeclaredField("process");
        make.setAccessible(true);
        run.setAccessible(true);
        process.setAccessible(true);
        Object session = make.newInstance(Java8.listOf("sh", "-c", answersOnce), 10);
        ((Process) process.get(session)).waitFor();
        try {
            run.invoke(session, "SELECT 1;", "SELECT 1;");
            ok(false, "an answer from a program that ended");
        } catch (java.lang.reflect.InvocationTargetException e) {
            eq("SQLite process ended in a transaction: Error: disk I/O error", e.getCause().getMessage(), "a transaction");
        }
    }

    private static void notThereYet() throws Exception {
        Path dir = project("lyn.json", "{\"database\":\"data/app.sqlite\"}", "ui/pages/index.lynj", HOME, "database/migrations/M20260101000000_notes.java", NOTES);
        LynApp app = open(dir);
        Path file = dir.resolve("data/app.sqlite");
        Map<String, Object> overview = studioOk(app, "overview", null);
        eq("sqlite true 0", overview.get("dbDriver") + " " + overview.get("dbConnected") + " " + overview.get("tablesCount"), "a database without tables");
        eq(0, list(studioOk(app, "db/tables", null), "tables").size(), "none here either");
        eq("pending", list(studioOk(app, "migrations", null), "migrations").get(0).get("status"), "nothing ran");
        studioOk(app, "impersonation", null);
        refused(app, "db/rows?table=notes", null, 404, "Unknown table");
        get(app, "/");
        ok(!LynDb.hasTable("notes") && LynDb.columns("notes").isEmpty(), "asked by the app");
        ok(!Files.exists(file), "looking makes no file");
        eq("[M20260101000000_notes]", String.valueOf(studioOk(app, "migrations/run", map()).get("applied")), "a write does");
        eq("true true", Files.exists(file) + " " + LynDb.hasTable("notes"), "and it is found then: " + LynDb.connection().tables());
    }

    private static void kinds() throws Exception {
        LynApp app = app("lyn.json", "{\"database\":\"data/app.sqlite\"}", "ui/pages/index.lynj", HOME);
        LynDb.register("reports", LynDb.Dialect.POSTGRES, () -> { throw new IllegalStateException("not now"); });
        LynDb.register("other", () -> { throw new IllegalStateException("not now"); });
        eq("[{\"name\":\"default\",\"driver\":\"sqlite\"},{\"name\":\"other\",\"driver\":null},{\"name\":\"reports\",\"driver\":\"postgres\"}]",
            LynJson.stringify(studioOk(app, "db/connections", null).get("connections")), "before any is opened");
        LynDb.register("reports", () -> { throw new IllegalStateException("not now"); });
        eq(null, LynDb.dialectOf("reports"), "registered anew without a dialect");
        LynDb.register("default", LynDb.Dialect.MYSQL, () -> { throw new IllegalStateException("not now"); });
        Map<String, Object> overview = studioOk(app, "overview", null);
        eq("mysql false", overview.get("dbDriver") + " " + overview.get("dbConnected"), "one that doesn't answer has a kind too");
    }

    private static LynDb.Migration step(String up, String down) {
        return new LynDb.Migration() {
            @Override public void up(LynDb.Conn db) { does(db, up); }
            @Override public void down(LynDb.Conn db) { does(db, down); }
            private void does(LynDb.Conn db, String what) {
                if (what.equals("409")) throw new LynErrors.HttpError("not now", 409);
                if (what.equals("npe")) throw new NullPointerException();
                if (what.equals("error")) throw new StackOverflowError("too deep");
                db.execute(what);
            }
        };
    }

    private static void failingMigrations() throws Exception {
        LynDb.connect(folder().resolve("app.sqlite").toString());
        LynDb.Migrator m = new LynDb.Migrator();
        Map<String, LynDb.Migration> all = new TreeMap<>();
        all.put("M1_a", step("CREATE TABLE a (id INTEGER)", "DROP TABLE a"));
        all.put("M2_b", step("CREATE TABLE b (id INTEGER)", "409"));
        all.put("M3_c", step("409", "DROP TABLE b"));
        LynErrors.HttpError e = (LynErrors.HttpError) thrown(() -> m.migrate(all));
        eq("409 M3_c failed: not now\nBefore it ran: M1_a, M2_b", e.status + " " + e.getMessage(), "its name, what ran, and its own status");
        eq("not now", e.getCause().getMessage(), "with the error itself");
        eq(2, m.applied().size(), "those stay");
        all.put("M3_c", step("npe", ""));
        eq("M3_c failed: java.lang.NullPointerException", thrown(() -> m.migrate(all)).getMessage(), "nothing ran before it in this call");
        all.put("M3_c", step("CREATE TABLE c (id INTEGER)", "DROP TABLE c"));
        m.migrate(all);
        e = (LynErrors.HttpError) thrown(() -> m.rollback(all, 3));
        eq("M2_b failed: not now\nBefore it was rolled back: M3_c", e.getMessage(), "rolling back");
        eq("[M1_a, M2_b]", m.applied().keySet().toString(), "M3_c was");
        all.put("M2_b", step("", "error"));
        Throwable deep = thrown(() -> m.rollback(all, 1));
        eq("M2_b failed: too deep", deep.getMessage(), "an Error");
        ok(deep.getCause() instanceof StackOverflowError, "is kept");

        Map<String, String> sql = new LinkedHashMap<>();
        sql.put("one.sql", "CREATE TABLE one (id INTEGER)");
        sql.put("two.sql", "INSERT INTO nowhere VALUES (1)");
        String said = thrown(() -> m.run(sql)).getMessage();
        ok(said.startsWith("two.sql failed: SQLite error: ") && said.endsWith("\nBefore it ran: one.sql"), said);
        ok(LynDb.hasTable("one") && m.applied().containsKey("one.sql"), "the first one ran");
    }

    /** v0.7.2 kept no batches: its list gets the column, and what it holds is rolled back one by one. */
    private static void tableFromBefore() throws Exception {
        for (boolean jdbc : new boolean[] { false, true }) {
            Path file = folder().resolve("app.sqlite");
            LynDb.Conn db = jdbc ? LynDb.connectJdbc(new FakeJdbc("SQLite", file).connection, "default") : LynDb.connect(file.toString());
            db.execute("CREATE TABLE _lyn_migrations (name TEXT PRIMARY KEY, applied_at TEXT NOT NULL);");
            for (String name : new String[] { "M1_a", "M2_b" }) {
                db.execute("CREATE TABLE " + name.substring(3) + " (id INTEGER)");
                db.execute("INSERT INTO _lyn_migrations VALUES (?, ?)", Java8.<Object>listOf(name, "2026-01-0" + name.charAt(1) + "T00:00:00Z"));
            }
            LynDb.Migrator m = new LynDb.Migrator();
            Map<String, LynDb.Migration> all = new TreeMap<>();
            for (String name : new String[] { "M1_a", "M2_b", "M3_c", "M4_d" }) all.put(name, step("CREATE TABLE " + name.substring(3) + " (id INTEGER)", "DROP TABLE " + name.substring(3)));
            eq("ran null, ran null, pending null, pending null", states(m, all), "read as it is, jdbc " + jdbc);
            eq(2, db.columns("_lyn_migrations").size(), "asking changes nothing");
            eq("[M3_c, M4_d]", m.migrate(all).toString(), "the new ones");
            eq("ran null, ran null, ran 1, ran 1", states(m, all), "one batch");
            eq("[M4_d, M3_c]", m.rollbackBatch(all).toString(), "the last batch");
            eq("[M2_b]", m.rollbackBatch(all).toString(), "then the old ones, each alone");
            eq("[M2_b, M3_c, M4_d]", m.migrate(all).toString(), "and again");
            eq("ran null, ran 1, ran 1, ran 1", states(m, all), "all are there");
            LynDb.reset();
        }
    }

    private static String states(LynDb.Migrator m, Map<String, LynDb.Migration> all) {
        List<String> out = new ArrayList<>();
        for (Map<String, Object> row : m.status(all)) out.add(row.get("status") + " " + row.get("batch"));
        return String.join(", ", out);
    }

    /** Two changes at once can't each check roles that the other one changes. */
    private static void rolesAreLocked() throws Exception {
        for (String product : new String[] { "PostgreSQL", "MySQL", "SQLite" }) {
            FakeJdbc db = new FakeJdbc(product, folder().resolve("app.sqlite"));
            LynDb.connectJdbc(db.connection, "default").dialect(LynDb.Dialect.SQLITE);
            Permissions.change(() -> "makes the tables");
            LynDb.connectJdbc(db.connection, "default");
            db.log.clear();
            Permissions.change(() -> { db.log.add("change"); return null; });
            List<String> log = new ArrayList<>(db.log);
            eq(product.equals("SQLite") ? "[autoCommit=false, change, commit, autoCommit=true]"
                : "[autoCommit=false, SELECT id FROM lyn_roles ORDER BY id FOR UPDATE, change, commit, autoCommit=true]", log.toString(), product);
            LynDb.reset();
            Permissions.reset();
        }
    }

    /** The sqlite3 program takes a line with a dot for one of its own commands, .shell among them. */
    private static void dotCommands() throws Exception {
        LynDb.Conn db = LynDb.connect(folder().resolve("app.sqlite").toString());
        db.execute("CREATE TABLE a (id INTEGER)");
        Path made = folder().resolve("made");
        java.lang.reflect.Field safe = LynDb.Conn.class.getDeclaredField("SAFE_SUPPORTED");
        safe.setAccessible(true);
        LynApp app = app("ui/pages/index.lynj", HOME);
        Object before = safe.get(null);
        try {
            for (Boolean supported : new Boolean[] { (Boolean) before, Boolean.FALSE }) { // (sqlite3 before 3.37 has no -safe)
                safe.set(null, supported);
                String sql = "SELECT 1\n.shell touch " + made;
                eq("A line can't start with a dot: sqlite3 would read it as one of its own commands", thrown(() -> db.statement(sql)).getMessage(), "a write");
                LynResponse res = studio(app, "db/query", map("sql", sql, "allowWrite", true));
                ok(res.status >= 400, "from Studio: " + res.body());
                studio(app, "db/query", map("sql", sql));
                ok(!Files.exists(made), "nothing was started");
            }
        } finally {
            safe.set(null, before);
        }
    }

    /** Tables that Lyn made in a transaction of the app aren't there after its rollback: the next change makes them. */
    private static void tablesOfAnUndoneTransaction() throws Exception {
        LynDb.connect(folder().resolve("app.sqlite").toString());
        Throwable undone = thrown(() -> LynDb.connection().transaction(() -> {
            Permissions.ensureTables();
            ok(Permissions.hasTables(), "in the transaction");
            throw new IllegalStateException("undo");
        }));
        eq("undo", undone.getMessage(), "the app's own error");
        ok(!Permissions.hasTables(), "nothing of it is left, and that is known at once");
        Permissions.createRole("Editor", "editor", "Edits", Java8.<String>listOf());
        ok(Permissions.hasTables(), "the next change makes them");
    }
}
