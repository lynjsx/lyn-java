package dev.lyn;

import dev.lyn.auth.LynAuth;
import dev.lyn.cache.LynCache;
import dev.lyn.db.LynDb;
import dev.lyn.http.LynApp;
import dev.lyn.json.LynJson;
import dev.lyn.queue.LynQueue;
import dev.lyn.runtime.LiveHub;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

import static dev.lyn.TestKit.*;

/**
 * What an app kept under lyn-java 0.7.3 (its database, its queue's folder, its cache) is opened by this version: nothing in
 * it is lost, and it goes on. The other tests all begin with new ones, so they can't see what only an older version wrote.
 */
public final class UpgradeTest {
    private UpgradeTest() {}

    public static int runAll() throws Exception {
        return run(UpgradeTest::database, UpgradeTest::queue, UpgradeTest::cache);
    }

    private static final String SQL = "CREATE TABLE \"_lyn_migrations\" (\"name\" TEXT PRIMARY KEY, \"applied_at\" TEXT NOT NULL);\n"
        + "CREATE TABLE users (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, email TEXT UNIQUE, password TEXT, role TEXT);\n"
        + "CREATE TABLE lyn_permission_objects (id INTEGER PRIMARY KEY AUTOINCREMENT, perm_key VARCHAR(190) NOT NULL UNIQUE,\n"
        + "  label VARCHAR(190) NOT NULL DEFAULT '', category VARCHAR(120) NOT NULL DEFAULT 'General', description TEXT, is_custom INTEGER NOT NULL DEFAULT 1,\n"
        + "  created_at TEXT, updated_at TEXT);\n"
        + "CREATE TABLE lyn_roles (id INTEGER PRIMARY KEY AUTOINCREMENT, slug VARCHAR(120) NOT NULL UNIQUE, name VARCHAR(160) NOT NULL, description TEXT,\n"
        + "  is_system INTEGER NOT NULL DEFAULT 0, created_at TEXT, updated_at TEXT);\n"
        + "CREATE TABLE lyn_role_permissions (id INTEGER PRIMARY KEY AUTOINCREMENT, role_id INTEGER NOT NULL, permission_key VARCHAR(190) NOT NULL,\n"
        + "  UNIQUE(role_id, permission_key));\n"
        + "CREATE TABLE lyn_user_groups (id INTEGER PRIMARY KEY AUTOINCREMENT, slug VARCHAR(120) NOT NULL UNIQUE, name VARCHAR(160) NOT NULL, description TEXT,\n"
        + "  created_at TEXT, updated_at TEXT);\n"
        + "CREATE TABLE lyn_user_group_members (id INTEGER PRIMARY KEY AUTOINCREMENT, group_id INTEGER NOT NULL, user_id VARCHAR(120) NOT NULL, UNIQUE(group_id,\n"
        + "  user_id));\n"
        + "CREATE TABLE lyn_group_roles (id INTEGER PRIMARY KEY AUTOINCREMENT, group_id INTEGER NOT NULL, role_id INTEGER NOT NULL, UNIQUE(group_id, role_id));\n"
        + "CREATE TABLE lyn_user_roles (id INTEGER PRIMARY KEY AUTOINCREMENT, user_id VARCHAR(120) NOT NULL, role_id INTEGER NOT NULL, UNIQUE(user_id, role_id));\n"
        + "INSERT INTO _lyn_migrations VALUES ('M20260101000001_users', '2026-12-23T16:10:52.093698Z'), ('M20260102000001_notes', '2026-12-23T16:10:52.104728Z');\n"
        + "INSERT INTO users VALUES (1, 'Ann', 'ann@x.example', 'x', 'admin'), (2, 'Ed', 'ed@x.example', 'x', 'editor'), (3, 'Greta', 'greta@x.example', 'x',\n"
        + "  'member'), (4, 'Sue', 'sue@x.example', 'x', 'support'), (5, 'Una', 'una@x.example', 'x', 'member');\n"
        + "INSERT INTO lyn_permission_objects VALUES (1, 'refunds.issue', 'Issue refunds', 'Refunds', '', 1, '2026-12-23 16:10:58', NULL);\n"
        + "INSERT INTO lyn_roles VALUES (1, 'editor', 'Editor', 'writes', 0, '2026-12-23 16:10:58', NULL), (2, 'manager', 'Manager', '', 0,\n"
        + "  '2026-12-23 16:10:58', NULL);\n"
        + "INSERT INTO lyn_role_permissions VALUES (1, 1, 'pages.edit'), (2, 1, 'reports.view'), (3, 2, 'refunds.*');\n"
        + "INSERT INTO lyn_user_groups VALUES (1, 'helpers', 'Helpers', '', '2026-12-23 16:10:58', NULL);\n"
        + "INSERT INTO lyn_user_group_members VALUES (1, 1, '3');\n"
        + "INSERT INTO lyn_group_roles VALUES (1, 1, 2);\n"
        + "INSERT INTO lyn_user_roles VALUES (1, '5', 2);\n";

    private static void database() throws Exception {
        Path file = folder().resolve("app.sqlite");
        LynDb.connect(file.toString()).statement(SQL);
        for (int start = 1; start <= 2; start++) { // a start may leave something behind that the next one can't take
            LynDb.reset();
            Permissions.reset();
            LynDb.connect(file.toString());
            Permissions.ensureTables();
            Map<String, Object> may = new LinkedHashMap<>();
            for (Map<String, Object> u : LynDb.table("users").orderBy("id", "asc").get()) may.put(String.valueOf(u.get("name")), Permissions.effectivePermissions(u));
            // By the account's role, the group, no role that exists, and a role of their own
            eq("{Ann=[], Ed=[pages.edit, reports.view], Greta=[refunds.*], Sue=[], Una=[refunds.*]}", may.toString(), "start " + start);
            eq("[]", Permissions.listRoles().get(0).get("groupIds").toString(), "the first role's groups");
            eq("[1]", Permissions.listRoles().get(1).get("groupIds").toString(), "the second role's groups");
            eq("[3]", Permissions.listUserGroups().get(0).get("memberIds").toString(), "the group's members");
        }
        Map<String, LynDb.Migration> all = new TreeMap<>();
        for (String name : new String[] { "M20260101000001_users", "M20260102000001_notes", "M20261224000002_more" }) {
            all.put(name, new LynDb.Migration() {
                @Override public void up(LynDb.Conn db) { db.execute("CREATE TABLE made_" + name + " (id INTEGER)"); }
            });
        }
        eq("[M20261224000002_more]", new LynDb.Migrator().migrate(all).toString(), "only the one that waited runs");
    }

    /** A job's file as 0.7.3 wrote it. */
    private static void job(Path dir, char id, String name, Map<String, Object> payload, long at, Object... more) throws Exception {
        String jid = "job_" + String.join("", Collections.nCopies(32, String.valueOf(id)));
        Map<String, Object> rec = map("id", jid, "name", name, "payload", payload, "status", "queued", "percent", 0, "message", "Queued", "attempts", 0,
            "max_attempts", 3, "available_at", at, "created_at", at, "error", null, "result", null);
        rec.putAll(map(more));
        Files.write(dir.resolve(jid + ".json"), LynJson.stringify(rec).getBytes(StandardCharsets.UTF_8));
    }

    private static void queue() throws Exception {
        LynApp app = app("ui/pages/index.lynj", "public LynNode Home() { return (<h1>Home</h1>); }");
        Path dir = folder();
        long now = System.currentTimeMillis();
        job(dir, 'a', "boom", map("x", 1), now - 5_000, "status", "failed", "message", "Failed: no luck", "attempts", 1, "max_attempts", 1, "error", "no luck",
            "reservation", "b408e997f6b4f14c", "lease_until", now + 55_000);
        job(dir, 'b', "note", map("text", "waiting \u00e9"), now - 4_000);
        job(dir, 'c', "note", map("text", "delayed"), now + 86_400_000L);
        job(dir, 'd', "note", map("text", "unique"), now - 3_000, "unique_key", "u1");
        List<Object> ran = new ArrayList<>();
        LynQueue.useDirectory(dir);
        LynQueue.define("note", (payload, job) -> ran.add(payload.get("text")));
        LynQueue.define("boom", 1, (payload, job) -> ran.add("boom"));

        Map<String, Object> shown = studioOk(app, "queue", null);
        eq("{pending=2, delayed=1, reserved=0, failed=1, queues={default=3}}", shown.get("stats").toString(), "Studio counts them");
        Map<String, Object> failed = list(shown, "failed").get(0);
        eq("no luck", failed.get("error_message"), "and has the reason");
        eq((now - 5_000) / 1000, ((Number) failed.get("failed_at")).longValue(), "and a time, which 0.7.3 didn't write by that name");

        has(LynQueue.dispatchUnique("u1", "note", map("text", "again")), "job_ddd", "the key is still taken");
        LynQueue.workAll();
        eq("[waiting \u00e9, unique]", ran.toString(), "the waiting ones run, once");
        LynQueue.workAll();
        eq(2, ran.size(), "and not again");
        eq(1, ((Number) studioOk(app, "queue/retry", map("all", true)).get("retried")).intValue(), "the failed one can be tried again");
        LynQueue.workAll();
        eq("[waiting \u00e9, unique, boom]", ran.toString(), "and works this time");
        eq("{pending=0, delayed=1, reserved=0, failed=0, queues={default=1}}", studioOk(app, "queue", null).get("stats").toString(), "the delayed one waits");
    }

    private static void cache() throws Exception {
        Path dir = folder();
        LynCache.FileStore store = new LynCache.FileStore(dir);
        LynCache.use(store);
        store.put("kept", map("a", 1), 3600);
        store.put("lyn:live:seq", 19, null);
        LynAuth.useRevocationStore(new LynAuth.CacheRevocationStore(store));
        LynAuth.setSecret("0123456789abcdef0123456789abcdef");
        String open = LynAuth.encodeSession(map("id", 2), 3600), ended = LynAuth.encodeSession(map("id", 3), 3600);
        LynAuth.revokeToken(ended);
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*.cache")) {
            for (Path file : files) { // 0.7.3 didn't write an entry's key into its file
                Map<String, Object> rec = new LinkedHashMap<>(LynJson.parseObject(new String(Files.readAllBytes(file), StandardCharsets.UTF_8)));
                ok(rec.remove("key") != null, "this version writes it");
                Files.write(file, LynJson.stringify(rec).getBytes(StandardCharsets.UTF_8));
            }
        }
        eq("{a=1}", String.valueOf(LynCache.get("kept")), "an old entry");
        ok(LynAuth.decodeSession(open) != null && LynAuth.decodeSession(ended) == null, "who signed out stays signed out");
        LiveHub hub = new LiveHub();
        hub.shareThrough(store);
        try {
            ok(hub.notify("news", "new").id() > 19, "events go on with higher numbers");
        } finally {
            hub.shareThrough(null);
        }
    }
}
