package dev.lyn;

import dev.lyn.db.LynDb;
import dev.lyn.studio.SqlGuard;
import dev.lyn.testing.LynAppTester;
import dev.lyn.util.Java8;

import java.lang.reflect.Field;
import java.nio.file.*;
import java.util.*;

/** Lyn Studio's Database tab and SQL Runner on a JDBC connection: MySQL, PostgreSQL and SQLite's driver ({@link FakeJdbc}). */
@SuppressWarnings("unchecked")
public final class JdbcTest {
    private static int assertions = 0;

    private JdbcTest() {}

    public static int runAll() throws Exception {
        assertions = 0;
        LynDb.reset();
        try {
            for (String product : new String[] { "MySQL", "PostgreSQL", "SQLite", "H2" }) {
                studio(product);
                readsLeaveTheConnectionAlone(product);
            }
            olderDrivers();
            guard();
            sqliteDriver();
        } finally {
            LynDb.reset();
        }
        return assertions;
    }

    private static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError("Assertion failed: " + msg);
    }

    private static void eq(Object expected, Object actual, String msg) {
        assertions++;
        if (!Objects.equals(expected, actual)) throw new AssertionError(msg + " — expected <" + expected + "> but got <" + actual + ">");
    }

    private static final String ODD = "odd \"na`me's";

    private static FakeJdbc database(String product) throws Exception {
        Path file = Files.createTempDirectory("lynj-jdbc-").resolve("shop.sqlite");
        LynDb.Conn setup = new LynDb.Conn(file.toString(), false, null);
        setup.statement("CREATE TABLE order_items (id INTEGER PRIMARY KEY, title TEXT NOT NULL, photo_bin TEXT, made_at TEXT, price_dec TEXT DEFAULT '0', big INTEGER)");
        setup.statement("CREATE TABLE orderXitems (other TEXT)"); // what LIKE 'order_items' also matches
        setup.statement("CREATE TABLE \"" + ODD.replace("\"", "\"\"") + "\" (note TEXT)");
        setup.statement("INSERT INTO order_items (title, photo_bin, made_at, price_dec, big) VALUES ('One', 'abc', '2026-12-22 10:00:00', '12.50', 9007199254740993), ('Two', NULL, NULL, NULL, 5)");
        setup.statement("INSERT INTO \"" + ODD.replace("\"", "\"\"") + "\" VALUES ('here')");
        return new FakeJdbc(product, file);
    }

    private static Map<String, Object> named(Object list, String name) {
        for (Object o : (List<Object>) list) if (name.equals(((Map<String, Object>) o).get("name"))) return (Map<String, Object>) o;
        throw new AssertionError("no " + name + " in " + list);
    }

    private static LynAppTester app(FakeJdbc fake) throws Exception {
        Path dir = Files.createTempDirectory("lynj-jdbc-app-");
        Java8.writeString(dir.resolve("lyn.json"), "{\"name\":\"Shop\"}");
        LynDb.reset();
        LynDb.connectJdbc(fake.connection, "default");
        return LynAppTester.fromDir(dir);
    }

    private static LynAppTester.Result sql(LynAppTester t, String sql, Object... more) {
        Map<String, Object> body = Java8.linkedMap(more);
        body.put("sql", sql);
        return t.studioPost("/_lyn/studio/api/db/query", body);
    }

    private static void studio(String product) throws Exception {
        FakeJdbc fake = database(product);
        LynAppTester t = app(fake);
        Map<String, Object> tables = t.get("/_lyn/studio/api/db/tables").assertOk().jsonMap();
        Map<String, Object> items = named(tables.get("tables"), "order_items");
        eq(3, ((List<Object>) tables.get("tables")).size(), product + ": every table, the oddly named one too");
        eq(2L, ((Number) items.get("rows")).longValue(), product + ": rows");
        List<Object> columns = (List<Object>) items.get("columns");
        eq(6, columns.size(), product + ": the table's own columns, not those of one its name matches as a pattern: " + columns);
        Map<String, Object> id = named(columns, "id"), title = named(columns, "title"), price = named(columns, "price_dec");
        eq(true, id.get("pk"), product + ": the primary key");
        eq(false, title.get("pk"), product + ": not the primary key");
        eq(false, title.get("nullable"), product + ": NOT NULL");
        eq("TEXT", title.get("type"), product + ": type");
        eq("'0'", price.get("default"), product + ": default");

        List<Object> rows = (List<Object>) t.get("/_lyn/studio/api/db/rows?table=order_items").assertOk().jsonMap().get("items");
        Map<String, Object> one = (Map<String, Object>) rows.get(0), two = (Map<String, Object>) rows.get(1);
        eq("binary, 3 bytes: 0x616263", one.get("photo_bin"), product + ": bytes are shown as such");
        eq("12.50", one.get("price_dec"), product + ": an exact decimal keeps its digits");
        eq("9007199254740993", one.get("big"), product + ": past 2^53 as text, which JavaScript doesn't round");
        eq(5L, ((Number) two.get("big")).longValue(), product + ": a small one stays a number");
        ok(two.containsKey("photo_bin") && two.get("photo_bin") == null, product + ": NULL");
        ok(String.valueOf(one.get("made_at")).startsWith("2026-12-22"), product + ": a timestamp: " + one.get("made_at"));
        eq("here", ((Map<String, Object>) ((List<Object>) t.get("/_lyn/studio/api/db/rows?table=odd%20%22na%60me's").assertOk().jsonMap().get("items")).get(0)).get("note"),
            product + ": the oddly named table's rows");

        Map<String, Object> read = sql(t, "SELECT title, big FROM order_items ORDER BY id").assertOk().jsonMap();
        eq("9007199254740993", ((Map<String, Object>) ((List<Object>) read.get("rows")).get(0)).get("big"), product + ": the SQL Runner too");
        eq(2L, ((Number) read.get("count")).longValue(), product + ": count");
        sql(t, "DELETE FROM order_items").assertStatus(403);
        Map<String, Object> write = sql(t, "UPDATE order_items SET big = 1", "allowWrite", true).assertOk().jsonMap();
        eq(2L, ((Number) write.get("affected")).longValue(), product + ": affected");
        ok(String.valueOf(sql(t, "UPDATE nope SET x = 1", "allowWrite", true).assertStatus(500).jsonMap().get("error")).contains("nope"), product + ": a failed write says why");
        eq(3L, LynDb.table("order_items").insert(Java8.<String, Object>linkedMap("title", "Three")), product + ": the app writes as before");
        t.app().project().close();
    }

    private static void readsLeaveTheConnectionAlone(String product) throws Exception {
        boolean sqlite = product.equals("SQLite");
        FakeJdbc fake = database(product);
        LynDb.Conn db = LynDb.connectJdbc(fake.connection, "default");

        Map<String, Object> r = db.readOnlySelect("SELECT id FROM order_items", 1);
        eq(1, ((List<Object>) r.get("rows")).size(), product + ": as many rows as asked");
        eq(2, r.get("count"), product + ": and the count of all");
        eq(sqlite ? Java8.listOf("query_only=true", "query_only=false") : Java8.listOf("readOnly=true", "autoCommit=false", "rollback", "autoCommit=true", "readOnly=false"),
            fake.log, product + ": read-only while it reads, as it was afterwards");
        ok(fake.writable(), product + ": writable again");
        if (sqlite) {
            db.execute("PRAGMA query_only = ON");
            db.readOnlySelect("SELECT id FROM order_items", 1);
            ok(!fake.writable(), product + ": an app that only reads stays that way");
            db.execute("PRAGMA query_only = OFF");
        }

        for (String failing : new String[] { "SELECT nope FROM order_items", "DELETE FROM order_items" }) {
            try {
                db.readOnlySelect(failing, 10);
                ok(false, product + ": it ran: " + failing);
            } catch (RuntimeException e) {
                ok(e.getMessage().startsWith("JDBC query error: "), product + ": " + e.getMessage());
            }
            ok(fake.writable(), product + ": writable after a failed read too: " + fake.log);
        }
        eq(2L, db.rowCount("order_items"), product + ": nothing was deleted");

        if (!sqlite) {
            fake.unsupported.add("rollback");
            try {
                db.readOnlySelect("SELECT id FROM order_items", 1);
                ok(false, product + ": rollback failed without a word");
            } catch (RuntimeException e) {
                ok(e.getMessage().contains("rollback"), e.getMessage());
            }
            ok(fake.writable(), product + ": writable even when the rollback fails");
            fake.unsupported.clear();

            // A transaction of the app is its own: Studio neither ends it nor changes the connection
            fake.connection.setAutoCommit(false);
            fake.log.clear();
            db.readOnlySelect("SELECT id FROM order_items", 1);
            eq(Collections.emptyList(), fake.log, product + ": an open transaction is left as it is");
            fake.connection.setAutoCommit(true);
        }
    }

    /** Drivers that don't have all of it: the tab still works. */
    private static void olderDrivers() throws Exception {
        FakeJdbc fake = database("PostgreSQL");
        fake.unsupported.addAll(Arrays.asList("setReadOnly", "setQueryTimeout", "getSchema"));
        LynDb.Conn db = LynDb.connectJdbc(fake.connection, "default");
        eq(3, db.tables().size(), "no schema to ask for");
        eq(2, db.readOnlySelect("SELECT id FROM order_items", 5).get("count"), "no read-only mode and no timeout");
        eq(Java8.listOf("autoCommit=false", "rollback", "autoCommit=true"), fake.log, "still rolled back");

        fake = database("MySQL");
        fake.unsupported.add("getSearchStringEscape");
        LynDb.Conn broken = LynDb.connectJdbc(fake.connection, "default");
        for (Runnable read : new Runnable[] { () -> broken.columnDetails("order_items"), () -> { broken.columnDetails("x"); } }) {
            try { read.run(); ok(false, "no error"); } catch (RuntimeException e) { ok(e.getMessage().startsWith("JDBC query error: "), e.getMessage()); }
        }
        fake.unsupported.add("getTables");
        try { broken.tables(); ok(false, "no error"); } catch (RuntimeException e) { ok(e.getMessage().startsWith("JDBC query error: "), e.getMessage()); }

        LynAppTester t = app(fake);
        ok(String.valueOf(t.get("/_lyn/studio/api/db/tables").assertStatus(500).jsonMap().get("error")).contains("getTables"), "a database that doesn't answer: its tab says so");
        Map<String, Object> overview = t.get("/_lyn/studio/api/overview").assertOk().jsonMap();
        ok(Boolean.FALSE.equals(overview.get("dbConnected")) && "mysql".equals(overview.get("dbDriver")) && ((Number) overview.get("tablesCount")).intValue() == 0, "the rest of Studio works");
        eq(Collections.emptyList(), t.get("/_lyn/studio/api/ui/catalog").assertOk().jsonMap().get("tables"), "the components too");

        fake.unsupported.clear();
        fake.unsupported.add("getPrimaryKeys");
        List<Object> all = (List<Object>) t.get("/_lyn/studio/api/db/tables").assertOk().jsonMap().get("tables");
        eq(3, all.size(), "tables that can't be read are still listed");
        ok(named(all, "order_items").get("rows") == null && String.valueOf(named(all, "order_items").get("error")).contains("getPrimaryKeys"), "with the reason: " + all);
        t.app().project().close();
    }

    /** What each database reads another way than the text looks: refused, and why. */
    private static void guard() {
        LynDb.Dialect my = LynDb.Dialect.MYSQL, pg = LynDb.Dialect.POSTGRES, lite = LynDb.Dialect.SQLITE, other = LynDb.Dialect.OTHER;
        Object[][] refused = {
            { my, "SELECT 1 --1", "a -- comment needs a space" }, { my, "SELECT 1 # x\n; DROP TABLE t", "# comment" }, { my, "SELECT /*!50000 1 INTO OUTFILE 'x' */", "nested, not closed" },
            { my, "SELECT 'it\\'; DROP TABLE t; -- '", "backslash" }, { my, "SELECT SLEEP(10)", "SLEEP() does more" }, { my, "SELECT `LOAD_FILE`('/etc/passwd')", "LOAD_FILE()" },
            { my, "SELECT 1.0INTO OUTFILE 'x'", "INTO is not for reading" }, { my, "SHOW TABLES INTO x", "INTO is not for reading" },
            { pg, "SELECT $$a$$; DROP TABLE t", "dollar-quoted" }, { pg, "SELECT $x$ $x$", "dollar-quoted" }, { pg, "SELECT 1$$;DROP TABLE t;$$", "dollar-quoted" },
            { pg, "SELECT pg_sleep(9)", "PG_SLEEP()" }, { pg, "SELECT U&'x' UESCAPE '!'", "UESCAPE" }, { pg, "SELECT \"a\\\"", "backslash" }, { pg, "COPY t TO '/tmp/x'", "a read starts with" },
            { lite, "SELECT 'open", "a quote is not closed" }, { lite, "SELECT 1 /* open", "nested, not closed" }, { lite, "SELECT /* a /* b */ 1", "nested" },
            { lite, "SELECT 1 -- a\rb", "carriage return" }, { lite, "SELECT\u00a01", "not an ordinary one" }, { lite, "SELECT 1\0", "NUL byte" },
            { lite, "PRAGMA journal_mode = DELETE", "would set a value" }, { lite, "PRAGMA main.user_version(4)", "would set a value" }, { lite, "PRAGMA writable_schema", "not one of those" }, { lite, "PRAGMA", "not one of those" },
            { other, "SELECT [a]]; DROP TABLE t; --] FROM t", "" }, { lite, "", "a read starts with" }, { lite, "SELECT 1; SELECT 2", "only one statement" } };
        for (Object[] c : refused) {
            String why = SqlGuard.problem((String) c[1], (LynDb.Dialect) c[0]);
            if (c[2].equals("")) continue;
            ok(why != null && why.contains((String) c[2]), c[0] + " " + c[1] + ": " + why);
        }
        Object[][] fine = {
            { my, "SELECT 1 -- one\n" }, { my, "SELECT `delete` FROM `update`" }, { my, "SHOW CREATE TABLE t" }, { my, "SELECT 'it''s'" }, { my, "DESCRIBE t;" },
            { pg, "SELECT \"drop\" FROM t WHERE a = 'delete; drop'" }, { pg, "EXPLAIN SELECT 1" }, { pg, "VALUES (1)" }, { pg, "SELECT a$b FROM t" }, { pg, "SELECT '{1}'::int[]" },
            { lite, "PRAGMA table_info(books)" }, { lite, "PRAGMA main.index_list('b')" }, { lite, "PRAGMA user_version;" }, { lite, "SELECT [drop] FROM t /* delete */" }, { lite, "SELECT '\\'" }, { lite, "SELECT 1;;" },
            { other, "SELECT [a]]b] FROM t" } };
        for (Object[] c : fine) eq(null, SqlGuard.problem((String) c[1], (LynDb.Dialect) c[0]), c[0] + " " + c[1]);
    }

    /** Without the sqlite3 program a driver on the classpath opens lyn.json's database. */
    private static void sqliteDriver() throws Exception {
        Field found = LynDb.Conn.class.getDeclaredField("CLI_FOUND");
        found.setAccessible(true);
        Object before = found.get(null);
        found.set(null, false);
        try {
            Path dir = Files.createTempDirectory("lynj-driver-");
            LynDb.Conn db = LynDb.openSqlite(dir.resolve("deep/er/app.sqlite").toString());
            ok(db.isJdbc() && Files.isDirectory(dir.resolve("deep/er")), "through the driver, with the folder it needs");
            eq(LynDb.Dialect.SQLITE, db.dialect(), "dialect");
            ok(LynDb.sqliteAvailable(), "available");
            try {
                LynDb.openSqlite(dir.resolve("locked.sqlite").toString());
                ok(false, "opened");
            } catch (RuntimeException e) {
                ok(e.getMessage().startsWith("Can't open the SQLite database ") && e.getMessage().endsWith(": database is locked"), e.getMessage());
            }
        } finally {
            found.set(null, before);
        }
        ok(!LynDb.openSqlite(Files.createTempDirectory("lynj-cli-").resolve("a.sqlite").toString()).isJdbc(), "with the program, the program");
    }
}
