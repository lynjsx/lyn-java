package dev.lyn;

import dev.lyn.auth.LynAuth;
import dev.lyn.cache.LynCache;
import dev.lyn.cli.LynCli;
import dev.lyn.db.LynDb;
import dev.lyn.env.LynEnv;
import dev.lyn.http.LynApp;
import dev.lyn.json.LynJson;
import dev.lyn.queue.LynQueue;
import dev.lyn.testing.LynAppTester;
import dev.lyn.ui.RemoteRegistry;
import dev.lyn.util.Java8;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The project format every Lyn port shares (docs/project-structure.md): what {@code lynj new} writes, each key of
 * lyn.json, the names read before it, and a lyn.json or .env that is broken or was written on Windows.
 */
@SuppressWarnings("unchecked")
public final class ProjectLayoutTest {
    private static int assertions = 0;

    public static void main(String[] args) throws Exception {
        System.out.println("ProjectLayoutTest PASSED (" + runAll() + " assertions)!");
    }

    public static int runAll() throws Exception {
        assertions = 0;
        reset();
        try {
            newApp();
            newAppNames();
            newInAFolderWithFiles();
            standardKeys();
            sourceFolders();
            bootstrap();
            databaseKey();
            oldNames();
            brokenLynJson();
            hints();
            envFile();
            generators();
            serve();
            crudAndOnlineComponents();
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
        LynEnv.clear();
        RemoteRegistry.setFetcher(null);
    }

    // ---------------------------------------------------------------------------------------------

    private static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError("Assertion failed: " + msg);
    }

    private static void eq(Object expected, Object actual, String msg) {
        assertions++;
        if (!Objects.equals(expected, actual)) throw new AssertionError(msg + " — expected <" + expected + "> but got <" + actual + ">");
    }

    private static Path temp() throws IOException { return Files.createTempDirectory("lynj layout ü-").toRealPath(); }

    private static Path project(String... files) throws IOException {
        Path dir = temp();
        for (int i = 0; i < files.length; i += 2) write(dir.resolve(files[i]), files[i + 1]);
        return dir;
    }

    private static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Java8.writeString(file, text);
    }

    private static final class Ran {
        final int code;
        final String out, err;
        Ran(int code, String out, String err) { this.code = code; this.out = out; this.err = err; }
        @Override public String toString() { return code + ": " + out + err; }
    }

    private static Ran cli(Object... args) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream(), err = new ByteArrayOutputStream();
        String[] words = new String[args.length];
        for (int i = 0; i < args.length; i++) words[i] = String.valueOf(args[i]);
        int code = LynCli.run(words, new PrintStream(out, true, "UTF-8"), new PrintStream(err, true, "UTF-8"));
        return new Ran(code, out.toString("UTF-8"), err.toString("UTF-8"));
    }

    private static Ran done(Ran r, String what) { eq(0, r.code, what + " succeeds: " + r); return r; }
    private static Ran failed(Ran r, String part, String what) {
        eq(1, r.code, what + " fails: " + r);
        ok(r.err.contains(part), what + " says why: " + r);
        return r;
    }

    private interface Work { void run() throws Exception; }

    /** What {@code work} writes to stderr. */
    private static String stderr(Work work) throws Exception {
        PrintStream before = System.err;
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        System.setErr(new PrintStream(buf, true, "UTF-8"));
        try { work.run(); } finally { System.setErr(before); }
        return buf.toString("UTF-8");
    }

    private static List<String> filesOf(Path dir) throws IOException {
        try (Stream<Path> s = Files.walk(dir)) {
            return s.filter(Files::isRegularFile).map(p -> dir.relativize(p).toString().replace('\\', '/')).sorted().collect(Collectors.toList());
        }
    }

    private static final String PAGE = "public LynNode Home() { return (<p>home</p>); }";

    // ---------------------------------------------------------------------------------------------
    // lynj new

    private static void newApp() throws Exception {
        Path root = temp(), dir = root.resolve("my-shop");
        Ran made = done(cli("new", dir), "lynj new");
        ok(made.out.contains("Created a new Lyn Java app in " + dir) && made.out.contains("http://127.0.0.1:8080/"), "says where and how to start it: " + made);
        eq(Java8.listOf(".env", ".gitignore", "app/Accounts.java", "app/AppSetup.java", "database/migrations/.gitkeep", "database/migrations/M2026_01_01_000001_create_users.java", "lyn.json",
            "public/style.css", "ui/api/account.lynj", "ui/components/Counter.lynj", "ui/pages/dashboard.lynj", "ui/pages/index.lynj", "ui/pages/layout.lynj", "ui/pages/login.lynj",
            "ui/pages/not_found.lynj", "ui/pages/register.lynj"), filesOf(dir), "exactly the standard layout");
        done(cli("new", root.resolve("small"), "--minimal"), "a small one");
        eq(Java8.listOf(".env", ".gitignore", "app/AppSetup.java", "database/migrations/.gitkeep", "lyn.json", "public/style.css", "ui/components/Counter.lynj",
            "ui/pages/index.lynj", "ui/pages/layout.lynj", "ui/pages/not_found.lynj"), filesOf(root.resolve("small")), "--minimal has no accounts");

        Map<String, Object> json = LynJson.parseObject(Java8.readString(dir.resolve("lyn.json")));
        eq("{\"name\":\"My Shop\",\"sources\":{\"ui\":\"\"},\"pages\":\"ui/pages\",\"components\":\"ui/components\",\"extension\":\"lynj\",\"public\":\"public\",\"cache\":\".lyn-cache\","
            + "\"navigation\":\"spa\",\"bootstrap\":\"app/AppSetup.java\",\"database\":\"database/app.sqlite\",\"migrations\":\"database/migrations\",\"port\":8080}",
            LynJson.stringify(json), "exactly the standard keys, in their order");

        Map<String, String> env = LynEnv.load(dir.resolve(".env"));
        LynEnv.clear();
        eq(new LinkedHashSet<>(Java8.listOf("APP_NAME", "APP_ENV", "APP_KEY")), env.keySet(), ".env's keys");
        eq("My Shop", env.get("APP_NAME"), "APP_NAME");
        eq("local", env.get("APP_ENV"), "APP_ENV");
        ok(env.get("APP_KEY").matches("[0-9a-f]{64}"), "APP_KEY is 32 random bytes");
        for (String line : new String[] { ".env", ".lyn-cache/", "database/*.sqlite" }) {
            ok(Arrays.asList(Java8.readString(dir.resolve(".gitignore")).split("\n")).contains(line), ".gitignore has " + line);
        }
        done(cli("new", root.resolve("other")), "a second app");
        ok(!Java8.readString(root.resolve("other/.env")).contains(env.get("APP_KEY")), "another app has another key");

        eq(null, LynConfig.load(dir).oldNamesNotice(), "no old names in it");
        LynEnv.clear();
        done(cli("check", dir), "lynj check on the new app");
        LynAppTester t = LynAppTester.fromDir(dir);
        ok(LynDb.hasConnection() && !Files.exists(dir.resolve("database/app.sqlite")), "the database is made on the first query, not at start");
        t.get("/").assertOk().assertSee("Welcome to My Shop").assertSee("<title>Home — My Shop</title>").assertSee("Clicks");
        t.get("/nothing/here").assertStatus(404).assertSee("/nothing/here");
        t.rpc("greet", " Ada ").assertOk().assertJsonPath("result", "Hello from Java, Ada!");
        t.get("/style.css").assertOk().assertSee("font");
        for (String secret : new String[] { "/.env", "/../.env", "/%2e%2e/.env", "/lyn.json", "/database/app.sqlite" }) t.get(secret).assertStatus(404).assertDontSee(env.get("APP_KEY"));
        t.get("/_lyn/studio").assertOk();
        LynDb.connection().execute("CREATE TABLE notes (id INTEGER PRIMARY KEY);");
        ok(Files.exists(dir.resolve("database/app.sqlite")), "lyn.json's database");
        t.withHeader("X-Lyn-Admin", "1").withHeader("Host", "localhost:8080").get("/_lyn/admin/api/schema").assertOk().assertJsonPath("title", "My Shop Admin");
        // The bootstrap's session middleware reads the cookie APP_KEY signs
        String token = LynAuth.encodeSession(Java8.<String, Object>linkedMap("id", 7, "name", "Ada"), 60);
        write(dir.resolve("ui/pages/me.lynj"), "public LynNode Me() { return (<p>{LynAuth.user() == null ? \"nobody\" : str(get(LynAuth.user(), \"name\"))}</p>); }");
        t.withHeader("Cookie", LynAuth.SESSION_COOKIE + "=" + token).get("/me").assertOk().assertSee("Ada");
        t.app().project().close();
        reset();
    }

    /** The name comes from the folder's, whatever is in it, and the pages with it in them compile. */
    private static void newAppNames() throws Exception {
        String[][] names = { { "my-shop_2", "My Shop 2" }, { "it's \"x\" <y> &", "It's \"x\" <y> &" }, { "a{b}c", "A{b}c" }, { "日本 ☕", "日本 ☕" }, { "back\\slash$HOME", "Back\\slash$HOME" },
            { "...", "Lyn App" }, { "élan", "Élan" }, { "new\nline", "New\nline" } };
        for (String[] n : names) {
            Path dir = temp().resolve(n[0]);
            done(cli("new", dir), "lynj new " + n[0]);
            eq(n[1], LynConfig.load(dir).name, "the name of " + n[0]);
            eq(n[1], LynEnv.get("APP_NAME"), "APP_NAME of " + n[0]);
            LynEnv.clear();
            Ran check = done(cli("check", dir), "the pages of " + n[0]);
            ok(check.out.contains("8 source files compiled cleanly"), n[0] + ": " + check);
            LynAppTester t = LynAppTester.fromDir(dir);
            String shown = n[1].replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;").replace("{", "&#123;").replace("}", "&#125;");
            t.get("/").assertOk().assertSee("Welcome to " + shown.replaceAll("\\s+", " "));
            t.app().project().close();
            reset();
        }
    }

    private static void newInAFolderWithFiles() throws Exception {
        Path dir = project("lyn.json", "{\"name\":\"Mine\",\"port\":9999}", ".env", "APP_KEY=mine\n", "ui/pages/index.lynj", PAGE);
        List<String> before = filesOf(dir);
        failed(cli("new", dir), "There are files in " + dir + " already", "lynj new in a folder with files");
        eq(before, filesOf(dir), "changes nothing");
        // A link counts too, also one that leads nowhere: it is never written through
        Path outside = temp().resolve("outside.txt"), linked = temp();
        Files.createSymbolicLink(linked.resolve(".gitignore"), outside);
        failed(cli("new", linked), "There are files in", "lynj new with a dangling link in the folder");
        ok(!Files.exists(outside), "nothing is written through the link");

        failed(cli("new"), "Usage: lynj new", "lynj new without a name");
        failed(cli("new", ""), "Usage: lynj new", "lynj new with an empty name");
        ok(done(cli("new", "--help"), "lynj new --help").out.contains("Usage: lynj new"), "lynj new --help");
        ok(!Files.exists(Paths.get("--help")), "makes no folder of that name");
        Path file = project("a-file", "x").resolve("a-file");
        failed(cli("new", file), "is a file, not a folder", "lynj new where a file is");
        Path readOnly = temp();
        if (readOnly.toFile().setWritable(false) && !Files.isWritable(readOnly)) { // root writes anywhere
            failed(cli("new", readOnly.resolve("app")), "no permission to write", "lynj new in a read-only folder");
            readOnly.toFile().setWritable(true);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // lyn.json

    private static void standardKeys() throws Exception {
        LynConfig none = LynConfig.load(temp());
        eq(null, none.name, "no name");
        eq(LynConfig.titleOf(none.root), none.title, "a page's title without one is the folder's name");
        eq(none.root.resolve("ui"), none.uiDir, "sources");
        eq(none.root.resolve("ui/pages"), none.pagesDir(), "pages");
        eq(none.root.resolve("ui/components"), none.componentsDir(), "components");
        eq(none.root.resolve("public"), none.publicDir, "public");
        eq(none.root.resolve(".lyn-cache"), none.cacheDir, "cache");
        eq("spa", none.navigation, "navigation");
        eq(null, none.bootstrap, "bootstrap");
        eq(null, none.database, "database");
        eq(none.root.resolve("database/migrations"), none.migrationsDir, "migrations");
        eq(8080, none.port, "port");

        Path elsewhere = temp();
        Path dir = project("lyn.json", LynJson.stringify(Java8.linkedMap("name", "Café </script> \"☕\"", "sources", Java8.linkedMap("web", ""), "pages", "web/screens", "components", "web/parts",
            "public", elsewhere.resolve("static").toString(), "cache", "tmp/lyn", "navigation", "mpa", "database", "data/my shop.sqlite", "migrations", "db/changes", "port", 9123, "host", "::1")),
            "web/screens/index.lynj", "public LynNode Home() { return (<Badge label=\"new\" />); }",
            "web/parts/Badge.lynj", "public LynNode Badge(String label) { return (<b class=\"badge\">{label}</b>); }");
        write(elsewhere.resolve("static/app.css"), "b { color: red; }");
        LynConfig c = LynConfig.load(dir);
        eq("Café </script> \"☕\"", c.name, "name");
        eq(dir.resolve("web"), c.uiDir, "sources");
        eq(dir.resolve("web/screens"), c.pagesDir(), "pages");
        eq(dir.resolve("web/parts"), c.componentsDir(), "components");
        eq(elsewhere.resolve("static"), c.publicDir, "public, an absolute path");
        eq(dir.resolve("tmp/lyn"), c.cacheDir, "cache");
        eq("mpa", c.navigation, "navigation");
        eq(dir.resolve("data/my shop.sqlite"), c.database, "database");
        eq(dir.resolve("db/changes"), c.migrationsDir, "migrations");
        eq(9123, c.port, "port");
        eq("::1", c.host, "host");
        eq(null, c.oldNamesNotice(), "nothing old");
        LynAppTester t = LynAppTester.fromDir(dir);
        t.get("/").assertOk().assertSee("<b class=\"badge\">new</b>").assertSee("<title>Café &lt;/script&gt; &quot;☕&quot;</title>");
        t.get("/app.css").assertOk().assertSee("red");
        LynAppTester.Result admin = t.withHeader("Host", "localhost:8080").get("/_lyn/admin/login");
        ok(!admin.body().contains("Café </script>"), "the name can't end the Admin Console's script");
        done(cli("cache", dir), "lynj cache");
        ok(Files.isDirectory(dir.resolve("tmp/lyn")), "writes to \"cache\"");
        t.app().project().close();

        Path noPages = project("lyn.json", "{\"pages\":false}", "ui/pages/index.lynj", PAGE, "ui/api/x.lynj", "@Route(\"/api/x\")\npublic Map<String, Object> x() { return mapOf(\"ok\", true); }");
        eq(null, LynConfig.load(noPages).pagesDir(), "\"pages\": false");
        t = LynAppTester.fromDir(noPages);
        t.get("/").assertStatus(404);
        t.get("/api/x").assertOk();
        failed(cli("make:page", "about", "--dir", noPages), "\"pages\": false", "make:page without a pages folder");
        t.app().project().close();
        reset();
    }

    private static void sourceFolders() throws Exception {
        String[] files = { "ui/pages/index.lynj", "public LynNode Home() { return (<Bill />); }", "billing/Bill.lynj", "public LynNode Bill() { return (<p>a bill</p>); }" };
        for (String sources : new String[] { "{\"ui\":\"\",\"billing\":\"\"}", "[\"ui\",\"billing\"]", "[\"ui\",\"billing\",\"ui/pages\"]" }) {
            Path dir = project(files);
            write(dir.resolve("lyn.json"), "{\"sources\":" + sources + "}");
            LynAppTester t = LynAppTester.fromDir(dir);
            t.get("/").assertOk().assertSee("a bill");
            eq(2, t.app().project().files().size(), sources + ": each file once");
            t.app().project().close();
        }
        for (String odd : new String[] { "{}", "[]", "null", "\"ui\"" }) {
            Path dir = project("lyn.json", "{\"sources\":" + odd + "}", "ui/pages/index.lynj", PAGE);
            eq(dir.resolve("ui"), LynConfig.load(dir).uiDir, "\"sources\": " + odd + " is ui/");
        }
        // No ui/ at all, and an empty one
        for (Path dir : new Path[] { temp(), project("ui/pages/.gitkeep", "") }) {
            LynAppTester t = LynAppTester.fromDir(dir);
            t.get("/").assertStatus(404);
            t.get("/_lyn/studio/api/routes").assertOk().assertJsonPath("pages", Collections.emptyList());
            t.get("/_lyn/studio/api/graph").assertOk();
            t.app().project().close();
        }
        reset();
    }

    private static void bootstrap() throws Exception {
        String setup = "public final class %s { public static void configure(dev.lyn.http.LynApp app) { app.use((r, n) -> { dev.lyn.http.LynResponse a = n.apply(r); a.headers.put(\"X-By\", \"%s\"); return a; }); } }";
        String[][] cases = {
            { "app/AppSetup.java", "app/AppSetup.java", "package dev.lyn.compiled;\n" + String.format(setup, "AppSetup", "file"), "file" },
            { "app/setup/Start.java", "app/setup/Start.java", "package app.setup;\n" + String.format(setup, "Start", "package"), "package" },
            { "app.Setup", "app/Setup.java", "package app;\n" + String.format(setup, "Setup", "class name"), "class name" },
            { null, "app/AppSetup.java", "package dev.lyn.compiled;\n" + String.format(setup, "AppSetup", "by its name"), "by its name" },
            { "  ", "app/AppSetup.java", "package dev.lyn.compiled;\n" + String.format(setup, "AppSetup", "blank"), "blank" },
            { "start/Boot.java", "start/Boot.java", "package dev.lyn.compiled;\n" + String.format(setup, "Boot", "outside app/"), "outside app/" } };
        for (String[] c : cases) {
            Path dir = project("lyn.json", c[0] == null ? "{}" : "{\"bootstrap\":" + LynJson.quote(c[0]) + "}", c[1], c[2], "ui/pages/index.lynj", PAGE);
            LynAppTester t = LynAppTester.fromDir(dir);
            eq(c[3], t.get("/").assertOk().header("X-By"), "\"bootstrap\": " + c[0]);
            t.app().project().close();
        }
        for (String missing : new String[] { "app/Nope.java", "app.Nope" }) {
            Path dir = project("lyn.json", "{\"bootstrap\":\"" + missing + "\"}", "ui/pages/index.lynj", PAGE);
            String said = null;
            try { LynApp.fromDir(dir); } catch (IllegalStateException e) { said = e.getMessage(); }
            ok(said != null && said.contains("bootstrap") && said.contains("Nope"), missing + " that isn't there stops the start: " + said);
        }
        reset();
    }

    private static void databaseKey() throws Exception {
        // The bootstrap's own connection is the default; lyn.json's file is then never made
        Path dir = project("lyn.json", "{\"database\":\"database/app.sqlite\"}", "ui/pages/index.lynj", PAGE, "app/AppSetup.java",
            "package dev.lyn.compiled;\npublic class AppSetup { public static void configure(dev.lyn.http.LynApp app) { dev.lyn.db.LynDb.connect(app.config().root.resolve(\"other.sqlite\").toString()); } }");
        LynApp app = LynApp.fromDir(dir);
        LynDb.connection().execute("CREATE TABLE t (id INTEGER);");
        ok(Files.exists(dir.resolve("other.sqlite")) && !Files.exists(dir.resolve("database/app.sqlite")), "the bootstrap's database comes first");
        app.project().close();
        reset();
        // No "database" and none connected: Studio says so, and the app runs
        Path none = project("ui/pages/index.lynj", PAGE);
        LynAppTester t = LynAppTester.fromDir(none);
        t.get("/").assertOk();
        ok(!LynDb.hasConnection(), "no database");
        t.get("/_lyn/studio/api/overview").assertOk().assertJsonPath("dbConnected", false);
        t.app().project().close();
        // Studio before the first query doesn't fail either
        Path lazy = project("lyn.json", "{\"database\":\"deep/er/app.sqlite\"}", "ui/pages/index.lynj", PAGE);
        t = LynAppTester.fromDir(lazy);
        eq(Collections.emptyList(), t.get("/_lyn/studio/api/db/tables").assertOk().jsonMap().get("tables"), "an empty database");
        t.app().project().close();
        reset();
    }

    private static void oldNames() throws Exception {
        String css = "b { color: red; }";
        Path dir = project("lyn.json", "{\"title\":\"Old Shop\",\"ui\":\"web\",\"publicDir\":\"static\",\"cacheDir\":\".old-cache\",\"navigation\":\"ssr\"}",
            "web/pages/index.lynj", "public LynNode Home() { return (<p>{Shop.hello()}</p>); }", "static/app.css", css,
            "src/Shop.java", "package dev.lyn.compiled;\npublic class Shop { public static String hello() { return \"from src\"; } }",
            "src/AppSetup.java", "package dev.lyn.compiled;\npublic class AppSetup { public static void configure(dev.lyn.http.LynApp app) { dev.lyn.db.LynDb.connect(app.config().root.resolve(\"old.sqlite\").toString()); } }",
            "src/migrations/M1_notes.java", "package dev.lyn.compiled;\npublic class M1_notes implements dev.lyn.db.LynDb.Migration { public void up(dev.lyn.db.LynDb.Conn db) { db.execute(\"CREATE TABLE notes (id INTEGER)\"); } }");
        final LynConfig[] read = new LynConfig[1];
        String said = stderr(() -> { read[0] = LynConfig.load(dir); LynConfig.load(dir); });
        eq("[lyn] lyn.json: \"title\" is now \"name\", \"ui\" is now \"sources\", \"publicDir\" is now \"public\", \"cacheDir\" is now \"cache\", \"navigation\": \"ssr\" is now \"mpa\"; "
            + "src/ is now app/ (migrations: database/migrations/) (the old names still work)", said.trim(), "one line, once");
        LynConfig c = read[0];
        eq("Old Shop", c.name, "title");
        eq(dir.resolve("web"), c.uiDir, "ui");
        eq(dir.resolve("static"), c.publicDir, "publicDir");
        eq(dir.resolve(".old-cache"), c.cacheDir, "cacheDir");
        eq("mpa", c.navigation, "ssr");
        LynAppTester t = LynAppTester.fromDir(dir);
        t.get("/").assertOk().assertSee("from src").assertSee("<title>Old Shop</title>");
        t.get("/app.css").assertOk().assertSee("red");
        ok(done(cli("migrate", dir), "lynj migrate").out.contains("M1_notes"), "a migration in src/migrations runs");
        ok(LynDb.hasTable("notes"), "in the database src/AppSetup.java connected");
        eq("ran", ((Map<String, Object>) ((List<Object>) t.get("/_lyn/studio/api/migrations").assertOk().jsonMap().get("migrations")).get(0)).get("status"), "Studio lists it");
        done(cli("make:job", "SendMail", "--dir", dir), "make:job");
        ok(Files.exists(dir.resolve("src/SendMailJob.java")) && !Files.exists(dir.resolve("app")), "a project with src/ and no app/ keeps its folder");
        t.app().project().close();
        reset();

        eq(dir.resolve("web"), LynConfig.load(rewrite(dir, "{\"uiDir\":\"web\"}")).uiDir, "uiDir");
        ok(LynConfig.load(dir).oldNamesNotice().contains("\"uiDir\" is now \"sources\""), "uiDir's notice");

        // Both the old key and the new one: the new one counts, and nothing is said about the old one
        Path both = project("lyn.json", "{\"title\":\"Old\",\"name\":\"New\",\"ui\":\"old\",\"sources\":{\"ui\":\"\"},\"publicDir\":\"old\",\"public\":\"public\",\"cacheDir\":\"old\",\"cache\":\"c\"}",
            "app/A.java", "package dev.lyn.compiled;\npublic class A { public static String a() { return \"app\"; } }",
            "src/B.java", "package dev.lyn.compiled;\npublic class B { public static String b() { return \"src\"; } }",
            "ui/pages/index.lynj", "public LynNode Home() { return (<p>{A.a()} {B.b()}</p>); }");
        c = LynConfig.load(both);
        eq("New", c.name, "name beats title");
        eq(both.resolve("ui"), c.uiDir, "sources beats ui");
        eq(both.resolve("public"), c.publicDir, "public beats publicDir");
        eq(both.resolve("c"), c.cacheDir, "cache beats cacheDir");
        eq("src/ is now app/ (migrations: database/migrations/) (the old names still work)", c.oldNamesNotice(), "only src/ is old");
        t = LynAppTester.fromDir(both);
        t.get("/").assertOk().assertSee("app src");
        done(cli("make:job", "Both", "--dir", both), "make:job with both folders");
        ok(Files.exists(both.resolve("app/BothJob.java")), "goes to app/");
        t.app().project().close();

        // A Maven or Gradle module isn't Lyn's old src/, and its app/ module isn't Lyn's either
        eq(null, LynConfig.load(project("src/main/java/x/Main.java", "package x; class Main {}")).oldNamesNotice(), "src/main is the build tool's");
        Path module = project("app/build.gradle", "", "app/src/main/java/x/Broken.java", "not java", "ui/pages/index.lynj", PAGE);
        t = LynAppTester.fromDir(module);
        t.get("/").assertOk();
        t.app().project().close();
        eq(null, LynConfig.load(project("src/notes.txt", "x")).oldNamesNotice(), "a src/ without Java");
        reset();
    }

    private static void hints() throws Exception {
        String[][] cases = {
            { "{\"trusted_proxis\":[\"10.0.0.1\"]}", "lyn.json: \"trusted_proxis\" isn't a setting: did you mean \"trusted_proxies\"?" },
            { "{\"Studio\":false,\"prot\":80}", "lyn.json: \"Studio\" isn't a setting: did you mean \"studio\"? \"prot\" isn't a setting: did you mean \"port\"?" },
            { "{\"source\":\"ui\"}", "lyn.json: \"source\" isn't a setting: did you mean \"sources\"?" },
            { "{\"$schema\":\"x\",\"version\":\"1\",\"description\":\"\",\"ab\":1,\"\":1,\"scripts\":{}}", null },
            { "{\"trusted_proxies\":[],\"trustedProxies\":[],\"port\":80,\"title\":\"x\"}", null },
            { "{\"stud\\u0000io\":1}", "lyn.json: \"stud\\u0000io\" isn't a setting: did you mean \"studio\"?" },
        };
        for (String[] c : cases) eq(c[1], LynConfig.load(project("lyn.json", c[0])).misspelledNotice(), "what is said about " + c[0]);
        Path crlf = project(".env", "\ufeffA_ONE=1\r\nA_TWO=\"two\"\r\n# note\r\nA_THREE=3 # three\r\n", "lyn.json", "{\r\n\"name\": \"Shop\"\r\n}\r\n");
        eq("Shop", LynConfig.load(crlf).name, "Windows line endings in lyn.json");
        eq("1 two 3", dev.lyn.env.LynEnv.get("A_ONE") + " " + dev.lyn.env.LynEnv.get("A_TWO") + " " + dev.lyn.env.LynEnv.get("A_THREE"), "and in .env");

        try (java.net.ServerSocket all = new java.net.ServerSocket(0)) {
            int port = all.getLocalPort();
            eq("WARNING: another program answers at port " + port + " already, and http://localhost:" + port + " may lead to it. Use another --port.",
                LynCli.otherServer("127.0.0.1", port), "a server on all addresses is noticed");
            eq(null, LynCli.otherServer("0.0.0.0", port), "a server for other computers would fail to start by itself");
            all.close();
            eq(null, LynCli.otherServer("127.0.0.1", port), "nobody there");
        }
        eq(null, LynCli.otherServer("127.0.0.1", 0), "any free port");
        reset();
    }

    private static Path rewrite(Path dir, String lynJson) throws IOException {
        Java8.writeString(dir.resolve("lyn.json"), lynJson);
        return dir;
    }

    private static void brokenLynJson() throws Exception {
        for (String bad : new String[] { "", "null", "{", "nonsense", "[1,2]", "\"x\"", "{\"name\":\"x\",}", "{\"port\":8080} {}", "{\"name\":\"a" }) {
            Path dir = project("lyn.json", bad, "ui/pages/index.lynj", PAGE);
            if (!bad.isEmpty() && !bad.equals("null")) {
                // It may have said "studio": false, or which class holds the access rules: no app starts without it
                stops(dir, "lyn.json can't be read: ");
                continue;
            }
            final LynConfig[] c = new LynConfig[1];
            eq("", stderr(() -> c[0] = LynConfig.load(dir)), "an empty lyn.json has no settings, which is fine");
            eq(8080, c[0].port, "defaults for " + bad);
            eq(null, c[0].name, "no name from " + bad);
            LynAppTester t = LynAppTester.fromDir(dir);
            t.get("/").assertOk().assertSee("home");
            t.app().project().close();
        }
        // A key with a value of the wrong type is named and counts as not set; keys nobody knows are left alone
        Path dir = project("lyn.json", "{\"name\":5,\"pages\":[],\"components\":{},\"public\":false,\"cache\":1,\"navigation\":true,\"database\":[],\"migrations\":0,"
            + "\"port\":\"9000\",\"studio_hosts\":\"x\",\"trusted_proxies\":[1,\"10.0.0.1\"],\"dev\":\"yes\",\"future\":{\"key\":[1]},\"hsts\":\"on\",\"host\":null}", "ui/pages/index.lynj", PAGE);
        final LynConfig[] twice = new LynConfig[1];
        String named = stderr(() -> { LynConfig.load(dir); twice[0] = LynConfig.load(dir); });
        eq("[lyn] lyn.json: \"name\" must be text, \"pages\" must be text or false, \"components\" must be text, "
            + "\"public\" must be text, \"cache\" must be text, \"navigation\" must be text, \"database\" must be text, \"migrations\" must be text, "
            + "\"port\" must be a number, \"dev\" must be true or false, \"hsts\" must be true, false or a number of seconds, \"studio_hosts\" must be a list of texts, "
            + "\"trusted_proxies\" must be a list of texts (ignored: the default is used)", named.trim(), "each key by its name, once");
        LynConfig c = twice[0];
        eq(Java8.listOf(null, dir.resolve("ui"), dir.resolve("ui/pages"), dir.resolve("ui/components"), dir.resolve("public"), dir.resolve(".lyn-cache"), "spa", null, null, dir.resolve("database/migrations"), 8080, true),
            Java8.listOf(c.name, c.uiDir, c.pagesDir(), c.componentsDir(), c.publicDir, c.cacheDir, c.navigation, c.bootstrap, c.database, c.migrationsDir, c.port, c.dev), "defaults for wrong types");
        eq(Java8.listOf("10.0.0.1"), c.trustedProxies, "a list keeps the entries it can use");
        Path one = project("lyn.json", "{\"port\":\"x\",\"name\":\"Shop\",\"navigation\":\"mpa\",\"pages\":\"ui/screens\",\"sources\":[\"ui\"],\"redirectHosts\":[\"a.example\",false]}");
        named = stderr(() -> twice[0] = LynConfig.load(one));
        c = twice[0];
        eq(Java8.listOf("Shop", "mpa", one.resolve("ui/screens"), one.resolve("ui"), 8080), Java8.listOf(c.name, c.navigation, c.pagesDir(), c.uiDir, c.port), "one wrong key doesn't cost the others");
        eq("[lyn] lyn.json: \"port\" must be a number, \"redirectHosts\" must be a list of texts (ignored: the default is used)", named.trim(), "and it is named");
        // lynj check fails until they are right, and Studio's Diagnostics tab names them
        LynProject.CheckResult res = new LynProject(LynConfig.load(one)).checkAll();
        eq(1, res.diagnostics().size(), "one problem");
        eq(one.resolve("lyn.json") + ":1", res.diagnostics().get(0).get("file") + ":" + res.diagnostics().get(0).get("line"), "in lyn.json");
        ok(!res.ok() && String.valueOf(res.diagnostics().get(0).get("message")).contains("\"port\" must be a number"), "which keys: " + res.diagnostics());
        // Without its folders or its bootstrap (where the access rules are) the app doesn't start
        String setup = "package dev.lyn.compiled;\npublic class AppSetup {\n  public static void configure(dev.lyn.http.LynApp app) {}\n}\n";
        for (String wrong : new String[] { "\"sources\":7", "\"sources\":\" \"", "\"sources\":[\"ui\",5]", "\"sources\":[7, null, \"\"]", "\"sources\":{\"\":\"\"}" }) {
            stops(project("lyn.json", "{" + wrong + "}", "ui/pages/index.lynj", PAGE), "lyn.json: \"sources\" must be an object or a list of folder names");
        }
        for (String wrong : new String[] { "9", "[\"app/AppSetup.java\"]", "true", "{}" }) {
            stops(project("lyn.json", "{\"bootstrap\":" + wrong + "}", "ui/pages/index.lynj", PAGE, "app/AppSetup.java", setup), "lyn.json: \"bootstrap\" must be text");
        }
        // As Windows editors write it: a BOM and \r\n
        Path windows = project("lyn.json", "\ufeff{\r\n  \"name\": \"Shop\",\r\n  \"port\": 9001\r\n}\r\n",
            "ui/pages/index.lynj", "public LynNode Home() {\r\n    int n = state(0);\r\n    return (\r\n        <p>\r\n            lines\r\n            <button onClick={() -> { n++; }}>{n}</button>\r\n        </p>\r\n    );\r\n}\r\n",
            "app/AppSetup.java", "package dev.lyn.compiled;\r\npublic class AppSetup {\r\n  public static void configure(dev.lyn.http.LynApp app) {}\r\n}\r\n");
        eq("Shop", LynConfig.load(windows).name, "a BOM is skipped");
        eq(9001, LynConfig.load(windows).port, "\\r\\n");
        LynAppTester t = LynAppTester.fromDir(windows);
        t.get("/").assertOk().assertSee("lines");
        t.app().project().close();
        reset();
    }

    /** The app in {@code dir} doesn't start, and the command line says why in one line. */
    private static void stops(Path dir, String why) throws Exception {
        String said = stderr(() -> {
            for (Work start : new Work[] { () -> LynConfig.load(dir), () -> LynApp.fromDir(dir) }) {
                try {
                    start.run();
                } catch (IllegalStateException e) {
                    ok(e.getMessage().startsWith(dir.toString()) && e.getMessage().contains(why), "why: " + e.getMessage());
                    continue;
                }
                throw new AssertionError("started with " + Java8.readString(dir.resolve("lyn.json")));
            }
        });
        eq("", said, "nothing about defaults");
        for (String cmd : new String[] { "check", "serve" }) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(), err = new ByteArrayOutputStream();
            eq(1, LynCli.run(new String[] { cmd, dir.toString() }, new PrintStream(out, true, "UTF-8"), new PrintStream(err, true, "UTF-8")), cmd + " fails");
            String text = err.toString("UTF-8");
            ok(text.startsWith("Error: ") && text.contains(why) && text.trim().split("\n").length == 1 && out.size() == 0, cmd + " says why: " + text);
        }
    }

    private static void envFile() throws Exception {
        String[] text = { "\ufeffAPP_KEY=\"k#1\"", "# a comment", "", "export REGION = eu ", "QUOTED='a \"b\" $c'", "ESCAPED=\"a\\tb\\nc\\\"d\\\\n\\x\"", "PLAIN=va=lue # note", "EMPTY=", "=nothing", "no equals sign",
            "UNICODE=ü ☕", "PATH=/not/this/one" };
        for (String end : new String[] { "\n", "\r\n" }) {
            Path dir = project(".env", String.join(end, text) + end);
            LynConfig.load(dir);
            eq("k#1", LynEnv.get("APP_KEY"), "after a BOM, in quotes");
            eq("eu", LynEnv.get("REGION"), "export");
            eq("a \"b\" $c", LynEnv.get("QUOTED"), "single quotes");
            eq("a\tb\nc\"d\\n\\x", LynEnv.get("ESCAPED"), "escapes in double quotes, once each");
            eq("va=lue", LynEnv.get("PLAIN"), "a note after the value");
            eq("none", LynEnv.get("EMPTY", "none"), "an empty value");
            eq("ü ☕", LynEnv.get("UNICODE"), "UTF-8");
            eq(System.getenv("PATH"), LynEnv.get("PATH"), "the process environment comes first");
            LynEnv.clear();
        }
        // APP_ENV=production in .env turns development and Studio off, whatever lyn.json says
        Path live = project(".env", "APP_ENV=production\nAPP_KEY=0123456789abcdef0123456789abcdef\n", "lyn.json", "{\"dev\":true,\"studio\":true}", "ui/pages/index.lynj", PAGE);
        LynAppTester t = LynAppTester.fromDir(live);
        t.get("/").assertOk().assertDontSee("lyn-hmr");
        for (String path : new String[] { "/_lyn/studio", "/_lyn/studio/api/overview", "/_lyn/admin", "/_lyn/hmr" }) t.get(path).assertStatus(404);
        t.studioPost("/_lyn/studio/api/db/query", Java8.linkedMap("sql", "SELECT 1")).assertStatus(404);
        t.app().project().close();
        reset();
        // No .env: the app and Studio's list of variables work
        t = LynAppTester.fromDir(project("ui/pages/index.lynj", PAGE));
        t.get("/_lyn/studio/api/overview").assertOk().assertJsonPath("env", Collections.emptyList());
        t.app().project().close();
        reset();
    }

    // ---------------------------------------------------------------------------------------------
    // The commands that write into it

    private static void generators() throws Exception {
        Path dir = project("lyn.json", "{\"pages\":\"ui/screens\",\"components\":\"ui/parts\",\"migrations\":\"db/changes\"}");
        String[][] made = { { "make:page", "users/[id]", "ui/screens/users/[id].lynj" }, { "make:component", "UserCard", "ui/parts/UserCard.lynj" }, { "make:endpoint", "reports", "ui/api/reports.lynj" },
            { "make:job", "SendReport", "app/SendReportJob.java" }, { "make:middleware", "Audit", "app/Audit.java" } };
        for (String[] m : made) {
            ok(done(cli(m[0], m[1], "--dir", dir), m[0]).out.contains(dir.resolve(m[2]).toString()), m[0] + " names its file");
            ok(Files.isRegularFile(dir.resolve(m[2])), m[2]);
            String text = Java8.readString(dir.resolve(m[2]));
            failed(cli(m[0], m[1], "--dir", dir), "already exists", m[0] + " twice");
            eq(text, Java8.readString(dir.resolve(m[2])), m[2] + " isn't overwritten");
        }
        for (String name : new String[] { "create_notes", "add_done_to_notes", "tidy_up" }) done(cli("make:migration", name, "--dir", dir), "make:migration " + name);
        try (Stream<Path> s = Files.list(dir.resolve("db/changes"))) {
            for (Path p : s.collect(Collectors.toList())) ok(p.getFileName().toString().matches("M\\d{4}_\\d\\d_\\d\\d_\\d{6}_(create_notes|add_done_to_notes|tidy_up)\\.java"), "in the migrations folder: " + p.getFileName());
        }
        for (String[] bad : new String[][] { { "make:page", "../x" }, { "make:page", "/" }, { "make:component", "lower" }, { "make:component", "../X" }, { "make:endpoint", "a/b" }, { "make:job", "x.y" },
            { "make:migration", "Drop Table" }, { "make:middleware", "" } }) {
            eq(1, cli(bad[0], bad[1], "--dir", dir).code, String.join(" ", bad) + " is refused");
        }
        failed(cli("make:page"), "Usage: lynj make:", "make:page without a name");
        failed(cli("make:nothing", "X"), "Unknown command make:nothing", "an unknown generator");
        done(cli("check", dir), "everything generated compiles");
        reset();
    }

    private static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) { return s.getLocalPort(); }
    }

    private static void serve() throws Exception {
        int port = freePort();
        Path dir = project("lyn.json", "{\"port\":" + port + "}", "ui/pages/index.lynj", PAGE);
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(buf, true, "UTF-8");
        Thread server = new Thread(() -> LynCli.run(new String[] { "serve", dir.toString(), "--no-worker" }, out, out));
        server.setDaemon(true);
        server.start();
        for (int i = 0; i < 400 && !buf.toString("UTF-8").contains("Health:"); i++) Thread.sleep(25);
        try {
            ok(buf.toString("UTF-8").contains("http://127.0.0.1:" + port + "/_lyn/studio"), "serves at lyn.json's port: " + buf.toString("UTF-8"));
            HttpURLConnection c = (HttpURLConnection) new URL("http://127.0.0.1:" + port + "/").openConnection();
            eq(200, c.getResponseCode(), "a page over HTTP");
            c.disconnect();
            failed(cli("serve", dir), "Can't listen on 127.0.0.1:" + port, "a second server on the same port");
            ok(failed(cli("serve", dir, "--port", port), "--port=" + (port + 1), "a port that is taken").err.contains("another program"), "says what to do");
        } finally {
            server.interrupt();
            server.join(5000);
        }
        for (String bad : new String[] { "--port=abc", "--port=70000", "--port=-5", "--split-port=x" }) failed(cli("serve", dir, bad), "is not a port", "serve " + bad);
        failed(cli("serve", rewrite(dir, "{\"port\":123456}")), "lyn.json \"port\": '123456' is not a port", "a port in lyn.json that can't be one");
        reset();
    }

    /** Secrets and rights of a table: neither in the page's HTML nor in what its functions answer, nor can they be saved. */
    private static void generatedPagesKeepSecrets(Path dir) throws Exception {
        LynDb.Conn db = LynDb.connection();
        db.execute("CREATE TABLE users (id INTEGER PRIMARY KEY, name TEXT NOT NULL, email TEXT NOT NULL, author TEXT, age INTEGER, password_hash TEXT NOT NULL, role TEXT NOT NULL DEFAULT 'member', "
            + "is_admin INTEGER NOT NULL DEFAULT 0, remember_token TEXT, api_key TEXT, salt TEXT, otp TEXT, permissions TEXT, team TEXT NOT NULL DEFAULT 'none', created_at TEXT);");
        db.execute("INSERT INTO users (id, name, email, password_hash, role, remember_token, api_key, salt, otp, permissions) VALUES (1, 'Ada', 'ada@example.com', 'HIDDEN-1', 'HIDDEN-2', 'HIDDEN-3', 'HIDDEN-4', 'HIDDEN-5', 'HIDDEN-6', 'HIDDEN-7');");
        Path file = dir.resolve("ui/pages/users.lynj");
        for (String how : new String[] { "", "--virtual" }) {
            Ran made = done(how.isEmpty() ? cli("ui:crud", "User", dir, "--public") : cli("ui:crud", "User", dir, how, "--public", "--force"), "ui:crud users " + how);
            ok(made.out.contains("(name, email, author, age, team)"), "the columns: " + made.out);
            String source = Java8.readString(file);
            TestKit.has(source, "// Left out, as they hold secrets or rights: password_hash (can't be empty), role, is_admin, remember_token, api_key, salt, otp, permissions.\n", "named in the page");
            TestKit.has(source, "// A new row needs a value for what can't be empty", "and what to do");
            LynAppTester t = LynAppTester.fromDir(dir);
            String html = t.get("/users").assertOk().body(), list = t.rpc("listUsers", "Ada").assertOk().body();
            Map<String, Object> sent = Java8.linkedMap("id", 1, "name", "Ada L", "email", "ada@example.com", "age", "", "team", "army", "role", "admin", "is_admin", 1, "password_hash", "mine");
            String saved = t.rpc("saveUser", sent).assertOk().body();
            TestKit.has(html, "ada@example.com", "the page");
            TestKit.has(saved, "Ada L", "saved");
            for (String answer : new String[] { html, list, saved }) {
                TestKit.hasNot(answer, "HIDDEN", "a secret");
                for (String column : new String[] { "password_hash", "is_admin", "remember_token", "api_key", "salt", "permissions" }) TestKit.hasNot(answer, column, "a hidden column");
            }
            eq("{password_hash=HIDDEN-1, role=HIDDEN-2, is_admin=0, age=null}", String.valueOf(LynDb.table("users").select("password_hash", "role", "is_admin", "age").first()), "not saved; an empty number is a NULL");
            t.rpc("saveUser", Java8.linkedMap("id", 1, "name", "Ada", "email", "ada@example.com", "team", "")).assertStatus(422); // NOT NULL with a default
            t.app().project().close();
        }
        TestKit.write(dir, "ui/pages/users.lynj", Java8.readString(file).replace("    if (get(input, \"id\") == null) {", "    clean.put(\"password_hash\", \"HIDDEN-8\");\n    if (get(input, \"id\") == null) {"));
        LynAppTester t = LynAppTester.fromDir(dir);
        String added = t.rpc("saveUser", Java8.linkedMap("name", "Grace", "email", "g@example.com", "team", "navy")).assertOk().body();
        TestKit.has(added, "Grace", "a new row, with what the comment asks for");
        TestKit.hasNot(added, "HIDDEN", "still not answered");
        t.app().project().close();

        done(cli("ui:crud", "User", dir, "--fields=name:string,role:string", "--public", "--force"), "columns the developer names");
        TestKit.hasNot(Java8.readString(file), "Left out", "nothing is left out then");
        t = LynAppTester.fromDir(dir);
        TestKit.has(t.rpc("listUsers").assertOk().body(), "HIDDEN-2", "theirs to show");
        t.app().project().close();

        db.execute("CREATE TABLE plains (id INTEGER PRIMARY KEY, author TEXT, keyboard TEXT);");
        db.execute("CREATE TABLE vaults (id INTEGER PRIMARY KEY, secret TEXT NOT NULL, \"odd token\nx();\" TEXT, created_at TEXT);");
        db.execute("CREATE TABLE odds (id INTEGER PRIMARY KEY, amount INTEGER, \"a token\nx();\" TEXT);");
        done(cli("ui:crud", "Plain", dir), "no secrets");
        TestKit.hasNot(Java8.readString(dir.resolve("ui/pages/plains.lynj")), "Left out", "author and keyboard are none");
        failed(cli("ui:crud", "Vault", dir), "(secret, odd token_x___)", "a table of secrets alone");
        ok(!Files.exists(dir.resolve("ui/pages/vaults.lynj")), "no page written");
        done(cli("ui:crud", "Odd", dir, "--public"), "a column's name can't end the comment");
        TestKit.has(Java8.readString(dir.resolve("ui/pages/odds.lynj")), "rights: a token_x___.\n", "made harmless");
        t = LynAppTester.fromDir(dir);
        t.rpc("saveOdd", Java8.linkedMap("amount", 5)).assertOk();
        t.rpc("listOdds", "5").assertOk().assertJsonPath("result.total", 1); // numbers alone: nothing to search in
        t.app().project().close();
    }

    /** Ids and values that a browser would round, and rows that the database keeps or leaves out. */
    private static void generatedPagesKeepNumbers(Path dir) throws Exception {
        LynDb.Conn db = LynDb.connection();
        db.execute("CREATE TABLE coins (id INTEGER PRIMARY KEY, name TEXT NOT NULL, worth INTEGER, price REAL);");
        db.execute("INSERT INTO coins VALUES (5, 'five', 1, 0.1), (9007199254740992, 'even', 9007199254740993, 2.5), (9007199254740993, 'odd', -9223372036854775808, NULL);");
        db.execute("CREATE TRIGGER coins_kept BEFORE DELETE ON coins WHEN old.name = 'kept' BEGIN SELECT RAISE(IGNORE); END;");
        db.execute("CREATE TRIGGER coins_same BEFORE UPDATE ON coins WHEN new.name = 'no' BEGIN SELECT RAISE(IGNORE); END;");
        db.execute("CREATE TRIGGER coins_out BEFORE INSERT ON coins WHEN new.name = 'no' BEGIN SELECT RAISE(IGNORE); END;");
        done(cli("ui:crud", "Coin", dir, "--public"), "ui:crud coins");
        LynAppTester t = LynAppTester.fromDir(dir);
        String page = t.get("/coins").assertOk().body(), rows = t.rpc("listCoins").assertOk().body();
        for (String sent : new String[] { page, rows }) {
            TestKit.has(sent, "\"id\":5,", "a small id is a number");
            TestKit.has(sent, "\"id\":\"9007199254740992\"", "a large one a text");
            TestKit.has(sent, "\"id\":\"9007199254740993\"", "and exact");
            TestKit.has(sent, "\"worth\":\"9007199254740993\"", "a value too");
            TestKit.has(sent, "\"worth\":\"-9223372036854775808\"", "the smallest long too");
        }
        // The form saves the row as it was shown, and only that one
        Map<String, Object> shown = null;
        for (Map<String, Object> r : (List<Map<String, Object>>) ((Map<String, Object>) ((Map<String, Object>) t.rpc("listCoins").json()).get("result")).get("items")) if ("9007199254740992".equals(r.get("id"))) shown = new LinkedHashMap<>(r);
        t.rpc("saveCoin", shown).assertOk().assertJsonPath("result.id", "9007199254740992");
        eq("[{id=5, name=five, worth=1, price=0.1}, {id=9007199254740992, name=even, worth=9007199254740993, price=2.5}, {id=9007199254740993, name=odd, worth=-9223372036854775808, price=null}]",
            String.valueOf(LynDb.table("coins").orderBy("id", "ASC").get()), "unchanged");
        shown.put("name", "changed");
        t.rpc("saveCoin", shown).assertOk().assertJsonPath("result.name", "changed");
        eq("[five, changed, odd]", String.valueOf(LynDb.table("coins").orderBy("id", "ASC").pluck("name")), "the row, not its neighbour");
        t.rpc("deleteCoin", "9007199254740992").assertOk().assertJsonPath("result", true);
        eq("[5, 9007199254740993]", String.valueOf(LynDb.table("coins").orderBy("id", "ASC").pluck("id")), "deleted the one");
        // Said only when it happened
        t.rpc("deleteCoin", "9007199254740992").assertStatus(404).assertSee("This row is gone, or the database keeps it");
        t.rpc("saveCoin", shown).assertStatus(404).assertSee("This row is gone");
        t.rpc("saveCoin", Java8.linkedMap("name", "no")).assertStatus(422).assertSee("The database didn't take this row");
        t.rpc("saveCoin", Java8.linkedMap("id", 5, "name", "no")).assertStatus(422).assertSee("The database didn't take this change");
        t.rpc("saveCoin", Java8.linkedMap("id", 5, "name", "kept", "price", "1.50")).assertOk().assertJsonPath("result.price", 1.5);
        t.rpc("deleteCoin", 5).assertStatus(404);
        t.rpc("deleteCoin", "5 OR 1=1").assertStatus(400);
        t.rpc("saveCoin", Java8.linkedMap("name", "new", "worth", "")).assertOk().assertJsonPath("result.id", "9007199254740994");
        eq("[kept, odd, new]", String.valueOf(LynDb.table("coins").orderBy("id", "ASC").pluck("name")), "in the table");
        t.app().project().close();

        // A transaction keeps one sqlite3 program: the id of the row before must not be taken for the new one's
        db.transaction(() -> {
            eq(null, LynDb.table("coins").insert(Java8.linkedMap("name", "no")), "no row, no id");
            eq(0, LynDb.table("coins").where("id", 1).updateCount(Java8.linkedMap("name", "x")), "none changed");
            eq(1, LynDb.table("coins").where("name", "new").deleteCount(), "one deleted");
            return null;
        });
        FakeJdbc postgres = new FakeJdbc("PostgreSQL", Paths.get(dir.toString(), "database", "app.sqlite"));
        LynDb.Conn over = LynDb.connectJdbc(postgres.connection, "over");
        eq(0, over.table("coins").where("id", 5).deleteCount(), "over JDBC");
        eq(1, over.table("coins").where("id", 5).updateCount(Java8.linkedMap("name", "x")), "over JDBC");
        eq(null, over.table("coins").insert(Java8.linkedMap("name", "no")), "over JDBC");
    }

    private static void crudAndOnlineComponents() throws Exception {
        Path dir = project("lyn.json", "{\"database\":\"database/app.sqlite\"}");
        failed(cli("ui:crud"), "Usage: lynj make:crud", "ui:crud without a model");
        Ran r = done(cli("ui:crud", "Book", dir, "--fields=title:string,price:float,mail:email,copies:int:nullable"), "ui:crud");
        ok(r.out.contains("ui/pages/books.lynj".replace('/', File.separatorChar)) && r.out.contains("/books: Paginated DataTable over the table \"books\" (title, price, mail, copies)"), "says what it wrote: " + r);
        ok(r.out.contains("_create_books.java") && r.out.contains(" migrate '" + dir + "'"), "and the migration of the table: " + r);
        ok(done(cli("migrate", dir), "lynj migrate").out.contains("_create_books"), "which lynj migrate runs");
        eq(Arrays.asList("id", "title", "price", "mail", "copies", "created_at", "updated_at"), LynDb.connection().columns("books"), "makes the table");
        failed(cli("ui:crud", "Book", dir), "already exists", "ui:crud twice");
        done(cli("ui:crud", "Book", dir, "--virtual", "--auth", "--force"), "ui:crud --force");
        ok(Java8.readString(dir.resolve("ui/pages/books.lynj")).contains("@Auth"), "--auth");
        for (String name : new String[] { "123", "☕", "../" }) failed(cli("ui:crud", name, dir), "Invalid model name", "ui:crud " + name);
        ok(done(cli("ui:crud", "../../x/Cat", dir), "ui:crud with a path").out.contains(dir.resolve("ui/pages/xcats.lynj").toString()), "stays in the pages folder");
        Files.delete(dir.resolve("ui/pages/xcats.lynj"));
        // With the table there and no --fields: a field per column, but the key and the times
        LynDb.connection().execute("CREATE TABLE stories (id INTEGER PRIMARY KEY, title VARCHAR(80) NOT NULL, words INTEGER, price DECIMAL(8,2), live BOOLEAN NOT NULL, \"odd name\" TEXT, created_at TEXT, updated_at TEXT);");
        ok(done(cli("ui:crud", "Story", dir, "--public"), "ui:crud from the table").out.contains("(title, words, price, live)"), "the table's columns");
        LynAppTester t = LynAppTester.fromDir(dir);
        t.rpc("saveStory", Java8.linkedMap("title", "Ünï ☕ </script>", "words", 9, "price", 1.5, "live", true)).assertOk().assertJsonPath("result.title", "Ünï ☕ </script>");
        t.rpc("saveStory", Java8.linkedMap("title", "x", "words", "many", "live", true)).assertStatus(422);
        LynAppTester.Result page = t.get("/stories").assertOk();
        ok(page.body().contains("Ünï ☕") && !page.body().contains("☕ </script>"), "a value can't end the page's script");
        t.app().project().close();
        generatedPagesKeepSecrets(dir);
        generatedPagesKeepNumbers(dir);

        final String card = "public LynNode Card(String title) { return (<b>{title}</b>); }";
        final String commit = "0123456789abcdef0123456789abcdef01234567";
        final List<String> asked = new ArrayList<>();
        RemoteRegistry.setFetcher(url -> {
            asked.add(url);
            if (url.contains("/commits/")) return new RemoteRegistry.Answer(200, "{\"sha\":\"" + commit + "\"}");
            return url.endsWith("/components/Card.lynj") ? new RemoteRegistry.Answer(200, card) : new RemoteRegistry.Answer(404, "");
        });
        r = done(cli("ui:add", "acme/ui:components/Card.lynj", dir, "--branch=next"), "ui:add owner/repo:path");
        ok(r.out.contains("From acme/ui at commit " + commit) && r.out.contains("read it first"), "says what was installed: " + r);
        ok(asked.get(0).endsWith("/commits/next") && asked.get(1).contains(commit), "the branch's commit, then the file at it: " + asked);
        eq(card, Java8.readString(dir.resolve("ui/components/Card.lynj")), "in the components folder");
        failed(cli("ui:add", "acme/ui:components/Card.lynj", dir), "already exists", "a second time");
        failed(cli("ui:add", "acme/ui:components/Nope.lynj", dir), "HTTP 404", "a file that isn't there");
        failed(cli("ui:add", "acme/ui:../../etc/passwd", dir), "Only .lynj, .ljava or .lyn-ui.json", "a path out of the repository");
        failed(cli("ui:add", "not a repo:x.lynj", dir), "Unknown UI component", "not a repository");
        RemoteRegistry.setFetcher(null);
        reset();
    }
}
